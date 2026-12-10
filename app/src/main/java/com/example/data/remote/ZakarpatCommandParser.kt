package com.example.data.remote

import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageType
import com.example.domain.model.SUPPORTED_QUEUES
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime

data class ParsedCommandDay(
    val scheduleDate: LocalDate,
    val publicationMillis: Long?,
    val outageType: OutageType,
    val intervalsByQueue: Map<String, List<OutageInterval>>,
    val rawLines: List<String>
)

object ZakarpatCommandParser {

    private enum class Action { OFF, ON }

    private data class QueueEvent(
        val time: LocalTime,
        val action: Action,
        val outageType: OutageType
    )

    private val paragraphRegex = Regex("<p[^>]*>(.*?)</p>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
    private val htmlTagRegex = Regex("<[^>]+>")
    private val timeRegex = Regex("\\b([01]?\\d|2[0-3])[:.]([0-5]\\d)\\b")
    private val rangeRegex = Regex("\\b([01]?\\d|2[0-3])[:.]([0-5]\\d)\\s*(?:-|–|—|до)\\s*([01]?\\d|2[0-3]|24)[:.]([0-5]\\d)\\b", RegexOption.IGNORE_CASE)
    private val subQueueRegex = Regex("\\b([1-6][.-][12])\\b")
    private val wholeQueueRegex = Regex("\\b([1-6])\\s*(?:черг|чергу|черги)\\b", RegexOption.IGNORE_CASE)

    fun parse(
        rawHtmlData: String?,
        isoDate: String?,
        fallbackDate: LocalDate = LocalDate.now(KYIV_ZONE)
    ): ParsedCommandDay {
        val pubInstant = parseIsoInstant(isoDate)
        val scheduleDate = pubInstant?.atZone(KYIV_ZONE)?.toLocalDate() ?: fallbackDate

        if (rawHtmlData.isNullOrBlank()) {
            return ParsedCommandDay(
                scheduleDate = scheduleDate,
                publicationMillis = pubInstant?.toEpochMilli(),
                outageType = OutageType.UNKNOWN,
                intervalsByQueue = emptyMap(),
                rawLines = emptyList()
            )
        }

        val rawParagraphs = paragraphRegex.findAll(rawHtmlData)
            .map { cleanHtml(it.groupValues[1]) }
            .filter { it.isNotBlank() }
            .toList()
            .ifEmpty {
                rawHtmlData
                    .replace("<br>", "\n", ignoreCase = true)
                    .replace("<br/>", "\n", ignoreCase = true)
                    .lines()
                    .map { cleanHtml(it) }
                    .filter { it.isNotBlank() }
            }

        val eventsByQueue = LinkedHashMap<String, MutableList<QueueEvent>>()
        val explicitIntervalsByQueue = LinkedHashMap<String, MutableList<OutageInterval>>()
        var detectedType = OutageType.PLANNED_GPV

        for (line in rawParagraphs) {
            val lower = line.lowercase()
            val lineType = when {
                lower.contains("гав") || lower.contains("аварійн") || lower.contains("екстре") -> {
                    detectedType = OutageType.EMERGENCY_GAV
                    OutageType.EMERGENCY_GAV
                }
                lower.contains("гпв") || lower.contains("погодин") -> OutageType.PLANNED_GPV
                else -> OutageType.PLANNED_GPV
            }

            val queues = extractQueues(line)
            if (queues.isEmpty()) continue

            val rangeMatch = rangeRegex.find(line)
            if (rangeMatch != null) {
                val start = LocalTime.of(rangeMatch.groupValues[1].toInt(), rangeMatch.groupValues[2].toInt())
                val endHourRaw = rangeMatch.groupValues[3].toInt()
                val endMinRaw = rangeMatch.groupValues[4].toInt()
                val end = if (endHourRaw == 24) LocalTime.MIDNIGHT else LocalTime.of(endHourRaw, endMinRaw)
                val crosses = endHourRaw == 24 || end.isBefore(start)
                val interval = OutageInterval(
                    startTime = start,
                    endTime = end,
                    isOpenEnded = false,
                    outageType = lineType,
                    crossesMidnight = crosses
                )
                for (q in queues) {
                    explicitIntervalsByQueue.getOrPut(q) { mutableListOf() }.add(interval)
                }
                continue
            }

            val timeMatch = timeRegex.find(line) ?: continue
            val eventTime = LocalTime.of(timeMatch.groupValues[1].toInt(), timeMatch.groupValues[2].toInt())

            val action = when {
                lower.contains("відключ") ||
                    lower.contains("вимика") ||
                    lower.contains("обмежу") -> Action.OFF
                lower.contains("включ") ||
                    lower.contains("вмика") ||
                    lower.contains("віднов") ||
                    lower.contains("зажив") -> Action.ON
                else -> null
            } ?: continue

            for (q in queues) {
                eventsByQueue.getOrPut(q) { mutableListOf() }.add(
                    QueueEvent(time = eventTime, action = action, outageType = lineType)
                )
            }
        }

        val combined = LinkedHashMap<String, List<OutageInterval>>()
        for (queue in SUPPORTED_QUEUES) {
            val intervals = mutableListOf<OutageInterval>()
            explicitIntervalsByQueue[queue]?.let { intervals.addAll(it) }

            val events = eventsByQueue[queue].orEmpty()
            if (events.isNotEmpty()) {
                intervals.addAll(pairEventsIntoIntervals(events))
            }

            if (intervals.isNotEmpty()) {
                combined[queue] = intervals.sortedBy { it.startTime }
            }
        }

        return ParsedCommandDay(
            scheduleDate = scheduleDate,
            publicationMillis = pubInstant?.toEpochMilli(),
            outageType = if (rawParagraphs.isEmpty()) OutageType.UNKNOWN else detectedType,
            intervalsByQueue = combined,
            rawLines = rawParagraphs
        )
    }

    private fun pairEventsIntoIntervals(events: List<QueueEvent>): List<OutageInterval> {
        val result = mutableListOf<OutageInterval>()
        var pendingOffStart: QueueEvent? = null

        for (event in events) {
            when (event.action) {
                Action.OFF -> {
                    if (pendingOffStart == null) {
                        pendingOffStart = event
                    }
                }
                Action.ON -> {
                    val startEvent = pendingOffStart
                    if (startEvent != null) {
                        val crosses = event.time.isBefore(startEvent.time)
                        result.add(
                            OutageInterval(
                                startTime = startEvent.time,
                                endTime = event.time,
                                isOpenEnded = false,
                                outageType = startEvent.outageType,
                                crossesMidnight = crosses
                            )
                        )
                        pendingOffStart = null
                    }
                }
            }
        }

        val openOff = pendingOffStart
        if (openOff != null) {
            result.add(
                OutageInterval(
                    startTime = openOff.time,
                    endTime = null,
                    isOpenEnded = true,
                    outageType = openOff.outageType,
                    crossesMidnight = false
                )
            )
        }

        return result
    }

    fun extractQueues(text: String): List<String> {
        val found = linkedSetOf<String>()
        subQueueRegex.findAll(text).forEach { match ->
            val normalized = match.groupValues[1].replace('-', '.')
            if (normalized in SUPPORTED_QUEUES) {
                found.add(normalized)
            }
        }
        if (found.isEmpty()) {
            wholeQueueRegex.findAll(text).forEach { match ->
                val prefix = match.groupValues[1]
                found.add("$prefix.1")
                found.add("$prefix.2")
            }
        }
        return found.toList()
    }

    private fun cleanHtml(raw: String): String {
        return raw
            .replace(htmlTagRegex, " ")
            .replace("&nbsp;", " ")
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#33;", "!")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    fun parseIsoInstant(isoDate: String?): Instant? {
        if (isoDate.isNullOrBlank()) return null
        return runCatching { OffsetDateTime.parse(isoDate.trim()).toInstant() }
            .recoverCatching { Instant.parse(isoDate.trim()) }
            .getOrNull()
    }
}
