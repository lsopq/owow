package com.example.music

import android.app.Notification
import android.content.ComponentName
import android.content.Context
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
import android.os.Handler
import android.os.Looper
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
import java.lang.ref.WeakReference

class SvitloNotificationListenerService : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val publishMutex = Mutex()
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSessionManager: MediaSessionManager? = null
    private var activeControllers: List<MediaController> = emptyList()
    private val controllerCallbacks = mutableMapOf<MediaSession.Token, Pair<MediaController, MediaController.Callback>>()

    @Volatile
    private var lastPublishedPackage: String? = null

    private val sessionsChangedListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            val mediaNotifications = readActiveMediaNotifications()
            val merged = mergeControllers(controllers.orEmpty(), mediaNotifications)
            syncControllerCallbacksAndPublish(merged, mediaNotifications)
        }

    override fun onListenerConnected() {
        super.onListenerConnected()
        activeServiceRef = WeakReference(this)
        registerSessionListener()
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
        activeServiceRef = null
        unregisterAll()
        super.onListenerDisconnected()
    }

    override fun onDestroy() {
        activeServiceRef = null
        unregisterAll()
        scope.cancel()
        super.onDestroy()
    }

    internal fun currentMediaNotifications(): List<StatusBarNotification> = readActiveMediaNotifications()

    private fun registerSessionListener() {
        val manager = getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        mediaSessionManager = manager
        val component = ComponentName(this, SvitloNotificationListenerService::class.java)
        runCatching {
            manager.removeOnActiveSessionsChangedListener(sessionsChangedListener)
            manager.addOnActiveSessionsChangedListener(sessionsChangedListener, component, mainHandler)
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
        syncControllerCallbacksAndPublish(merged, mediaNotifications)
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

    private fun syncControllerCallbacksAndPublish(
        controllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification>
    ) {
        val incomingTokens = controllers.map { it.sessionToken }.toSet()

        // Remove stale callbacks only for sessions that are gone
        val iterator = controllerCallbacks.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (entry.key !in incomingTokens) {
                runCatching { entry.value.first.unregisterCallback(entry.value.second) }
                iterator.remove()
            }
        }

        // Register callbacks only for newly discovered sessions
        for (controller in controllers) {
            val token = controller.sessionToken
            if (token in controllerCallbacks) continue
            val callback = object : MediaController.Callback() {
                override fun onMetadataChanged(metadata: MediaMetadata?) {
                    publishBestSession(activeControllers, readActiveMediaNotifications())
                }

                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    publishBestSession(activeControllers, readActiveMediaNotifications())
                }

                override fun onSessionDestroyed() {
                    val remaining = activeControllers.filter { it.sessionToken != token }
                    activeControllers = remaining
                    controllerCallbacks.remove(token)
                    publishBestSession(remaining, readActiveMediaNotifications())
                }
            }
            runCatching { controller.registerCallback(callback, mainHandler) }
            controllerCallbacks[token] = controller to callback
        }

        activeControllers = controllers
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

    private fun unregisterAll() {
        controllerCallbacks.values.forEach { (controller, callback) ->
            runCatching { controller.unregisterCallback(callback) }
        }
        controllerCallbacks.clear()
        runCatching {
            mediaSessionManager?.removeOnActiveSessionsChangedListener(sessionsChangedListener)
        }
        activeControllers = emptyList()
    }

    companion object {
        @Volatile
        internal var activeServiceRef: WeakReference<SvitloNotificationListenerService>? = null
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

    fun requestRebindIfPermitted(context: Context) {
        if (!isNotificationAccessGranted(context)) return
        if (SvitloNotificationListenerService.activeServiceRef?.get() != null) return
        runCatching {
            val component = ComponentName(context, SvitloNotificationListenerService::class.java)
            NotificationListenerService.requestRebind(component)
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
        requestRebindIfPermitted(context)

        val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager ?: return
        val component = ComponentName(context, SvitloNotificationListenerService::class.java)
        val sessionControllers = runCatching { manager.getActiveSessions(component) }.getOrNull().orEmpty()
        val mediaNotifications = SvitloNotificationListenerService.activeServiceRef?.get()
            ?.currentMediaNotifications()
            .orEmpty()

        val allControllers = sessionControllers.toMutableList()
        val knownTokens = sessionControllers.map { it.sessionToken }.toMutableSet()
        for (sbn in mediaNotifications) {
            val token = extractMediaSessionToken(sbn.notification) ?: continue
            if (knownTokens.add(token)) {
                runCatching { MediaController(context, token) }.getOrNull()?.let { allControllers.add(it) }
            }
        }

        val snapshot = resolveBestSnapshot(context, allControllers, mediaNotifications)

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
        val selected = pickPrimaryController(controllers, mediaNotifications)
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

    fun pickPrimaryController(
        controllers: List<MediaController>,
        mediaNotifications: List<StatusBarNotification> = emptyList()
    ): MediaController? {
        if (controllers.isEmpty()) return null

        val playing = controllers.firstOrNull { isActivelyPlayingState(it.playbackState?.state) }
        if (playing != null) return playing

        val pausedOrBuffering = controllers.firstOrNull { controller ->
            val s = controller.playbackState?.state
            (s == PlaybackState.STATE_PAUSED ||
                s == PlaybackState.STATE_BUFFERING ||
                s == PlaybackState.STATE_CONNECTING) &&
                hasReadableTitle(controller, mediaNotifications)
        }
        if (pausedOrBuffering != null) return pausedOrBuffering

        return controllers.firstOrNull { controller ->
            val s = controller.playbackState?.state
            s != PlaybackState.STATE_STOPPED &&
                s != PlaybackState.STATE_NONE &&
                hasReadableTitle(controller, mediaNotifications)
        }
    }

    private fun isActivelyPlayingState(state: Int?): Boolean =
        state == PlaybackState.STATE_PLAYING ||
            state == PlaybackState.STATE_FAST_FORWARDING ||
            state == PlaybackState.STATE_REWINDING ||
            state == PlaybackState.STATE_SKIPPING_TO_NEXT ||
            state == PlaybackState.STATE_SKIPPING_TO_PREVIOUS

    private fun hasReadableTitle(
        controller: MediaController,
        mediaNotifications: List<StatusBarNotification>
    ): Boolean {
        val meta = controller.metadata
        if (!meta?.getString(MediaMetadata.METADATA_KEY_TITLE).isNullOrBlank()) return true
        if (!meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE).isNullOrBlank()) return true
        val matching = findMatchingNotification(controller, mediaNotifications) ?: return false
        return extractNotificationFields(matching.notification, matching.packageName, matching.isOngoing)
            ?.title?.isNotBlank() == true
    }

    fun extractSnapshot(controller: MediaController): MediaControllerSnapshot {
        val state = controller.playbackState?.state
        val isPlaying = isActivelyPlayingState(state)
        val isStopped = state == PlaybackState.STATE_STOPPED || state == PlaybackState.STATE_NONE

        val meta = controller.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)?.trim()
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)?.trim()
            ?.takeIf { it.isNotEmpty() }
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
