package cn.partialy.pm.ui.audioanalysis

import android.animation.ValueAnimator
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.AudioAnalysisActivity
import cn.partialy.pm.audioanalysis.AudioAnalysisManager
import cn.partialy.pm.audioanalysis.model.*
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.audioeffect.DspSliderRowView
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.player.SongCoverRequestBinder
import cn.partialy.pm.ui.settings.SettingsTone
import cn.partialy.pm.utils.SettingsPrefs
import java.util.Locale
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.roundToInt

internal class AudioAnalysisContentBinder(
    private val activity: AudioAnalysisActivity,
    private val parent: LinearLayout,
    mode: SettingsPrefs.LayoutMode,
    private val manager: AudioAnalysisManager,
    private val controller: MusicController,
    restoredSpectrumMode: String?,
) {
    private val refreshed = mode == SettingsPrefs.LayoutMode.Refreshed
    private val density = activity.resources.displayMetrics.density
    private val unavailable = activity.getString(R.string.audio_analysis_unavailable)
    private val wave = AudioAnalysisPlotView(activity, AudioAnalysisPlotView.Kind.WAVEFORM)
    private val spectrum = AudioAnalysisPlotView(activity, AudioAnalysisPlotView.Kind.SPECTRUM)
    private val energy = AudioAnalysisPlotView(activity, AudioAnalysisPlotView.Kind.ENERGY)
    private val beat = AudioAnalysisPlotView(activity, AudioAnalysisPlotView.Kind.BEAT)
    private val cover = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
    private val coverBinder = SongCoverRequestBinder(cover) {}
    private val songTitle = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity,R.color.search_text_primary))
        textSize = 15f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val songArtist = TextView(activity).apply {
        setTextColor(ContextCompat.getColor(activity,R.color.search_text_secondary))
        textSize = 12f
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }
    private val playButton = ImageButton(activity).apply {
        val value = TypedValue()
        context.theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless,value,true)
        setBackgroundResource(value.resourceId)
        setColorFilter(ContextCompat.getColor(activity,R.color.search_brand))
        contentDescription = activity.getString(R.string.audio_analysis_play_pause)
        setOnClickListener { controller.togglePlayPause() }
    }
    private val values = mutableMapOf<String,TextView>()
    private val offsetSlider = DspSliderRowView(activity)
    private var pendingOffset = manager.syncOffsetMs
    private val offsetCommit = Runnable { commitOffset() }
    private var generation = 0L
    private var eventCursor = 0L
    private var pulseStartMs = 0L
    private var pulseStrength = 0f
    private var lastMetricsMs = 0L
    private var lastStatus: AudioAnalysisStatus? = null
    private var pickerOpen = false
    val spectrumModeName get() = spectrum.spectrumMode.name

    init {
        spectrum.spectrumMode = AudioAnalysisPlotView.SpectrumMode.entries.firstOrNull {
            it.name == restoredSpectrumMode
        } ?: AudioAnalysisPlotView.SpectrumMode.BARS
        val song = section(0, SettingsTone.SKY)
        song.addView(LinearLayout(activity).apply {
            orientation=LinearLayout.HORIZONTAL
            gravity=Gravity.CENTER_VERTICAL
            setPadding(dp(18),dp(10),dp(12),dp(10))
            addView(cover,LinearLayout.LayoutParams(dp(48),dp(48)))
            addView(LinearLayout(activity).apply {
                orientation=LinearLayout.VERTICAL
                addView(songTitle)
                addView(songArtist)
            },LinearLayout.LayoutParams(0,-2,1f).apply { marginStart=dp(12) })
            addView(playButton,LinearLayout.LayoutParams(dp(48),dp(48)))
        })
        val plots = section(R.string.audio_analysis_waveform, SettingsTone.SKY)
        addPlot(plots,wave,76,R.string.audio_analysis_waveform)
        row(plots,"spectrum_mode",R.string.audio_analysis_spectrum, modeLabel(spectrum.spectrumMode)) { pickMode() }
        addPlot(plots,spectrum,150,R.string.audio_analysis_spectrum)
        row(plots,"frequency",R.string.audio_analysis_frequency)
        val energySection=section(R.string.audio_analysis_energy,SettingsTone.EMERALD)
        row(energySection,"energy",R.string.audio_analysis_energy)
        addPlot(energySection,energy,65,R.string.audio_analysis_energy)
        row(energySection,"rms",0,"—",titleText="RMS / Peak")
        val rhythm=section(R.string.audio_analysis_rhythm,SettingsTone.VIOLET)
        addPlot(rhythm,beat,96,R.string.audio_analysis_rhythm)
        row(rhythm,"bpm",0,titleText="BPM")
        row(rhythm,"confidence",R.string.audio_analysis_confidence)
        row(rhythm,"phase",R.string.audio_analysis_phase)
        row(rhythm,"onset",R.string.audio_analysis_onset)
        val settings=section(R.string.audio_analysis_settings,SettingsTone.SKY)
        row(settings,"quality",R.string.audio_analysis_quality,qualityLabel(manager.selectedQuality)) { pickQuality() }
        offsetSlider.configure(activity.getString(R.string.audio_analysis_offset),
            activity.getString(R.string.audio_analysis_offset_help),-500,500,10)
        offsetSlider.setValue(pendingOffset,offsetText(pendingOffset))
        offsetSlider.onValueChanged = { v ->
            pendingOffset=v
            offsetSlider.setValue(v,offsetText(v))
            offsetSlider.removeCallbacks(offsetCommit)
            offsetSlider.postDelayed(offsetCommit,250)
        }
        offsetSlider.onTrackingStopped = { commitOffset() }
        settings.addView(offsetSlider)
        row(settings,"reset",R.string.audio_analysis_reset_offset,activity.getString(R.string.audio_analysis_reset_offset_value)) {
            pendingOffset=0
            offsetSlider.setValue(0,offsetText(0))
            commitOffset()
        }
        val diagnostics=section(R.string.audio_analysis_diagnostics,SettingsTone.AMBER)
        row(diagnostics,"status",R.string.audio_analysis_status)
        row(diagnostics,"input",R.string.audio_analysis_input)
        row(diagnostics,"effective",R.string.audio_analysis_effective)
        row(diagnostics,"rate",R.string.audio_analysis_rate)
        row(diagnostics,"frames",R.string.audio_analysis_frames)
        row(diagnostics,"cost",R.string.audio_analysis_cost)
        row(diagnostics,"fft_cost",R.string.audio_analysis_fft_cost)
        row(diagnostics,"capture_cost",R.string.audio_analysis_capture_cost)
        row(diagnostics,"fps",R.string.audio_analysis_fps)
        row(diagnostics,"captured",R.string.audio_analysis_captured)
        row(diagnostics,"drops",R.string.audio_analysis_drops)
        row(diagnostics,"queue",R.string.audio_analysis_queue)
        row(diagnostics,"consumers",R.string.audio_analysis_consumers)
        parent.addView(TextView(activity).apply {
            text=activity.getString(R.string.audio_analysis_note)
            textSize=12f
            setTextColor(ContextCompat.getColor(activity,R.color.search_text_secondary))
            setPadding(dp(18),0,dp(18),dp(18))
        })
        bindSong(null)
        bindPlaying(false)
    }

    private fun section(title: Int,tone: SettingsTone): LinearLayout {
        val root=activity.layoutInflater.inflate(if(refreshed) R.layout.item_sub_settings_section_refreshed
            else R.layout.item_sub_settings_section,parent,false)
        val header=root.findViewById<TextView>(R.id.sectionTitle)
        header.text=if(title==0) "" else activity.getString(title)
        header.visibility=if(title==0) View.GONE else View.VISIBLE
        if(refreshed) {
            root.findViewById<View>(R.id.sectionHeaderRow).visibility=header.visibility
            root.findViewById<View>(R.id.sectionBar).setBackgroundResource(tone.sectionBarDrawableRes)
        }
        parent.addView(root)
        return root.findViewById(R.id.sectionItems)
    }

    private fun row(parent: LinearLayout,key: String,title: Int,value: String=unavailable,
                    titleText: String?=null,action: (() -> Unit)?=null) {
        val view=activity.layoutInflater.inflate(if(refreshed) R.layout.item_sub_settings_option_refreshed
            else R.layout.item_sub_settings_option,parent,false)
        view.findViewById<TextView>(R.id.titleTextView).text=titleText ?: activity.getString(title)
        view.findViewById<TextView>(R.id.summaryTextView).visibility=View.GONE
        view.findViewById<View>(R.id.sourceTagView).visibility=View.GONE
        view.findViewById<View>(R.id.chevronImageView).visibility=if(action==null) View.GONE else View.VISIBLE
        val text=view.findViewById<TextView>(R.id.valueTextView)
        text.text=value
        text.visibility=View.VISIBLE
        values[key]=text
        if(action!=null) view.setOnClickListener { action() } else {
            view.isClickable=false;view.isFocusable=false
        }
        parent.addView(view)
    }

    private fun addPlot(parent: LinearLayout,plot: AudioAnalysisPlotView,height: Int,label: Int) {
        plot.contentDescription=activity.getString(label)
        parent.addView(plot,LinearLayout.LayoutParams(-1,dp(height)).apply {
            marginStart=dp(12);marginEnd=dp(12)
        })
    }

    private fun value(key: String,text: CharSequence) {
        values[key]?.let { if(it.text!=text) it.text=text }
    }
    private fun dp(value: Int)=(value*density).roundToInt()
    private fun offsetText(v: Int)=String.format(Locale.ROOT,"%+d ms",v)
    private fun qualityLabel(q: AudioAnalysisQuality)=activity.getString(when(q) {
        AudioAnalysisQuality.ECO -> R.string.audio_analysis_eco
        AudioAnalysisQuality.BALANCED -> R.string.audio_analysis_balanced
        AudioAnalysisQuality.HIGH -> R.string.audio_analysis_high
    })
    private fun modeLabel(m: AudioAnalysisPlotView.SpectrumMode)=activity.getString(when(m) {
        AudioAnalysisPlotView.SpectrumMode.BARS -> R.string.audio_analysis_bars
        AudioAnalysisPlotView.SpectrumMode.LINE -> R.string.audio_analysis_line
        AudioAnalysisPlotView.SpectrumMode.RING -> R.string.audio_analysis_ring
    })

    private fun pickQuality() {
        if(pickerOpen) return
        pickerOpen=true
        activity.lifecycleScope.launch {
            try {
                val choices=AudioAnalysisQuality.entries.map {
                    SettingsOption(it.name,qualityLabel(it),"${it.sampleRate/1000} kHz · ${it.spectrumBands} bands · ${it.publishHz} Hz")
                }
                showSettingsOptionPicker(activity,activity.getString(R.string.audio_analysis_quality),
                    choices,manager.selectedQuality.ordinal)?.let {
                    manager.setQuality(AudioAnalysisQuality.valueOf(it.id))
                    value("quality",qualityLabel(manager.selectedQuality))
                    clearPlots()
                }
            } finally { pickerOpen=false }
        }
    }
    private fun pickMode() {
        if(pickerOpen) return
        pickerOpen=true
        activity.lifecycleScope.launch {
            try {
                val choices=AudioAnalysisPlotView.SpectrumMode.entries.map { SettingsOption(it.name,modeLabel(it)) }
                showSettingsOptionPicker(activity,activity.getString(R.string.audio_analysis_mode),
                    choices,spectrum.spectrumMode.ordinal)?.let {
                    spectrum.spectrumMode=AudioAnalysisPlotView.SpectrumMode.valueOf(it.id)
                    value("spectrum_mode",modeLabel(spectrum.spectrumMode))
                }
            } finally { pickerOpen=false }
        }
    }

    fun commitOffset() {
        offsetSlider.removeCallbacks(offsetCommit)
        manager.setSyncOffsetMs(pendingOffset)
    }
    fun bindSong(song: SongInfo?) {
        songTitle.text=song?.name ?: activity.getString(R.string.audio_analysis_no_song)
        songArtist.text=song?.artist.orEmpty()
        coverBinder.bind(song,false)
    }
    fun bindPlaying(playing: Boolean) {
        playButton.setImageResource(if(playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
    }
    fun clearPlots() {
        generation=0L;eventCursor=0L;pulseStartMs=0L;pulseStrength=0f
        wave.render(AudioAnalysisFrame.EMPTY);spectrum.render(AudioAnalysisFrame.EMPTY)
        energy.render(AudioAnalysisFrame.EMPTY);beat.render(AudioAnalysisFrame.EMPTY)
        for(key in listOf("frequency","energy","rms","bpm","confidence","phase","onset")) value(key,unavailable)
        lastMetricsMs=0L
    }

    fun render(frame: AudioAnalysisFrame,status: AudioAnalysisStatus) {
        val now=SystemClock.uptimeMillis()
        if(!frame.isValid) {
            if(generation!=0L) clearPlots()
        } else {
            if(frame.streamGeneration!=generation) {
                generation=frame.streamGeneration
                eventCursor=manager.eventsSince(generation,0L).maxOfOrNull { it.sequence } ?: 0L
                pulseStartMs=0L;pulseStrength=0f
            } else {
                val events=manager.eventsSince(generation,eventCursor)
                for(event in events) {
                    eventCursor=maxOf(eventCursor,event.sequence)
                    if(event.type==AudioBeatEventType.BEAT || event.type==AudioBeatEventType.ONSET) {
                        pulseStartMs=now;pulseStrength=maxOf(.2f,event.strength)
                    }
                }
            }
            val pulse=if(ValueAnimator.areAnimatorsEnabled() && pulseStartMs>0L)
                (pulseStrength*exp(-(now-pulseStartMs)/120.0)).toFloat().takeIf { it>.01f } ?: 0f else 0f
            wave.render(frame);spectrum.render(frame);energy.render(frame);beat.render(frame,pulse)
            if(now-lastMetricsMs>=200L) {
                lastMetricsMs=now
                value("frequency",if(frame.hasCapability(AudioAnalysisCapability.SPECTRUM)) "${frame.maxFrequencyHz} Hz" else unavailable)
                value("energy",if(frame.hasCapability(AudioAnalysisCapability.ENERGY)) "${percent(frame.low)} / ${percent(frame.middle)} / ${percent(frame.high)}" else unavailable)
                value("rms",String.format(Locale.ROOT,"%.1f dBFS / %d%%",frame.rmsDb,(frame.peak*100).roundToInt()))
                value("bpm",frame.bpm?.let { String.format(Locale.ROOT,"%.1f",it) } ?: unavailable)
                value("confidence",if(frame.bpm==null) unavailable else percent(frame.beatConfidence))
                value("phase",frame.beatPhase?.let { String.format(Locale.ROOT,"%.2f",it) } ?: unavailable)
                value("onset",String.format(Locale.ROOT,"%.2f",frame.onsetStrength))
            }
        }
        if(status!=lastStatus) {
            lastStatus=status
            val label=activity.getString(when(status.state) {
                AudioAnalysisState.IDLE -> R.string.audio_analysis_idle
                AudioAnalysisState.WARMING -> R.string.audio_analysis_warming
                AudioAnalysisState.RUNNING -> R.string.audio_analysis_running
                AudioAnalysisState.PAUSED -> R.string.audio_analysis_paused
                AudioAnalysisState.UNSUPPORTED -> R.string.audio_analysis_unsupported
                AudioAnalysisState.FALLBACK -> R.string.audio_analysis_fallback
                AudioAnalysisState.ERROR -> R.string.audio_analysis_error
            })
            value("status",status.error?.let { "$label ($it)" } ?: label)
            val encoding = when(status.sourceEncoding) {
                C.ENCODING_PCM_8BIT -> "PCM8"
                C.ENCODING_PCM_16BIT -> "PCM16"
                C.ENCODING_PCM_24BIT -> "PCM24"
                C.ENCODING_PCM_32BIT -> "PCM32"
                C.ENCODING_PCM_FLOAT -> "Float32"
                else -> "PCM"
            }
            value("input",if(status.sourceRate>0) "$encoding / ${status.sourceRate} Hz / ${status.channels} ch" else unavailable)
            value("effective",qualityLabel(status.effectiveQuality)+if(status.degraded)
                " · "+activity.getString(R.string.audio_analysis_degraded) else "")
            value("rate",if(status.sourceRate>0) "${minOf(status.sourceRate,status.effectiveQuality.sampleRate)} Hz / ${status.effectiveQuality.fftSize}" else unavailable)
            value("frames","${status.analysisFrames} / ${status.publishedFrames}")
            value("cost",if(status.analysisP95Us>0) String.format(Locale.ROOT,"%.2f ms",status.analysisP95Us/1000.0) else unavailable)
            value("fft_cost",if(status.fftP95Us>0) String.format(Locale.ROOT,"%.2f / %.2f ms",status.fftP50Us/1000.0,status.fftP95Us/1000.0) else unavailable)
            value("capture_cost",if(status.captureP95Us>0) String.format(Locale.ROOT,"%.3f ms",status.captureP95Us/1000.0) else unavailable)
            value("fps",if(status.displayHz>0) String.format(Locale.ROOT,"%.1f Hz",status.displayHz) else unavailable)
            value("captured",status.capturedPcmFrames.toString())
            value("drops",status.droppedPcmFrames.toString())
            value("queue","${status.bufferUsage} / ${status.timelineSize}")
            value("consumers",status.activeConsumers.toString())
        }
    }
    private fun percent(v: Float)="${(v*100).roundToInt()}%"

    fun release() {
        commitOffset()
        coverBinder.dispose()
        clearPlots()
    }
}
