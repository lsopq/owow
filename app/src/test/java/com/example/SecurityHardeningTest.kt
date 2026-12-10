package com.example

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SvitloDatabase
import com.example.data.repository.MusicRepository
import com.example.music.MusicSessionHelper
import com.example.music.SvitloNotificationListenerService
import com.example.widget.WidgetBitmapHelper
import com.example.worker.BootCompletedReceiver
import com.example.worker.WorkScheduler
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SecurityHardeningTest {

    @Test
    fun `loadAlbumArt rejects files outside album_art directory`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val outsideFile = File(context.filesDir, "outside_secret.png")
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        FileOutputStream(outsideFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }

        val result = WidgetBitmapHelper.loadAlbumArt(context, outsideFile.absolutePath)
        assertNull(result)

        val artDir = File(context.filesDir, "album_art").apply { mkdirs() }
        val insideFile = File(artDir, "valid_art.png")
        FileOutputStream(insideFile).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        val validResult = WidgetBitmapHelper.loadAlbumArt(context, insideFile.absolutePath)
        assertNotNull(validResult)

        outsideFile.delete()
        insideFile.delete()
    }

    @Test
    fun `loadBackgroundBitmap rejects file URIs outside widget_bg directory`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val traversalUri = "file://${context.filesDir.absolutePath}/widget_bg/../svitlo_local.db"
        assertNull(WidgetBitmapHelper.loadBackgroundBitmap(context, traversalUri))
        assertNull(WidgetBitmapHelper.loadBackgroundBitmap(context, "javascript:alert(1)"))
    }

    @Test
    fun `boot receiver ignores null or spoofed intent actions safely`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val receiver = BootCompletedReceiver()
        receiver.onReceive(context, null)
        receiver.onReceive(context, Intent("com.evil.UNTRUSTED_ACTION"))
    }

    @Test
    fun `music repository clears cached album art files when session stops`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SvitloDatabase.getInstance(context)
        val repo = MusicRepository(context, db.musicStateDao())
        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)

        repo.updateTrack(
            isPlaying = true,
            hasActiveSession = true,
            title = "Track",
            artist = "Artist",
            packageName = "com.spotify.music",
            artBitmap = bmp
        )
        val artDir = File(context.filesDir, "album_art")
        assertTrue((artDir.listFiles()?.size ?: 0) >= 1)

        repo.updateTrack(
            isPlaying = false,
            hasActiveSession = false,
            title = "",
            artist = "",
            packageName = null,
            artBitmap = null
        )
        assertTrue((artDir.listFiles()?.size ?: 0) == 0)
    }

    @Test
    fun `work scheduler enqueues periodic sync without foreground service permission`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(context)
        WorkScheduler.ensurePeriodicSync(context, 30)
        val workInfos = androidx.work.WorkManager.getInstance(context)
            .getWorkInfosForUniqueWork("svitlo_periodic_schedule_sync")
            .get()
        assertFalse(workInfos.isEmpty())
    }

    @Test
    fun `outage repository accepts only trusted zakarpat and inneti https hosts`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = SvitloDatabase.getInstance(context)
        val repo = com.example.data.repository.OutageRepository(context, db.outageScheduleDao())

        org.junit.Assert.assertEquals(
            "https://api-outage-zakarpat-energy.inneti.net/media/test.png",
            repo.sanitizeHttpsUrl("http://api-outage-zakarpat-energy.inneti.net/media/test.png")
        )
        org.junit.Assert.assertEquals(
            "https://zakarpat.energy/media/gpv.png",
            repo.sanitizeHttpsUrl("https://zakarpat.energy/media/gpv.png")
        )
        assertNull(repo.sanitizeHttpsUrl("https://evil.example.com/tracker.png"))
        assertNull(repo.sanitizeHttpsUrl("file:///etc/passwd"))
    }
}
