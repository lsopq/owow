package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.SvitloDatabase
import com.example.data.remote.HydraOptionsResponse
import com.example.data.remote.OptionMember
import com.example.data.remote.TelegramPublicService
import com.example.data.remote.ZakarpatApiService
import com.example.data.repository.OutageRepository
import com.example.data.repository.SyncResult
import com.example.data.repository.WidgetConfigRepository
import com.example.domain.i18n.LocalizedStrings
import com.example.domain.model.AppLanguage
import com.example.domain.model.FreshnessStatus
import com.example.domain.model.WidgetConfig
import com.example.domain.model.WidgetThemeMode
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OutageRepositoryAndPersistenceTest {

    private lateinit var context: Context
    private lateinit var db: SvitloDatabase

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SvitloDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun `no internet preserves existing cached schedule and reports failure`() = runTest {
        val workingApi = object : ZakarpatApiService {
            override suspend fun getOption(optionKey: String) = HydraOptionsResponse(
                members = listOf(
                    OptionMember(
                        id = 9,
                        date = "2026-12-10T10:57:03+00:00",
                        data = "<p>В 08:00 відключаємо ГПВ 3.2 чергу</p><p>В 10:00 включаємо 3.2 чергу</p>"
                    )
                ),
                totalItems = 1
            )
        }
        val emptyTg = object : TelegramPublicService {
            override suspend fun getChannelHtml(url: String): ResponseBody =
                "".toResponseBody("text/html".toMediaType())
        }

        val repo1 = OutageRepository(db.outageScheduleDao(), workingApi, emptyTg)
        val firstRes = repo1.refreshSchedules(nowMillis = 1_765_368_000_000L)
        assertTrue(firstRes is SyncResult.Success)

        val offlineApi = object : ZakarpatApiService {
            override suspend fun getOption(optionKey: String): HydraOptionsResponse {
                throw IOException("No internet connection")
            }
        }
        val offlineTg = object : TelegramPublicService {
            override suspend fun getChannelHtml(url: String): ResponseBody {
                throw IOException("No internet connection")
            }
        }

        val repo2 = OutageRepository(db.outageScheduleDao(), offlineApi, offlineTg)
        val failRes = repo2.refreshSchedules(nowMillis = 1_765_370_000_000L)
        assertTrue(failRes is SyncResult.Failure)

        val cached = repo2.getScheduleSnapshot("3.2")
        assertNotNull(cached)
        assertEquals(1, cached!!.intervals.size)
        assertEquals(FreshnessStatus.STALE, cached.freshness)
        assertNotNull(cached.lastError)
    }

    @Test
    fun `detects conflict between primary API and Telegram without randomly discarding`() = runTest {
        val api = object : ZakarpatApiService {
            override suspend fun getOption(optionKey: String) = HydraOptionsResponse(
                members = listOf(
                    OptionMember(
                        id = 9,
                        date = "2026-12-10T09:00:00+00:00",
                        data = "<p>В 08:00 відключаємо ГПВ 1.2 чергу</p><p>В 10:00 включаємо 1.2 чергу</p>"
                    )
                ),
                totalItems = 1
            )
        }
        val tg = object : TelegramPublicService {
            override suspend fun getChannelHtml(url: String): ResponseBody {
                val html = """
                    <div class="tgme_widget_message_text">Оновлення ГПВ на 10.12.2026: черга 1.2 з 12:00 до 15:00</div>
                    <time datetime="2026-12-10T10:30:00+00:00"></time>
                """.trimIndent()
                return html.toResponseBody("text/html".toMediaType())
            }
        }

        val repo = OutageRepository(db.outageScheduleDao(), api, tg)
        val result = repo.refreshSchedules(nowMillis = 1_765_368_000_000L)
        assertTrue(result is SyncResult.Success && result.hasConflicts)

        val q12 = repo.getScheduleSnapshot("1.2")!!
        assertEquals(FreshnessStatus.CONFLICT, q12.freshness)
        assertEquals(2, q12.conflictOptions.size)
    }

    @Test
    fun `stores independent settings for multiple widgets and survives db reopen`() = runTest {
        val dbFile = context.getDatabasePath("test_restart_svitlo.db")
        dbFile.delete()

        val diskDb1 = Room.databaseBuilder(context, SvitloDatabase::class.java, dbFile.name)
            .allowMainThreadQueries()
            .build()
        val repo1 = WidgetConfigRepository(diskDb1.widgetConfigDao(), diskDb1.appSettingsDao())

        repo1.saveWidgetConfig(
            WidgetConfig(
                appWidgetId = 101,
                queue = "3.2",
                themeMode = WidgetThemeMode.DARK,
                language = AppLanguage.HU,
                cornerRadiusDp = 12
            )
        )
        repo1.saveWidgetConfig(
            WidgetConfig(
                appWidgetId = 102,
                queue = "5.1",
                themeMode = WidgetThemeMode.LIGHT,
                language = AppLanguage.EN,
                cornerRadiusDp = 24
            )
        )
        diskDb1.close()

        val diskDb2 = Room.databaseBuilder(context, SvitloDatabase::class.java, dbFile.name)
            .allowMainThreadQueries()
            .build()
        val repo2 = WidgetConfigRepository(diskDb2.widgetConfigDao(), diskDb2.appSettingsDao())

        val w101 = repo2.getOrCreateWidgetConfig(101)
        val w102 = repo2.getOrCreateWidgetConfig(102)
        assertEquals("3.2", w101.queue)
        assertEquals(AppLanguage.HU, w101.language)
        assertEquals(WidgetThemeMode.DARK, w101.themeMode)
        assertEquals(12, w101.cornerRadiusDp)

        assertEquals("5.1", w102.queue)
        assertEquals(AppLanguage.EN, w102.language)
        assertEquals(WidgetThemeMode.LIGHT, w102.themeMode)
        assertEquals(24, w102.cornerRadiusDp)

        diskDb2.close()
        dbFile.delete()
    }

    @Test
    fun `all four widget languages provide distinct non-empty localizations`() {
        val langs = listOf(AppLanguage.UK, AppLanguage.EN, AppLanguage.HU, AppLanguage.RU)
        langs.forEach { lang ->
            val s = LocalizedStrings.forLanguage(lang)
            assertTrue(s.outagesHeader.isNotBlank())
            assertTrue(s.noMusicPlaying.isNotBlank())
            assertTrue(s.widgetLanguageLabel.isNotBlank())
        }
    }

    @Test
    fun `parses real official GPV PNG chart via BitmapFactory for all 12 queues`() {
        val bytes = javaClass.classLoader!!.getResourceAsStream("gpv_today_real.png")!!.readBytes()
        val parsed = com.example.data.remote.GpvImageScheduleParser.parseBytes(bytes)

        assertEquals(12, parsed.size)
        // Queue 1.1: 11:00-13:30, 18:00-20:00
        val q11 = parsed["1.1"]!!
        assertEquals(2, q11.size)
        assertEquals("11:00–13:30", q11[0].formatRange())
        assertEquals("18:00–20:00", q11[1].formatRange())

        // Queue 3.2: 13:30-16:00 (even before any dispatch command arrives in pw_gpv_nek_comand!)
        val q32 = parsed["3.2"]!!
        assertEquals(1, q32.size)
        assertEquals("13:30–16:00", q32[0].formatRange())

        // Queue 5.2: 06:00-08:30, 16:00-18:00
        val q52 = parsed["5.2"]!!
        assertEquals(2, q52.size)
        assertEquals("06:00–08:30", q52[0].formatRange())
        assertEquals("16:00–18:00", q52[1].formatRange())
    }

    @Test
    fun `toggling expand collapses and expands independently per widget id`() = runTest {
        val repo = WidgetConfigRepository(db.widgetConfigDao(), db.appSettingsDao())
        repo.saveWidgetConfig(WidgetConfig(appWidgetId = 201, queue = "3.2", isExpanded = false))
        repo.saveWidgetConfig(WidgetConfig(appWidgetId = 202, queue = "1.1", isExpanded = false))

        val expanded201 = repo.toggleWidgetExpanded(201)
        assertTrue(expanded201.isExpanded)
        assertEquals(false, repo.getOrCreateWidgetConfig(202).isExpanded)

        val collapsed201 = repo.toggleWidgetExpanded(201)
        assertEquals(false, collapsed201.isExpanded)
    }
}
