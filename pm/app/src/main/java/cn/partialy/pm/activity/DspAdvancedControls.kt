package cn.partialy.pm.activity

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.audioeffect.AudioEffectsManager
import cn.partialy.pm.audioeffect.model.*
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSwitch
import com.google.android.material.button.MaterialButton
import kotlin.math.roundToInt
import java.util.Locale

enum class DspControlPage(val label: String) {
    HOME("音效设置"), BASIC("基础调音"), PEQ("参数均衡器 PEQ"), TONE("音色增强"),
    SPATIAL("空间音效"), REVERB("环境混响"), OUTPUT("输出与保护");
    companion object {
        val advanced = listOf(PEQ, TONE, SPATIAL, REVERB, OUTPUT)
    }
}

/** 每个页面只构建对应调音控件；所有参数仍由同一 AudioEffectsManager 管理。 */
class DspAdvancedControls(private val context: Context, private val manager: AudioEffectsManager,
    parent: LinearLayout, private val page: DspControlPage = DspControlPage.HOME) {
    private val root = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
    private val body = LinearLayout(context).apply { orientation=LinearLayout.VERTICAL }
    private val status = label("等待音频输入",12f)
    private val renders = mutableListOf<(AudioEffectsStateV2)->Unit>()
    private var rendering = false
    private var bandIndex = 0
    private val compare = PmSegmentedControl(context).apply {
        setStyle(PmSegmentStyle.Standard)
        onItemSelected = { item ->
            manager.setAbBypass(item.id == "original")
            renderCompare()
        }
    }
    init {
        parent.addView(root,LinearLayout.LayoutParams(-1,-2).apply { topMargin=dp(12) })
        if (page == DspControlPage.HOME) {
            root.addView(status)
            root.addView(compare, LinearLayout.LayoutParams(-1, dp(32)))
        }
        root.addView(body)
        if (page == DspControlPage.BASIC) {
            val eq = section("10 段均衡器")
            PeqConfig.defaultBands().forEachIndexed { index, band ->
                slider(eq, band.frequencyHz.toInt().toString() + " Hz", -12, 12,
                    { it.peq.bands[index].gainDb.roundToInt() }, { manager.updateEqGain(index, it) },
                    { "%.1f dB".format(Locale.ROOT, it.peq.bands[index].gainDb) })
            }
            val basic = section("基础调音")
            slider(basic, "低音", 0, 100, { it.tone.bassBoost / 10 }, manager::updateBass)
            slider(basic, "人声", 0, 100, { it.tone.vocalClarity / 10 }, manager::updateVocal)
            slider(basic, "声场宽度", 100, 180, { (100 + it.spatial.width / 12.5).roundToInt() }, manager::updateStereoWidth)
        }
        if (page == DspControlPage.PEQ) {
        val peq = section("参数均衡器 PEQ")
        val band = label("",15f)
        val nav=row(peq)
        button(nav,"上一段") { bandIndex=(bandIndex+9)%10; render(manager.stateV2.value) }
        nav.addView(band,LinearLayout.LayoutParams(0,-2,1f))
        button(nav,"下一段") { bandIndex=(bandIndex+1)%10; render(manager.stateV2.value) }
        renders += { band.text="频段 ${bandIndex+1} / 10" }
        switch(peq,"启用当前频段",{it.peq.bands[bandIndex].enabled}) { v -> manager.updatePeqBand(bandIndex){it.copy(enabled=v)} }
        val names=listOf("峰值","低架","高架","陷波","带通")
        val type = segments(peq, "滤波类型")
        renders += { state ->
            val current = state.config.peq.bands[bandIndex]
            type.submitItems(FilterType.entries.map { PmSegmentItem(it.name, names[it.ordinal]) }, current.filterType.name)
        }
        type.onItemSelected = { item ->
            manager.updatePeqBand(bandIndex) { it.copy(filterType=FilterType.valueOf(item.id)) }
            manager.flushPendingSave()
        }
        slider(peq,"频率 (Hz)",0,1000,{ c ->
            val f=PeqConfig.defaultBands()[bandIndex].frequencyHz
            val lo=(f*.55).coerceAtLeast(20.0); val hi=(f*1.8).coerceAtMost(20000.0)
            ((c.peq.bands[bandIndex].frequencyHz-lo)/(hi-lo)*1000).roundToInt()
        },{ p ->
            val f=PeqConfig.defaultBands()[bandIndex].frequencyHz
            val lo=(f*.55).coerceAtLeast(20.0); val hi=(f*1.8).coerceAtMost(20000.0)
            manager.updatePeqBand(bandIndex){it.copy(frequencyHz=lo+(hi-lo)*p/1000)}
        },{ c -> "%.1f Hz".format(Locale.ROOT,c.peq.bands[bandIndex].frequencyHz) })
        slider(peq,"增益 (dB)",-120,120,{(it.peq.bands[bandIndex].gainDb*10).roundToInt()},
            {v->manager.updatePeqBand(bandIndex){it.copy(gainDb=v/10.0)}}, {c->"%.1f dB".format(Locale.ROOT,c.peq.bands[bandIndex].gainDb)})
        slider(peq,"Q 值 / Shelf 坡度",6,160,{(it.peq.bands[bandIndex].q*20).roundToInt()},
            {v->manager.updatePeqBand(bandIndex){it.copy(q=v/20.0)}},{c->"%.2f".format(Locale.ROOT,c.peq.bands[bandIndex].q)})
        switch(peq,"高通滤波",{it.peq.hpfEnabled}) {v->manager.updatePeq{it.copy(hpfEnabled=v)}}
        slider(peq,"高通截止 Hz",20,120,{it.peq.hpfHz.roundToInt()},{v->manager.updatePeq{it.copy(hpfHz=v.toDouble())}})
        switch(peq,"低通滤波",{it.peq.lpfEnabled}) {v->manager.updatePeq{it.copy(lpfEnabled=v)}}
        slider(peq,"低通截止 Hz",8000,20000,{it.peq.lpfHz.roundToInt()},{v->manager.updatePeq{it.copy(lpfHz=v.toDouble())}})
        button(peq,"重置均衡器") { manager.resetPeq() }
        for(slot in PeqSlot.entries) {
            val r=row(peq)
            button(r,"保存 ${slot.name}") { manager.savePeqSlot(slot) }
            val load=button(r,"载入 ${slot.name}") { manager.loadPeqSlot(slot) }
            renders += { load.isEnabled=slot in it.peqSlots }
        }

        }
        if (page == DspControlPage.TONE) {
        val tone=section("音色增强")
        val bassFreq = segments(tone, "低音频率")
        renders += { state -> bassFreq.submitItems(listOf(40,55,60,75,95,110).map {
            PmSegmentItem(it.toString(), "$it Hz")
        }, state.config.tone.bassFrequencyHz.toString()) }
        bassFreq.onItemSelected = { item ->
            manager.updateTone { it.copy(bassFrequencyHz=item.id.toInt()) }
            manager.flushPendingSave()
        }
        slider(tone,"低音冲击",0,1000,{it.tone.bassPunch},{v->manager.updateTone{it.copy(bassPunch=v)}})
        slider(tone,"瞬态增强（静态 EQ）",0,1000,{it.tone.transientAttack},{v->manager.updateTone{it.copy(transientAttack=v)}})
        slider(tone,"齿音衰减（静态 EQ）",0,1000,{it.tone.deEsser},{v->manager.updateTone{it.copy(deEsser=v)}})
        slider(tone,"空气感",0,1000,{it.tone.trebleAir},{v->manager.updateTone{it.copy(trebleAir=v)}})
        slider(tone,"暖度",0,1000,{it.tone.analogWarmth},{v->manager.updateTone{it.copy(analogWarmth=v)}})

        }
        if (page == DspControlPage.SPATIAL) {
        val spatial=section("空间音效")
        slider(spatial, "中心保留", 70, 100, { it.spatial.centerRetention }, manager::updateCenterRetention)
        slider(spatial, "空间延迟（μs）", 0, 1200, { it.spatial.spatialDelayUs }, manager::updateSpatialDelayUs)
        val protect = segments(spatial, "低频保护")
        renders += { state -> protect.submitItems(listOf(0,120,180,250).map {
            PmSegmentItem(it.toString(), if (it == 0) "关闭" else "$it Hz")
        }, state.config.spatial.bassProtectHz.toString()) }
        protect.onItemSelected = { item ->
            manager.updateBassMonoProtectHz(item.id.toInt())
            manager.flushPendingSave()
        }
        slider(spatial,"耳机交叉馈送",0,1000,{it.spatial.crossfeed},{v->manager.updateSpatial{it.copy(crossfeed=v)}})
        slider(spatial,"纵深",0,1000,{it.spatial.depth},{v->manager.updateSpatial{it.copy(depth=v)}})
        slider(spatial,"声像旋转",0,100,{it.spatial.rotation},{v->manager.updateSpatial{it.copy(rotation=v)}})

        }
        if (page == DspControlPage.OUTPUT) {
        val output=section("输出与保护")
        slider(output,"前级 (dB)",-120,120,{(it.output.preampDb*10).roundToInt()},
            {v->manager.updateOutput{it.copy(preampDb=v/10.0)}},{c->"%.1f dB".format(Locale.ROOT,c.output.preampDb)})
        slider(output,"响度 (dB)",0,150,{(it.output.loudnessGainDb*10).roundToInt()},
            {v->manager.updateOutput{it.copy(loudnessGainDb=v/10.0)}},{c->"%.1f dB".format(Locale.ROOT,c.output.loudnessGainDb)})
        slider(output,"左右平衡",-100,100,{(it.output.balance*100).roundToInt()},{v->manager.updateOutput{it.copy(balance=v/100.0)}})
        switch(output,"静态等响度补偿",{it.output.equalLoudnessEnabled}){v->manager.updateOutput{it.copy(equalLoudnessEnabled=v)}}
        switch(output,"包络归一化",{it.output.normalizationEnabled}){v->manager.updateOutput{it.copy(normalizationEnabled=v)}}
        switch(output,"输出防削波",{it.output.antiClippingEnabled}){v->manager.updateOutput{it.copy(antiClippingEnabled=v)}}
        }
        if (page == DspControlPage.REVERB) {
        val reverb=section("环境混响")
        val roomNames=listOf("关闭","小型房间","中型房间","大型房间","音乐大厅","礼堂","板式混响")
        val room=button(reverb,"选择房型") {}
        room.setOnClickListener {
            androidx.appcompat.app.AlertDialog.Builder(context)
                .setTitle("环境混响")
                .setSingleChoiceItems(roomNames.toTypedArray(),manager.stateV2.value.config.reverb.mode.ordinal) { dialog, which ->
                    val mode=ReverbMode.entries[which]
                    manager.updateReverb { old ->
                        old.copy(mode=mode,wet=if(mode!=ReverbMode.NONE && old.wet==0) 350 else old.wet)
                    }
                    dialog.dismiss()
                }.setNegativeButton("取消",null).show()
        }
        renders += { room.text="房型：${roomNames[it.config.reverb.mode.ordinal]}" }
        slider(reverb,"干湿比",0,1000,{it.reverb.wet},{v->manager.updateReverb{it.copy(wet=v)}},
            {c->"${c.reverb.wet/10}%"} )
        slider(reverb,"预延迟",0,80,{it.reverb.preDelayMs},{v->manager.updateReverb{it.copy(preDelayMs=v)}},
            {c->"${c.reverb.preDelayMs} ms"})
        slider(reverb,"高频阻尼",50,900,{it.reverb.damping},{v->manager.updateReverb{it.copy(damping=v)}},
            {c->"${c.reverb.damping/10}%"} )
        }
        render(manager.stateV2.value)
    }
    fun render(s: AudioEffectsStateV2) {
        rendering=true
        try { renders.forEach { it(s) }; renderCompare() } finally { rendering=false }
    }
    fun renderCompare() {
        compare.submitItems(listOf(PmSegmentItem("original", "原声"), PmSegmentItem("effects", "音效")),
            if (manager.configSource.snapshot().abBypass) "original" else "effects")
    }
    fun renderStatus(s: DspRuntimeStatus) {
        val mode=when(s.mode) {
            DspRuntimeMode.NOT_CONFIGURED -> "等待音频输入"
            DspRuntimeMode.DISABLED -> "音效关闭"
            DspRuntimeMode.ACTIVE -> if(s.transitioning) "DSP 过渡中" else "DSP 处理中"
            DspRuntimeMode.AB_BYPASS -> "临时原声"
            DspRuntimeMode.UNSUPPORTED_FORMAT -> "当前格式旁路"
            DspRuntimeMode.NATIVE_FALLBACK -> "原生播放降级"
            DspRuntimeMode.ERROR -> "DSP 异常"
        }
        status.text=if(s.sampleRate>0) "$mode · ${s.sampleRate} Hz · ${s.channels} 声道（最近处理状态）" else mode
    }
    private fun dp(v:Int)=(v*context.resources.displayMetrics.density).roundToInt()
    private fun label(text:String,size:Float)=TextView(context).apply {
        this.text=text; textSize=size; setTextColor(ContextCompat.getColor(context,R.color.text_secondary))
    }
    private fun section(title:String):LinearLayout {
        val card=LinearLayout(context).apply {
            orientation=LinearLayout.VERTICAL; setPadding(dp(14),dp(12),dp(14),dp(12))
            setBackgroundResource(R.drawable.bg_audio_effect_card)
        }
        body.addView(card,LinearLayout.LayoutParams(-1,-2).apply{topMargin=dp(12)})
        card.addView(label(title,16f).apply{setTypeface(typeface,Typeface.BOLD)})
        return card
    }
    private fun row(parent:LinearLayout)=LinearLayout(context).apply {
        orientation=LinearLayout.HORIZONTAL; gravity=Gravity.CENTER_VERTICAL
        parent.addView(this,LinearLayout.LayoutParams(-1,-2))
    }
    private fun button(parent:LinearLayout,title:String,action:()->Unit)=MaterialButton(context).apply {
        text=title; isAllCaps=false; setOnClickListener{action()}
        parent.addView(this,if(parent.orientation==LinearLayout.HORIZONTAL) LinearLayout.LayoutParams(0,-2,1f) else LinearLayout.LayoutParams(-1,-2))
    }
    private fun segments(parent: LinearLayout, title: String): PmSegmentedControl {
        parent.addView(label(title,13f))
        val scroll = android.widget.HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
        }
        val group = PmSegmentedControl(context).apply {
            setStyle(PmSegmentStyle.Compact.copy(heightDp = 36f))
        }
        scroll.addView(group, android.widget.FrameLayout.LayoutParams(-2, dp(36)))
        parent.addView(scroll, LinearLayout.LayoutParams(-1, dp(36)))
        return group
    }
    private fun slider(parent:LinearLayout,title:String,min:Int,max:Int,get:(DspConfig)->Int,
        set:(Int)->Unit,display:((DspConfig)->String)?=null) {
        val text=label(title,13f); parent.addView(text)
        val seek=SeekBar(context).apply {
            this.max=max-min; splitTrack=false; thumbOffset=dp(6)
            progressDrawable=ContextCompat.getDrawable(context,R.drawable.bg_lyric_settings_seekbar_progress)
            thumb=ContextCompat.getDrawable(context,R.drawable.bg_lyric_settings_seekbar_thumb)
            setOnSeekBarChangeListener(object:SeekBar.OnSeekBarChangeListener{
                override fun onProgressChanged(bar:SeekBar?,progress:Int,fromUser:Boolean){if(fromUser&&!rendering)set(progress+min)}
                override fun onStartTrackingTouch(bar:SeekBar?)=Unit
                override fun onStopTrackingTouch(bar:SeekBar?){manager.flushPendingSave()}
            })
        }
        parent.addView(seek,LinearLayout.LayoutParams(-1,dp(36)))
        renders += { s -> val v=get(s.config).coerceIn(min,max); seek.progress=v-min
            text.text="$title    ${display?.invoke(s.config) ?: v.toString()}" }
    }
    private fun switch(parent:LinearLayout,title:String,get:(DspConfig)->Boolean,set:(Boolean)->Unit) {
        val r=row(parent)
        r.addView(label(title,14f),LinearLayout.LayoutParams(0,dp(44),1f))
        val sw=PmSwitch(context)
        r.addView(sw)
        sw.setOnCheckedChangeListener{_,v->if(!rendering)set(v)}
        renders += { sw.isChecked=get(it.config) }
    }
}
