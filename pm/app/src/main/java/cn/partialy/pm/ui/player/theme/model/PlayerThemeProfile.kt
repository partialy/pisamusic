package cn.partialy.pm.ui.player.theme.model

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * 经典播放页持久化配置。
 */
@Serializable
data class ClassicThemeConfig(
    val background: String = ClassicBackgroundStyle.COVER_FLOW.id,
) {
    val backgroundStyle: ClassicBackgroundStyle
        get() = ClassicBackgroundStyle.fromId(background)

    fun normalized(): ClassicThemeConfig = copy(
        background = ClassicBackgroundStyle.fromId(background).id,
    )
}

/**
 * 针对某个内置或在线主题的预设与参数覆盖。
 */
@Serializable
data class ThemeOverride(
    val presetId: String? = null,
    val parameters: Map<String, ThemeParamValue> = emptyMap(),
) {
    fun normalized(): ThemeOverride = copy(
        presetId = presetId?.trim()?.takeIf { it.isNotEmpty() },
        parameters = parameters.filterKeys { it.isNotBlank() },
    )
}

/**
 * 焕新播放页持久化配置（独立保存，切回经典时不丢失）。
 */
@Serializable
data class RefreshedThemeConfig(
    val selectedThemeId: String = ThemeIds.THEME_WINTER_SNOW,
    val themeOverrides: Map<String, ThemeOverride> = emptyMap(),
) {
    fun normalized(): RefreshedThemeConfig = copy(
        selectedThemeId = selectedThemeId.trim().ifEmpty { ThemeIds.THEME_WINTER_SNOW },
        themeOverrides = themeOverrides
            .filterKeys { it.isNotBlank() }
            .mapValues { (_, v) -> v.normalized() },
    )
}

/**
 * 用户保存的一套个人自定义搭配（id 统一以 custom: 开头）。
 */
@Serializable
data class CustomThemeEntry(
    val id: String,
    val name: String,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val config: PlayerThemeConfigSpec = PlayerThemeConfigSpec(),
) {
    fun normalized(): CustomThemeEntry {
        val cleanId = id.trim().let { raw ->
            if (raw.startsWith(ThemeIds.CUSTOM_PREFIX)) raw else "${ThemeIds.CUSTOM_PREFIX}$raw"
        }
        val safeCreated = createdAt.coerceAtLeast(0L)
        val safeUpdated = updatedAt.coerceAtLeast(safeCreated)
        return copy(
            id = cleanId,
            name = name.trim().take(MAX_NAME_LENGTH).ifEmpty { DEFAULT_CUSTOM_NAME },
            createdAt = safeCreated,
            updatedAt = safeUpdated,
            config = config.normalized(),
        )
    }

    companion object {
        const val MAX_NAME_LENGTH = 24
        const val DEFAULT_CUSTOM_NAME = "自定义搭配"
    }
}

/**
 * 主题引擎帧率与动效性能配置。
 */
@Serializable
data class ThemePerformanceConfig(
    val fpsTier: String = FpsTier.BALANCED.id,
    val backgroundFps: Int = FpsTier.BALANCED.backgroundFps,
    val progressFps: Int = FpsTier.BALANCED.progressFps,
    val reduceMotion: Boolean = false,
) {
    val tier: FpsTier
        get() = FpsTier.fromId(fpsTier)

    fun normalized(): ThemePerformanceConfig {
        val resolvedTier = FpsTier.fromId(fpsTier)
        val safeBgFps = backgroundFps.takeIf { it in ALLOWED_BG_FPS } ?: resolvedTier.backgroundFps
        val safePgFps = progressFps.takeIf { it in ALLOWED_PROGRESS_FPS } ?: resolvedTier.progressFps
        return copy(
            fpsTier = resolvedTier.id,
            backgroundFps = safeBgFps,
            progressFps = safePgFps,
        )
    }

    companion object {
        private val ALLOWED_BG_FPS = setOf(15, 30, 60)
        private val ALLOWED_PROGRESS_FPS = setOf(30, 60, 120)

        fun fromTier(tier: FpsTier, reduceMotion: Boolean = false): ThemePerformanceConfig =
            ThemePerformanceConfig(
                fpsTier = tier.id,
                backgroundFps = tier.backgroundFps,
                progressFps = tier.progressFps,
                reduceMotion = reduceMotion,
            )
    }
}

/**
 * 播放器主题引擎持久化总模型（存入 AppConfigStore: namespace="player.theme", key="player.theme.profile"）。
 */
@Serializable
data class PlayerThemeProfile(
    val schemaVersion: Int = ThemeIds.PROFILE_SCHEMA_VERSION,
    val mode: String = PlayerThemeMode.REFRESHED.id,
    val classic: ClassicThemeConfig = ClassicThemeConfig(),
    val refreshed: RefreshedThemeConfig = RefreshedThemeConfig(),
    val customThemes: List<CustomThemeEntry> = emptyList(),
    val performance: ThemePerformanceConfig = ThemePerformanceConfig(),
) {
    val themeMode: PlayerThemeMode
        get() = PlayerThemeMode.fromId(mode)

    fun normalized(): PlayerThemeProfile {
        val seenIds = hashSetOf<String>()
        val dedupCustom = customThemes
            .asSequence()
            .filter { it.id.trim().removePrefix(ThemeIds.CUSTOM_PREFIX).isNotEmpty() }
            .map { it.normalized() }
            .filter { seenIds.add(it.id) }
            .toList()
        return copy(
            schemaVersion = ThemeIds.PROFILE_SCHEMA_VERSION,
            mode = PlayerThemeMode.fromId(mode).id,
            classic = classic.normalized(),
            refreshed = refreshed.normalized(),
            customThemes = dedupCustom,
            performance = performance.normalized(),
        )
    }

    fun toJson(): String = serializerJson.encodeToString(normalized())

    companion object {
        val DEFAULT = PlayerThemeProfile()

        private val serializerJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            coerceInputValues = true
        }

        fun fromLegacyDynamicBackground(dynamicEnabled: Boolean): PlayerThemeProfile =
            PlayerThemeProfile(
                schemaVersion = ThemeIds.PROFILE_SCHEMA_VERSION,
                mode = PlayerThemeMode.REFRESHED.id,
                classic = ClassicThemeConfig(
                    background = if (dynamicEnabled) {
                        ClassicBackgroundStyle.COVER_FLOW.id
                    } else {
                        ClassicBackgroundStyle.COVER_BLUR.id
                    },
                ),
            )

        /**
         * 逐字段容错反序列化：任意单项损坏仅回退该字段，整段损坏安全回退经典 cover-flow。
         */
        fun fromJson(raw: String?): PlayerThemeProfile {
            if (raw == null) return DEFAULT
            if (raw.isBlank()) return PlayerThemeProfile(mode = PlayerThemeMode.CLASSIC.id)
            val root = runCatching {
                serializerJson.parseToJsonElement(raw) as? JsonObject
            }.getOrNull() ?: return PlayerThemeProfile(mode = PlayerThemeMode.CLASSIC.id)

            val mode = root.optString("mode") ?: PlayerThemeMode.CLASSIC.id
            val classicObj = root["classic"] as? JsonObject
            val classic = ClassicThemeConfig(
                background = classicObj?.optString("background") ?: ClassicBackgroundStyle.COVER_FLOW.id,
            )

            val refreshedObj = root["refreshed"] as? JsonObject
            val refreshed = parseRefreshed(refreshedObj)

            val customArray = root["customThemes"] as? JsonArray
            val customThemes = parseCustomThemes(customArray)

            val perfObj = root["performance"] as? JsonObject
            val performance = parsePerformance(perfObj)

            return PlayerThemeProfile(
                schemaVersion = root.optInt("schemaVersion") ?: ThemeIds.PROFILE_SCHEMA_VERSION,
                mode = mode,
                classic = classic,
                refreshed = refreshed,
                customThemes = customThemes,
                performance = performance,
            ).normalized()
        }

        private fun parseRefreshed(obj: JsonObject?): RefreshedThemeConfig {
            if (obj == null) return RefreshedThemeConfig()
            val selectedThemeId = obj.optString("selectedThemeId") ?: ThemeIds.THEME_WINTER_SNOW
            val overridesObj = obj["themeOverrides"] as? JsonObject
            val overrides = linkedMapOf<String, ThemeOverride>()
            overridesObj?.forEach { (themeId, element) ->
                val itemObj = element as? JsonObject ?: return@forEach
                if (themeId.isBlank()) return@forEach
                val presetId = itemObj.optString("presetId")
                val params = parseParams(itemObj["parameters"] as? JsonObject)
                overrides[themeId] = ThemeOverride(presetId = presetId, parameters = params)
            }
            return RefreshedThemeConfig(
                selectedThemeId = selectedThemeId,
                themeOverrides = overrides,
            )
        }

        private fun parseParams(obj: JsonObject?): Map<String, ThemeParamValue> {
            if (obj == null) return emptyMap()
            val result = linkedMapOf<String, ThemeParamValue>()
            obj.forEach { (k, v) ->
                if (k.isNotBlank() && v is JsonPrimitive) {
                    ThemeParamValue.fromJsonPrimitive(v)?.let { result[k] = it }
                }
            }
            return result
        }

        private fun parseCustomThemes(array: JsonArray?): List<CustomThemeEntry> {
            if (array == null) return emptyList()
            val list = mutableListOf<CustomThemeEntry>()
            for (element in array) {
                val obj = element as? JsonObject ?: continue
                val id = obj.optString("id")?.trim().orEmpty()
                if (id.removePrefix(ThemeIds.CUSTOM_PREFIX).isEmpty()) continue
                val name = obj.optString("name") ?: CustomThemeEntry.DEFAULT_CUSTOM_NAME
                val createdAt = obj.optLong("createdAt") ?: 0L
                val updatedAt = obj.optLong("updatedAt") ?: createdAt
                val config = parseConfigSpec(obj["config"] as? JsonObject)
                list += CustomThemeEntry(
                    id = id,
                    name = name,
                    createdAt = createdAt,
                    updatedAt = updatedAt,
                    config = config,
                )
            }
            return list
        }

        private fun parseConfigSpec(obj: JsonObject?): PlayerThemeConfigSpec {
            if (obj == null) return PlayerThemeConfigSpec()
            val bgObj = obj["background"] as? JsonObject
            val ptObj = obj["particles"] as? JsonObject
            val cvObj = obj["coverStage"] as? JsonObject
            val pgObj = obj["progress"] as? JsonObject
            val btObj = obj["buttons"] as? JsonObject

            val bgColors = (bgObj?.get("colors") as? JsonArray)
                ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }
                .orEmpty()
            val bg = ThemeBackgroundSpec(
                rendererId = bgObj?.optString("rendererId") ?: ThemeIds.BG_WINTER,
                colors = bgColors,
                cosmicColors = (bgObj?.get("cosmicColors") as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
                imageAsset = bgObj?.optString("imageAsset"),
                imageUri = bgObj?.optString("imageUri"),
                scrimAlpha = bgObj?.optFloat("scrimAlpha") ?: 0.24f,
            )

            val particles = ThemeParticleSpec(
                preset = ptObj?.optString("preset") ?: ParticlePresetId.NONE.id,
                density = ptObj?.optInt("density") ?: 36,
                speed = ptObj?.optFloat("speed") ?: 1.0f,
                wind = ptObj?.optFloat("wind") ?: 0f,
                spriteAsset = ptObj?.optString("spriteAsset"),
            )

            val coverStage = ThemeCoverStageSpec(
                type = cvObj?.optString("type") ?: CoverStageType.CLASSIC_DISC.id,
                vinylFrame = cvObj?.optString("vinylFrame") ?: VinylFrameId.NONE.id,
                frameAsset = cvObj?.optString("frameAsset"),
            )

            val progress = ThemeProgressSpec(
                rendererId = pgObj?.optString("rendererId") ?: ThemeIds.PROGRESS_CLASSIC,
                planetShape = pgObj?.optString("planetShape") ?: ThemeIds.SHAPE_SATURN,
                bodyTint = pgObj?.optString("bodyTint") ?: ThemeProgressSpec.BODY_TINT_REALISTIC,
                particleColor = pgObj?.optString("particleColor") ?: "#F6D38B",
                particleSubColor = pgObj?.optString("particleSubColor") ?: "#7C9CF5",
                orbColor = pgObj?.optString("orbColor") ?: "#FFD98A",
                thumbAsset = pgObj?.optString("thumbAsset"),
                sizeDp = pgObj?.optFloat("sizeDp") ?: 11.5f,
                glow = pgObj?.optFloat("glow") ?: 1.05f,
                haloScale = pgObj?.optFloat("haloScale") ?: 1f,
                shockwave = pgObj?.optFloat("shockwave") ?: 0.70f,
            )

            val iconAssetsObj = btObj?.get("iconAssets") as? JsonObject
            val iconAssets = linkedMapOf<String, String>()
            iconAssetsObj?.forEach { (k, v) ->
                val path = (v as? JsonPrimitive)?.contentOrNull
                if (k.isNotBlank() && !path.isNullOrBlank()) {
                    iconAssets[k] = path
                }
            }
            val buttons = ThemeButtonsSpec(
                shell = btObj?.optString("shell") ?: ButtonShellStyle.NONE.id,
                scope = btObj?.optString("scope") ?: ButtonShellScope.LOWER.id,
                iconPack = btObj?.optString("iconPack") ?: ButtonIconPackId.PM.id,
                iconTint = btObj?.optString("iconTint") ?: "#FFFFFF",
                shellTint = btObj?.optString("shellTint") ?: "#BCE8FF",
                iconAssets = iconAssets,
            )

            return PlayerThemeConfigSpec(
                background = bg,
                particles = particles,
                coverStage = coverStage,
                progress = progress,
                buttons = buttons,
                surfaceTone = obj.optString("surfaceTone") ?: SurfaceTone.DARK.id,
            )
        }

        private fun parsePerformance(obj: JsonObject?): ThemePerformanceConfig {
            if (obj == null) return ThemePerformanceConfig()
            val tier = FpsTier.fromId(obj.optString("fpsTier"))
            return ThemePerformanceConfig(
                fpsTier = tier.id,
                backgroundFps = obj.optInt("backgroundFps") ?: tier.backgroundFps,
                progressFps = obj.optInt("progressFps") ?: tier.progressFps,
                reduceMotion = obj.optBoolean("reduceMotion") ?: false,
            )
        }
    }
}

private fun JsonObject.optString(key: String): String? {
    val primitive = this[key] as? JsonPrimitive ?: return null
    return if (primitive.isString) primitive.content else null
}

private fun JsonObject.optInt(key: String): Int? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

private fun JsonObject.optLong(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

private fun JsonObject.optFloat(key: String): Float? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.floatOrNull?.takeIf { it.isFinite() }

private fun JsonObject.optBoolean(key: String): Boolean? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
