package cn.partialy.pm.audioeffect

import android.content.Context
import android.util.Log
import cn.partialy.pm.audioeffect.migration.AudioEffectsMigrationV2
import cn.partialy.pm.audioeffect.model.*
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*

object AudioEffectsPrefs {
    private const val PREFS_NAME = "audio_effects_settings"
    private const val KEY_STATE = "state"
    private const val KEY_V2 = "state_v2"
    private const val KEY_MARKER = "migration_version"
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    data class Loaded(val state: AudioEffectsStateV2, val writable: Boolean, val needsSave: Boolean,
        val backupV2: String? = null, val backupV1: String? = null)

    fun readV2(context: Context): Loaded {
        val p = prefs(context)
        return decodeV2(p.getString(KEY_V2,null),p.getString(KEY_STATE,null),p.getInt(KEY_MARKER,0))
    }
    internal fun decodeV2(raw: String?, legacy: String?, marker: Int): Loaded {
        if(marker > 2) return Loaded(AudioEffectsStateV2(),false,false)
        if(raw != null) {
            val schemas = runCatching {
                val root = json.parseToJsonElement(raw).jsonObject
                buildList {
                    add(root["config"]?.jsonObject?.get("schemaVersion")?.jsonPrimitive?.intOrNull)
                    add(root["manualConfig"]?.jsonObject?.get("schemaVersion")?.jsonPrimitive?.intOrNull)
                    root["customPresets"]?.jsonArray?.forEach { preset ->
                        add(preset.jsonObject["config"]?.jsonObject?.get("schemaVersion")?.jsonPrimitive?.intOrNull)
                    }
                }
            }.getOrNull()
            if(schemas?.any { it != null && it != 2 } == true) return Loaded(AudioEffectsStateV2(),false,false)
            val parsed = runCatching {
                require(json.parseToJsonElement(raw).jsonObject["config"] is JsonObject)
                DspConfigNormalizer.normalizeState(json.decodeFromString<AudioEffectsStateV2>(raw))
            }.getOrNull()
            if(parsed != null) return Loaded(parsed,true,marker != 2)
        }
        val old = legacy?.let { runCatching { json.decodeFromString<AudioEffectState>(it).normalized() }.getOrNull() }
        return Loaded(AudioEffectsMigrationV2.fromLegacy(old ?: AudioEffectState()),true,true,
            raw,legacy.takeIf { old == null })
    }
    /** 单写入线程提交；保留旧版 JSON 和首个损坏备份。 */
    fun saveV2(context: Context, state: AudioEffectsStateV2, loaded: Loaded): Boolean {
        if(!loaded.writable) return false
        val p = prefs(context)
        val edit = p.edit().putString(KEY_V2,json.encodeToString(state)).putInt(KEY_MARKER,2)
        if(loaded.backupV2 != null && !p.contains("state_v2_corrupt_backup"))
            edit.putString("state_v2_corrupt_backup",loaded.backupV2)
        if(loaded.backupV1 != null && !p.contains("state_corrupt_backup"))
            edit.putString("state_corrupt_backup",loaded.backupV1)
        return edit.commit().also { if(!it) Log.w("AudioEffectsPrefs","DSP V2 state commit failed") }
    }
    internal fun encodeState(state: AudioEffectState): String = json.encodeToString(state.normalized())
    internal fun decodeState(raw: String): AudioEffectState =
        runCatching { json.decodeFromString<AudioEffectState>(raw).normalized() }.getOrDefault(AudioEffectState())

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(PREFS_NAME,Context.MODE_PRIVATE)
}
