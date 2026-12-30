package cn.partialy.pm.network.wy

import cn.partialy.pm.network.cookie.WyQrCheckEnvelope
import cn.partialy.pm.network.cookie.WyQrCreateEnvelope
import cn.partialy.pm.network.cookie.WyQrKeyEnvelope
import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

/**
 * 网易云业务接口（apidoc 红：音源 `wy-service`）。
 * Base URL: `https://gateway.partialy.cn/wy-service/`
 *
 * 获取播放/下载 URL 见 Server 统一取链代理。
 */
interface WyApiService {
    @GET
    suspend fun artistRead(
        @retrofit2.http.Tag runtime: cn.partialy.pm.network.config.ConfigManager.RuntimeBootstrapState,
        @retrofit2.http.Url relativePath: String,
        @retrofit2.http.QueryMap params: Map<String, String>,
    ): JsonObject

    @GET("comment/new?type=0")
    suspend fun songComments(
        @Query("id") id: String, @Query("sortType") sort: Int, @Query("pageNo") page: Int,
        @Query("pageSize") size: Int, @Query("cursor") cursor: String?,
    ): com.google.gson.JsonObject

    @GET("comment/floor?type=0")
    suspend fun songCommentReplies(
        @Query("id") id: String, @Query("parentCommentId") parentId: String,
        @Query("limit") size: Int, @Query("time") cursor: String?,
    ): com.google.gson.JsonObject


    @GET("cloudSearch")
    suspend fun cloudSearch(
        @Query("keywords") keywords: String,
        @Query("limit") limit: Int? = null,
        @Query("offset") offset: Int? = null,
        @Query("type") type: Int? = null,
    ): WyCloudSearchResponse

    @GET("playlist/catlist")
    suspend fun playlistCategories(): WyPlaylistCategoriesResponse

    @GET("top/playlist")
    suspend fun categoryPlaylists(@Query("cat") category: String, @Query("limit") limit: Int, @Query("offset") offset: Int, @Query("order") order: String = "hot"): WyCategoryPlaylistsResponse

    @GET("personalized")
    suspend fun personalizedPlaylists(
        @Query("limit") limit: Int? = null,
    ): WyPersonalizedPlaylistResponse

    @GET("personalized/newsong")
    suspend fun personalizedNewSongs(
        @Query("limit") limit: Int? = null,
    ): WyPersonalizedNewSongResponse

    @GET("style/song")
    suspend fun styleSongs(
        @Query("tagId") tagId: Int = 1000,
        @Query("cursor") cursor: Int = 0,
        @Query("size") size: Int = 20,
        @Query("timestamp") timestamp: Long = System.currentTimeMillis(),
    ): cn.partialy.pm.network.roam.WyStyleSongResponse

    @GET("toplist/detail")
    suspend fun getToplistDetail(): JsonObject

    @GET("toplist/detail/v2")
    suspend fun getToplistDetailV2(): JsonObject

    @GET("toplist/artist")
    suspend fun getToplistArtist(@Query("type") type: Int = 1): JsonObject

    @GET("top/list")
    suspend fun getTopListTracks(@Query("id") id: String): JsonObject

    @GET("top/song")
    suspend fun getTopSongsByType(@Query("type") type: Int = 0): JsonObject

    @GET("top/album")
    suspend fun getTopAlbums(
        @Query("area") area: String = "ALL",
        @Query("limit") limit: Int = 12,
        @Query("offset") offset: Int = 0,
    ): JsonObject

    @GET("lyric/new")
    suspend fun lyric(
        @Query("id") id: Long,
    ): WyLyricResponse

    @GET("captcha/sent")
    suspend fun sendLoginCaptcha(
        @Query("phone") phone: String,
        @Query("realIP") realIp: String,
    ): Response<JsonObject>

    @GET("login/cellphone")
    suspend fun loginCellphone(
        @Query("phone") phone: String,
        @Query("captcha") captcha: String,
        @Query("realIP") realIp: String,
    ): Response<JsonObject>

    @GET("login/qr/key")
    suspend fun loginQrKey(
        @Query("timestamp") timestamp: String,
        @Query("realIP") realIp: String,
    ): Response<WyQrKeyEnvelope>

    @GET("login/qr/create")
    suspend fun loginQrCreate(
        @Query("key") key: String,
        @Query("qrimg") qrimg: String,
        @Query("timestamp") timestamp: String,
        @Query("realIP") realIp: String,
        @Header("Cookie") cookie: String? = null,
    ): Response<WyQrCreateEnvelope>

    @GET("login/qr/check")
    suspend fun loginQrCheck(
        @Query("key") key: String,
        @Query("timestamp") timestamp: String,
        @Query("realIP") realIp: String,
        @Header("Cookie") cookie: String? = null,
    ): Response<WyQrCheckEnvelope>

    @GET("personal/fm/mode")
    suspend fun getPersonalFmMode(
        @Query("mode") mode: String,
        @Query("submode") submode: String? = null,
        @Query("limit") limit: Int = 10,
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): JsonObject

    @GET("radio/sport/get")
    suspend fun getSportBpmRadio(
        @Query("bpm") bpm: Int,
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): JsonObject

    @GET("recommend/category/configs")
    suspend fun getDailyStyleConfigs(): JsonObject

    @GET("recommend/category/set")
    suspend fun setDailyStyle(
        @Query("category") categoryId: Int,
        @Query("tags") tags: String,
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): JsonObject

    @GET("recommend/category/songs")
    suspend fun getDailyStyleSongs(
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): JsonObject
}
