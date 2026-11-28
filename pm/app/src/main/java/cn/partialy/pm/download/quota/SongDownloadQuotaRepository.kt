package cn.partialy.pm.download.quota

import android.content.Context
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.util.DeviceInfoCollector
import cn.partialy.pm.utils.ServerDevicePrefs
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/** 下载配额仓库：提供下载前扣减与当前配额快照查询，均经加密接口并自动刷新设备/账号凭证。 */
@Singleton
class SongDownloadQuotaRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: SystemApiService,
    private val configManager: ConfigManager,
) {
    private val authMutex = Mutex()

    suspend fun acquire(
        clientBatchId: String,
        songs: List<SongInfo>,
        choice: DownloadQualityChoice,
    ): SongDownloadAcquireData = withContext(Dispatchers.IO) {
        val qualityKey = choice.toPlaybackQualityKey()
        val items = songs.map { song ->
            require(song.type != SongType.LOCAL) { "本地歌曲无需在线下载校验" }
            SongDownloadItemDto(
                source = song.type.toCanonicalSource(),
                songId = song.id,
                name = song.name.ifBlank { "未知歌曲" },
                singer = song.artist,
                album = song.album.orEmpty(),
                cover = song.coverUrl,
                durationMs = song.durationMs ?: song.duration?.takeIf { it >= 0 }?.toLong()?.times(1000L),
                qualityKey = qualityKey,
            )
        }
        val requestBody = SongDownloadAcquireRequest(
            clientBatchId = clientBatchId,
            platform = "android",
            items = items,
        )

        val expectedUserId = AccountSessionStore.read(context).user.id
        val response = executeWithQuotaAuthRetry(expectedUserId) { authHeader, deviceToken ->
            val result = try {
                api.acquireSongDownloadQuota(authHeader, deviceToken, requestBody)
            } catch (error: HttpException) {
                if (error.code() == 403) {
                    val msg = error.response()?.errorBody()?.string()
                        ?.takeIf { it.isNotBlank() }
                        ?.let { raw -> runCatching { org.json.JSONObject(raw).optString("msg") }.getOrNull() }
                        ?.takeIf { it.isNotBlank() }
                        ?: "当前账号暂无下载权限"
                    throw ConfigManager.ApiException(403, msg)
                }
                throw error
            }
            if (result.code == 401) throw ConfigManager.ApiException(401, result.msg)
            result
        }

        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "校验下载配额失败" },
            )
        }
        response.data
    }

    suspend fun queryCurrentQuota(): SongDownloadQuotaSnapshot = withContext(Dispatchers.IO) {
        val expectedUserId = AccountSessionStore.read(context).user.id
        val response = executeWithQuotaAuthRetry(expectedUserId) { authHeader, deviceToken ->
            val result = api.getSongDownloadQuota(authHeader, deviceToken)
            if (result.code == 401) throw ConfigManager.ApiException(401, result.msg)
            result
        }

        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(
                response.code,
                response.msg.ifBlank { "查询下载配额失败" },
            )
        }
        response.data
    }

    private suspend fun <T> executeWithQuotaAuthRetry(
        expectedUserId: String,
        block: suspend (authHeader: String?, deviceToken: String) -> T,
    ): T {
        authMutex.withLock {
            if (ServerDevicePrefs.getMessageToken(context).isBlank() || ServerDevicePrefs.getDeviceId(context).isBlank()) {
                refreshDevice(expectedUserId)
            }
            val session = AccountSessionStore.read(context)
            check(session.user.id == expectedUserId) { "账号状态已变更，请重试" }
            if (session.loggedIn && session.expiresAt <= System.currentTimeMillis() + 60_000) {
                refreshAccount(expectedUserId)
            }
        }

        return try {
            invokeWithCurrentCredentials(expectedUserId, block)
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val unauthorized = (error is HttpException && error.code() == 401) ||
                (error is ConfigManager.ApiException && error.code == 401)
            if (!unauthorized) throw error
            authMutex.withLock {
                refreshDevice(expectedUserId)
                if (expectedUserId.isNotBlank()) refreshAccount(expectedUserId)
            }
            invokeWithCurrentCredentials(expectedUserId, block)
        }
    }

    private suspend fun <T> invokeWithCurrentCredentials(
        expectedUserId: String,
        block: suspend (authHeader: String?, deviceToken: String) -> T,
    ): T {
        val session = AccountSessionStore.read(context)
        check(session.user.id == expectedUserId) { "账号状态已变更，请重试" }
        check(session.user.id.isBlank() || session.loggedIn) { "登录已失效，请重新登录" }
        val deviceToken = ServerDevicePrefs.getMessageToken(context)
        check(deviceToken.isNotBlank()) { "设备身份不可用，请联网后重试" }
        val authHeader = session.token.takeIf { expectedUserId.isNotBlank() }?.let { "Bearer $it" }
        return block(authHeader, deviceToken)
    }

    private suspend fun refreshDevice(expectedUserId: String) {
        val report = configManager.reportDevice(DeviceInfoCollector.build(context))
        check(AccountSessionStore.read(context).user.id == expectedUserId) { "账号状态已变更，请重试" }
        check(!report.locked) { "当前设备不可用" }
        require(report.id.isNotBlank() && report.messageToken.isNotBlank()) { "设备凭证无效" }
        ServerDevicePrefs.saveReportIdentity(context, report.id, report.messageToken)
    }

    private suspend fun refreshAccount(expectedUserId: String) {
        val session = AccountSessionStore.read(context)
        check(session.user.id == expectedUserId && session.loggedIn) { "登录已失效，请重新登录" }
        val refreshed = configManager.refreshAccountToken(session.token)
        check(refreshed.user.id == expectedUserId) { "账号状态已变更，请重试" }
        AccountSessionStore.save(context, refreshed)
    }
}
