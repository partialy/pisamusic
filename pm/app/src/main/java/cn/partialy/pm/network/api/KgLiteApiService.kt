package cn.partialy.pm.network.api

import cn.partialy.pm.model.KgLiteSearchEnvelope
import cn.partialy.pm.network.config.ConfigManager
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Query
import retrofit2.http.Tag

/** 酷狗概念版独立上游 API：不复用 KG Cookie/DFID，仅由动态 sources["kg-lite"].serviceBaseUrl 路由。 */
interface KgLiteApiService {
    @GET("search")
    suspend fun searchSong(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("keywords") keyword: String,
        @Query("type") type: String = "song",
        @Query("page") page: Int = 1,
        @Query("pagesize") pagesize: Int = 20,
    ): Response<KgLiteSearchEnvelope>
}
