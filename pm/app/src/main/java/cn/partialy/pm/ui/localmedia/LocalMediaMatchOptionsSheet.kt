package cn.partialy.pm.ui.localmedia

import android.app.Activity
import android.content.Intent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.LocalMediaMatchActivity
import cn.partialy.pm.databinding.LayoutLocalMediaMatchSheetBinding
import cn.partialy.pm.localmedia.LocalMediaMatchOptions
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.LocalLibraryTrack
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.radiobutton.MaterialRadioButton
import android.widget.RadioGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** All three sheets share PM's fixed footer and bounded scrolling content. */
internal class LocalMediaSheet(private val activity: Activity, title: String) {
    val binding = LayoutLocalMediaMatchSheetBinding.inflate(activity.layoutInflater)
    val dialog = PmBottomSheet.createDialog(activity)
    val body get() = binding.sheetBody
    init {
        binding.sheetTitle.text = title
        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = .9f)
            PmMessage.register(dialog)
        }
        dialog.setOnDismissListener { PmMessage.unregister(dialog) }
    }
    fun paragraph(text: String, title: Boolean = false): TextView = TextView(activity).apply {
        this.text = text
        textSize = if (title) 15f else 13f
        setTextColor(activity.getColor(if (title) R.color.pm_dialog_title else R.color.pm_dialog_message))
        if (title) setTypeface(typeface, android.graphics.Typeface.BOLD)
        setPadding(0, dp(6), 0, dp(6))
        body.addView(this, LinearLayout.LayoutParams(-1,-2))
    }
    fun action(label: String, primary: Boolean = false, click: () -> Unit): TextView =
        PmBottomSheet.createActionButton(activity,label,if (primary) PmBottomSheet.ButtonStyle.PRIMARY
            else PmBottomSheet.ButtonStyle.SECONDARY,onClick=click).apply {
            binding.sheetActions.addView(this,LinearLayout.LayoutParams(0,dp(44),1f).apply {
                if(binding.sheetActions.childCount>0) marginStart=dp(8)
            })
        }
    fun show() { dialog.show() }
    fun dp(value: Int) = (value * activity.resources.displayMetrics.density + .5f).toInt()
}

internal object LocalMediaMatchOptionsSheet {
    /** Query the full DB scope before opening, not the RecyclerView's loaded window. */
    fun open(activity: ComponentActivity, scheduler: LocalMediaMatchScheduler, store: LocalMediaMatchTaskStore,
        scopeType: String, scopeLabel: String, tracks: List<LocalLibraryTrack>, all: List<LocalLibraryTrack>? = null) {
        activity.lifecycleScope.launch {
            val active = try { withContext(Dispatchers.IO) { store.activeJob() } }
            catch(e:CancellationException){throw e}
            catch(_:Exception){PmMessage.warning(activity,"词图任务读取失败");return@launch}
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (active != null) {
                PmMessage.info(activity,"已有词图任务")
                LocalMediaMatchActivity.open(activity,active.id)
                return@launch
            }
            if (tracks.isEmpty() && all.isNullOrEmpty()) {
                PmMessage.info(activity,"没有可匹配的本地歌曲")
                return@launch
            }
            show(activity,scheduler,store,scopeType,scopeLabel,tracks,all)
        }
    }
    private fun show(activity: ComponentActivity,scheduler: LocalMediaMatchScheduler,store: LocalMediaMatchTaskStore,
        scopeType: String,scopeLabel: String,tracks: List<LocalLibraryTrack>,all: List<LocalLibraryTrack>?) {
        val sheet = LocalMediaSheet(activity,"批量词图")
        sheet.paragraph("智能补全本地歌曲的歌词与封面，不修改原始文件。")
        val scopeTitle=sheet.paragraph("匹配范围",true)
        var chosen=tracks
        var chosenType=scopeType
        var chosenLabel=scopeLabel
        var selectionChanged: () -> Unit = {}
        fun radio(text: String) = MaterialRadioButton(activity).apply { id=View.generateViewId(); this.text=text }
        if(all!=null && all.map { it.recordId }.toSet()!=tracks.map { it.recordId }.toSet()) {
            val group=RadioGroup(activity).apply { orientation=RadioGroup.VERTICAL }
            val current=radio("$scopeLabel · ${tracks.size} 首")
            val full=radio("全部本地歌曲 · ${all.size} 首")
            group.addView(current);group.addView(full)
            group.check(current.id)
            sheet.body.addView(group)
            group.setOnCheckedChangeListener { _,id ->
                if(id==full.id){chosen=all;chosenType="all";chosenLabel="全部本地歌曲"}
                else {chosen=tracks;chosenType=scopeType;chosenLabel=scopeLabel}
                scopeTitle.text="匹配范围 · ${chosen.size} 首"
                selectionChanged()
            }
        } else scopeTitle.text="$scopeLabel · ${tracks.size} 首"
        sheet.paragraph("补全内容",true)
        fun check(label:String,initial:Boolean)=MaterialCheckBox(activity).apply {
            text=label;isChecked=initial;sheet.body.addView(this)
        }
        val lyric=check("歌词",true)
        val cover=check("封面",true)
        val word=check("优先补充逐字歌词",true)
        sheet.paragraph("匹配方式",true)
        val mode=RadioGroup(activity).apply { orientation=RadioGroup.VERTICAL }
        val missing=radio("仅补全缺失")
        val refresh=radio("重新匹配自动获取的词图")
        mode.addView(missing);mode.addView(refresh);mode.check(missing.id);sheet.body.addView(mode)
        sheet.paragraph("已有手动匹配不会被覆盖，低置信度结果需要确认。")
        var submitting=false
        sheet.action("取消"){sheet.dialog.dismiss()}
        val start=sheet.action("开始匹配",true){
            if(submitting || chosen.isEmpty() || (!lyric.isChecked && !cover.isChecked)) return@action
            submitting=true
            sheet.binding.sheetActions.isEnabled=false
            sheet.binding.sheetActions.getChildAt(1)?.isEnabled=false
            val options=LocalMediaMatchOptions(lyric.isChecked,cover.isChecked,word.isChecked,mode.checkedRadioButtonId==refresh.id)
            val ids=chosen.mapTo(hashSetOf()){it.recordId}
            val type=chosenType
            val label=chosenLabel
            activity.lifecycleScope.launch {
                try {
                    val job=scheduler.start(type,label,options,ids)
                    sheet.dialog.dismiss()
                    LocalMediaMatchActivity.open(activity,job.id)
                } catch(e:CancellationException){throw e}
                catch(_:Exception){
                    val active=withContext(Dispatchers.IO){store.activeJob()}
                    if(active!=null){sheet.dialog.dismiss();LocalMediaMatchActivity.open(activity,active.id)}
                    else PmMessage.warning(activity,"创建词图任务失败，请重试")
                } finally {submitting=false;sheet.binding.sheetActions.isEnabled=true;selectionChanged()}
            }
        }
        fun update(){
            word.isEnabled=lyric.isChecked
            start.isEnabled=chosen.isNotEmpty() && (lyric.isChecked || cover.isChecked) && !submitting
            start.alpha=if(start.isEnabled) 1f else .55f
        }
        selectionChanged = ::update
        lyric.setOnCheckedChangeListener {_,_->update()}
        cover.setOnCheckedChangeListener {_,_->update()}
        update()
        sheet.show()
    }
}
