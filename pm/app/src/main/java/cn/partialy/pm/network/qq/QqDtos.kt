package cn.partialy.pm.network.qq

import androidx.annotation.Keep
import com.google.gson.annotations.SerializedName

@Keep
data class QqApiResponse<T>(
    val code: Int?,
    val msg: String?,
    val data: T?,
) {
    fun checkedData(fallbackMessage: String = "QQ 音乐接口响应无效"): T {
        if (code != 0) {
            throw QqApiException(code ?: -1, msg?.trim().orEmpty().ifBlank { fallbackMessage })
        }
        return data ?: throw QqApiException(-1, fallbackMessage)
    }
}

class QqApiException(
    val apiCode: Int,
    override val message: String,
) : IllegalStateException(message)

@Keep
data class QqSongSearchData(
    val perpage: Int? = null,
    val nextpage: Int? = null,
    @SerializedName("total_num") val totalNum: Int? = null,
    val song: List<QqSongDto>? = null,
)

@Keep
data class QqPlaylistSearchData(
    val nextpage: Int? = null,
    @SerializedName("total_num") val totalNum: Int? = null,
    val songlist: List<QqPlaylistDto>? = null,
)

@Keep
data class QqRecommendPlaylistData(
    val songlists: List<QqPlaylistDto>? = null,
    @SerializedName("has_more") val hasMore: Boolean? = null,
)

@Keep
data class QqPlaylistDetailData(
    val info: QqPlaylistInfoDto? = null,
    val songs: List<QqSongDto>? = null,
    val total: Int? = null,
    val hasmore: Int? = null,
)

@Keep
data class QqSongDetailData(
    val track: QqSongDto? = null,
)

@Keep
data class QqSongQueryData(
    val tracks: List<QqSongDto>? = null,
)

@Keep
data class QqLyricData(
    val lyric: String? = null,
    val trans: String? = null,
    val roma: String? = null,
)

@Keep
data class QqSongDto(
    val id: Long? = null,
    val mid: String? = null,
    val name: String? = null,
    val title: String? = null,
    val type: Int? = null,
    val singer: List<QqSingerDto>? = null,
    val album: QqAlbumDto? = null,
    val file: QqSongFileDto? = null,
    val interval: Int? = null,
)

@Keep
data class QqSingerDto(
    val id: Long? = null,
    val mid: String? = null,
    val name: String? = null,
    val pmid: String? = null,
)

@Keep
data class QqAlbumDto(
    val id: Long? = null,
    val mid: String? = null,
    val name: String? = null,
    val title: String? = null,
    val pmid: String? = null,
)

@Keep
data class QqSongFileDto(
    @SerializedName("media_mid") val mediaMid: String? = null,
    @SerializedName("size_48aac") val size48Aac: Long? = null,
    @SerializedName("size_96aac") val size96Aac: Long? = null,
    @SerializedName("size_192aac") val size192Aac: Long? = null,
    @SerializedName("size_96ogg") val size96Ogg: Long? = null,
    @SerializedName("size_192ogg") val size192Ogg: Long? = null,
    @SerializedName("size_128mp3") val size128Mp3: Long? = null,
    @SerializedName("size_320mp3") val size320Mp3: Long? = null,
    @SerializedName("size_flac") val sizeFlac: Long? = null,
    @SerializedName("size_dolby") val sizeDolby: Long? = null,
    @SerializedName("size_dts") val sizeDts: Long? = null,
    @SerializedName("size_new") val sizeNew: List<Long>? = null,
)

@Keep
data class QqPlaylistDto(
    val id: Long? = null,
    val dissid: String? = null,
    @SerializedName("diss_id") val dissId: Long? = null,
    val tid: Long? = null,
    val title: String? = null,
    val name: String? = null,
    val picurl: String? = null,
    val cover: String? = null,
    val desc: String? = null,
    val introduction: String? = null,
    val songnum: Long? = null,
    @SerializedName("song_count") val songCount: Long? = null,
    val listennum: Long? = null,
    @SerializedName("play_count") val playCount: Long? = null,
    val nickname: String? = null,
    @SerializedName("creator_nick") val creatorNick: String? = null,
    val creator: QqPlaylistCreatorDto? = null,
)

@Keep
data class QqPlaylistInfoDto(
    val id: Long? = null,
    val dissid: Long? = null,
    val title: String? = null,
    val name: String? = null,
    val logo: String? = null,
    val picurl: String? = null,
    val desc: String? = null,
    val songnum: Long? = null,
    val visitnum: Long? = null,
    val creator: QqPlaylistCreatorDto? = null,
)

@Keep
data class QqPlaylistCreatorDto(
    val nick: String? = null,
    val name: String? = null,
)
