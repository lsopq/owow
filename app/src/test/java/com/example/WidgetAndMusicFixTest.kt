package com.example

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SvitloDatabase
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.i18n.LocalizedStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetSizePreset
import com.example.music.MusicSessionHelper
import com.example.widget.EffectiveWidgetSize
import com.example.widget.resolveEffectiveWidgetSize
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class WidgetAndMusicFixTest {

    @Test
    fun `localized titles and region labels exclude city name across all languages`() {
        val forbidden = listOf("берегов", "berehove", "beregsz")
        for (lang in AppLanguage.entries) {
            val strings = LocalizedStrings.forLanguage(lang)
            val combined = listOf(
                strings.appTitle,
                strings.regionLabel,
                strings.widgetSetupGuideBody
            ).joinToString(" ").lowercase()

            forbidden.forEach { term ->
                assertFalse(
                    "Language ${lang.code} still contains forbidden city term '$term'",
                    combined.contains(term)
                )
            }
        }
        assertEquals("Світло", LocalizedStrings.forLanguage(AppLanguage.UK).appTitle)
        assertEquals("Світло", LocalizedStrings.forLanguage(AppLanguage.RU).appTitle)
        assertEquals("Svitlo", LocalizedStrings.forLanguage(AppLanguage.EN).appTitle)
        assertEquals("Svitlo", LocalizedStrings.forLanguage(AppLanguage.HU).appTitle)
    }

    @Test
    fun `resolveEffectiveWidgetSize respects explicit presets and AUTO DpSize bounds`() {
        assertEquals(
            EffectiveWidgetSize.COMPACT,
            resolveEffectiveWidgetSize(WidgetSizePreset.COMPACT, DpSize(320.dp, 260.dp))
        )
        assertEquals(
            EffectiveWidgetSize.MEDIUM,
            resolveEffectiveWidgetSize(WidgetSizePreset.MEDIUM, DpSize(120.dp, 60.dp))
        )
        assertEquals(
            EffectiveWidgetSize.LARGE,
            resolveEffectiveWidgetSize(WidgetSizePreset.LARGE, DpSize(120.dp, 60.dp))
        )

        assertEquals(
            EffectiveWidgetSize.COMPACT,
            resolveEffectiveWidgetSize(WidgetSizePreset.AUTO, DpSize(160.dp, 80.dp))
        )
        assertEquals(
            EffectiveWidgetSize.MEDIUM,
            resolveEffectiveWidgetSize(WidgetSizePreset.AUTO, DpSize(280.dp, 130.dp))
        )
        assertEquals(
            EffectiveWidgetSize.LARGE,
            resolveEffectiveWidgetSize(WidgetSizePreset.AUTO, DpSize(280.dp, 230.dp))
        )
    }

    @Test
    fun `database migration 1 to 2 preserves widget config and defaults sizePreset to AUTO`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_1_2_test.db"
        context.getDatabasePath(dbName).delete()

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `outage_schedules` (
                                `queue` TEXT NOT NULL,
                                `scheduleDateEpochDay` INTEGER NOT NULL,
                                `intervalsJson` TEXT NOT NULL,
                                `outageType` TEXT NOT NULL,
                                `lastUpdatedMillis` INTEGER NOT NULL,
                                `sourceName` TEXT NOT NULL,
                                `sourceUrl` TEXT NOT NULL,
                                `publicationDateMillis` INTEGER,
                                `freshness` TEXT NOT NULL,
                                `rawSummary` TEXT,
                                `officialImageUrl` TEXT,
                                `conflictOptionsJson` TEXT NOT NULL,
                                `lastError` TEXT,
                                PRIMARY KEY(`queue`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `widget_configs` (
                                `appWidgetId` INTEGER NOT NULL,
                                `queue` TEXT NOT NULL,
                                `themeMode` TEXT NOT NULL,
                                `backgroundUri` TEXT,
                                `backgroundAlpha` REAL NOT NULL,
                                `textColorHex` INTEGER NOT NULL,
                                `onStatusColorHex` INTEGER NOT NULL,
                                `offStatusColorHex` INTEGER NOT NULL,
                                `scaleFactor` REAL NOT NULL,
                                `cornerRadiusDp` INTEGER NOT NULL,
                                `showQueue` INTEGER NOT NULL,
                                `showStatus` INTEGER NOT NULL,
                                `showNextSwitch` INTEGER NOT NULL,
                                `showMusicBlock` INTEGER NOT NULL,
                                `showAlbumArt` INTEGER NOT NULL,
                                `showTrackTitle` INTEGER NOT NULL,
                                `showArtist` INTEGER NOT NULL,
                                `showFullSchedule` INTEGER NOT NULL,
                                `isExpanded` INTEGER NOT NULL,
                                `languageCode` TEXT NOT NULL,
                                PRIMARY KEY(`appWidgetId`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `app_settings` (
                                `id` INTEGER NOT NULL,
                                `refreshIntervalMinutes` INTEGER NOT NULL,
                                `appLanguageCode` TEXT NOT NULL,
                                `darkTheme` INTEGER NOT NULL,
                                `musicEnabled` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `music_state` (
                                `id` INTEGER NOT NULL,
                                `isPlaying` INTEGER NOT NULL,
                                `hasActiveSession` INTEGER NOT NULL,
                                `title` TEXT NOT NULL,
                                `artist` TEXT NOT NULL,
                                `packageName` TEXT,
                                `artHash` TEXT,
                                `artCachePath` TEXT,
                                `updatedAtMillis` INTEGER NOT NULL,
                                PRIMARY KEY(`id`)
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            INSERT INTO widget_configs VALUES (
                                42, '4.1', 'DARK', NULL, 0.9, -1, -1, -1, 1.0, 16,
                                1, 1, 1, 1, 1, 1, 1, 1, 0, 'uk'
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )
        helper.writableDatabase.close()
        helper.close()

        val migratedDb = Room.databaseBuilder(context, SvitloDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .addMigrations(SvitloDatabase.MIGRATION_1_2)
            .build()
        val repo = WidgetConfigRepository(migratedDb.widgetConfigDao(), migratedDb.appSettingsDao())

        val existing = repo.getOrCreateWidgetConfig(42)
        assertEquals("4.1", existing.queue)
        assertEquals(WidgetSizePreset.AUTO, existing.sizePreset)

        repo.saveWidgetConfig(existing.copy(sizePreset = WidgetSizePreset.LARGE, isExpanded = true))
        val updated = repo.getOrCreateWidgetConfig(42)
        assertEquals(WidgetSizePreset.LARGE, updated.sizePreset)
        assertTrue(updated.isExpanded)

        migratedDb.close()
        context.getDatabasePath(dbName).delete()
    }

    @Test
    fun `notification helper extracts metadata and cover art from transport notifications and ignores chat notifications`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val cover = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)

        val mediaNotification = Notification.Builder(context, "media")
            .setSmallIcon(R.drawable.ic_widget_music_note)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentTitle("Midnight City")
            .setContentText("M83")
            .setLargeIcon(Icon.createWithBitmap(cover))
            .setOngoing(true)
            .build()

        assertTrue(MusicSessionHelper.isMediaNotification(mediaNotification))
        val fields = MusicSessionHelper.extractNotificationFields(
            notification = mediaNotification,
            packageName = "com.spotify.music"
        )
        assertNotNull(fields)
        assertEquals("Midnight City", fields!!.title)
        assertEquals("M83", fields.artist)
        assertTrue(fields.isOngoing)
        assertNotNull(MusicSessionHelper.extractNotificationArtwork(context, mediaNotification))

        val chatNotification = Notification.Builder(context, "msg")
            .setSmallIcon(R.drawable.ic_widget_music_note)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .setContentTitle("Private Message")
            .setContentText("One-time code 123456")
            .build()

        assertFalse(MusicSessionHelper.isMediaNotification(chatNotification))
        assertNull(MusicSessionHelper.extractNotificationFields(chatNotification, "com.example.chat"))
    }
}
