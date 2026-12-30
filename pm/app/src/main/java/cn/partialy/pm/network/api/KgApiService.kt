package cn.partialy.pm.network.api

import cn.partialy.pm.model.BaseResponse
import cn.partialy.pm.model.HotSearchResponse
import cn.partialy.pm.model.KgArtistDetailResponse
import cn.partialy.pm.model.KgKrmAudioResponse
import cn.partialy.pm.model.KgPlaylistDetailApiResponse
import cn.partialy.pm.model.KgPlaylistTagsApiResponse
import cn.partialy.pm.model.KgSearchPlaylistResponse
import cn.partialy.pm.model.KgPlaylistTrackAllApiResponse
import cn.partialy.pm.model.KgRegisterDevResponse
import cn.partialy.pm.model.LyricResponse
import cn.partialy.pm.model.NewSongInfo
import cn.partialy.pm.model.RecommendSongResponse
import cn.partialy.pm.model.SearchLyricResponse
import cn.partialy.pm.model.KgSearchSuggestionResponse
import cn.partialy.pm.model.SearchSongResponse
import cn.partialy.pm.model.TopCardApiResponse
import cn.partialy.pm.model.TopPlaylistApiResponse
import cn.partialy.pm.network.cookie.KgQrKeyEnvelope
import cn.partialy.pm.network.cookie.KgStdEnvelope
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.Header
import retrofit2.http.Query

interface KgApiService {
    /** 仅 ArtistRepository 构造已知公开相对路径，沿用 KG 签名和 dfid。 */
    @GET
    suspend fun artistRead(
        @retrofit2.http.Tag runtime: cn.partialy.pm.network.config.ConfigManager.RuntimeBootstrapState,
        @retrofit2.http.Url relativePath: String,
        @retrofit2.http.QueryMap params: Map<String, String>,
    ): com.google.gson.JsonObject

    @GET("search")
    suspend fun searchForCommentId(@Query("keywords") keywords: String, @Query("pagesize") pageSize: Int): com.google.gson.JsonObject

    @GET("comment/music")
    suspend fun songComments(@Query("mixsongid") id: String, @Query("page") page: Int, @Query("pagesize") size: Int): com.google.gson.JsonObject

    @GET("comment/floor")
    suspend fun songCommentReplies(
        @Query("mixsongid") id: String, @Query("special_id") specialId: String, @Query("tid") parentId: String,
        @Query("page") page: Int, @Query("pagesize") size: Int,
    ): com.google.gson.JsonObject

    @GET("register/dev")
    suspend fun registerDev(
        @Header("X-PM-Playback-Trace-Id") playbackTraceId: String? = null,
        @Header("X-PM-Playback-Method") playbackMethodName: String? = null,
    ): com.google.gson.JsonObject

    @GET("everyday/recommend")
    suspend fun getRecommendSongs(): BaseResponse<RecommendSongResponse>

    @GET("top/card")
    suspend fun getTopCard(
        @Query("card_id") cardId: Int,
        @Query("timestamp") timestamp: Long? = null,
        @Header("x-apicache-bypass") bypassCache: String? = null,
    ): TopCardApiResponse

    @GET("search")
    suspend fun searchSong(
        @Query("keywords") keyword: String,
        @Query("page") page: Int = 1,
        @Query("pagesize") pagesize: Int = 20,
        @Query("type") type: String? = null,
    ): BaseResponse<SearchSongResponse>

    @GET("search")
    suspend fun searchPlaylist(
        @Query("keywords") keyword: String,
        @Query("page") page: Int = 1,
        @Query("pagesize") pagesize: Int = 20,
        @Query("type") type: String = "special",
    ): BaseResponse<KgSearchPlaylistResponse>

    @GET("search/lyric")
    suspend fun searchLyric(
        @Query("hash") hash: String,
        @Query("man") man: String? = null,
    ): SearchLyricResponse

    @GET("lyric")
    suspend fun getLyric(
        @Query("id") id: String,
        @Query("accesskey") accesskey: String,
        @Query("fmt") fmt: String? = null,
        @Query("decode") decode: Boolean? = null,
    ): LyricResponse

    @GET("search/hot")
    suspend fun getHotSongs(): BaseResponse<HotSearchResponse>

    @GET("top/song")
    suspend fun getNewSongs(): BaseResponse<List<NewSongInfo>>

    /** 排行榜目录列表，withsong=1 返回前三首预览。 */
    @GET("rank/list")
    suspend fun getRankList(@Query("withsong") withSong: Int = 1): com.google.gson.JsonObject

    /** 单个榜单曲目分页，rankid 与 rank_cid 需成对使用。 */
    @GET("rank/audio")
    suspend fun getRankAudio(
        @Query("rankid") rankId: String,
        @Query("rank_cid") rankCid: Long? = null,
        @Query("page") page: Int = 1,
        @Query("pagesize") pageSize: Int = 30,
    ): com.google.gson.JsonObject

    /** 榜单往期期数列表。 */
    @GET("rank/vol")
    suspend fun getRankVol(
        @Query("rankid") rankId: String,
        @Query("rank_cid") rankCid: Long? = null,
    ): com.google.gson.JsonObject

    /** 新歌速递按语种 Tab 分页（all/chinese/eu/korea/japan）。 */
    @GET("top/song")
    suspend fun getTopSongsByTab(
        @Query("tab") tab: String = "all",
        @Query("page") page: Int = 1,
        @Query("pagesize") pageSize: Int = 30,
    ): com.google.gson.JsonObject

    @GET("search/suggest")
    suspend fun getLinkKeyword(
        @Query("keywords") keywords: String
    ): KgSearchSuggestionResponse

    /** 歌单推荐，见 REDME.MD */
    @GET("top/playlist")
    suspend fun getTopPlaylists(
        @Query("category_id") categoryId: Int = 0,
        @Query("withsong") withsong: Int? = 0,
        @Query("page") page: Int? = null,
        @Query("pagesize") pagesize: Int? = null,
    ): TopPlaylistApiResponse

    @GET("playlist/tags")
    suspend fun getPlaylistTags(): KgPlaylistTagsApiResponse

    /** 歌单详情：/playlist/detail?ids=collection_xxx[,collection_yyy] */
    @GET("playlist/detail")
    suspend fun getPlaylistDetail(
        @Query("ids") ids: String,
        @retrofit2.http.Header("x-apicache-bypass") bypassCache: String? = null,
    ): KgPlaylistDetailApiResponse

    /** 歌单全部歌曲：/playlist/track/all?id=collection_xxx&page=&pagesize= */
    @GET("playlist/track/all")
    suspend fun getPlaylistTrackAll(
        @Query("id") id: String,
        @Query("page") page: Int = 1,
        @Query("pagesize") pagesize: Int = 30,
        @retrofit2.http.Header("x-apicache-bypass") bypassCache: String? = null,
    ): KgPlaylistTrackAllApiResponse

    @GET("captcha/sent")
    suspend fun sendLoginCaptcha(
        @Query("mobile") mobile: String,
    ): Response<KgStdEnvelope>

    @GET("login/cellphone")
    suspend fun loginCellphone(
        @Query("mobile") mobile: String,
        @Query("code") code: String,
    ): Response<KgStdEnvelope>

    @GET("login/qr/key")
    suspend fun loginQrKey(
        @Query("timestamp") timestamp: String,
    ): Response<KgQrKeyEnvelope>

    @GET("login/qr/check")
    suspend fun loginQrCheck(
        @Query("key") key: String,
        @Query("timestamp") timestamp: String,
        @Header("Cookie") cookie: String? = null,
    ): Response<KgStdEnvelope>

    @GET("krm/audio")
    suspend fun getKrmAudio(
        @Query("album_audio_id") albumAudioId: String,
        @Query("fields") fields: String = "album_info,base,authors.base,audio_info,extra",
    ): KgKrmAudioResponse

    @GET("artist/detail")
    suspend fun getArtistDetail(
        @Query("id") id: String,
        @retrofit2.http.Tag runtime: cn.partialy.pm.network.config.ConfigManager.RuntimeBootstrapState? = null,
    ): KgArtistDetailResponse

    @GET("ai/free/scene")
    suspend fun getConceptScenes(): com.google.gson.JsonObject

    @GET("ai/free/scene/song")
    suspend fun getConceptSceneSongs(
        @Query("tagid") tagId: Int,
        @Query("pagesize") pageSize: Int = 6,
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): com.google.gson.JsonObject

    @GET("personal/fm")
    suspend fun getPersonalFm(
        @Query("action") action: String = "login",
        @Query("platform") platform: String = "android",
        @Query("mode") mode: String = "normal",
        @Query("remain_songcnt") remain: Int = 0,
        @Query("timestamp") ts: Long = System.currentTimeMillis(),
    ): com.google.gson.JsonObject

    @GET("fm/class")
    suspend fun getFmClasses(): com.google.gson.JsonObject

    @GET("fm/recommend")
    suspend fun getFmRecommend(): com.google.gson.JsonObject

    @GET("fm/songs")
    suspend fun getFmStationSongs(
        @Query("fmid") fmId: String,
        @Query("fmtype") fmType: Int = 2,
        @Query("fmoffset") offset: Int = 0,
        @Query("fmsize") size: Int = 20,
    ): com.google.gson.JsonObject
}
