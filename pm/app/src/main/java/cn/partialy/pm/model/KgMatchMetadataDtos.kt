package cn.partialy.pm.model

import com.google.gson.annotations.SerializedName

/**
 * KG 元数据校正接口 DTO（/krm/audio 与 /artist/detail）。
 * 数值与 ID 字段允许缺失或字符串形式，避免上游异构字段导致反序列化异常。
 */
data class KgKrmAudioResponse(
    val status: Int? = null,
    @SerializedName("error_code") val errorCode: Int? = null,
    val msg: String? = null,
    val data: List<KgKrmAudioItem>? = null,
)

data class KgKrmAudioItem(
    @SerializedName("__status") val itemStatus: Int? = null,
    val base: KgKrmAudioBase? = null,
    val extra: KgKrmAudioExtra? = null,
    @SerializedName("audio_info") val audioInfo: KgKrmAudioInfo? = null,
    val authors: List<KgKrmAuthorItem>? = null,
    @SerializedName("album_info") val albumInfo: KgKrmAlbumInfo? = null,
)

data class KgKrmAudioBase(
    @SerializedName("album_audio_id") val albumAudioId: String? = null,
    @SerializedName("audio_id") val audioId: String? = null,
    @SerializedName("audio_group_id") val audioGroupId: String? = null,
    @SerializedName("album_id") val albumId: String? = null,
    val songname: String? = null,
    @SerializedName("author_name") val authorName: String? = null,
    @SerializedName("album_name") val albumName: String? = null,
    val language: String? = null,
    @SerializedName("publish_date") val publishDate: String? = null,
)

data class KgKrmAudioExtra(
    @SerializedName("ori_audio_name") val oriAudioName: String? = null,
    @SerializedName("translated_name") val translatedName: String? = null,
    @SerializedName("suffix_audio_name") val suffixAudioName: String? = null,
    val remark: String? = null,
)

data class KgKrmAudioInfo(
    val timelength: Long? = null,
    val hash: String? = null,
    @SerializedName("hash_320") val hash320: String? = null,
    @SerializedName("hash_flac") val hashFlac: String? = null,
    @SerializedName("hash_high") val hashHigh: String? = null,
    @SerializedName("hash_super") val hashSuper: String? = null,
)

data class KgKrmAuthorItem(
    val base: KgKrmAuthorBase? = null,
)

data class KgKrmAuthorBase(
    @SerializedName("author_id") val authorId: String? = null,
    @SerializedName("author_name") val authorName: String? = null,
)

data class KgKrmAlbumInfo(
    @SerializedName("album_id") val albumId: String? = null,
    @SerializedName("album_name") val albumName: String? = null,
    val cover: String? = null,
    @SerializedName("sizable_cover") val sizableCover: String? = null,
)

data class KgArtistDetailResponse(
    val status: Int? = null,
    @SerializedName("error_code") val errorCode: Int? = null,
    val msg: String? = null,
    val data: KgArtistDetailData? = null,
)

data class KgArtistDetailData(
    @SerializedName("author_id") val authorId: String? = null,
    @SerializedName("author_name") val authorName: String? = null,
    @SerializedName("long_intro") val longIntro: List<KgArtistLongIntroSection>? = null,
    @SerializedName("sizable_avatar") val avatar: String? = null,
    @SerializedName("fansnums") val fans: Long? = null,
    @SerializedName("song_count") val songCount: Long? = null,
    @SerializedName("album_count") val albumCount: Long? = null,
    val birthday: String? = null,
    val intro: String? = null,
)

data class KgArtistLongIntroSection(
    val title: String? = null,
    val content: String? = null,
)
