package cn.partialy.pm.audioeffect

import android.content.Context
import android.util.Log
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.migration.AudioEffectsMigrationV2
import cn.partialy.pm.audioeffect.model.*
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.*
import java.util.UUID
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt

@Singleton
class AudioEffectsManager @Inject constructor(@ApplicationContext private val context: Context) {
    private val loaded = AudioEffectsPrefs.readV2(context)
    private val lock = Any()
    private val _stateV2 = MutableStateFlow(loaded.state)
    val stateV2 = _stateV2.asStateFlow()
    private val _state = MutableStateFlow(AudioEffectsMigrationV2.project(loaded.state))
    val state: StateFlow<AudioEffectState> = _state.asStateFlow()
    private val snapshot = AtomicReference(DspSnapshot(0,loaded.state.config))
    val configSource = DspConfigSource { snapshot.get() }
    private val _runtimeStatus = MutableStateFlow(DspRuntimeStatus())
    val runtimeStatus = _runtimeStatus.asStateFlow()
    private val instanceId = AtomicLong()
    private val writer = ScheduledThreadPoolExecutor(1).apply { removeOnCancelPolicy = true }
    private var pending: ScheduledFuture<*>? = null
    private var saveRevision = 0L
    private var persistedRevision = if(loaded.needsSave) -1L else 0L
    private val builtIns = AudioEffectsMigrationV2.builtIns()

    init {
        if(loaded.needsSave) flushPendingSave()
        if(!loaded.writable) Log.w("AudioEffectsManager","Unknown DSP schema; writes disabled")
        if(loaded.backupV1 != null || loaded.backupV2 != null) Log.w("AudioEffectsManager","Recovering malformed DSP config")
    }

    private fun scheduleSave(delay: Long) {
        if(!loaded.writable) return
        pending?.cancel(false)
        pending = writer.schedule({
            val data = synchronized(lock) {
                if(persistedRevision == saveRevision) null else saveRevision to _stateV2.value
            }
            if(data != null) {
                val ok = runCatching { AudioEffectsPrefs.saveV2(context,data.second,loaded) }.getOrDefault(false)
                if(ok) synchronized(lock) { persistedRevision = data.first }
            }
        },delay,TimeUnit.MILLISECONDS)
    }

    fun flushPendingSave() = synchronized(lock) { scheduleSave(0) }

    private fun change(immediate: Boolean = false, transform: (AudioEffectsStateV2) -> AudioEffectsStateV2) {
        synchronized(lock) {
            if(!loaded.writable) return
            val next = DspConfigNormalizer.normalizeState(transform(_stateV2.value))
            if(next == _stateV2.value) return
            val oldSnapshot = snapshot.get()
            if(next.config != oldSnapshot.config)
                snapshot.set(oldSnapshot.copy(revision=oldSnapshot.revision+1,config=next.config))
            _stateV2.value = next
            _state.value = AudioEffectsMigrationV2.project(next)
            saveRevision++
            scheduleSave(if(immediate) 0 else 350)
        }
    }

    fun setEnabled(enabled: Boolean) = change(true) { it.copy(config=it.config.copy(enabled=enabled)) }
    fun setAbBypass(active: Boolean) = synchronized(lock) {
        val old = snapshot.get()
        if(old.abBypass != active) snapshot.set(old.copy(revision=old.revision+1,abBypass=active))
    }

    fun selectPreset(presetId: String) = change(true) { s ->
        val config = if(presetId == AudioEffectPreset.ID_MANUAL) s.manualConfig else
            (builtIns+s.customPresets).firstOrNull { it.id == presetId }?.config ?: return@change s
        s.copy(config=config.copy(enabled=s.config.enabled),selectedPresetId=presetId)
    }

    private fun editConfig(edit: (DspConfig) -> DspConfig) = change { s ->
        val c = edit(s.config)
        if(c == s.config) s else s.copy(config=c,manualConfig=c.copy(enabled=false),selectedPresetId=AudioEffectPreset.ID_MANUAL)
    }

    fun updatePeqBand(index: Int, patch: (PeqBand) -> PeqBand) = editConfig { c ->
        if(index !in c.peq.bands.indices) c else
            c.copy(peq=c.peq.copy(bands=c.peq.bands.mapIndexed { i,b -> if(i==index) patch(b) else b }))
    }
    fun updatePeq(patch: (PeqConfig) -> PeqConfig) = editConfig { it.copy(peq=patch(it.peq)) }
    fun updateTone(patch: (ToneConfig) -> ToneConfig) = editConfig { it.copy(tone=patch(it.tone)) }
    fun updateSpatial(patch: (SpatialConfig) -> SpatialConfig) = editConfig { it.copy(spatial=patch(it.spatial)) }
    fun updateOutput(patch: (OutputConfig) -> OutputConfig) = editConfig { it.copy(output=patch(it.output)) }
    fun updateReverb(patch: (ReverbConfig) -> ReverbConfig) = editConfig { it.copy(reverb=patch(it.reverb)) }
    fun resetPeq() = updatePeq { PeqConfig() }
    fun savePeqSlot(slot: PeqSlot) = change(true) { s ->
        s.copy(peqSlots=s.peqSlots+(slot to PeqSlotValue(s.config.peq,s.config.output.preampDb)))
    }
    fun loadPeqSlot(slot: PeqSlot) = change(true) { s ->
        val v=s.peqSlots[slot] ?: return@change s
        val c=s.config.copy(peq=v.peq,output=s.config.output.copy(preampDb=v.preampDb))
        s.copy(config=c,manualConfig=c.copy(enabled=false),selectedPresetId=AudioEffectPreset.ID_MANUAL)
    }
    fun deleteCustomPreset(id: String) = change(true) { s ->
        if(s.selectedPresetId == id) s.copy(selectedPresetId=AudioEffectPreset.ID_MANUAL,
            manualConfig=s.config.copy(enabled=false),customPresets=s.customPresets.filterNot { it.id==id })
        else s.copy(customPresets=s.customPresets.filterNot { it.id==id })
    }

    fun updateEqGain(index: Int,gainDb: Int) = updatePeqBand(index) { it.copy(gainDb=gainDb.toDouble()) }
    fun updateBass(value: Int) = updateTone { it.copy(bassBoost=value.coerceIn(0,100)*10) }
    fun updateVocal(value: Int) = updateTone { it.copy(vocalClarity=value.coerceIn(0,100)*10) }
    fun updateStereoWidth(value: Int) = updateSpatial { it.copy(width=((value.coerceIn(100,180)-100)*12.5).roundToInt()) }
    fun updateCenterRetention(value: Int) = updateSpatial { it.copy(centerRetention=value) }
    fun updateSpatialDelayUs(value: Int) = updateSpatial { it.copy(spatialDelayUs=value) }
    fun updateBassMonoProtectHz(value: Int) = updateSpatial { it.copy(bassProtectHz=value) }

    fun addCustomPreset(name: String,eqGains: List<Int>,bass: Int,vocal: Int,stereoWidth: Int,
        centerRetention: Int,spatialDelayUs: Int,bassMonoProtectHz: Int): AudioEffectPreset {
        val legacy = AudioEffectPreset("custom_"+UUID.randomUUID(),name.trim().ifBlank {
            context.getString(R.string.audio_effect_custom_default) },eqGains,bass,vocal,stereoWidth,
            centerRetention,spatialDelayUs,bassMonoProtectHz).normalized()
        change(true) { s ->
            val c = s.config.copy(
                peq=s.config.peq.copy(bands=s.config.peq.bands.mapIndexed { i,b ->
                    if(b.gainDb.roundToInt()==legacy.eqGains[i]) b else b.copy(gainDb=legacy.eqGains[i].toDouble()) }),
                tone=s.config.tone.copy(bassBoost=if((s.config.tone.bassBoost/10.0).roundToInt()==legacy.bass) s.config.tone.bassBoost else legacy.bass*10,
                    vocalClarity=if((s.config.tone.vocalClarity/10.0).roundToInt()==legacy.vocal) s.config.tone.vocalClarity else legacy.vocal*10),
                spatial=s.config.spatial.copy(width=if((100+s.config.spatial.width*.08).roundToInt()==legacy.stereoWidth)
                    s.config.spatial.width else ((legacy.stereoWidth-100)*12.5).roundToInt(),
                    centerRetention=legacy.centerRetention,spatialDelayUs=legacy.spatialDelayUs,bassProtectHz=legacy.bassMonoProtectHz))
            s.copy(config=c,selectedPresetId=legacy.id,customPresets=s.customPresets+
                DspPreset(legacy.id,legacy.name,c.copy(enabled=false)))
        }
        return legacy
    }
    fun saveCustomPreset(name: String) = change(true) { s ->
        val p=DspPreset("custom_"+UUID.randomUUID(),name.trim().ifBlank { context.getString(R.string.audio_effect_custom_default) },
            s.config.copy(enabled=false))
        s.copy(selectedPresetId=p.id,customPresets=s.customPresets+p)
    }

    fun availablePresets(): List<AudioEffectPreset> = availablePresets(_state.value)
    fun availablePresets(state: AudioEffectState): List<AudioEffectPreset> {
        val presets = builtIns.map(AudioEffectsMigrationV2::projectPreset).map(::localizeBuiltInPreset)+state.customPresets
        val manual=AudioEffectsMigrationV2.projectPreset(DspPreset(AudioEffectPreset.ID_MANUAL,
            AudioEffectPreset.ID_MANUAL,_stateV2.value.manualConfig,true))
        return presets+localizeBuiltInPreset(manual)
    }
    private fun localizeBuiltInPreset(p: AudioEffectPreset): AudioEffectPreset {
        val res = when(p.id) {
            AudioEffectPreset.ID_DEFAULT -> R.string.audio_effect_preset_default
            AudioEffectPreset.ID_3D -> R.string.audio_effect_preset_3d
            AudioEffectPreset.ID_BASS -> R.string.audio_effect_preset_bass
            AudioEffectPreset.ID_VOCAL -> R.string.audio_effect_preset_vocal
            AudioEffectPreset.ID_POP -> R.string.audio_effect_preset_pop
            AudioEffectPreset.ID_ROCK -> R.string.audio_effect_preset_rock
            AudioEffectPreset.ID_MANUAL -> R.string.audio_effect_preset_manual
            else -> return p
        }
        return p.copy(name=context.getString(res))
    }

    fun beginSink(nativeFallback: Boolean = false): Long {
        val id=instanceId.incrementAndGet()
        _runtimeStatus.update { if(it.instanceId>id) it else DspRuntimeStatus(
            mode=if(nativeFallback) DspRuntimeMode.NATIVE_FALLBACK else DspRuntimeMode.NOT_CONFIGURED,instanceId=id) }
        return id
    }
    fun report(status: DspRuntimeStatus) {
        _runtimeStatus.update { if(it.instanceId == status.instanceId) status else it }
    }
    fun release() { setAbBypass(false); flushPendingSave() }
}
