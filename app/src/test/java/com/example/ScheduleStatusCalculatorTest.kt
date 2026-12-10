package com.example

import com.example.domain.calculator.ScheduleStatusCalculator
import com.example.domain.model.FreshnessStatus
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageSchedule
import com.example.domain.model.OutageType
import com.example.domain.model.PowerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class ScheduleStatusCalculatorTest {

    private fun kyivInstant(date: LocalDate, hour: Int, minute: Int) =
        ZonedDateTime.of(date, LocalTime.of(hour, minute), KYIV_ZONE).toInstant()

    @Test
    fun `returns NO_DATA when schedule is null`() {
        val status = ScheduleStatusCalculator.calculate(null)
        assertEquals(PowerState.NO_DATA, status.powerState)
        assertFalse(status.hasData)
    }

    @Test
    fun `handles multiple intervals and computes ON OFF and light windows in Europe Kyiv`() {
        val date = LocalDate.of(2026, 12, 10)
        val updated = kyivInstant(date, 6, 0).toEpochMilli()
        val schedule = OutageSchedule(
            queue = "3.2",
            scheduleDate = date,
            intervals = listOf(
                OutageInterval(LocalTime.of(8, 0), LocalTime.of(10, 0)),
                OutageInterval(LocalTime.of(18, 0), LocalTime.of(20, 30))
            ),
            outageType = OutageType.PLANNED_GPV,
            lastUpdatedMillis = updated,
            sourceName = "Test",
            sourceUrl = "https://example.com",
            publicationDateMillis = updated,
            freshness = FreshnessStatus.FRESH
        )

        // At 07:15 -> ON, next OFF 08:00
        val morning = ScheduleStatusCalculator.calculate(schedule, kyivInstant(date, 7, 15))
        assertEquals(PowerState.ON, morning.powerState)
        assertEquals(LocalTime.of(8, 0), morning.nextSwitchTime)
        assertTrue(morning.nextSwitchIsOff)
        assertEquals(3, morning.lightIntervals.size) // 00-08, 10-18, 20:30-24:00

        // At 09:00 -> OFF, next ON 10:00
        val duringOutage = ScheduleStatusCalculator.calculate(schedule, kyivInstant(date, 9, 0))
        assertEquals(PowerState.OFF, duringOutage.powerState)
        assertEquals(LocalTime.of(10, 0), duringOutage.nextSwitchTime)
        assertFalse(duringOutage.nextSwitchIsOff)

        // At 15:00 -> ON, next OFF 18:00
        val afternoon = ScheduleStatusCalculator.calculate(schedule, kyivInstant(date, 15, 0))
        assertEquals(PowerState.ON, afternoon.powerState)
        assertEquals(LocalTime.of(18, 0), afternoon.nextSwitchTime)
        assertTrue(afternoon.nextSwitchIsOff)
    }

    @Test
    fun `handles open-ended outage awaiting restoration command`() {
        val date = LocalDate.of(2026, 12, 10)
        val updated = kyivInstant(date, 11, 5).toEpochMilli()
        val schedule = OutageSchedule(
            queue = "1.1",
            scheduleDate = date,
            intervals = listOf(OutageInterval(LocalTime.of(11, 0), null, isOpenEnded = true)),
            outageType = OutageType.PLANNED_GPV,
            lastUpdatedMillis = updated,
            sourceName = "Test",
            sourceUrl = "https://example.com",
            publicationDateMillis = updated,
            freshness = FreshnessStatus.FRESH
        )

        val status = ScheduleStatusCalculator.calculate(schedule, kyivInstant(date, 11, 40))
        assertEquals(PowerState.OFF, status.powerState)
        assertNull(status.nextSwitchTime)
        assertTrue(status.nextSwitchPending)
    }

    @Test
    fun `handles midnight crossing interval on both start night and next morning`() {
        val startDay = LocalDate.of(2026, 12, 10)
        val nextDay = LocalDate.of(2026, 12, 11)
        val updated = kyivInstant(startDay, 21, 0).toEpochMilli()
        val schedule = OutageSchedule(
            queue = "2.1",
            scheduleDate = startDay,
            intervals = listOf(
                OutageInterval(
                    startTime = LocalTime.of(22, 0),
                    endTime = LocalTime.of(2, 0),
                    crossesMidnight = true
                )
            ),
            outageType = OutageType.PLANNED_GPV,
            lastUpdatedMillis = updated,
            sourceName = "Test",
            sourceUrl = "https://example.com",
            publicationDateMillis = updated,
            freshness = FreshnessStatus.FRESH
        )

        val lateNight = ScheduleStatusCalculator.calculate(schedule, kyivInstant(startDay, 23, 30))
        assertEquals(PowerState.OFF, lateNight.powerState)
        assertEquals(LocalTime.of(2, 0), lateNight.nextSwitchTime)

        val earlyMorning = ScheduleStatusCalculator.calculate(schedule, kyivInstant(nextDay, 1, 15))
        assertEquals(PowerState.OFF, earlyMorning.powerState)
        assertEquals(LocalTime.of(2, 0), earlyMorning.nextSwitchTime)
        assertTrue(earlyMorning.isStale)
    }

    @Test
    fun `marks schedule as stale when age exceeds threshold`() {
        val date = LocalDate.of(2026, 12, 10)
        val oldUpdate = kyivInstant(date, 1, 0).toEpochMilli()
        val schedule = OutageSchedule(
            queue = "4.2",
            scheduleDate = date,
            intervals = emptyList(),
            outageType = OutageType.PLANNED_GPV,
            lastUpdatedMillis = oldUpdate,
            sourceName = "Test",
            sourceUrl = "https://example.com",
            publicationDateMillis = oldUpdate,
            freshness = FreshnessStatus.FRESH
        )

        val status = ScheduleStatusCalculator.calculate(
            schedule = schedule,
            nowInstant = kyivInstant(date, 10, 0),
            staleThresholdMillis = 4L * 60L * 60L * 1000L
        )
        assertTrue(status.isStale)
    }
}
