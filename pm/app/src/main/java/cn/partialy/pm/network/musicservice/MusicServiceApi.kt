package cn.partialy.pm.network.musicservice

import androidx.annotation.Keep
import cn.partialy.pm.fault.PlaybackTraceInterceptor
import cn.partialy.pm.network.config.ConfigManager
import com.google.gson.JsonObject
import com.google.gson.annotations.SerializedName
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST
import retrofit2.http.Path
import retrofit2.http.Query
import retrofit2.http.Tag
import retrofit2.http.Url

interface MusicServiceApi {
    @GET("api/v1/kg/privilege/lite")
    suspend fun nfcKgDetail(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Query("hash") hash: String,
        @Header("x-apicache-bypass") bypassCache: String = "1"): JsonObject

    @GET("api/v1/wy/song/detail")
    suspend fun nfcWyDetail(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Query("ids") id: String,
        @Header("x-apicache-bypass") bypassCache: String = "1"): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/login/check_expired")
    suspend fun checkQqSession(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Header("X-Music-Credential") cookie: String): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/login/refresh_credential")
    suspend fun refreshQqSession(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Header("X-Music-Credential") cookie: String): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/user/get_vip_info")
    suspend fun getQqVipInfo(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Header("X-Music-Credential") cookie: String): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/user/{euin}/homepage")
    suspend fun getQqHomepage(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Header("X-Music-Credential") cookie: String,
        @Path("euin") euin: String,
    ): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/user/{uin}/created_songlists")
    suspend fun getQqCreatedSonglists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Header("X-Music-Credential") cookie: String,
        @Path("uin") uin: String,
    ): JsonObject

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("qq/user/{euin}/fav/songlists")
    suspend fun getQqFavoriteSonglists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Header("X-Music-Credential") cookie: String,
        @Path("euin") euin: String,
        @Query("page") page: Int,
        @Query("num") num: Int,
    ): JsonObject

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

    @POST("api/v1/lib/song/lyric")
    suspend fun getLyrics(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Body request: MusicServiceUrlRequest,
    ): MusicServiceResponse<String>

    @POST("api/v1/lib/song/lyric/qq")
    suspend fun getQQLyrics(@Tag runtime: ConfigManager.RuntimeBootstrapState, @Body request: MusicServiceUrlRequest): MusicServiceResponse<QQStructuredLyrics>

    @GET("api/v1/lib/song/parse")
    suspend fun parseSong(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("link") link: String,
    ): MusicServiceResponse<MusicServiceSong>

    @GET("api/v1/lib/playlist/search")
    suspend fun searchPlaylists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("keyword") keyword: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): MusicServiceResponse<List<MusicServicePlaylist>>

    @GET("api/v1/lib/playlist/tracks")
    suspend fun playlistTracks(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("id") id: String,
    ): MusicServiceResponse<List<MusicServiceSong>>

    @GET("api/v1/lib/playlist/parse")
    suspend fun parsePlaylist(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("link") link: String,
    ): MusicServiceResponse<MusicServiceParsedPlaylist>

    @GET("api/v1/lib/playlist/recommended")
    suspend fun recommendedPlaylists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
    ): MusicServiceResponse<List<MusicServicePlaylist>>

    @GET("api/v1/lib/playlist/categories")
    suspend fun playlistCategories(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
    ): MusicServiceResponse<List<MusicServicePlaylistCategory>>

    @GET("api/v1/lib/playlist/category/playlists")
    suspend fun categoryPlaylists(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
        @Query("categoryId") categoryId: String,
        @Query("page") page: Int,
        @Query("limit") limit: Int,
    ): MusicServiceResponse<List<MusicServicePlaylist>>

    @GET("api/v1/lib/song/quality")
    suspend fun listQualities(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Query("platform") platform: String,
    ): MusicServiceResponse<List<MusicServiceQuality>>

    @Headers("Cache-Control: no-store", "X-ApiCache-Bypass: 1")
    @GET("api/v1/{source}/user/favorite/songs")
    suspend fun getUserFavoriteSongs(
        @Tag runtime: ConfigManager.RuntimeBootstrapState,
        @Path("source") source: String,
        @Header("X-Music-Credential") cookie: String,
        @Query("offset") offset: Int,
        @Query("limit") limit: Int,
    ): MusicServiceResponse<ThirdPartyFavoritePageData>
}

@Keep
data class QQStructuredLyrics(val format: String?, val original: String?, val romanization: String?, val translation: String?)

@Keep
data class MusicServiceResponse<T>(
    val code: Int?,
    val success: Boolean?,
    val data: T?,
    val msg: String? = null,
)

@Keep
data class ThirdPartyFavoritePageData(
    val source: String?,
    val list: List<ThirdPartyFavoriteTrackDto>?,
    val total: Int?,
    val offset: Int?,
    val limit: Int?,
    val hasMore: Boolean?,
)

@Keep
data class ThirdPartyFavoriteTrackDto(
    val source: String?,
    val id: String?,
    val name: String?,
    val singer: String?,
    val album: String?,
    val cover: String?,
    val duration: Long?,
    val playback: JsonObject?,
)

@Keep
data class MusicServiceSong(
    val id: String?,
    val source: String?,
    val name: String?,
    val artist: String?,
    val album: String?,
    val cover: String?,
    val duration: Int?,
    val extra: Map<String, String>?,
    @SerializedName("album_id") val albumId: String? = null,
)

@Keep
data class MusicServiceUrlRequest(
    val platform: String,
    val song: MusicServiceSongRef,
    val quality: String? = null,
)

@Keep
data class MusicServiceSongRef(
    val id: String,
    val source: String,
    val extra: Map<String, String>? = null,
    val name: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val duration: Int? = null,
)

@Keep
data class MusicServiceQuality(
    val value: String?,
    val label: String?,
    val format: String?,
    val bitrate: Int?,
    val vip: Boolean?,
)

@Keep
data class MusicServicePlaylist(
    val id: String?, val source: String?, val name: String?, val cover: String?,
    val creator: String?, val description: String?, val link: String?,
    @SerializedName("track_count") val trackCount: Long?,
    @SerializedName("play_count") val playCount: Long?,
    val extra: Map<String, String>?,
)

@Keep
data class MusicServiceParsedPlaylist(val playlist: MusicServicePlaylist?, val songs: List<MusicServiceSong>?)

@Keep
data class MusicServicePlaylistCategory(
    val id: String?, val name: String?, val group: String?, val source: String?,
    val count: Long?, val hot: Boolean?, val extra: Map<String, String>?,
)
