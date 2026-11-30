package cn.partialy.pm.model

import com.google.gson.annotations.SerializedName

/** 收藏/自建歌单统一结构；自建本地歌单以 SQLite 为主存储，JSON 仅作导入导出兼容。 */
enum class CollectedPlaylistType {
    @SerializedName("wy")
    WY,

    @SerializedName("kg")
    KG,

    /** 侧栏“导入酷狗歌单”批量写入收藏，与 [KG] 详情页行为一致。 */
    @SerializedName("import-kg")
    IMPORT_KG,

    /** 侧栏“导入网易云歌单”批量写入收藏。 */
    @SerializedName("import-wy")
    IMPORT_WY,

    @SerializedName("local")
    LOCAL,
    @SerializedName("kw")
    KW,
    @SerializedName("qq")
    QQ,
    @SerializedName("soda")
    SODA,
    @SerializedName("migu")
    MIGU,
    @SerializedName("qianqian")
    QIANQIAN,
    @SerializedName("fivesing")
    FIVESING,
    @SerializedName("bilibili")
    BILIBILI,
    @SerializedName("apple")
    APPLE,
    @SerializedName("jamendo")
    JAMENDO,
    @SerializedName("joox")
    JOOX,
    ;

    companion object
}

data class CollectedPlaylist(
    val type: CollectedPlaylistType,
    val id: String,
    val name: String,
    val intro: String = "",
    val cover: String = "",
    /** 曲目数量：网络歌单来自接口；本地歌单由 SQLite 关联表统计。 */
    val count: Int = 0,
    val coverResource: CanonicalCoverResource? = null,
    val coverPreset: String? = null,
    val coverResourcePresent: Boolean = false,
    val coverPresetPresent: Boolean = false,
    val favoritedAt: Long? = null,
    /** 仅本机 Flow 通知；不进入 canonical 同步字段。 */
    val localRevision: Long = 0,
)
