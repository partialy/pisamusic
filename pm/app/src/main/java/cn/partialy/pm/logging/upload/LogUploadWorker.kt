package cn.partialy.pm.logging.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import cn.partialy.pm.logging.LogPolicySnapshot
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.TimeUnit

@EntryPoint
@InstallIn(SingletonComponent::class)
interface LogUploadWorkerEntryPoint {
    fun logUploadRepository(): LogUploadRepository
}

class LogUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        if (!AccountSessionStore.read(applicationContext).loggedIn) {
            return Result.success()
        }
        val entryPoint = EntryPointAccessors.fromApplication(
            applicationContext,
            LogUploadWorkerEntryPoint::class.java,
        )
        return runCatching {
            entryPoint.logUploadRepository().uploadBatch(triggerMode = "auto")
            Result.success()
        }.getOrElse {
            Result.retry()
        }
    }
}

object LogUploadScheduler {
    private const val UNIQUE_PERIODIC_NAME = "pm_client_log_auto_upload"
    private const val UNIQUE_ERROR_TRIGGER_NAME = "pm_client_log_error_upload"

    private fun buildConstraints(policy: LogPolicySnapshot): Constraints {
        val networkType = if (policy.uploadNetwork == "any") {
            NetworkType.CONNECTED
        } else {
            NetworkType.UNMETERED
        }
        return Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .setRequiresBatteryNotLow(policy.requireBatteryNotLow)
            .build()
    }

    fun syncWithPolicy(context: Context, policy: LogPolicySnapshot, loggedIn: Boolean) {
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        if (!loggedIn || !policy.isAutoUploadEffective()) {
            wm.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
            wm.cancelUniqueWork(UNIQUE_ERROR_TRIGGER_NAME)
            return
        }
        if (policy.uploadMode == "error_only") {
            wm.cancelUniqueWork(UNIQUE_PERIODIC_NAME)
            return
        }
        val constraints = buildConstraints(policy)
        val intervalMin = policy.uploadIntervalMinutes.coerceAtLeast(15).toLong()
        val request = PeriodicWorkRequestBuilder<LogUploadWorker>(intervalMin, TimeUnit.MINUTES)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(
            UNIQUE_PERIODIC_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request,
        )
    }

    /**
     * 高优错误事件触发一次防抖合并的后台补偿上报。
     */
    fun scheduleErrorTriggered(context: Context, policy: LogPolicySnapshot, loggedIn: Boolean) {
        if (!loggedIn || !policy.isAutoUploadEffective()) return
        if (policy.uploadMode == "periodic") return
        val wm = runCatching { WorkManager.getInstance(context.applicationContext) }.getOrNull() ?: return
        val request = OneTimeWorkRequestBuilder<LogUploadWorker>()
            .setConstraints(buildConstraints(policy))
            .setInitialDelay(15, TimeUnit.SECONDS)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 5, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniqueWork(
            UNIQUE_ERROR_TRIGGER_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }
}
