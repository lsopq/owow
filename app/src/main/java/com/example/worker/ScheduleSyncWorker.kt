package com.example.worker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.data.local.SvitloDatabase
import com.example.data.local.toDomain
import com.example.data.repository.OutageRepository
import com.example.data.repository.SyncResult
import com.example.domain.calculator.ScheduleStatusCalculator
import com.example.domain.model.KYIV_ZONE
import com.example.widget.SvitloWidgetUpdater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

class ScheduleSyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val db = SvitloDatabase.getInstance(applicationContext)
        val repo = OutageRepository(applicationContext, db.outageScheduleDao())
        val result = repo.refreshSchedules()

        SvitloWidgetUpdater.updateAllWidgets(applicationContext)
        WorkScheduler.scheduleNextStatusBoundary(applicationContext)

        return when (result) {
            is SyncResult.Success, is SyncResult.PartialFallback -> Result.success()
            is SyncResult.Failure -> {
                if (runAttemptCount < 2) Result.retry() else Result.success()
            }
        }
    }
}

class StatusBoundaryWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        SvitloWidgetUpdater.updateAllWidgets(applicationContext)
        WorkScheduler.scheduleNextStatusBoundary(applicationContext)
        return Result.success()
    }
}

object WorkScheduler {
    private const val PERIODIC_SYNC_NAME = "svitlo_periodic_schedule_sync"
    private const val IMMEDIATE_SYNC_NAME = "svitlo_immediate_schedule_sync"
    private const val BOUNDARY_WORK_NAME = "svitlo_status_boundary_refresh"

    fun ensurePeriodicSync(context: Context, intervalMinutes: Int) {
        val safeMinutes = intervalMinutes.coerceAtLeast(15).toLong()
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = PeriodicWorkRequestBuilder<ScheduleSyncWorker>(
            safeMinutes, TimeUnit.MINUTES
        )
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            PERIODIC_SYNC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun enqueueImmediateSyncWhenOnline(context: Context) {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_SYNC_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun enqueueSyncIfMissingOrStale(context: Context, maxAgeMillis: Long = 20L * 60L * 1000L) {
        val db = SvitloDatabase.getInstance(context)
        val latestUpdated = db.outageScheduleDao().getAll().maxOfOrNull { it.lastUpdatedMillis } ?: 0L
        val isMissingOrStale = latestUpdated == 0L || (System.currentTimeMillis() - latestUpdated) > maxAgeMillis
        if (!isMissingOrStale) return

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ScheduleSyncWorker>()
            .setConstraints(constraints)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            IMMEDIATE_SYNC_NAME,
            ExistingWorkPolicy.KEEP,
            request
        )
    }

    suspend fun scheduleNextStatusBoundary(context: Context) {
        val db = SvitloDatabase.getInstance(context)
        val configs = db.widgetConfigDao().getAll()
        if (configs.isEmpty()) return

        val schedules = db.outageScheduleDao().getAll().associateBy { it.queue }
        val nowInstant = Instant.now()
        val nowKyiv = nowInstant.atZone(KYIV_ZONE)

        var earliestSwitchDelayMillis: Long? = null

        for (cfg in configs) {
            val schedule = schedules[cfg.queue]?.toDomain()
            val status = ScheduleStatusCalculator.calculate(schedule, nowInstant)
            val nextTime = status.nextSwitchTime ?: continue

            var candidate = ZonedDateTime.of(LocalDate.now(KYIV_ZONE), nextTime, KYIV_ZONE)
            if (!candidate.isAfter(nowKyiv)) {
                candidate = candidate.plusDays(1)
            }
            val delayMillis = Duration.between(nowKyiv, candidate).toMillis().coerceAtLeast(60_000L)
            if (earliestSwitchDelayMillis == null || delayMillis < earliestSwitchDelayMillis) {
                earliestSwitchDelayMillis = delayMillis
            }
        }

        val delay = earliestSwitchDelayMillis ?: return
        val request = OneTimeWorkRequestBuilder<StatusBoundaryWorker>()
            .setInitialDelay(delay, TimeUnit.MILLISECONDS)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            BOUNDARY_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }
}

class BootCompletedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action == Intent.ACTION_BOOT_COMPLETED ||
            action == Intent.ACTION_MY_PACKAGE_REPLACED
        ) {
            val pendingResult = goAsync()
            CoroutineScope(Dispatchers.IO).launch {
                try {
                    withTimeout(8_000L) {
                        runCatching {
                            val db = SvitloDatabase.getInstance(context)
                            val interval = db.appSettingsDao().get()?.refreshIntervalMinutes ?: 30
                            WorkScheduler.ensurePeriodicSync(context, interval)
                            WorkScheduler.enqueueImmediateSyncWhenOnline(context)
                            SvitloWidgetUpdater.updateAllWidgets(context)
                        }
                    }
                } finally {
                    pendingResult.finish()
                }
            }
        }
    }
}
