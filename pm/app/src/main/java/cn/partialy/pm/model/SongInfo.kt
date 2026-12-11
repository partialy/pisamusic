package cn.partialy.pm.model

/**
 * 歌曲信息数据类
 */
data class SongInfo(
    val id: String,
    val type: SongType,
    val name: String,
    val artist: String,
    /** 原始封面地址；KG 保留 {size}，由 SongCoverUrl 在取图时解析尺寸。 */
    var coverUrl: String,
    /** 内嵌封面（本地/已下载列表）；非空时列表优先用字节加载，避免 data URI。 */
    var embeddedCoverArt: ByteArray? = null,
    var album: String? = null,
    var lyric: String? = null,
    var duration: Int? = null,
    /** 服务端是否允许播放；旧调用方和旧快照默认可播放。 */
    val playable: Boolean = true,
    /** 私有本机引用对应的跨设备逻辑身份，不替换原播放 id。 */
    val localSyncId: String? = null,
    /** 已知生产者明确提供的毫秒时长；未知旧值不推断。 */
    val durationMs: Long? = null,
    /** 试运行音源重新取链所需的上游标识，不包含临时地址。 */
    val musicServiceExtra: Map<String, String>? = null,
    val kgMixSongId: String? = null,
    /** 同源歌手引用；旧快照缺失时按详情/名称解析。 */
    val artists: List<ArtistRef>? = null,
) {
    val availableForPlayback: Boolean get() = playable && !(type == SongType.LOCAL &&
        cn.partialy.pm.sync.LocalSyncTrackStore.isSyncId(id))
}

/** 歌曲音源与本机播放身份。 */
enum class SongType {
    KG,
    KGL,
    WY,
    KW,
    CLOUD,
    LOCAL,
    QQ,
    SODA,
    MIGU,
    QIANQIAN,
    FIVESING,
    BILIBILI,
    APPLE,
    JAMENDO,
    JOOX,
    ;

    /** 经 music-service 接入并按独立能力开关运行的音源。 */
    val isPlaybackTrial: Boolean get() = when (this) {
        QQ, SODA, MIGU, QIANQIAN, FIVESING, BILIBILI, APPLE, JAMENDO, JOOX -> true
        else -> false
    }

    companion object
}
