package cn.partialy.pm.network.kw

import cn.partialy.pm.network.config.ConfigManager
import retrofit2.http.Tag
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/**
 * 酷我获取播放 URL（apidoc：下载/取链须走 `proxy-service/proxy/kw`）。
 */
interface KwUrlProxyApiService {

    @GET("url")
    suspend fun getPlayUrl(
        @Query("id") id: Long,
        @Query("quality") quality: String = "standard",
        @Header("X-PM-Playback-Trace-Id") playbackTraceId: String? = null,
        @Header("X-PM-Playback-Method") playbackMethodName: String? = null,
        @Tag runtime: ConfigManager.RuntimeBootstrapState? = null,
    ): KwUrlResponse
}
