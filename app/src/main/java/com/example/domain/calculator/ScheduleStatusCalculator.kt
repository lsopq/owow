package com.example.domain.calculator

import com.example.domain.model.FreshnessStatus
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.LightInterval
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageSchedule
import com.example.domain.model.PowerState
import com.example.domain.model.ScheduleStatus
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

object ScheduleStatusCalculator {

    private const val DEFAULT_STALE_MILLIS = 6L * 60L * 60L * 1000L

    fun calculate(
        schedule: OutageSchedule?,
        nowInstant: Instant = Instant.now(),
        staleThresholdMillis: Long = DEFAULT_STALE_MILLIS
    ): ScheduleStatus {
        if (schedule == null || schedule.freshness == FreshnessStatus.NO_DATA) {
            return ScheduleStatus(
                powerState = PowerState.NO_DATA,
                nextSwitchTime = null,
                nextSwitchIsOff = false,
                nextSwitchPending = false,
                currentInterval = null,
                todayIntervals = emptyList(),
                lightIntervals = emptyList(),
                isStale = false,
                hasConflict = false,
                hasData = false
            )
        }

        val nowKyiv: ZonedDateTime = nowInstant.atZone(KYIV_ZONE)
        val todayKyiv: LocalDate = nowKyiv.toLocalDate()
        val nowTime: LocalTime = nowKyiv.toLocalTime().withSecond(0).withNano(0)

        val ageMillis = (nowInstant.toEpochMilli() - schedule.lastUpdatedMillis).coerceAtLeast(0L)
        val isDateOld = schedule.scheduleDate.isBefore(todayKyiv)
        val isStale = schedule.freshness == FreshnessStatus.STALE ||
            isDateOld ||
            ageMillis > staleThresholdMillis

        val sortedIntervals = schedule.intervals.sortedBy { it.startTime }

        if (isDateOld && sortedIntervals.none { it.crossesMidnight }) {
            return ScheduleStatus(
                powerState = PowerState.ON,
                nextSwitchTime = null,
                nextSwitchIsOff = false,
                nextSwitchPending = false,
                currentInterval = null,
                todayIntervals = sortedIntervals,
                lightIntervals = computeLightIntervals(sortedIntervals),
                isStale = true,
                hasConflict = schedule.conflictOptions.isNotEmpty() ||
                    schedule.freshness == FreshnessStatus.CONFLICT,
                hasData = true
            )
        }

        val activeInterval = findActiveInterval(sortedIntervals, nowTime, isFromYesterday = isDateOld)

        val powerState = if (activeInterval != null) PowerState.OFF else PowerState.ON

        val nextSwitchTime: LocalTime?
        val nextSwitchIsOff: Boolean
        val nextSwitchPending: Boolean

        if (activeInterval != null) {
            if (activeInterval.isOpenEnded || activeInterval.endTime == null) {
                nextSwitchTime = null
                nextSwitchIsOff = false
                nextSwitchPending = true
            } else {
                nextSwitchTime = activeInterval.endTime
                nextSwitchIsOff = false
                nextSwitchPending = false
            }
        } else {
            val nextOffToday = sortedIntervals.firstOrNull { interval ->
                interval.startTime.isAfter(nowTime)
            }
            if (nextOffToday != null) {
                nextSwitchTime = nextOffToday.startTime
                nextSwitchIsOff = true
                nextSwitchPending = false
            } else {
                nextSwitchTime = null
                nextSwitchIsOff = true
                nextSwitchPending = false
            }
        }

        val lightIntervals = computeLightIntervals(sortedIntervals)

        return ScheduleStatus(
            powerState = powerState,
            nextSwitchTime = nextSwitchTime,
            nextSwitchIsOff = nextSwitchIsOff,
            nextSwitchPending = nextSwitchPending,
            currentInterval = activeInterval,
            todayIntervals = sortedIntervals,
            lightIntervals = lightIntervals,
            isStale = isStale,
            hasConflict = schedule.conflictOptions.isNotEmpty() ||
                schedule.freshness == FreshnessStatus.CONFLICT,
            hasData = true
        )
    }

    private fun findActiveInterval(
        intervals: List<OutageInterval>,
        nowTime: LocalTime,
        isFromYesterday: Boolean
    ): OutageInterval? {
        for (interval in intervals) {
            val start = interval.startTime
            val end = interval.endTime

            if (interval.isOpenEnded || end == null) {
                if (!isFromYesterday && !nowTime.isBefore(start)) {
                    return interval
                }
                continue
            }

            if (interval.endsAtMidnight) {
                if (!isFromYesterday && !nowTime.isBefore(start)) {
                    return interval
                }
            } else if (interval.crossesMidnight || (end.isBefore(start) && end != LocalTime.MIDNIGHT)) {
                // e.g. 22:00 - 02:00: active in [22:00..23:59] on start day, or [00:00..02:00) on next day
                if (isFromYesterday) {
                    if (nowTime.isBefore(end)) return interval
                } else {
                    if (!nowTime.isBefore(start) || nowTime.isBefore(end)) return interval
                }
            } else if (!isFromYesterday) {
                if (!nowTime.isBefore(start) && nowTime.isBefore(end)) {
                    return interval
                }
            }
        }
        return null
    }

    fun computeLightIntervals(intervals: List<OutageInterval>): List<LightInterval> {
        if (intervals.isEmpty()) {
            return listOf(
                LightInterval(
                    startTime = LocalTime.MIDNIGHT,
                    endTime = LocalTime.MIDNIGHT,
                    endsAtMidnight = true
                )
            )
        }

        val blockedMinutes = BooleanArray(1440) { false }
        for (interval in intervals) {
            val startMin = interval.startTime.hour * 60 + interval.startTime.minute
            val end = interval.endTime
            if (interval.isOpenEnded || end == null || interval.endsAtMidnight) {
                for (m in startMin until 1440) {
                    blockedMinutes[m] = true
                }
            } else if (interval.crossesMidnight || (end.isBefore(interval.startTime) && end != LocalTime.MIDNIGHT)) {
                val endMin = end.hour * 60 + end.minute
                for (m in startMin until 1440) {
                    blockedMinutes[m] = true
                }
                for (m in 0 until endMin) {
                    blockedMinutes[m] = true
                }
            } else {
                val endMin = if (end == LocalTime.MIDNIGHT) 1440 else end.hour * 60 + end.minute
                for (m in startMin until endMin.coerceAtMost(1440)) {
                    blockedMinutes[m] = true
                }
            }
        }

        val result = mutableListOf<LightInterval>()
        var cursor = 0
        while (cursor < 1440) {
            if (blockedMinutes[cursor]) {
                cursor++
                continue
            }
            val startMin = cursor
            while (cursor < 1440 && !blockedMinutes[cursor]) {
                cursor++
            }
            val endMin = cursor
            result.add(
                LightInterval(
                    startTime = LocalTime.of(startMin / 60, startMin % 60),
                    endTime = if (endMin >= 1440) LocalTime.MIDNIGHT else LocalTime.of(endMin / 60, endMin % 60),
                    endsAtMidnight = endMin >= 1440
                )
            )
        }
        return result
    }
}
