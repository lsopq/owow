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
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.LightInterval
import com.example.domain.model.OutageInterval
import com.example.domain.model.PowerState
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetColorDefaults
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetThemeMode
import com.example.music.MusicSessionHelper
import com.example.widget.EffectiveWidgetSize
import com.example.widget.WidgetTimelineRenderer
import com.example.widget.resolveEffectiveWidgetSize
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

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
    fun `resolveEffectiveWidgetSize adapts strictly to launcher DpSize bounds`() {
        assertEquals(
            EffectiveWidgetSize.TINY_STRIP,
            resolveEffectiveWidgetSize(DpSize(220.dp, 56.dp))
        )
        assertEquals(
            EffectiveWidgetSize.COMPACT,
            resolveEffectiveWidgetSize(DpSize(140.dp, 110.dp))
        )
        assertEquals(
            EffectiveWidgetSize.MEDIUM,
            resolveEffectiveWidgetSize(DpSize(250.dp, 110.dp))
        )
        assertEquals(
            EffectiveWidgetSize.LARGE,
            resolveEffectiveWidgetSize(DpSize(250.dp, 200.dp))
        )
    }

    @Test
    fun `database migration 1 to 3 preserves widget config and persists all 5 schedule colors`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_1_3_test.db"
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
            .addMigrations(SvitloDatabase.MIGRATION_1_2, SvitloDatabase.MIGRATION_2_3)
            .build()
        val repo = WidgetConfigRepository(migratedDb.widgetConfigDao(), migratedDb.appSettingsDao())

        val existing = repo.getOrCreateWidgetConfig(42)
        assertEquals("4.1", existing.queue)
        assertEquals(WidgetColorDefaults.DEFAULT_CURRENT_TIME, existing.currentTimeColorHex)
        assertEquals(WidgetColorDefaults.DARK_SCHEDULE_BG, existing.scheduleBgColorHex)

        repo.saveWidgetConfig(
            existing.copy(
                isExpanded = true,
                onStatusColorHex = 0xFF38BDF8L,
                offStatusColorHex = 0xFFF97316L,
                currentTimeColorHex = 0xFFEC4899L,
                textColorHex = 0xFFD6E2F0L,
                scheduleBgColorHex = 0xFF1E293BL
            )
        )
        val updated = repo.getOrCreateWidgetConfig(42)
        assertTrue(updated.isExpanded)
        assertEquals(0xFF38BDF8L, updated.onStatusColorHex)
        assertEquals(0xFFF97316L, updated.offStatusColorHex)
        assertEquals(0xFFEC4899L, updated.currentTimeColorHex)
        assertEquals(0xFFD6E2F0L, updated.textColorHex)
        assertEquals(0xFF1E293BL, updated.scheduleBgColorHex)

        migratedDb.close()
        context.getDatabasePath(dbName).delete()
    }

    @Test
    fun `timeline renderer builds 24h segments and renders custom schedule colors`() {
        val status = ScheduleStatus(
            powerState = PowerState.ON,
            nextSwitchTime = LocalTime.of(12, 0),
            nextSwitchIsOff = true,
            nextSwitchPending = false,
            currentInterval = null,
            todayIntervals = listOf(
                OutageInterval(startTime = LocalTime.of(12, 0), endTime = LocalTime.of(18, 0))
            ),
            lightIntervals = listOf(
                LightInterval(startTime = LocalTime.MIDNIGHT, endTime = LocalTime.of(12, 0)),
                LightInterval(startTime = LocalTime.of(18, 0), endTime = LocalTime.MIDNIGHT, endsAtMidnight = true)
            ),
            isStale = false,
            hasConflict = false,
            hasData = true
        )

        val segments = WidgetTimelineRenderer.buildTimelineSegments(status)
        assertEquals(3, segments.size)
        assertFalse(segments[0].isOff) // 00:00-12:00 ON
        assertTrue(segments[1].isOff)  // 12:00-18:00 OFF
        assertFalse(segments[2].isOff) // 18:00-24:00 ON

        val fixedNow = ZonedDateTime.of(LocalDate.of(2026, 12, 10), LocalTime.of(6, 0), KYIV_ZONE)
            .toInstant()
            .toEpochMilli()

        val configA = WidgetConfig(
            appWidgetId = 1,
            onStatusColorHex = 0xFF00FF00L,
            offStatusColorHex = 0xFFFF0000L,
            currentTimeColorHex = 0xFF0000FFL,
            textColorHex = 0xFFFFFFFFL,
            scheduleBgColorHex = 0xFF112233L
        )
        val configB = configA.copy(
            onStatusColorHex = 0xFF22C55EL,
            offStatusColorHex = 0xFFF97316L,
            currentTimeColorHex = 0xFFF59E0BL,
            textColorHex = 0xFF101721L,
            scheduleBgColorHex = 0xFFE8EEF5L
        )

        val bmpA = WidgetTimelineRenderer.renderTimelineBitmap(status, configA, compact = false, nowMillis = fixedNow)
        val bmpASame = WidgetTimelineRenderer.renderTimelineBitmap(status, configA, compact = false, nowMillis = fixedNow)
        val bmpB = WidgetTimelineRenderer.renderTimelineBitmap(status, configB, compact = false, nowMillis = fixedNow)
        val bmpCompact = WidgetTimelineRenderer.renderTimelineBitmap(status, configA, compact = true, nowMillis = fixedNow)

        assertEquals(480, bmpA.width)
        assertEquals(74, bmpA.height)
        assertEquals(360, bmpCompact.width)
        assertEquals(42, bmpCompact.height)
        assertTrue(bmpA === bmpASame)
        assertFalse(bmpA === bmpB)
    }

    @Test
    fun `theme defaults provide distinct dark and light 5-color palettes`() {
        val dark = WidgetColorDefaults.forTheme(WidgetThemeMode.DARK)
        val light = WidgetColorDefaults.forTheme(WidgetThemeMode.LIGHT)
        assertNotEquals(dark.textColorHex, light.textColorHex)
        assertNotEquals(dark.scheduleBgColorHex, light.scheduleBgColorHex)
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
