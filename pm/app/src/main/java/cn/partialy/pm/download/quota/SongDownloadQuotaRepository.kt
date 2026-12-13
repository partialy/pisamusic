package cn.partialy.pm.download.quota

import android.content.Context
import cn.partialy.pm.network.auth.AccountSessionStore
import dagger.hilt.android.qualifiers.ApplicationContext
import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.toCanonicalSource
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.config.ConfigManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import retrofit2.HttpException
import javax.inject.Inject
import javax.inject.Singleton

/** 下载配额仓库：提供下载前预检与当前配额快照查询，均经加密接口并自动刷新设备/账号凭证。 */
@Singleton
class SongDownloadQuotaRepository @Inject constructor(
    private val api: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest,
    @ApplicationContext private val context: Context,
) {
    suspend fun acquire(
        clientBatchId: String,
        songs: List<SongInfo>,
        choice: DownloadQualityChoice,
        preparedTaskIds: List<String>,
        protocol: Int = cn.partialy.pm.network.config.MusicSourceRuntime.downloadProtocolVersion(),
    ): SongDownloadAcquireData = withContext(Dispatchers.IO) {
        val qualityKey = choice.toPlaybackQualityKey()
        val items = songs.mapIndexed { index, song ->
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
                taskId = preparedTaskIds[index],
                extra = if (song.type == SongType.KGL) song.musicServiceExtra?.kglPlaybackFields() else song.musicServiceExtra,
            )
        }
        val requestBody = SongDownloadAcquireRequest(
            clientBatchId = clientBatchId,
            platform = "android",
            items = items,
        )

        val response = deviceRequest.execute { authHeader, deviceToken ->
            val result = try {
                if (protocol == 3) api.prepareMusicDownloadsV3(authHeader, deviceToken, requestBody)
                else api.prepareMusicDownloads(authHeader, deviceToken, requestBody)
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
        response.data.copy(downloadProtocolVersion = protocol)
    }

    suspend fun getExtraQuotaHistory(
        expectedUserId: String,
        expectedGeneration: Long,
        offset: Int = 0,
        limit: Int = 20,
    ): ExtraQuotaHistoryPage = withContext(Dispatchers.IO) {
        fun verifyOwner() {
            val session = AccountSessionStore.read(context)
            check(session.loggedIn && session.user.id == expectedUserId &&
                AccountSessionStore.libraryGeneration == expectedGeneration) { "账号已变更，请重新打开记录" }
        }
        verifyOwner()
        val response = deviceRequest.execute { authHeader, deviceToken ->
            verifyOwner()
            if (authHeader.isNullOrBlank()) throw ConfigManager.ApiException(401, "请先登录")
            val result = api.getExtraQuotaHistory(authHeader, deviceToken, offset.coerceAtLeast(0), limit.coerceIn(1, 100))
            if (result.code == 401) throw ConfigManager.ApiException(401, result.msg)
            result
        }
        verifyOwner()
        if (!response.success || response.code != 0 || response.data == null) {
            throw ConfigManager.ApiException(response.code, response.msg.ifBlank { "查询永久额外配额记录失败" })
        }
        response.data
    }

    suspend fun queryCurrentQuota(): SongDownloadQuotaSnapshot = withContext(Dispatchers.IO) {
        val response = deviceRequest.execute { authHeader, deviceToken ->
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

}
