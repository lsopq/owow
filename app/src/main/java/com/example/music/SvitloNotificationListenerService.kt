package com.example.music

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.example.data.local.SvitloDatabase
import com.example.data.repository.MusicRepository
import com.example.widget.SvitloWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class SvitloNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val publishMutex = Mutex()
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeControllers: List<MediaController> = emptyList()
    private val controllerCallbacks = mutableMapOf<MediaController, MediaController.Callback>()

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            bindControllers(controllers.orEmpty())
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        registerSessionListener()
    }

    override fun onStartCommand(intent: android.content.Intent?, flags: Int, startId: Int): Int {
        registerSessionListener()
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        // MediaSessionManager callbacks handle track/state updates without polling
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        // MediaSessionManager callbacks handle session teardown
    }

    override fun onListenerDisconnected() {
        unregisterAll()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        unregisterAll()
        scope.cancel()
        super.onDestroy()
    }

    private fun registerSessionListener() {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        mediaSessionManager = manager
        val component = ComponentName(this, SvitloNotificationListenerService::class.java)
        runCatching {
            manager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component)
            val initial = manager.getActiveSessions(component)
            bindControllers(initial)
        }
    }

    private fun bindControllers(controllers: List<MediaController>) {
        clearControllerCallbacks()
        activeControllers = controllers

        for (controller in controllers) {
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publishBestSession(activeControllers)
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publishBestSession(activeControllers)
                }

                override fun onSessionDestroyed() {
                    publishBestSession(activeControllers.filter { it != controller })
                }
            }
            controller.registerCallback(callback)
            controllerCallbacks[controller] = callback
        }

        publishBestSession(controllers)
    }

    private fun publishBestSession(controllers: List<MediaController>) {
        val selected = MusicSessionHelper.pickPrimaryController(controllers)
        val snapshot = selected?.let { MusicSessionHelper.extractSnapshot(it) }
        scope.launch {
            publishMutex.withLock {
                val db = SvitloDatabase.getInstance(applicationContext)
                val repo = MusicRepository(applicationContext, db.musicStateDao())
                val changed = if (snapshot == null) {
                    repo.updateTrack(
                        isPlaying = false,
                        hasActiveSession = false,
                        title = "",
                        artist = "",
                        packageName = null,
                        artBitmap = null
                    )
                } else {
                    repo.updateTrack(
                        isPlaying = snapshot.isPlaying,
                        hasActiveSession = snapshot.hasActiveSession,
                        title = snapshot.title,
                        artist = snapshot.artist,
                        packageName = snapshot.packageName,
                        artBitmap = snapshot.artBitmap
                    )
                }
                if (changed) {
                    SvitloWidgetUpdater.updateAllWidgets(applicationContext)
                }
            }
        }
    }

    private fun clearControllerCallbacks() {
        controllerCallbacks.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        controllerCallbacks.clear()
    }

    private fun unregisterAll() {
        clearControllerCallbacks()
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        activeControllers = emptyList()
    }
}

data class MediaControllerSnapshot(
    val isPlaying: Boolean,
    val hasActiveSession: Boolean,
    val title: String,
    val artist: String,
    val packageName: String?,
    val artBitmap: Bitmap?
)

object MusicSessionHelper {

    fun isNotificationAccessGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val expectedComponent = ComponentName(context, SvitloNotificationListenerService::class.java)
        val expected = expectedComponent.flattenToString()
        val shortExpected = expectedComponent.flattenToShortString()
        return flat.split(':').any { rawEntry ->
            val entry = rawEntry.trim()
            if (entry.isEmpty()) return@any false
            val parsed = ComponentName.unflattenFromString(entry)
            parsed == expectedComponent ||
                entry.equals(expected, ignoreCase = true) ||
                entry.equals(shortExpected, ignoreCase = true)
        }
    }

    suspend fun syncCurrentSessionNow(context: Context) {
        if (!isNotificationAccessGranted(context)) return
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context, SvitloNotificationListenerService::class.java)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val selected = pickPrimaryController(controllers)

        val db = SvitloDatabase.getInstance(context)
        val repo = MusicRepository(context, db.musicStateDao())
        val changed = if (selected == null) {
            repo.updateTrack(
                isPlaying = false,
                hasActiveSession = false,
                title = "",
                artist = "",
                packageName = null,
                artBitmap = null
            )
        } else {
            val snap = extractSnapshot(selected)
            repo.updateTrack(
                isPlaying = snap.isPlaying,
                hasActiveSession = snap.hasActiveSession,
                title = snap.title,
                artist = snap.artist,
                packageName = snap.packageName,
                artBitmap = snap.artBitmap
            )
        }
        if (changed) {
            SvitloWidgetUpdater.updateAllWidgets(context)
        }
    }

    fun pickPrimaryController(controllers: List<MediaController>): MediaController? {
        if (controllers.isEmpty()) return null
        val playing = controllers.firstOrNull {
            it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        if (playing != null) return playing

        val pausedOrBuffering = controllers.firstOrNull {
            val s = it.playbackState?.state
            (s == PlaybackState.STATE_PAUSED || s == PlaybackState.STATE_BUFFERING) &&
                !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        }
        if (pausedOrBuffering != null) return pausedOrBuffering

        return controllers.firstOrNull {
            val s = it.playbackState?.state
            s != PlaybackState.STATE_STOPPED &&
                s != PlaybackState.STATE_NONE &&
                !it.metadata?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()
        }
    }

    fun extractSnapshot(controller: MediaController): MediaControllerSnapshot {
        val state = controller.playbackState?.state
        val isPlaying = state == PlaybackState.STATE_PLAYING
        val isStopped = state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE

        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)?.trim()
            ?: ""
        val art = meta?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: meta?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)

        val hasActive = !isStopped && title.isNotBlank()
        return MediaControllerSnapshot(
            isPlaying = isPlaying,
            hasActiveSession = hasActive,
            title = if (hasActive) title else "",
            artist = if (hasActive) artist else "",
            packageName = controller.packageName,
            artBitmap = if (hasActive) art else null
        )
    }
}
