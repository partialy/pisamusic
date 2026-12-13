package cn.partialy.pm.network.repository

import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.network.api.KgLiteApiService
import cn.partialy.pm.network.api.KgLiteSongQualitiesPayload
import cn.partialy.pm.network.api.SystemApiService
import cn.partialy.pm.network.auth.DeviceBoundSystemRequest
import cn.partialy.pm.network.cache.PublicCacheOperation
import cn.partialy.pm.network.cache.RequestCacheManager
import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.config.MusicCapability
import cn.partialy.pm.network.config.MusicSourceRuntime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import retrofit2.HttpException

@Singleton
class KgLiteRepository private constructor(
    private val api: KgLiteApiService,
    private val systemApi: SystemApiService,
    private val deviceRequest: DeviceBoundSystemRequest?,
    private val configManager: ConfigManager,
    private val requestCache: RequestCacheManager?,
    @Suppress("UNUSED_PARAMETER") marker: Unit,
) {
    @Inject
    constructor(
        api: KgLiteApiService,
        systemApi: SystemApiService,
        deviceRequest: DeviceBoundSystemRequest,
        configManager: ConfigManager,
        requestCache: RequestCacheManager,
    ) : this(
        api = api,
        systemApi = systemApi,
        deviceRequest = deviceRequest,
        configManager = configManager,
        requestCache = requestCache,
        marker = Unit,
    )

    internal constructor(
        api: KgLiteApiService,
        systemApi: SystemApiService,
        configManager: ConfigManager,
    ) : this(
        api = api,
        systemApi = systemApi,
        deviceRequest = null,
        configManager = configManager,
        requestCache = null,
        marker = Unit,
    )

    /**
     * 直连上游官方 `/search`，严禁回退 native KG 或附加 KG Cookie。
     * 同时校验 `HTTP 2xx && status == 1 && error_code == 0`，防止越界分页 502/152 误判成功。
     */
    suspend fun searchSong(
        keyword: String,
        page: Int = 1,
        pagesize: Int = 20,
    ): Result<SearchSongResponse> {
        val trimmed = keyword.trim()
        if (trimmed.isEmpty()) return Result.success(SearchSongResponse(pagesize = pagesize, page = page))
        val runtime = configManager.getRuntimeBootstrapState()
        val localMode = configManager.isLocalMode()
        if (!MusicSourceRuntime.can(SongType.KGL, MusicCapability.SEARCH, runtime, localMode)) {
            return Result.failure(IllegalStateException("酷狗概念版搜索未启用"))
        }
        val baseUrl = MusicSourceRuntime.kgLiteServiceBaseUrl(runtime)
            ?: return Result.failure(IllegalStateException("酷狗概念版服务地址不可用"))
        val frozenRuntime = runtime.copy(
            endpoints = runtime.endpoints.copy(kgLiteBaseUrl = baseUrl),
            gatewayEndpointPrefixes = runtime.gatewayEndpointPrefixes + baseUrl,
        )
        return try {
            val fetcher: suspend () -> SearchSongResponse = {
                val response = api.searchSong(
                    runtime = frozenRuntime,
                    keyword = trimmed,
                    type = "song",
                    page = page,
                    pagesize = pagesize,
                )
                if (!response.isSuccessful) {
                    throw HttpException(response)
                }
                val body = response.body()
                    ?: throw IllegalStateException("酷狗概念版搜索响应为空")
                if (body.status != 1 || body.errorCode != 0) {
                    val detail = body.errorMsg.ifBlank { "status=${body.status}, error_code=${body.errorCode}" }
                    throw IllegalStateException("酷狗概念版搜索失败: $detail")
                }
                body.data ?: throw IllegalStateException("酷狗概念版搜索缺少 data 字段")
            }
            val data = requestCache?.load<SearchSongResponse>(
                operation = PublicCacheOperation.SONG_SEARCH,
                namespace = "${localMode}|kg-lite|$baseUrl",
                params = listOf(trimmed, page, pagesize),
                valid = { it.lists.isNotEmpty() },
                loader = fetcher,
            ) ?: fetcher()
            Result.success(data)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }

    /**
     * 按需查询单曲音质权限（仅在打开音质面板时调用，严禁在搜索或切歌时预取）。
     */
    suspend fun fetchSongQualities(song: SongInfo): Result<KgLiteSongQualitiesPayload> {
        if (song.type != SongType.KGL || song.id.isBlank()) {
            return Result.failure(IllegalArgumentException("仅支持酷狗概念版歌曲查询音质权限"))
        }
        val runtime = configManager.getRuntimeBootstrapState()
        if (!MusicSourceRuntime.can(SongType.KGL, MusicCapability.QUALITY, runtime, configManager.isLocalMode())) {
            return Result.failure(IllegalStateException("酷狗概念版音质查询未启用"))
        }
        val extra = song.musicServiceExtra?.kglPlaybackFields()
        val albumId = extra?.get("album_id")
        val albumAudioId = extra?.get("album_audio_id")
        return try {
            val executor = requireNotNull(deviceRequest) { "设备鉴权组件不可用" }
            val payload = executor.execute { authorization, token ->
                val headers = buildMap {
                    put("x-pm-device-token", token)
                    if (authorization != null) put("Authorization", authorization)
                }
                val response = systemApi.getKgLiteSongQualities(
                    headers = headers,
                    hash = song.id.trim(),
                    albumId = albumId,
                    albumAudioId = albumAudioId,
                )
                if (!response.isSuccessful) {
                    throw HttpException(response)
                }
                response.body()?.resolvePayload()
                    ?: throw IllegalStateException(response.body()?.msg?.ifBlank { null } ?: "音质权限响应无效")
            }
            Result.success(payload)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
}
