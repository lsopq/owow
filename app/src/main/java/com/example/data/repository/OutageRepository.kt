package com.example.data.repository

import android.content.Context
import com.example.data.local.OutageScheduleDao
import com.example.data.local.toDomain
import com.example.data.local.toEntity
import com.example.data.remote.GpvImageScheduleParser
import com.example.data.remote.NetworkModule
import com.example.data.remote.ParsedCommandDay
import com.example.data.remote.TelegramPostSchedule
import com.example.data.remote.TelegramPublicService
import com.example.data.remote.TelegramScheduleParser
import com.example.data.remote.ZakarpatApiService
import com.example.data.remote.ZakarpatCommandParser
import com.example.domain.model.ConflictOption
import com.example.domain.model.FreshnessStatus
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageSchedule
import com.example.domain.model.OutageType
import com.example.domain.model.SUPPORTED_QUEUES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.time.Instant
import java.time.LocalDate

sealed interface SyncResult {
    data class Success(val updatedCount: Int, val hasConflicts: Boolean) : SyncResult
    data class PartialFallback(val source: String, val message: String) : SyncResult
    data class Failure(val message: String) : SyncResult
}

class OutageRepository(
    private val dao: OutageScheduleDao,
    private val apiService: ZakarpatApiService = NetworkModule.zakarpatApiService,
    private val telegramService: TelegramPublicService = NetworkModule.telegramPublicService,
    private val httpClient: OkHttpClient = NetworkModule.okHttpClient,
    private val cacheDir: File? = null
) {

    constructor(context: Context, dao: OutageScheduleDao) : this(
        dao = dao,
        cacheDir = context.filesDir
    )

    fun observeAllSchedules(): Flow<Map<String, OutageSchedule>> =
        dao.observeAll().map { list -> list.associate { it.queue to it.toDomain() } }

    fun observeSchedule(queue: String): Flow<OutageSchedule?> =
        dao.observeQueue(queue).map { it?.toDomain() }

    suspend fun getScheduleSnapshot(queue: String): OutageSchedule? =
        dao.getQueue(queue)?.toDomain()

    suspend fun refreshSchedules(nowMillis: Long = System.currentTimeMillis()): SyncResult =
        withContext(Dispatchers.IO) {
            val todayKyiv = Instant.ofEpochMilli(nowMillis).atZone(KYIV_ZONE).toLocalDate()

            var primaryParsed: ParsedCommandDay? = null
            var primaryError: String? = null
            var officialImageUrl: String? = null
            var officialImageLocalPath: String? = null
            var imageScheduleDate: LocalDate? = null
            var imagePubMillis: Long? = null
            var imageIntervalsByQueue: Map<String, List<OutageInterval>> = emptyMap()

            // 1A. Primary API: operational dispatch commands (pw_gpv_nek_comand)
            try {
                val response = apiService.getOption(NetworkModule.COMMANDS_KEY)
                val member = response.members.firstOrNull()
                if (member != null) {
                    primaryParsed = ZakarpatCommandParser.parse(
                        rawHtmlData = member.data,
                        isoDate = member.date,
                        fallbackDate = todayKyiv
                    )
                } else {
                    primaryError = "Primary commands API returned empty collection"
                }
            } catch (t: Throwable) {
                primaryError = t.message ?: t.javaClass.simpleName
            }

            // 1B. Primary API: official 24h GPV chart image (pw_gpv_image_today)
            try {
                val imgResp = apiService.getOption(NetworkModule.IMAGE_TODAY_KEY)
                val imgMember = imgResp.members.firstOrNull()
                val path = imgMember?.value
                if (!path.isNullOrBlank()) {
                    val candidateUrl = if (path.startsWith("http://", ignoreCase = true) ||
                        path.startsWith("https://", ignoreCase = true)
                    ) {
                        path
                    } else {
                        NetworkModule.BASE_API_URL.trimEnd('/') + "/" + path.trimStart('/')
                    }
                    val fullUrl = sanitizeHttpsUrl(candidateUrl)
                    if (fullUrl != null) {
                        officialImageUrl = fullUrl

                    val pubInstant = ZakarpatCommandParser.parseIsoInstant(imgMember.date)
                    imagePubMillis = pubInstant?.toEpochMilli()
                    if (pubInstant != null) {
                        val pubKyiv = pubInstant.atZone(KYIV_ZONE)
                        // Zakarpattyaoblenergo publishes next day's pw_gpv_image_today late evening (~21:00-23:59)
                        imageScheduleDate = if (pubKyiv.hour >= 18) {
                            pubKyiv.toLocalDate().plusDays(1)
                        } else {
                            pubKyiv.toLocalDate()
                        }
                    }

                    val imageBytes = downloadImageBytes(fullUrl)
                    if (imageBytes != null && imageBytes.isNotEmpty()) {
                        if (cacheDir != null) {
                            val outFile = File(cacheDir, "official_gpv_today.png")
                            FileOutputStream(outFile).use { it.write(imageBytes) }
                            officialImageLocalPath = outFile.absolutePath
                        }
                            imageIntervalsByQueue = GpvImageScheduleParser.parseBytes(imageBytes)
                        }
                    }
                }
            } catch (t: Throwable) {
                if (primaryError == null && primaryParsed == null) {
                    primaryError = t.message ?: t.javaClass.simpleName
                }
            }

            // 2. Secondary/Fallback source: Telegram public HTML feed
            var telegramPosts: List<TelegramPostSchedule> = emptyList()
            var telegramError: String? = null
            try {
                val html = telegramService.getChannelHtml(NetworkModule.TELEGRAM_PUBLIC_URL).string()
                val targetDate = primaryParsed?.scheduleDate ?: imageScheduleDate ?: todayKyiv
                telegramPosts = TelegramScheduleParser.parseLatestRelevantPosts(html, targetDate)
            } catch (t: Throwable) {
                telegramError = t.message ?: t.javaClass.simpleName
            }

            val hasAnyPrimary = primaryParsed != null || imageIntervalsByQueue.isNotEmpty()
            if (!hasAnyPrimary && telegramPosts.isEmpty()) {
                val existing = dao.getAll().map { it.toDomain() }
                if (existing.isNotEmpty()) {
                    val combinedError = listOfNotNull(primaryError, telegramError).joinToString(" | ")
                    dao.upsertAll(
                        existing.map {
                            it.copy(lastError = combinedError, freshness = FreshnessStatus.STALE).toEntity()
                        }
                    )
                }
                return@withContext SyncResult.Failure(primaryError ?: telegramError ?: "Sources unavailable")
            }

            val effectiveDate = primaryParsed?.scheduleDate
                ?: imageScheduleDate
                ?: telegramPosts.firstOrNull()?.postDate
                ?: todayKyiv

            val rawSummary = buildString {
                if (primaryParsed != null && primaryParsed.rawLines.isNotEmpty()) {
                    append(primaryParsed.rawLines.joinToString("\n"))
                } else if (telegramPosts.isNotEmpty()) {
                    append(telegramPosts.first().summaryText)
                }
            }.ifBlank { null }

            val displayImageRef = officialImageLocalPath ?: officialImageUrl

            var conflictCount = 0
            val entities = SUPPORTED_QUEUES.map { queue ->
                val cmdIntervals = primaryParsed?.intervalsByQueue?.get(queue).orEmpty()
                val imgIntervals = imageIntervalsByQueue[queue].orEmpty()
                val mergedPrimary = mergeImageAndCommandIntervals(imgIntervals, cmdIntervals)

                val fallbackPost = telegramPosts.firstOrNull { post ->
                    post.intervalsByQueue.containsKey(queue) || post.isEmergencyNotice
                }
                val fallbackIntervals = fallbackPost?.intervalsByQueue?.get(queue).orEmpty()

                val conflicts = mutableListOf<ConflictOption>()
                val chosenIntervals: List<OutageInterval>
                val chosenType: OutageType
                val chosenSourceName: String
                val chosenSourceUrl: String
                val chosenPubMillis: Long?
                val freshness: FreshnessStatus

                val primaryPubMillis = primaryParsed?.publicationMillis ?: imagePubMillis
                val primarySourceName = when {
                    imgIntervals.isNotEmpty() && cmdIntervals.isNotEmpty() ->
                        "Закарпаттяобленерго API (ГПВ + команди)"
                    imgIntervals.isNotEmpty() ->
                        "Закарпаттяобленерго API (ГПВ таблиця)"
                    else ->
                        "Закарпаттяобленерго API"
                }

                if (hasAnyPrimary && fallbackPost != null) {
                    val emergencyConflict = fallbackPost.isEmergencyNotice &&
                        primaryParsed?.outageType != OutageType.EMERGENCY_GAV &&
                        mergedPrimary.isEmpty()
                    val intervalsMismatch = fallbackIntervals.isNotEmpty() &&
                        !intervalsEquivalent(mergedPrimary, fallbackIntervals)

                    if (emergencyConflict || intervalsMismatch) {
                        conflictCount++
                        conflicts.add(
                            ConflictOption(
                                sourceName = primarySourceName,
                                publicationDateMillis = primaryPubMillis,
                                summary = if (mergedPrimary.isEmpty()) "No outages listed" else mergedPrimary.joinToString(", ") { it.formatRange() },
                                intervals = mergedPrimary
                            )
                        )
                        conflicts.add(
                            ConflictOption(
                                sourceName = "Telegram (@zakarpatenergyofficial)",
                                publicationDateMillis = fallbackPost.publicationMillis,
                                summary = if (fallbackIntervals.isEmpty()) fallbackPost.summaryText else fallbackIntervals.joinToString(", ") { it.formatRange() },
                                intervals = fallbackIntervals
                            )
                        )
                        chosenIntervals = mergedPrimary
                        chosenType = if (emergencyConflict) OutageType.EMERGENCY_GAV else (primaryParsed?.outageType ?: OutageType.PLANNED_GPV)
                        chosenSourceName = "API + Telegram"
                        chosenSourceUrl = NetworkModule.COMMANDS_URL
                        chosenPubMillis = primaryPubMillis
                        freshness = FreshnessStatus.CONFLICT
                    } else {
                        chosenIntervals = mergedPrimary
                        chosenType = primaryParsed?.outageType ?: OutageType.PLANNED_GPV
                        chosenSourceName = primarySourceName
                        chosenSourceUrl = NetworkModule.COMMANDS_URL
                        chosenPubMillis = primaryPubMillis
                        freshness = if (effectiveDate.isBefore(todayKyiv)) FreshnessStatus.STALE else FreshnessStatus.FRESH
                    }
                } else if (hasAnyPrimary) {
                    chosenIntervals = mergedPrimary
                    chosenType = primaryParsed?.outageType ?: OutageType.PLANNED_GPV
                    chosenSourceName = primarySourceName
                    chosenSourceUrl = NetworkModule.COMMANDS_URL
                    chosenPubMillis = primaryPubMillis
                    freshness = if (effectiveDate.isBefore(todayKyiv)) FreshnessStatus.STALE else FreshnessStatus.FRESH
                } else {
                    val post = fallbackPost ?: telegramPosts.first()
                    chosenIntervals = fallbackIntervals
                    chosenType = post.outageType
                    chosenSourceName = "Telegram (@zakarpatenergyofficial)"
                    chosenSourceUrl = NetworkModule.TELEGRAM_PUBLIC_URL
                    chosenPubMillis = post.publicationMillis
                    freshness = if (effectiveDate.isBefore(todayKyiv)) FreshnessStatus.STALE else FreshnessStatus.FRESH
                }

                OutageSchedule(
                    queue = queue,
                    scheduleDate = effectiveDate,
                    intervals = chosenIntervals,
                    outageType = chosenType,
                    lastUpdatedMillis = nowMillis,
                    sourceName = chosenSourceName,
                    sourceUrl = chosenSourceUrl,
                    publicationDateMillis = chosenPubMillis,
                    freshness = freshness,
                    rawSummary = rawSummary,
                    officialImageUrl = displayImageRef,
                    conflictOptions = conflicts,
                    lastError = if (!hasAnyPrimary) primaryError else null
                ).toEntity()
            }

            dao.upsertAll(entities)

            return@withContext if (!hasAnyPrimary) {
                SyncResult.PartialFallback(
                    source = "Telegram",
                    message = primaryError ?: "Used fallback Telegram source"
                )
            } else {
                SyncResult.Success(updatedCount = entities.size, hasConflicts = conflictCount > 0)
            }
        }

    internal fun sanitizeHttpsUrl(rawUrl: String): String? {
        val trimmed = rawUrl.trim()
        val normalized = if (trimmed.startsWith("http://", ignoreCase = true)) {
            "https://" + trimmed.substring(7)
        } else {
            trimmed
        }
        val parsed = normalized.toHttpUrlOrNull() ?: return null
        if (!parsed.isHttps) return null
        val host = parsed.host.lowercase()
        val isTrustedHost = host == "zakarpat.energy" ||
            host.endsWith(".zakarpat.energy") ||
            host == "api-outage-zakarpat-energy.inneti.net" ||
            host.endsWith(".inneti.net")
        return if (isTrustedHost) parsed.toString() else null
    }

    private fun downloadImageBytes(url: String): ByteArray? {
        val safeUrl = sanitizeHttpsUrl(url) ?: return null
        val request = Request.Builder()
            .url(safeUrl)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36")
            .header("Accept", "image/png,image/*,*/*")
            .build()
        val maxBytes = 10 * 1024 * 1024L
        return runCatching {
            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body ?: return@use null
                val contentLength = body.contentLength()
                if (contentLength > maxBytes) return@use null
                val bytes = body.bytes()
                if (bytes.size > maxBytes) null else bytes
            }
        }.getOrNull()
    }

    /**
     * Combines the official 24h planned PNG intervals with live NEK operational dispatch commands:
     * - If only one source has intervals, use it directly.
     * - If both exist, preserve planned future intervals from the PNG chart while updating any
     *   overlapping window with the actual closed dispatch interval (or planned end if open-ended
     *   inside a matching planned window).
     */
    internal fun mergeImageAndCommandIntervals(
        imageIntervals: List<OutageInterval>,
        commandIntervals: List<OutageInterval>
    ): List<OutageInterval> {
        if (imageIntervals.isEmpty()) return commandIntervals
        if (commandIntervals.isEmpty()) return imageIntervals

        val result = mutableListOf<OutageInterval>()
        val usedCmds = BooleanArray(commandIntervals.size)

        for (planned in imageIntervals) {
            val matchingIdx = commandIntervals.indexOfFirst { cmd ->
                intervalsOverlap(planned, cmd)
            }
            if (matchingIdx >= 0) {
                usedCmds[matchingIdx] = true
                val cmd = commandIntervals[matchingIdx]
                if (!cmd.isOpenEnded && cmd.endTime != null) {
                    result.add(cmd)
                } else {
                    // Live dispatch started at cmd.startTime and planned chart defines the expected end
                    result.add(
                        planned.copy(
                            startTime = cmd.startTime,
                            outageType = cmd.outageType
                        )
                    )
                }
            } else {
                result.add(planned)
            }
        }

        for (idx in commandIntervals.indices) {
            if (!usedCmds[idx]) {
                result.add(commandIntervals[idx])
            }
        }

        return result.sortedBy { it.startTime }
    }

    private fun intervalsOverlap(a: OutageInterval, b: OutageInterval): Boolean {
        val aStart = a.startTime.hour * 60 + a.startTime.minute
        val aEnd = when {
            a.isOpenEnded || a.endTime == null -> 1440
            a.endsAtMidnight -> 1440
            a.crossesMidnight -> 1440
            else -> a.endTime.hour * 60 + a.endTime.minute
        }
        val bStart = b.startTime.hour * 60 + b.startTime.minute
        val bEnd = when {
            b.isOpenEnded || b.endTime == null -> 1440
            b.endsAtMidnight -> 1440
            b.crossesMidnight -> 1440
            else -> b.endTime.hour * 60 + b.endTime.minute
        }
        return aStart < bEnd && bStart < aEnd
    }

    private fun intervalsEquivalent(a: List<OutageInterval>, b: List<OutageInterval>): Boolean {
        if (a.size != b.size) return false
        val sortedA = a.sortedBy { it.startTime }
        val sortedB = b.sortedBy { it.startTime }
        return sortedA.zip(sortedB).all { (x, y) ->
            x.startTime == y.startTime && x.endTime == y.endTime && x.isOpenEnded == y.isOpenEnded
        }
    }
}
