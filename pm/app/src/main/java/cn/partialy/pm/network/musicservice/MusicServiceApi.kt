package cn.partialy.pm.network.musicservice

import cn.partialy.pm.fault.PlaybackTraceInterceptor
import cn.partialy.pm.network.config.ConfigManager
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.POST
import retrofit2.http.Query
import retrofit2.http.Tag
import retrofit2.http.Url

interface MusicServiceApi {
    @GET("api/v1/lib/song/search")
    suspend fun search(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("keyword") keyword: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): MusicServiceResponse<List<MusicServiceSong>>

    @POST
    suspend fun getUrl(
        @Url path: String,
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Body request: MusicServiceUrlRequest,
        @Header(PlaybackTraceInterceptor.HEADER_TRACE_ID) traceId: String? = null,
        @Header(PlaybackTraceInterceptor.HEADER_METHOD_NAME) methodName: String? = null,
    ): MusicServiceResponse<String>

    @GET("api/v1/lib/song/quality")
    suspend fun listQualities(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
    ): MusicServiceResponse<List<MusicServiceQuality>>
}

data class MusicServiceResponse<T>(
    val code: Int?,
    val success: Boolean?,
    val data: T?,
)

data class MusicServiceSong(
    val id: String?,
    val source: String?,
    val name: String?,
    val artist: String?,
    val album: String?,
    val cover: String?,
    val duration: Int?,
    val extra: MusicServiceSongExtra?,
)

data class MusicServiceSongExtra(val rid: String?, val songmid: String?)

data class MusicServiceUrlRequest(
    val platform: String,
    val song: MusicServiceSongRef,
    val quality: String? = null,
)

data class MusicServiceSongRef(
    val id: String,
    val source: String,
    val extra: Map<String, String>? = null,
)

data class MusicServiceQuality(
    val value: String?,
    val label: String?,
    val format: String?,
    val bitrate: Int?,
    val vip: Boolean?,
)
