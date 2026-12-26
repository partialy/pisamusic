package cn.partialy.pm.network.fm

import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType

const val FM_SOURCE_PREFIX = "home_fm:"

/**
 * 首页 FM 三源标识，严格使用紧凑字母，不在 UI 文案中使用第三方中文平台名。
 */
enum class FmSource(
    val badge: String,
    val songType: SongType,
) {
    Y("Y", SongType.WY),
    K("K", SongType.KG),
    Q("Q", SongType.QQ),
    ;

    companion object {
        fun fromBadgeOrNull(raw: String?): FmSource? =
            entries.firstOrNull { it.badge.equals(raw?.trim(), ignoreCase = true) }
    }
}

/**
 * FM 会话流式播控模式。
 */
enum class FmStreamMode {
    /** 每次 1 首，点击下一曲/不喜欢或自然播完自动向接口拉新。 */
    SINGLE_FETCH,

    /** 批队列模式，剩余 <= 2 首时后台静默续拉下一批追加。 */
    BATCH_REFILL,

    /** 相似漫游滚雪球模式，剩余 <= 2 首时以当前播放曲目为新种子续拉。 */
    SIMILAR_SNOWBALL,

    /** 固定批次（如每日风格 30 首），常规顺序播放。 */
    FIXED_BATCH,
}

enum class WyFmMood(
    val wireMode: String,
    val label: String,
    val freqMHz: Float,
) {
    DEFAULT("DEFAULT", "默认", 88.6f),
    FAMILIAR("FAMILIAR", "熟悉", 94.2f),
    EXPLORE("EXPLORE", "探索", 101.6f),
    AI_DJ("aidj", "AI", 106.4f),
}

enum class WyFmScene(
    val submode: String,
    val label: String,
    val subtitle: String,
    val freqMHz: Float,
) {
    EXERCISE("EXERCISE", "运动", "高能节拍", 92.4f),
    FOCUS("FOCUS", "专注", "沉心独处", 97.8f),
    NIGHT_EMO("NIGHT_EMO", "深夜", "晚风微醺", 104.2f),
}

data class KgConceptScene(
    val sceneId: String,
    val name: String,
    val tagId: Int,
    val freqMHz: Float,
    val iconUrl: String? = null,
    val homeIconUrl: String? = null,
    val homeIconDarkUrl: String? = null,
) {
    companion object {
        val FALLBACK_SCENES: List<KgConceptScene> = listOf(
            KgConceptScene("red_heart_radio", "红心", -1, 88.8f),
            KgConceptScene("niche_radio", "小众", -2, 91.2f),
            KgConceptScene("hot", "热门", 88104, 93.6f),
            KgConceptScene("focus", "专注", 112807, 96.4f),
            KgConceptScene("sport", "运动", 112815, 98.9f),
            KgConceptScene("sleep", "睡前", 112806, 101.1f),
            KgConceptScene("travel", "出行", 112816, 103.5f),
            KgConceptScene("home", "宅家", 112817, 105.7f),
            KgConceptScene("party", "欢聚", 112818, 107.6f),
        )
    }
}

data class KgFmStation(
    val fmId: String,
    val fmType: Int,
    val name: String,
    val className: String,
    val coverUrl: String?,
    val previewSongName: String?,
)

data class KgFmCategory(
    val classId: String,
    val className: String,
    val stations: List<KgFmStation>,
)

data class KgFmCatalog(
    val scenes: List<KgConceptScene>,
    val recommended: List<KgFmStation>,
    val categories: List<KgFmCategory>,
)

data class WyDailyStyleTag(
    val tagId: Int,
    val tagName: String,
    val categoryId: Int,
)

data class WyDailyStyleDimension(
    val categoryId: Int,
    val categoryName: String,
    val tags: List<WyDailyStyleTag>,
) {
    companion object {
        /** 网易上游 `/recommend/category/configs` 访客态返回 301/异常时的实测静态兜底（基准 `wy-daily-style-config.json`）。 */
        val FALLBACK_DIMENSIONS: List<WyDailyStyleDimension> = listOf(
            WyDailyStyleDimension(
                categoryId = 1000,
                categoryName = "曲风",
                tags = listOf(
                    WyDailyStyleTag(10005, "嘻哈/说唱", 1000),
                    WyDailyStyleTag(10004, "电音", 1000),
                    WyDailyStyleTag(10010, "民谣", 1000),
                    WyDailyStyleTag(10001, "华语流行", 1000),
                    WyDailyStyleTag(10017, "轻音乐", 1000),
                    WyDailyStyleTag(10016, "国风", 1000),
                    WyDailyStyleTag(10002, "欧美流行", 1000),
                    WyDailyStyleTag(10013, "R&B", 1000),
                    WyDailyStyleTag(10015, "二次元", 1000),
                    WyDailyStyleTag(10018, "DJ慢摇", 1000),
                    WyDailyStyleTag(10019, "韩系流行", 1000),
                    WyDailyStyleTag(10020, "日系流行", 1000),
                    WyDailyStyleTag(10021, "摇滚", 1000),
                    WyDailyStyleTag(10022, "金属", 1000),
                    WyDailyStyleTag(10008, "爵士", 1000),
                    WyDailyStyleTag(10009, "古典", 1000),
                    WyDailyStyleTag(10023, "雷鬼", 1000),
                    WyDailyStyleTag(10024, "蓝调", 1000),
                    WyDailyStyleTag(10011, "乡村", 1000),
                    WyDailyStyleTag(10007, "新世纪", 1000),
                    WyDailyStyleTag(10012, "独立", 1000),
                ),
            ),
            WyDailyStyleDimension(
                categoryId = 3000,
                categoryName = "情绪",
                tags = listOf(
                    WyDailyStyleTag(30001, "伤感", 3000),
                    WyDailyStyleTag(30002, "放松", 3000),
                    WyDailyStyleTag(30008, "抒情", 3000),
                    WyDailyStyleTag(30004, "欢快", 3000),
                    WyDailyStyleTag(30005, "浪漫", 3000),
                    WyDailyStyleTag(30009, "兴奋", 3000),
                    WyDailyStyleTag(30010, "思念", 3000),
                    WyDailyStyleTag(30011, "治愈", 3000),
                ),
            ),
            WyDailyStyleDimension(
                categoryId = 5000,
                categoryName = "场景",
                tags = listOf(
                    WyDailyStyleTag(50001, "学习", 5000),
                    WyDailyStyleTag(50002, "助眠", 5000),
                    WyDailyStyleTag(50003, "运动", 5000),
                    WyDailyStyleTag(50004, "KTV", 5000),
                    WyDailyStyleTag(50005, "咖啡厅", 5000),
                    WyDailyStyleTag(50006, "夜店", 5000),
                    WyDailyStyleTag(50007, "微醺", 5000),
                ),
            ),
            WyDailyStyleDimension(
                categoryId = 2000,
                categoryName = "语种",
                tags = listOf(
                    WyDailyStyleTag(20001, "华语", 2000),
                    WyDailyStyleTag(20002, "英语", 2000),
                    WyDailyStyleTag(20003, "日语", 2000),
                    WyDailyStyleTag(20004, "韩语", 2000),
                    WyDailyStyleTag(20005, "粤语", 2000),
                    WyDailyStyleTag(20006, "纯音乐", 2000),
                    WyDailyStyleTag(20007, "西班牙语", 2000),
                    WyDailyStyleTag(20008, "俄语", 2000),
                    WyDailyStyleTag(20009, "法语", 2000),
                    WyDailyStyleTag(20010, "泰语", 2000),
                    WyDailyStyleTag(20011, "闽南语", 2000),
                ),
            ),
            WyDailyStyleDimension(
                categoryId = 4000,
                categoryName = "主题",
                tags = listOf(
                    WyDailyStyleTag(40001, "偶像", 4000),
                    WyDailyStyleTag(40002, "草原", 4000),
                    WyDailyStyleTag(40003, "成熟", 4000),
                    WyDailyStyleTag(40004, "慢摇", 4000),
                ),
            ),
        )
    }
}

data class QqSimilarBundle(
    val seedSong: SongInfo,
    val reasonTitle: String,
    val tags: List<String>,
    val songs: List<SongInfo>,
)

data class FmSongPage(
    val songs: List<SongInfo>,
    val nextOffset: Int? = null,
    val hasMore: Boolean = false,
)

data class FmSessionDescriptor(
    val sessionKey: String,
    val source: FmSource,
    val mode: FmStreamMode,
    val title: String,
    val paramTag: String,
) {
    val sourceId: String
        get() = "$FM_SOURCE_PREFIX$sessionKey"
}

sealed interface FmFetchSpec {
    val source: FmSource
    val mode: FmStreamMode
    val sessionKey: String
    val displayTitle: String
    val paramTag: String

    data class WyPersonalMood(val mood: WyFmMood) : FmFetchSpec {
        override val source: FmSource = FmSource.Y
        override val mode: FmStreamMode = FmStreamMode.SINGLE_FETCH
        override val sessionKey: String = "y:mood:${mood.wireMode}"
        override val displayTitle: String = "FM ${mood.label}"
        override val paramTag: String = mood.label
    }

    data class WyScene(val scene: WyFmScene) : FmFetchSpec {
        override val source: FmSource = FmSource.Y
        override val mode: FmStreamMode = FmStreamMode.BATCH_REFILL
        override val sessionKey: String = "y:scene:${scene.submode}"
        override val displayTitle: String = "FM ${scene.label}"
        override val paramTag: String = scene.label
    }

    data class WySportBpm(val bpm: Int) : FmFetchSpec {
        override val source: FmSource = FmSource.Y
        override val mode: FmStreamMode = FmStreamMode.SINGLE_FETCH
        override val sessionKey: String = "y:bpm:$bpm"
        override val displayTitle: String = "FM ${bpm} BPM"
        override val paramTag: String = "${bpm} BPM"
    }

    data class WyDailyStyle(val tag: WyDailyStyleTag) : FmFetchSpec {
        override val source: FmSource = FmSource.Y
        override val mode: FmStreamMode = FmStreamMode.FIXED_BATCH
        override val sessionKey: String = "y:style:${tag.tagId}"
        override val displayTitle: String = "FM ${tag.tagName}"
        override val paramTag: String = tag.tagName
    }

    data class KgScene(val scene: KgConceptScene) : FmFetchSpec {
        override val source: FmSource = FmSource.K
        override val mode: FmStreamMode = FmStreamMode.BATCH_REFILL
        override val sessionKey: String = "k:scene:${scene.tagId}"
        override val displayTitle: String = "FM ${scene.name}"
        override val paramTag: String = scene.name
    }

    data class KgStation(val station: KgFmStation) : FmFetchSpec {
        override val source: FmSource = FmSource.K
        override val mode: FmStreamMode = FmStreamMode.BATCH_REFILL
        override val sessionKey: String = "k:station:${station.fmId}:${station.fmType}"
        override val displayTitle: String = station.name
        override val paramTag: String = station.name
    }

    data class QqSimilar(val seedSong: SongInfo) : FmFetchSpec {
        override val source: FmSource = FmSource.Q
        override val mode: FmStreamMode = FmStreamMode.SIMILAR_SNOWBALL
        override val sessionKey: String = "q:similar:${seedSong.id}"
        override val displayTitle: String = "相似 · ${seedSong.artist.ifBlank { seedSong.name }}"
        override val paramTag: String = seedSong.name
    }

    fun toDescriptor(): FmSessionDescriptor = FmSessionDescriptor(
        sessionKey = sessionKey,
        source = source,
        mode = mode,
        title = displayTitle,
        paramTag = paramTag,
    )
}
