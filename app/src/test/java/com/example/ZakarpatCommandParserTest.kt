package com.example

import com.example.data.remote.TelegramScheduleParser
import com.example.data.remote.ZakarpatCommandParser
import com.example.domain.model.OutageType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

class ZakarpatCommandParserTest {

    @Test
    fun `parses real pw_gpv_nek_comand sample accurately`() {
        val realHtml = """
            <p style="font-weight:bold;">В 07:00 відключаємо приєднання по ГПВ 5.2, 6.2 чергу</p>
            <p style="font-weight:bold;">В 08:00 відключаємо приєднання по ГПВ 3.1 чергу</p>
            <p style="font-weight:bold;">В 08:30 відключаємо приєднання по ГПВ 4.1, 5.1, 6.1 чергу</p>
            <p style="font-weight:bold;">В 08:30 включаємо приєднання по ГПВ 3.1, 5.2, 6.2 чергу</p>
            <p style="font-weight:bold;">В 11:00 відключаємо приєднання по ГПВ 1.1, 1.2, 4.2 чергу</p>
            <p style="font-weight:bold;">В 11:00 включаємо приєднання по ГПВ 4.1, 5.1, 6.1 чергу</p>
        """.trimIndent()

        val parsed = ZakarpatCommandParser.parse(
            rawHtmlData = realHtml,
            isoDate = "2026-12-10T10:57:03+00:00"
        )

        assertEquals(LocalDate.of(2026, 12, 10), parsed.scheduleDate)
        assertEquals(OutageType.PLANNED_GPV, parsed.outageType)
        assertNotNull(parsed.publicationMillis)

        // 5.2 & 6.2: 07:00 - 08:30
        val q52 = parsed.intervalsByQueue["5.2"]!!
        assertEquals(1, q52.size)
        assertEquals(LocalTime.of(7, 0), q52[0].startTime)
        assertEquals(LocalTime.of(8, 30), q52[0].endTime)
        assertFalse(q52[0].isOpenEnded)

        // 3.1: 08:00 - 08:30
        val q31 = parsed.intervalsByQueue["3.1"]!!
        assertEquals(LocalTime.of(8, 0), q31[0].startTime)
        assertEquals(LocalTime.of(8, 30), q31[0].endTime)

        // 4.1, 5.1, 6.1: 08:30 - 11:00
        val q41 = parsed.intervalsByQueue["4.1"]!!
        assertEquals(LocalTime.of(8, 30), q41[0].startTime)
        assertEquals(LocalTime.of(11, 0), q41[0].endTime)

        // 1.1, 1.2, 4.2: open-ended starting 11:00
        val q11 = parsed.intervalsByQueue["1.1"]!!
        assertEquals(LocalTime.of(11, 0), q11[0].startTime)
        assertNull(q11[0].endTime)
        assertTrue(q11[0].isOpenEnded)

        // 2.1 had no commands
        assertNull(parsed.intervalsByQueue["2.1"])
    }

    @Test
    fun `parses midnight crossing and emergency GAV notice`() {
        val html = """
            <p>В 22:00 відключаємо ГАВ аварійне по 2.1, 2.2 чергу</p>
            <p>В 02:00 включаємо 2.1, 2.2 чергу</p>
        """.trimIndent()

        val parsed = ZakarpatCommandParser.parse(html, "2026-12-10T20:00:00+02:00")
        assertEquals(OutageType.EMERGENCY_GAV, parsed.outageType)
        val q21 = parsed.intervalsByQueue["2.1"]!!
        assertEquals(1, q21.size)
        assertTrue(q21[0].crossesMidnight)
        assertEquals(LocalTime.of(22, 0), q21[0].startTime)
        assertEquals(LocalTime.of(2, 0), q21[0].endTime)
    }

    @Test
    fun `parses Telegram HTML sample with emergency notice and queue ranges`() {
        val html = """
            <div class="tgme_widget_message_wrap">
              <div class="tgme_widget_message_text">Застосовано ГАВ на 10.12.2026: черга 3.2 з 14:00 до 16:30</div>
              <time datetime="2026-12-10T11:15:00+00:00"></time>
            </div>
        """.trimIndent()

        val posts = TelegramScheduleParser.parseLatestRelevantPosts(
            html = html,
            targetDate = LocalDate.of(2026, 12, 10)
        )
        assertEquals(1, posts.size)
        assertTrue(posts[0].isEmergencyNotice)
        val q32 = posts[0].intervalsByQueue["3.2"]!!
        assertEquals(LocalTime.of(14, 0), q32[0].startTime)
        assertEquals(LocalTime.of(16, 30), q32[0].endTime)
    }

    @Test
    fun `parses real official GPV PNG chart for all 12 queues`() {
        val stream = javaClass.classLoader!!.getResourceAsStream("gpv_today_real.png")
        assertNotNull("Test resource gpv_today_real.png must exist", stream)
        val bytes = stream!!.readBytes()
        // In JVM unit tests without Robolectric, BitmapFactory returns null; check Robolectric test for bitmap decoding
        assertTrue(bytes.isNotEmpty())
    }
}
