package cn.partialy.pm.ui.customsource

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.customsource.CustomSourceManager
import cn.partialy.pm.customsource.CustomSourceProbe
import cn.partialy.pm.customsource.model.CustomSourceRecord
import cn.partialy.pm.customsource.model.CustomSourceTestSummary
import cn.partialy.pm.customsource.storage.CustomSourceStore
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.overlay.PmOverlayRuntime
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CustomSourceTestCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val probe: CustomSourceProbe,
    private val store: CustomSourceStore,
    manager: CustomSourceManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val testLock = Mutex()
    private val _tests = MutableStateFlow<Map<String, CustomSourceTestState>>(emptyMap())
    internal val tests = _tests.asStateFlow()

    init {
        scope.launch {
            manager.registry.map { registry -> registry.scripts.associate { it.id to it.sha256 } }
                .distinctUntilChanged()
                .collectLatest { versions ->
                    val saved = withContext(Dispatchers.IO) {
                        buildMap {
                            versions.forEach { (id, sha) ->
                                store.readTestResult(id, sha)?.let { summary ->
                                    put(id, CustomSourceTestState(sha, running = false, summary = summary))
                                }
                            }
                        }
                    }
                    if (manager.registry.value.scripts.associate { it.id to it.sha256 } != versions) return@collectLatest
                    _tests.update { current -> saved + current.filter { (id, test) -> versions[id] == test.sha256 } }
                }
        }
    }

    fun start(record: CustomSourceRecord, announce: Boolean = true) {
        scope.launch {
            val scripts = store.snapshot().scripts.associateBy { it.id }
            if (scripts[record.id]?.sha256 != record.sha256) return@launch
            if (_tests.value[record.id]?.let { it.sha256 == record.sha256 && it.running } == true) return@launch
            _tests.update { old ->
                old.filter { (id, state) -> scripts[id]?.sha256 == state.sha256 } +
                    (record.id to CustomSourceTestState(record.sha256, running = true))
            }
            if (announce) PmMessage.info(R.string.custom_source_test_background)
            testLock.withLock {
                val summary = try {
                    CustomSourceTestSummary(platforms = withContext(Dispatchers.IO) { probe.run(record) })
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    CustomSourceTestSummary(error = CustomSourceDisplayMapper.formatError(error).lineSequence().first())
                }
                if (_tests.value[record.id]?.sha256 != record.sha256) return@withLock
                val saveError = withContext(Dispatchers.IO) {
                    runCatching { store.writeTestResult(record.id, record.sha256, summary) }.exceptionOrNull()
                }
                if (_tests.value[record.id]?.sha256 != record.sha256) return@withLock
                if (store.snapshot().scripts.none { it.id == record.id && it.sha256 == record.sha256 }) {
                    _tests.update { it - record.id }
                    return@withLock
                }
                _tests.update {
                    it + (record.id to CustomSourceTestState(record.sha256, running = false, summary = summary))
                }
                if (saveError != null) {
                    Log.w("CustomSourceTest", "检测结果保存失败", saveError)
                    PmMessage.warning(R.string.custom_source_test_save_failed)
                }
                notifyCompletion(record, summary)
            }
        }
    }

    private fun notifyCompletion(record: CustomSourceRecord, summary: CustomSourceTestSummary) {
        val title = context.getString(R.string.custom_source_title)
        val durations = summary.platforms.mapNotNull { platform ->
            platform.attempts.firstOrNull { it.failure == null }?.elapsedMs
        }
        val total = record.capabilities.distinctBy { it.source }.size
        val body = when {
            summary.error != null -> context.getString(R.string.custom_source_test_incomplete, summary.error)
            durations.isEmpty() -> context.getString(R.string.custom_source_test_complete_without_average, total)
            else -> context.getString(
                R.string.custom_source_test_complete, durations.size, total,
                CustomSourceDisplayMapper.formatProbeSeconds(durations.average().toLong()),
            )
        }
        if (PmOverlayRuntime.currentForegroundComponentActivity() != null &&
            PmOverlayRuntime.isScreenInteractiveAndUnlocked()
        ) {
            PmNotificationBanner.show(BannerSpec("custom-source-test:" + record.id, title, body, durationMs = 5_000L))
            return
        }
        val notifier = NotificationManagerCompat.from(context)
        if (!notifier.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val channel = "custom_source_test_results"
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(NotificationChannel(channel, title, NotificationManager.IMPORTANCE_HIGH))
        val launch = context.packageManager.getLaunchIntentForPackage(context.packageName)
        val openApp = launch?.let {
            PendingIntent.getActivity(context, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val notification = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_pm_icon)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setContentIntent(openApp)
            .setAutoCancel(true)
            .build()
        runCatching { notifier.notify(record.id, 1, notification) }
    }
}
