package cn.partialy.pm.network.qq

import cn.partialy.pm.network.config.ConfigManager
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag

interface QqApiService {
    @GET
    suspend fun artistRead(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @retrofit2.http.Url relativePath: String,
        @retrofit2.http.QueryMap params: Map<String, String>,
    ): com.google.gson.JsonObject

    @GET("qq/search/search_by_type")
    suspend fun searchSongs(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("keyword") keyword: String,
        @Query("search_type") searchType: Int = 0,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20,
        @Query("highlight") highlight: Boolean = false,
    ): QqApiResponse<QqSongSearchData>

    @GET("qq/search/search_by_type")
    suspend fun searchPlaylists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("keyword") keyword: String,
        @Query("search_type") searchType: Int = 3,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20,
        @Query("highlight") highlight: Boolean = false,
    ): QqApiResponse<QqPlaylistSearchData>

    @GET("qq/song/{mid}/detail")
    suspend fun getSongDetail(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("mid") mid: String,
    ): QqApiResponse<QqSongDetailData>

    @GET("qq/song/query_song")
    suspend fun querySong(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("value") value: String,
        @Query("song_type") songType: Int? = null,
    ): QqApiResponse<QqSongQueryData>

    @GET("qq/song/{id}/comments/{sort}")
    suspend fun songComments(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("id") id: String,
        @Path("sort") sort: String,
        @Query("page_num") page: Int,
        @Query("page_size") size: Int,
        @Query("last_comment_seq_no") cursor: String?,
        @Query("biz_type") bizType: Int = 1,
    ): QqApiResponse<com.google.gson.JsonObject>

    @GET("qq/song/{id}/comments/replies")
    suspend fun songCommentReplies(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("id") id: String,
        @Query("root_cm_id") rootCommentId: String,
        @Query("page_num") page: Int,
        @Query("page_size") size: Int,
        @Query("last_comment_seq_no") cursor: String?,
    ): QqApiResponse<com.google.gson.JsonObject>

    @GET("qq/top/get_category")
    suspend fun getTopCategory(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
    ): com.google.gson.JsonObject

    @GET("qq/top/{top_id}/detail")
    suspend fun getTopDetail(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("top_id") topId: String,
        @Query("num") num: Int = 30,
        @Query("page") page: Int = 1,
    ): com.google.gson.JsonObject

    @GET("qq/song/{mid}/lyric")
    suspend fun getLyric(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("mid") mid: String,
        @Query("qrc") qrc: Boolean = true,
        @Query("trans") trans: Boolean = true,
        @Query("roma") roma: Boolean = true,
        @Query("song_type") songType: Int? = null,
    ): QqApiResponse<QqLyricData>

    @GET("qq/songlist/{id}/detail")
    suspend fun getPlaylistDetail(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("id") id: String,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 100,
        @Header("X-Music-Credential") credential: String? = null,
        @Header("X-ApiCache-Bypass") bypassCache: String? = if (credential != null) "1" else null,
        @Header("Cache-Control") cacheControl: String? = if (credential != null) "no-store" else null,
    ): QqApiResponse<QqPlaylistDetailData>

    @GET("qq/recommend/get_recommend_songlist")
    suspend fun getRecommendedPlaylists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("page") page: Int = 1,
        @Query("num") num: Int = 20,
    ): QqApiResponse<QqRecommendPlaylistData>

    @GET("qq/recommend/get_radar_recommend")
    suspend fun getRadarRecommend(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("page") page: Int = 1,
    ): QqApiResponse<cn.partialy.pm.network.roam.QqRadarRecommendData>

    @GET("qq/recommend/get_guess_recommend")
    suspend fun getGuessRecommend(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Header("X-Music-Credential") credential: String? = null,
        @Header("X-ApiCache-Bypass") bypassCache: String? = if (credential != null) "1" else null,
        @Header("Cache-Control") cacheControl: String? = if (credential != null) "no-store" else null,
    ): QqApiResponse<cn.partialy.pm.network.fm.QqGuessRecommendData>

    @GET("qq/song/{songid}/similar")
    suspend fun getSimilarSongs(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("songid") songId: String,
        @Header("X-Music-Credential") credential: String? = null,
        @Header("X-ApiCache-Bypass") bypassCache: String? = if (credential != null) "1" else null,
        @Header("Cache-Control") cacheControl: String? = if (credential != null) "no-store" else null,
    ): QqApiResponse<cn.partialy.pm.network.fm.QqSimilarSongsData>
}
