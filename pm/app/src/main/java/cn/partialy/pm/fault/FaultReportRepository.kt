package cn.partialy.pm.fault

import android.content.Context
import cn.partialy.pm.logging.migration.LegacyLogMigrator
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.source.PlaybackSourceTraceUploadEnvironment
import cn.partialy.pm.player.source.PlaybackSourceTraceUploadRequest
import cn.partialy.pm.player.source.SqlitePlaybackSourceTraceStore
import cn.partialy.pm.player.source.toUploadItem
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException

@Singleton
class FaultReportRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val store: PlaybackFaultStore,
    private val traceStore: SqlitePlaybackSourceTraceStore,
    private val systemApiService: SystemApiService,
    private val legacyLogMigrator: LegacyLogMigrator,
) {
    suspend fun loadStats(): PlaybackFaultStats = withContext(Dispatchers.IO) {
        legacyLogMigrator.awaitReady(2000L)
        val base = store.stats()
        val pendingTraces = runCatching { traceStore.pendingCount() }.getOrDefault(0)
        base.copy(pendingTraceCount = pendingTraces)
    }

    suspend fun submitPending(): FaultReportSubmitData {
        val session = AccountSessionStore.read(context)
        if (!session.loggedIn || session.token.isBlank()) {
            throw IllegalStateException("请先登录后再上报诊断日志")
        }

        withContext(Dispatchers.IO) { legacyLogMigrator.awaitReady(2000L) }
        val logs = withContext(Dispatchers.IO) { store.pendingLogs() }
        val traces = withContext(Dispatchers.IO) {
            runCatching { traceStore.pendingTraces(SqlitePlaybackSourceTraceStore.MAX_RECORDS) }.getOrDefault(emptyList())
        }
        require(logs.isNotEmpty() || traces.isNotEmpty()) { "暂无待上报的故障或换源信息" }

        val authorization = "Bearer ${session.token}"
        val deviceId = ServerDevicePrefs.getDeviceId(context).trim().ifEmpty { null }
        val environment = FaultReportEnvironmentCollector.collect(context)

        var lastReportId: String? = null
        var acceptedCount = 0
        var duplicateCount = 0
        var receivedCount = 0
        var latestCreatedAt = 0L
        var faultUploadError: Throwable? = null

        if (logs.isNotEmpty()) {
            try {
                for ((scene, batch) in logs.groupBy { it.scene.ifBlank { PlaybackFaultRecorder.SCENE_PLAY_URL } }) {
                    val result = submitSceneBatchWithCompat(
                        scene = scene,
                        batch = batch,
                        authorization = authorization,
                        environment = environment,
                    )
                    // 仅当服务端明确接收（accepted + duplicate >= batch.size）时标记整批已上报。
                    if (result.acceptedCount + result.duplicateCount >= batch.size) {
                        val uploadedAt = System.currentTimeMillis()
                        withContext(Dispatchers.IO) { store.markUploaded(batch.map { it.id }, uploadedAt) }
                    }
                    lastReportId = result.reportId ?: lastReportId
                    acceptedCount += result.acceptedCount
                    duplicateCount += result.duplicateCount
                    receivedCount += result.receivedCount
                    latestCreatedAt = maxOf(latestCreatedAt, result.createdAt)
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                faultUploadError = error
            }
        }

        var uploadedTraceCount = 0
        var traceUploadError: Throwable? = null
        if (traces.isNotEmpty()) {
            try {
                val traceEnv = PlaybackSourceTraceUploadEnvironment.fromFaultEnvironment(environment, deviceId)
                for (chunk in traces.chunked(100)) {
                    val response = systemApiService.submitPlaybackSourceTraces(
                        authorization = authorization,
                        deviceId = deviceId,
                        body = PlaybackSourceTraceUploadRequest(
                            environment = traceEnv,
                            traces = chunk.map { it.toUploadItem() },
                        ),
                    )
                    if (!response.success || response.data == null) {
                        error(response.msg?.takeIf { it.isNotBlank() } ?: "换源流程记录上报失败")
                    }
                    val uploadedAt = System.currentTimeMillis()
                    withContext(Dispatchers.IO) {
                        traceStore.markUploaded(chunk.map { it.traceId }, uploadedAt)
                    }
                    uploadedTraceCount += chunk.size
                }
            } catch (error: Throwable) {
                if (error is CancellationException) throw error
                traceUploadError = error
            }
        }

        if (faultUploadError != null && uploadedTraceCount == 0 && traces.isEmpty()) {
            throw faultUploadError
        }
        if (traceUploadError != null && acceptedCount == 0 && logs.isEmpty()) {
            throw traceUploadError
        }
        if (faultUploadError != null && traceUploadError != null) {
            throw faultUploadError
        }

        return FaultReportSubmitData(
            reportId = lastReportId,
            acceptedCount = acceptedCount,
            duplicateCount = duplicateCount,
            receivedCount = receivedCount,
            createdAt = latestCreatedAt,
            uploadedTraceCount = uploadedTraceCount,
        )
    }

    private suspend fun submitSceneBatchWithCompat(
        scene: String,
        batch: List<PlaybackFaultLog>,
        authorization: String?,
        environment: FaultReportEnvironment,
    ): FaultReportSubmitData {
        return try {
            submitSceneBatch(scene, batch, authorization, environment)
        } catch (error: SceneRejectedException) {
            if (scene != PlaybackFaultRecorder.SCENE_APP_CRASH) throw error
            submitSceneBatch(PlaybackFaultRecorder.SCENE_PLAY_URL, batch, authorization, environment)
        }
    }

    private suspend fun submitSceneBatch(
        scene: String,
        batch: List<PlaybackFaultLog>,
        authorization: String?,
        environment: FaultReportEnvironment,
    ): FaultReportSubmitData {
        val payloads = batch.map { it.toPayload().copy(scene = scene) }
        val response = try {
            systemApiService.submitFaultReport(
                authorization = authorization,
                body = FaultReportRequest(
                    reportId = UUID.randomUUID().toString(),
                    scene = scene,
                    environment = environment,
                    logs = payloads,
                ),
            )
        } catch (httpError: HttpException) {
            val errorBody = runCatching { httpError.response()?.errorBody()?.string().orEmpty() }.getOrDefault("")
            if (httpError.code() == 400 && errorBody.contains("scene", ignoreCase = true)) {
                throw SceneRejectedException(errorBody.ifBlank { "scene无效" })
            }
            throw httpError
        }
        if (!response.success || response.data == null) {
            val msg = response.msg?.takeIf { it.isNotBlank() } ?: "故障信息上报失败"
            if (msg.contains("scene", ignoreCase = true)) {
                throw SceneRejectedException(msg)
            }
            error(msg)
        }
        return response.data
    }

    private class SceneRejectedException(message: String) : IllegalStateException(message)
}
