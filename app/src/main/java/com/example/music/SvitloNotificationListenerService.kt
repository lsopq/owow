package com.example.music

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Bundle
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

    @Volatile
    private var lastPublishedPackage: String? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            val mediaNotifications = readActiveMediaNotifications()
            val merged = mergeControllers(controllers.orEmpty(), mediaNotifications)
            bindControllers(merged, mediaNotifications)
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        registerSessionListener()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        registerSessionListener()
        return super.onStartCommand(intent, flags, startId)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (!MusicSessionHelper.isMediaNotification(sbn)) return
        refreshFromSessionsAndNotifications()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        val isTrackedMedia = MusicSessionHelper.isMediaNotification(sbn) ||
            (sbn?.packageName != null && sbn.packageName == lastPublishedPackage)
        if (!isTrackedMedia) return
        refreshFromSessionsAndNotifications()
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
        }
        refreshFromSessionsAndNotifications()
    }

    private fun refreshFromSessionsAndNotifications() {
        val component = ComponentName(this, SvitloNotificationListenerService::class.java)
        val sessionControllers = runCatching {
            mediaSessionManager?.getActiveSessions(component)
        }.getOrNull().orEmpty()
        val mediaNotifications = readActiveMediaNotifications()
        val merged = mergeControllers(sessionControllers, mediaNotifications)
        bindControllers(merged, mediaNotifications)
    }

    private fun readActiveMediaNotifications(): List<StatusBarNotification> =
        runCatching {
            activeNotifications.orEmpty().filter { MusicSessionHelper.isMediaNotification(it) }
        }.getOrDefault(emptyList())

    private fun mergeControllers(
        sessionControllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification>
    ): List<MediaController> {
        val result = sessionControllers.toMutableList()
        val knownTokens = sessionControllers.map { it.sessionToken }.toMutableSet()
        for (sbn in mediaNotifications) {
            val token = MusicSessionHelper.extractMediaSessionToken(sbn.notification) ?: continue
            if (knownTokens.add(token)) {
                runCatching { MediaController(applicationContext, token) }
                    .getOrNull()
                    ?.let { result.add(it) }
            }
        }
        return result
    }

    private fun bindControllers(
        controllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification>
    ) {
        clearControllerCallbacks()
        activeControllers = controllers

        for (controller in controllers) {
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publishBestSession(activeControllers, readActiveMediaNotifications())
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publishBestSession(activeControllers, readActiveMediaNotifications())
                }

                override fun onSessionDestroyed() {
                    publishBestSession(
                        activeControllers.filter { it != controller },
                        readActiveMediaNotifications()
                    )
                }
            }
            controller.registerCallback(callback)
            controllerCallbacks[controller] = callback
        }

        publishBestSession(controllers, mediaNotifications)
    }

    private fun publishBestSession(
        controllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification>
    ) {
        val snapshot = MusicSessionHelper.resolveBestSnapshot(
            context = applicationContext,
            controllers = controllers,
            mediaNotifications = mediaNotifications
        )
        lastPublishedPackage = snapshot?.packageName

        scope.launch {
            publishMutex.withLock {
                val db = SvitloDatabase.getInstance(applicationContext)
                val repo = MusicRepository(applicationContext, db.musicStateDao())
                val changed = if (snapshot == null || !snapshot.hasActiveSession) {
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

data class MediaNotificationFields(
    val title: String,
    val artist: String,
    val packageName: String?,
    val isOngoing: Boolean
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

    fun isMediaNotification(sbn: StatusBarNotification?): Boolean {
        val notification = sbn?.notification ?: return false
        return isMediaNotification(notification)
    }

    fun isMediaNotification(notification: Notification): Boolean {
        val extras = notification.extras ?: Bundle.EMPTY
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return true
        if (notification.category == Notification.CATEGORY_TRANSPORT) return true
        val template = extras.getString(Notification.EXTRA_TEMPLATE).orEmpty()
        return template.endsWith("MediaStyle")
    }

    fun extractNotificationFields(
        notification: Notification,
        packageName: String?,
        isOngoingFlag: Boolean = false
    ): MediaNotificationFields? {
        if (!isMediaNotification(notification)) return null
        val extras = notification.extras ?: Bundle.EMPTY
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val artist = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim().orEmpty()
        val ongoing = isOngoingFlag || (notification.flags and Notification.FLAG_ONGOING_EVENT) != 0
        return MediaNotificationFields(
            title = title,
            artist = artist,
            packageName = packageName,
            isOngoing = ongoing
        )
    }

    fun extractMediaSessionToken(notification: Notification): MediaSession.Token? {
        val extras = notification.extras ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } else {
            @Suppress("DEPRECATION")
            extras.getParcelable(Notification.EXTRA_MEDIA_SESSION) as? MediaSession.Token
        }
    }

    fun extractNotificationArtwork(context: Context, notification: Notification): Bitmap? {
        val largeIconBitmap = runCatching {
            val drawable = notification.getLargeIcon()?.loadDrawable(context) ?: return@runCatching null
            if (drawable is BitmapDrawable && drawable.bitmap != null) {
                drawable.bitmap
            } else {
                val width = drawable.intrinsicWidth.coerceIn(1, 256)
                val height = drawable.intrinsicHeight.coerceIn(1, 256)
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp ->
                    val canvas = Canvas(bmp)
                    drawable.setBounds(0, 0, canvas.width, canvas.height)
                    drawable.draw(canvas)
                }
            }
        }.getOrNull()
        if (largeIconBitmap != null) return largeIconBitmap

        val extras = notification.extras ?: return null
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG, Bitmap::class.java)
                ?: extras.getParcelable(Notification.EXTRA_PICTURE, Bitmap::class.java)
        } else {
            @Suppress("DEPRECATION")
            (extras.getParcelable(Notification.EXTRA_LARGE_ICON_BIG) as? Bitmap)
                ?: (extras.getParcelable(Notification.EXTRA_PICTURE) as? Bitmap)
        }
    }

    suspend fun syncCurrentSessionNow(context: Context) {
        if (!isNotificationAccessGranted(context)) return
        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context, SvitloNotificationListenerService::class.java)
        val controllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val snapshot = resolveBestSnapshot(context, controllers, emptyList())

        val db = SvitloDatabase.getInstance(context)
        val repo = MusicRepository(context, db.musicStateDao())
        val changed = if (snapshot == null || !snapshot.hasActiveSession) {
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
            SvitloWidgetUpdater.updateAllWidgets(context)
        }
    }

    fun resolveBestSnapshot(
        context: Context,
        controllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification>
    ): MediaControllerSnapshot? {
        val selected = pickPrimaryController(controllers)
        if (selected != null) {
            val base = extractSnapshot(selected)
            val matchingSbn = findMatchingNotification(selected, mediaNotifications)
            val notifFields = matchingSbn?.let {
                extractNotificationFields(it.notification, it.packageName, it.isOngoing)
            }
            val mergedTitle = base.title.ifBlank { notifFields?.title.orEmpty() }
            val mergedArtist = base.artist.ifBlank { notifFields?.artist.orEmpty() }
            val mergedArt = base.artBitmap ?: matchingSbn?.let {
                extractNotificationArtwork(context, it.notification)
            }
            val state = selected.playbackState?.state
            val isStopped = state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE
            val active = !isStopped && mergedTitle.isNotBlank()
            return MediaControllerSnapshot(
                isPlaying = base.isPlaying && active,
                hasActiveSession = active,
                title = if (active) mergedTitle else "",
                artist = if (active) mergedArtist else "",
                packageName = base.packageName ?: matchingSbn?.packageName,
                artBitmap = if (active) mergedArt else null
            )
        }

        // Fallback only when no MediaController exists for a posted media notification
        val stoppedPackages = controllers
            .filter {
                val s = it.playbackState?.state
                s == PlaybackState.STATE_STOPPED || s == PlaybackState.STATE_NONE
            }
            .mapNotNull { it.packageName }
            .toSet()

        for (sbn in mediaNotifications) {
            if (sbn.packageName in stoppedPackages) continue
            val fields = extractNotificationFields(sbn.notification, sbn.packageName, sbn.isOngoing) ?: continue
            if (fields.title.isBlank()) continue
            val art = extractNotificationArtwork(context, sbn.notification)
            return MediaControllerSnapshot(
                isPlaying = fields.isOngoing,
                hasActiveSession = true,
                title = fields.title,
                artist = fields.artist,
                packageName = fields.packageName,
                artBitmap = art
            )
        }

        return null
    }

    private fun findMatchingNotification(
        controller: MediaController,
        mediaNotifications: List<StatusBarNotification>
    ): StatusBarNotification? {
        val byToken = mediaNotifications.firstOrNull { sbn ->
            extractMediaSessionToken(sbn.notification) == controller.sessionToken
        }
        if (byToken != null) return byToken
        val pkg = controller.packageName ?: return null
        return mediaNotifications.firstOrNull { it.packageName == pkg }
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
