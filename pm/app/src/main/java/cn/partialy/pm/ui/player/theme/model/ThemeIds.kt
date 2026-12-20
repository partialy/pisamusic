package cn.partialy.pm.ui.player.theme.model

/**
 * 播放器外观模式（与全局 SettingsPrefs.LayoutMode 完全独立，支持 2x2 自由组合）。
 */
enum class PlayerThemeMode(val id: String) {
    CLASSIC("classic"),
    REFRESHED("refreshed"),
    ;

    companion object {
        fun fromId(raw: String?): PlayerThemeMode =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: CLASSIC
    }
}

/**
 * 经典播放页背景子模式。
 */
enum class ClassicBackgroundStyle(val id: String) {
    COVER_FLOW("cover-flow"),
    COVER_BLUR("cover-blur"),
    BLACK("black"),
    ;

    companion object {
        fun fromId(raw: String?): ClassicBackgroundStyle =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: COVER_FLOW
    }
}

/**
 * 主题可组合五大槽位。
 */
enum class ThemeSlot(val id: String) {
    BACKGROUND("background"),
    PARTICLES("particles"),
    COVER_STAGE("coverStage"),
    PROGRESS("progress"),
    BUTTONS("buttons"),
}

/**
 * 封面舞台形态：仅 CLASSIC_DISC 允许开启首页迷你播放器封面联动。
 */
enum class CoverStageType(val id: String) {
    CLASSIC_DISC("classic-disc"),
    VINYL_PLAYER("vinyl-player"),
    ;

    val allowsCoverLinkage: Boolean
        get() = this == CLASSIC_DISC

    companion object {
        fun fromId(raw: String?): CoverStageType =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: CLASSIC_DISC
    }
}

/**
 * 黑胶唱片机可选透明装饰框 ID。
 */
enum class VinylFrameId(val id: String) {
    NONE("none"),
    WATER_RING("water-ring"),
    ICE_CRYSTAL("ice-crystal"),
    GOLD_RING("gold-ring"),
    ;

    companion object {
        fun fromId(raw: String?): VinylFrameId =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: NONE
    }
}

/**
 * 通用声明式粒子预设 ID。
 */
enum class ParticlePresetId(val id: String) {
    NONE("none"),
    BUBBLES("bubbles"),
    SNOW("snow"),
    LEAVES("leaves"),
    RAIN("rain"),
    STARDUST("stardust"),
    ;

    companion object {
        fun fromId(raw: String?): ParticlePresetId =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: NONE
    }
}

/**
 * 播放页按钮自绘底壳材质。
 */
enum class ButtonShellStyle(val id: String) {
    NONE("none"),
    LIQUID("liquid"),
    FROSTED("frosted"),
    FROZEN("frozen"),
    ;

    companion object {
        fun fromId(raw: String?): ButtonShellStyle =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: NONE
    }
}

/**
 * 按钮底壳应用范围。
 */
enum class ButtonShellScope(val id: String) {
    ALL("all"),
    LOWER("lower"),
    CONTROLS("controls"),
    ;

    companion object {
        fun fromId(raw: String?): ButtonShellScope =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: LOWER
    }
}

/**
 * 内置按钮 SVG 图标套系 ID。
 */
enum class ButtonIconPackId(val id: String) {
    PM("pm"),
    BUBBLE("bubble"),
    FROST("frost"),
    ;

    companion object {
        fun fromId(raw: String?): ButtonIconPackId =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: PM
    }
}

/**
 * 帧率档位（背景 / 进度条独立分频）。
 */
enum class FpsTier(
    val id: String,
    val backgroundFps: Int,
    val progressFps: Int,
) {
    ECO("eco", 15, 30),
    BALANCED("balanced", 30, 60),
    SMOOTH("smooth", 60, 120),
    ;

    companion object {
        fun fromId(raw: String?): FpsTier =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: BALANCED
    }
}

/**
 * 协议预留的页面表面明暗基调（V1 固定暗色，预留给 V1.5 浅色反色主题）。
 */
enum class SurfaceTone(val id: String) {
    DARK("dark"),
    LIGHT("light"),
    ;

    companion object {
        fun fromId(raw: String?): SurfaceTone =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: DARK
    }
}

/**
 * 主题来源类型。
 */
enum class ThemeSource(val id: String) {
    BUILTIN("builtin"),
    REMOTE("remote"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromId(raw: String?): ThemeSource =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: BUILTIN
    }
}

/**
 * 播放器主题引擎全局稳定 ID 与受信任 rendererId 常量表。
 */
object ThemeIds {
    const val ENGINE_VERSION = 1
    const val PROFILE_SCHEMA_VERSION = 1
    const val THEME_SCHEMA_VERSION = 1

    const val CUSTOM_PREFIX = "custom:"

    // 内置标杆主题
    const val THEME_WINTER_SNOW = "winter-snow"
    const val THEME_SPARKLING_WATER = "sparkling-water"
    const val THEME_PLANET = "planet"
    const val THEME_RAINY_SEA = "rainy-sea"

    val BUILTIN_THEME_ORDER: List<String> = listOf(
        THEME_WINTER_SNOW,
        THEME_SPARKLING_WATER,
        THEME_PLANET,
        THEME_RAINY_SEA,
    )

    // 受信任背景 rendererId
    const val BG_CLASSIC = "classic"
    const val BG_FLOWING = "flowing"
    const val BG_BLUR = "blur"
    const val BG_BLACK = "black"
    const val BG_GRADIENT = "gradient"
    const val BG_IMAGE = "image"
    const val BG_CUSTOM_PHOTO = "custom-photo"
    const val BG_UNDERWATER = "underwater"
    const val BG_COSMIC = "cosmic"
    const val BG_WINTER = "winter"
    const val BG_RAINY_SEA = "rainy-sea"

    val TRUSTED_BACKGROUND_RENDERERS: Set<String> = setOf(
        BG_CLASSIC,
        BG_FLOWING,
        BG_BLUR,
        BG_BLACK,
        BG_GRADIENT,
        BG_IMAGE,
        BG_CUSTOM_PHOTO,
        BG_UNDERWATER,
        BG_COSMIC,
        BG_WINTER,
        BG_RAINY_SEA,
    )

    // 受信任进度条 rendererId
    const val PROGRESS_CLASSIC = "classic"
    const val PROGRESS_STYLIZED = "stylized"
    const val PROGRESS_WATER = "water"
    const val PROGRESS_PLANET = "planet"
    const val PROGRESS_WINTER = "winter"

    val TRUSTED_PROGRESS_RENDERERS: Set<String> = setOf(
        PROGRESS_CLASSIC,
        PROGRESS_STYLIZED,
        PROGRESS_WATER,
        PROGRESS_PLANET,
        PROGRESS_WINTER,
    )

    // 12 种星球进度条光点形态
    const val SHAPE_MOON_FULL = "moon-full"
    const val SHAPE_MOON_CRESCENT = "moon-crescent"
    const val SHAPE_STAR_CHUBBY = "star-chubby"
    const val SHAPE_SUN = "sun"
    const val SHAPE_MERCURY = "planet-mercury"
    const val SHAPE_VENUS = "planet-venus"
    const val SHAPE_EARTH = "planet-earth"
    const val SHAPE_MARS = "planet-mars"
    const val SHAPE_JUPITER = "planet-jupiter"
    const val SHAPE_SATURN = "planet-saturn"
    const val SHAPE_URANUS = "planet-uranus"
    const val SHAPE_NEPTUNE = "planet-neptune"

    val PLANET_SHAPES: Set<String> = setOf(
        SHAPE_MOON_FULL,
        SHAPE_MOON_CRESCENT,
        SHAPE_STAR_CHUBBY,
        SHAPE_SUN,
        SHAPE_MERCURY,
        SHAPE_VENUS,
        SHAPE_EARTH,
        SHAPE_MARS,
        SHAPE_JUPITER,
        SHAPE_SATURN,
        SHAPE_URANUS,
        SHAPE_NEPTUNE,
    )

    // 按钮语义槽位名（与 theme.json iconAssets 对齐）
    const val SLOT_COLLAPSE = "collapse"
    const val SLOT_ROTATE = "rotate"
    const val SLOT_SHARE = "share"
    const val SLOT_LOVE = "love"
    const val SLOT_LOVE_ACTIVE = "loveActive"
    const val SLOT_EQ = "eq"
    const val SLOT_QUALITY = "quality"
    const val SLOT_COMMENT = "comment"
    const val SLOT_LISTEN_TOGETHER = "listenTogether"
    const val SLOT_MORE = "more"
    const val SLOT_REPEAT = "repeat"
    const val SLOT_PREV = "prev"
    const val SLOT_PLAY = "play"
    const val SLOT_PAUSE = "pause"
    const val SLOT_NEXT = "next"
    const val SLOT_QUEUE = "queue"

    fun isCustomThemeId(themeId: String?): Boolean =
        themeId != null && themeId.startsWith(CUSTOM_PREFIX) && themeId.length > CUSTOM_PREFIX.length

    fun normalizeBackgroundRendererId(raw: String?): String {
        val candidate = raw?.trim()?.lowercase() ?: return BG_WINTER
        return when (candidate) {
            "cover-flow" -> BG_FLOWING
            "cover-blur" -> BG_BLUR
            in TRUSTED_BACKGROUND_RENDERERS -> candidate
            else -> BG_WINTER
        }
    }

    fun normalizeProgressRendererId(raw: String?): String {
        val candidate = raw?.trim()?.lowercase() ?: return PROGRESS_CLASSIC
        return if (candidate in TRUSTED_PROGRESS_RENDERERS) candidate else PROGRESS_CLASSIC
    }

    fun normalizePlanetShape(raw: String?): String {
        val candidate = raw?.trim()?.lowercase() ?: return SHAPE_SATURN
        return when (candidate) {
            "saturn" -> SHAPE_SATURN
            "earth" -> SHAPE_EARTH
            "full-moon" -> SHAPE_MOON_FULL
            "crescent" -> SHAPE_MOON_CRESCENT
            "star" -> SHAPE_STAR_CHUBBY
            "mercury" -> SHAPE_MERCURY
            "venus" -> SHAPE_VENUS
            "mars" -> SHAPE_MARS
            "jupiter" -> SHAPE_JUPITER
            "uranus" -> SHAPE_URANUS
            "neptune" -> SHAPE_NEPTUNE
            in PLANET_SHAPES -> candidate
            else -> SHAPE_SATURN
        }
    }
}
