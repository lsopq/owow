package com.example.data.remote

import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageType
import java.time.Instant
import java.time.LocalDate
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter

data class TelegramPostSchedule(
    val postDate: LocalDate,
    val publicationMillis: Long,
    val outageType: OutageType,
    val summaryText: String,
    val intervalsByQueue: Map<String, List<OutageInterval>>,
    val isEmergencyNotice: Boolean
)

object TelegramScheduleParser {

    private val messageBlockRegex = Regex(
        """<div class="tgme_widget_message_wrap[^>]*>(.*?)</div>\s*</div>\s*</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val textRegex = Regex(
        """class="tgme_widget_message_text[^"]*"[^>]*>(.*?)</div>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val timeTagRegex = Regex("""datetime="([^"]+)"""")
    private val targetDateRegex = Regex("""(?:на|за)\s+(\d{2}\.\d{2}\.\d{4})""")
    private val ddmmyyyyFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

    fun parseLatestRelevantPosts(
        html: String,
        targetDate: LocalDate = LocalDate.now(KYIV_ZONE)
    ): List<TelegramPostSchedule> {
        if (html.isBlank()) return emptyList()

        val textMatches = textRegex.findAll(html).toList()
        val timeMatches = timeTagRegex.findAll(html).toList()
        if (textMatches.isEmpty()) return emptyList()

        val results = mutableListOf<TelegramPostSchedule>()

        // Pair each text block with the nearest subsequent datetime attribute in the HTML stream
        for (textMatch in textMatches) {
            val rawText = textMatch.groupValues[1]
                .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
                .replace(Regex("<[^>]+>"), " ")
                .replace("&nbsp;", " ")
                .replace("&quot;", "\"")
                .replace("&#33;", "!")
                .replace("&amp;", "&")
                .trim()

            if (rawText.isBlank()) continue

            val nextTimeMatch = timeMatches.firstOrNull { it.range.first > textMatch.range.last }
            val pubInstant = nextTimeMatch?.groupValues?.getOrNull(1)?.let { parseInstant(it) }
                ?: continue

            val pubDate = pubInstant.atZone(KYIV_ZONE).toLocalDate()
            val explicitDate = targetDateRegex.find(rawText)?.groupValues?.getOrNull(1)?.let { dateStr ->
                runCatching { LocalDate.parse(dateStr, ddmmyyyyFormatter) }.getOrNull()
            }
            val effectiveDate = explicitDate ?: pubDate
            if (effectiveDate != targetDate) continue

            val lower = rawText.lowercase()
            val isEmergency = lower.contains("гав") || lower.contains("аварійн") || lower.contains("екстре")
            val outageType = when {
                isEmergency -> OutageType.EMERGENCY_GAV
                lower.contains("гпв") || lower.contains("погодин") -> OutageType.PLANNED_GPV
                else -> OutageType.UNKNOWN
            }

            // Try parsing any explicit queue commands or ranges inside the post text
            val parsedCommands = ZakarpatCommandParser.parse(
                rawHtmlData = rawText.lines().joinToString("\n") { "<p>$it</p>" },
                isoDate = pubInstant.toString(),
                fallbackDate = effectiveDate
            )

            if (parsedCommands.intervalsByQueue.isNotEmpty() || isEmergency) {
                results.add(
                    TelegramPostSchedule(
                        postDate = effectiveDate,
                        publicationMillis = pubInstant.toEpochMilli(),
                        outageType = outageType,
                        summaryText = rawText.replace(Regex("\\s+"), " ").take(280),
                        intervalsByQueue = parsedCommands.intervalsByQueue,
                        isEmergencyNotice = isEmergency
                    )
                )
            }
        }

        return results.sortedByDescending { it.publicationMillis }
    }

    private fun parseInstant(raw: String): Instant? {
        return runCatching { OffsetDateTime.parse(raw.trim()).toInstant() }
            .recoverCatching { Instant.parse(raw.trim()) }
            .getOrNull()
    }
}
