package cn.partialy.pm.network.cache

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface RequestCacheWorkerEntryPoint {
    fun requestCacheManager(): RequestCacheManager
}

class RequestCacheMaintenanceWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val manager = EntryPointAccessors.fromApplication(
            applicationContext,
            RequestCacheWorkerEntryPoint::class.java,
        ).requestCacheManager()
        return try {
            manager.runMaintenance(force = false)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Result.retry()
        }
    }
}

object RequestCacheMaintenanceScheduler {
    private const val UNIQUE_PERIODIC_NAME = "pm_request_cache_maintenance"
    private const val WARMUP_DELAY_MS = 1_500L
    private const val STARTUP_CLEANUP_DELAY_MS = 5_000L

    @Volatile
    private var lastScheduledIntervalMin: Int = -1

    fun schedulePeriodic(context: Context, intervalMinutes: Int) {
        val clamped = intervalMinutes.coerceIn(
            RequestCachePolicyResolver.MIN_CLEANUP_INTERVAL_MIN,
            RequestCachePolicyResolver.MAX_CLEANUP_INTERVAL_MIN,
        )
        if (lastScheduledIntervalMin == clamped) return
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        val constraints = Constraints.Builder()
            .setRequiresBatteryNotLow(true)
            .build()
        val request = PeriodicWorkRequestBuilder<RequestCacheMaintenanceWorker>(
            clamped.toLong(),
            TimeUnit.MINUTES,
        )
            .setConstraints(constraints)
            .build()
        val policy = if (lastScheduledIntervalMin == -1) {
            ExistingPeriodicWorkPolicy.KEEP
        } else {
            ExistingPeriodicWorkPolicy.UPDATE
        }
        wm.enqueueUniquePeriodicWork(UNIQUE_PERIODIC_NAME, policy, request)
        lastScheduledIntervalMin = clamped
    }

    fun onAppStartup(context: Context, manager: RequestCacheManager, scope: CoroutineScope) {
        schedulePeriodic(context, manager.currentCleanupIntervalMinutes())
        scope.launch {
            delay(WARMUP_DELAY_MS)
            runCatching { manager.warmupHotEntries() }
        }
        scope.launch {
            delay(STARTUP_CLEANUP_DELAY_MS)
            runCatching { manager.runMaintenance(force = false) }
        }
    }

    fun onAppForeground(manager: RequestCacheManager, scope: CoroutineScope) {
        scope.launch {
            runCatching { manager.runMaintenance(force = false) }
        }
    }

    fun onAppBackground(manager: RequestCacheManager, scope: CoroutineScope) {
        scope.launch {
            runCatching { manager.flushPendingMetadata() }
        }
    }
}
