package cn.partialy.pm.ui.roam.skin

import android.graphics.Color
import android.graphics.RectF
import cn.partialy.pm.utils.localdata.AppConfigStore
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
enum class TurntableFxPreset {
    AUTO,
    STARDUST,
    NEON_RING,
    BOTH,
    NONE,
}

@Serializable
enum class TurntableChassisMode {
    PROCEDURAL_OPAQUE,
    PROCEDURAL_GLASS,
    OPTIONAL_WEBP_EXT,
}

@Serializable
enum class TurntableHardwareStyle {
    TITANIUM,
    BRASS,
    SILVER,
}

@Serializable
enum class StrobeColorMode {
    FIXED,
    FOLLOW_COVER,
}

/**
 * 基于逻辑画布 `344×292` 的归一化锚点规范（与 `turntable-skin-workbench.html` Single Source of Truth 对齐）。
 */
@Serializable
data class TurntableAnchorSpec(
    val plinthLeft: Float = 16f / LOGICAL_WIDTH,
    val plinthTop: Float = 14f / LOGICAL_HEIGHT,
    val plinthWidth: Float = 312f / LOGICAL_WIDTH,
    val plinthHeight: Float = 256f / LOGICAL_HEIGHT,
    val plinthCornerNorm: Float = 24f / LOGICAL_HEIGHT,
    val platterCx: Float = 146f / LOGICAL_WIDTH,
    val platterCy: Float = 142f / LOGICAL_HEIGHT,
    val vinylRadiusNorm: Float = 108f / LOGICAL_HEIGHT,
    val strobeOuterRadiusNorm: Float = 113.2f / LOGICAL_HEIGHT,
    val wellRadiusNorm: Float = 116f / LOGICAL_HEIGHT,
    val pivotX: Float = 286f / LOGICAL_WIDTH,
    val pivotY: Float = 66f / LOGICAL_HEIGHT,
    val pivotBaseRadiusNorm: Float = 23f / LOGICAL_HEIGHT,
    val cueLeverX: Float = 267f / LOGICAL_WIDTH,
    val cueLeverY: Float = 81f / LOGICAL_HEIGHT,
    val antiSkateX: Float = 306f / LOGICAL_WIDTH,
    val antiSkateY: Float = 97f / LOGICAL_HEIGHT,
    val antiSkateRadiusNorm: Float = 10.5f / LOGICAL_HEIGHT,
    val strobeLampX: Float = 46f / LOGICAL_WIDTH,
    val strobeLampY: Float = 222f / LOGICAL_HEIGHT,
    val strobeEmitterX: Float = 54f / LOGICAL_WIDTH,
    val strobeEmitterY: Float = 215f / LOGICAL_HEIGHT,
    val quartzLedX: Float = 274f / LOGICAL_WIDTH,
    val quartzLedY: Float = 208f / LOGICAL_HEIGHT,
    val stylusDropX: Float = 184.4f / LOGICAL_WIDTH,
    val stylusDropY: Float = 218.2f / LOGICAL_HEIGHT,
) {
    fun resolvePlinthRect(width: Float, height: Float, out: RectF = RectF()): RectF {
        val left = plinthLeft * width
        val top = plinthTop * height
        out.set(left, top, left + plinthWidth * width, top + plinthHeight * height)
        return out
    }

    fun shortEdge(width: Float, height: Float): Float = minOf(width, height)

    companion object {
        const val LOGICAL_WIDTH = 344f
        const val LOGICAL_HEIGHT = 292f
        val DEFAULT = TurntableAnchorSpec()
    }
}

@Serializable
data class TurntableHardwarePalette(
    val armBaseColor: Int,
    val armHighlightColor: Int,
    val counterweightAccent: Int,
    val strobeColorMode: StrobeColorMode,
    val strobeColor: Int,
    val quartzLedColor: Int,
    val vinylSheenTint: Int,
    val engravedTextColor: Int = Color.argb(218, 214, 226, 240),
    val engravedShadowColor: Int = Color.argb(205, 5, 7, 11),
)

/**
 * 不可变唱机皮肤规格（保留可选 [plinthAsset] 供未来 3D 烘焙或限定贴图皮肤扩展，V1 全为 null）。
 */
@Serializable
data class TurntableSkinSpec(
    val id: String,
    val name: String,
    val chassisMode: TurntableChassisMode,
    val plinthAsset: String? = null,
    val hardwareStyle: TurntableHardwareStyle,
    val showScrews: Boolean,
    val swatchStartColor: Int,
    val swatchEndColor: Int,
    val rimTopColor: Int,
    val rimMidColor: Int,
    val rimBottomColor: Int,
    val defaultFx: TurntableFxPreset,
    val anchors: TurntableAnchorSpec = TurntableAnchorSpec.DEFAULT,
    val palette: TurntableHardwarePalette,
)

object BuiltinTurntableSkins {
    const val ID_OBSIDIAN = "obsidian"
    const val ID_WALNUT_HIFI = "walnut_hifi"
    const val ID_CLEAR_ACRYLIC = "clear_acrylic"
    const val ID_MIDNIGHT_NEON = "midnight_neon"

    val OBSIDIAN = TurntableSkinSpec(
        id = ID_OBSIDIAN,
        name = "黑曜石",
        chassisMode = TurntableChassisMode.PROCEDURAL_OPAQUE,
        plinthAsset = null,
        hardwareStyle = TurntableHardwareStyle.TITANIUM,
        showScrews = true,
        swatchStartColor = Color.parseColor("#2D3340"),
        swatchEndColor = Color.parseColor("#10131B"),
        rimTopColor = Color.argb(87, 255, 255, 255),
        rimMidColor = Color.argb(15, 255, 255, 255),
        rimBottomColor = Color.argb(153, 0, 0, 0),
        defaultFx = TurntableFxPreset.STARDUST,
        palette = TurntableHardwarePalette(
            armBaseColor = Color.parseColor("#475569"),
            armHighlightColor = Color.parseColor("#E2E8F0"),
            counterweightAccent = Color.parseColor("#CBD5E1"),
            strobeColorMode = StrobeColorMode.FIXED,
            strobeColor = Color.parseColor("#FF3A5A"),
            quartzLedColor = Color.parseColor("#34D399"),
            vinylSheenTint = Color.parseColor("#DCEEFF"),
            engravedTextColor = Color.argb(220, 214, 226, 240),
            engravedShadowColor = Color.argb(210, 4, 6, 10),
        ),
    )

    val WALNUT_HIFI = TurntableSkinSpec(
        id = ID_WALNUT_HIFI,
        name = "胡桃木 Hi-Fi",
        chassisMode = TurntableChassisMode.PROCEDURAL_OPAQUE,
        plinthAsset = null,
        hardwareStyle = TurntableHardwareStyle.BRASS,
        showScrews = true,
        swatchStartColor = Color.parseColor("#5E3922"),
        swatchEndColor = Color.parseColor("#241308"),
        rimTopColor = Color.argb(122, 255, 224, 178),
        rimMidColor = Color.argb(20, 255, 210, 150),
        rimBottomColor = Color.argb(153, 0, 0, 0),
        defaultFx = TurntableFxPreset.STARDUST,
        palette = TurntableHardwarePalette(
            armBaseColor = Color.parseColor("#7A5A2B"),
            armHighlightColor = Color.parseColor("#F5DCA8"),
            counterweightAccent = Color.parseColor("#F4DAA6"),
            strobeColorMode = StrobeColorMode.FIXED,
            strobeColor = Color.parseColor("#FFA526"),
            quartzLedColor = Color.parseColor("#FBBF24"),
            vinylSheenTint = Color.parseColor("#FFF1D6"),
            engravedTextColor = Color.argb(232, 246, 214, 152),
            engravedShadowColor = Color.argb(220, 18, 7, 2),
        ),
    )

    val CLEAR_ACRYLIC = TurntableSkinSpec(
        id = ID_CLEAR_ACRYLIC,
        name = "透明亚克力",
        chassisMode = TurntableChassisMode.PROCEDURAL_GLASS,
        plinthAsset = null,
        hardwareStyle = TurntableHardwareStyle.SILVER,
        showScrews = false,
        swatchStartColor = Color.argb(107, 255, 255, 255),
        swatchEndColor = Color.argb(46, 148, 187, 233),
        rimTopColor = Color.argb(191, 255, 255, 255),
        rimMidColor = Color.argb(56, 255, 255, 255),
        rimBottomColor = Color.argb(97, 255, 255, 255),
        defaultFx = TurntableFxPreset.STARDUST,
        palette = TurntableHardwarePalette(
            armBaseColor = Color.parseColor("#64748B"),
            armHighlightColor = Color.parseColor("#F8FAFC"),
            counterweightAccent = Color.parseColor("#E2E8F0"),
            strobeColorMode = StrobeColorMode.FIXED,
            strobeColor = Color.parseColor("#38BDF8"),
            quartzLedColor = Color.parseColor("#38BDF8"),
            vinylSheenTint = Color.parseColor("#E0F2FE"),
            engravedTextColor = Color.argb(242, 244, 249, 255),
            engravedShadowColor = Color.argb(190, 8, 14, 28),
        ),
    )

    val MIDNIGHT_NEON = TurntableSkinSpec(
        id = ID_MIDNIGHT_NEON,
        name = "午夜霓虹",
        chassisMode = TurntableChassisMode.PROCEDURAL_OPAQUE,
        plinthAsset = null,
        hardwareStyle = TurntableHardwareStyle.TITANIUM,
        showScrews = true,
        swatchStartColor = Color.parseColor("#2B4C8C"),
        swatchEndColor = Color.parseColor("#070812"),
        rimTopColor = Color.argb(87, 165, 195, 255),
        rimMidColor = Color.argb(20, 130, 160, 255),
        rimBottomColor = Color.argb(158, 0, 0, 0),
        defaultFx = TurntableFxPreset.BOTH,
        palette = TurntableHardwarePalette(
            armBaseColor = Color.parseColor("#3B4256"),
            armHighlightColor = Color.parseColor("#CBD5E1"),
            counterweightAccent = Color.parseColor("#94A3B8"),
            strobeColorMode = StrobeColorMode.FOLLOW_COVER,
            strobeColor = Color.parseColor("#38BDF8"),
            quartzLedColor = Color.parseColor("#38BDF8"),
            vinylSheenTint = Color.parseColor("#C4B5FD"),
            engravedTextColor = Color.argb(232, 165, 216, 255),
            engravedShadowColor = Color.argb(215, 4, 6, 18),
        ),
    )

    val ALL_SKINS: List<TurntableSkinSpec> = listOf(
        OBSIDIAN,
        WALNUT_HIFI,
        CLEAR_ACRYLIC,
        MIDNIGHT_NEON,
    )

    val ALL_IDS: Set<String> = linkedSetOf(
        ID_OBSIDIAN,
        ID_WALNUT_HIFI,
        ID_CLEAR_ACRYLIC,
        ID_MIDNIGHT_NEON,
    )

    fun normalizeSkinId(raw: String?): String {
        val candidate = raw?.trim().orEmpty()
        return if (candidate in ALL_IDS) candidate else ID_OBSIDIAN
    }

    fun byId(id: String?): TurntableSkinSpec {
        val normalized = normalizeSkinId(id)
        return ALL_SKINS.firstOrNull { it.id == normalized } ?: OBSIDIAN
    }
}

/**
 * 随听唱机大屏歌词位置偏好。
 */
enum class RoamLyricPosition {
    TOP,
    BOTTOM,
}

/**
 * 随听唱机皮肤与氛围配置持久化（复用现有 AppConfigStore，零新增数据库表）。
 */
class RoamTurntablePrefsRepository(
    private val store: AppConfigStore,
) {
    fun readSkinId(): String {
        val raw = store.read(KEY_SKIN_ID)?.valueJson?.let(::decodeString)
        return BuiltinTurntableSkins.normalizeSkinId(raw)
    }

    fun writeSkinId(skinId: String): String {
        val normalized = BuiltinTurntableSkins.normalizeSkinId(skinId)
        store.write(
            key = KEY_SKIN_ID,
            valueJson = json.encodeToString(normalized),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
        return normalized
    }

    fun readFxPreset(): TurntableFxPreset {
        val raw = store.read(KEY_FX_PRESET)?.valueJson?.let(::decodeString) ?: return TurntableFxPreset.AUTO
        return TurntableFxPreset.entries.firstOrNull { it.name == raw } ?: TurntableFxPreset.AUTO
    }

    fun writeFxPreset(preset: TurntableFxPreset): TurntableFxPreset {
        store.write(
            key = KEY_FX_PRESET,
            valueJson = json.encodeToString(preset.name),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
        return preset
    }

    fun readAmbientLightEnabled(): Boolean {
        val raw = store.read(KEY_AMBIENT_LIGHT)?.valueJson ?: return false
        return decodeBoolean(raw, defaultValue = false)
    }

    fun writeAmbientLightEnabled(enabled: Boolean): Boolean {
        store.write(
            key = KEY_AMBIENT_LIGHT,
            valueJson = json.encodeToString(enabled),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
        return enabled
    }

    fun readVinylTranslucentEnabled(): Boolean {
        val raw = store.read(KEY_VINYL_TRANSLUCENT)?.valueJson ?: return true
        return decodeBoolean(raw, defaultValue = true)
    }

    fun writeVinylTranslucentEnabled(enabled: Boolean): Boolean {
        store.write(
            key = KEY_VINYL_TRANSLUCENT,
            valueJson = json.encodeToString(enabled),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
        return enabled
    }

    fun readLyricPosition(): RoamLyricPosition {
        val raw = store.read(KEY_LYRIC_POSITION)?.valueJson?.let(::decodeString)
            ?: return RoamLyricPosition.BOTTOM
        return RoamLyricPosition.entries.firstOrNull { it.name == raw } ?: RoamLyricPosition.BOTTOM
    }

    fun writeLyricPosition(position: RoamLyricPosition): RoamLyricPosition {
        store.write(
            key = KEY_LYRIC_POSITION,
            valueJson = json.encodeToString(position.name),
            namespace = NAMESPACE,
            schemaVersion = 1,
        )
        return position
    }

    private fun decodeBoolean(valueJson: String, defaultValue: Boolean): Boolean =
        runCatching { json.decodeFromString<Boolean>(valueJson) }
            .getOrElse {
                when (valueJson.trim().trim('"').lowercase()) {
                    "true" -> true
                    "false" -> false
                    else -> defaultValue
                }
            }

    private fun decodeString(valueJson: String): String? =
        runCatching { json.decodeFromString<String>(valueJson) }
            .getOrElse { valueJson.trim().trim('"').takeIf(String::isNotBlank) }

    companion object {
        const val NAMESPACE = "roam_turntable"
        const val KEY_SKIN_ID = "roam_turntable.skin_id"
        const val KEY_FX_PRESET = "roam_turntable.fx_preset"
        const val KEY_AMBIENT_LIGHT = "roam_turntable.ambient_light"
        const val KEY_VINYL_TRANSLUCENT = "roam_turntable.vinyl_translucent"
        const val KEY_LYRIC_POSITION = "roam_turntable.lyric_position"

        private val json = Json { ignoreUnknownKeys = true }
    }
}
