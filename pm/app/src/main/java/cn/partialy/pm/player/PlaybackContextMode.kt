package cn.partialy.pm.player

/**
 * 通用播放场景状态标记：用于区分正常队列播放与各音源 FM 播放，
 * 便于系统媒体控制栏、蓝牙按键及播控拦截器按场景做针对性处理。
 */
enum class PlaybackContextMode {
    /** 正常播放（歌单/专辑/搜索/本地等普通队列） */
    NORMAL,

    /** 酷狗 FM 播放 */
    FM_KG,

    /** 网易 FM 播放 */
    FM_WY,

    /** QQ FM 播放 */
    FM_QQ,
}
