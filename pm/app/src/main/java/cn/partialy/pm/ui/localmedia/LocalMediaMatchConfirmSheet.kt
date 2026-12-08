package cn.partialy.pm.ui.localmedia

import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPmBatchSongBinding
import cn.partialy.pm.localmedia.*
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.lyric.validMatch
import cn.partialy.pm.network.search.SearchSource
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmLoadingAnimationView
import cn.partialy.pm.ui.widget.SongSourceTagBinder
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

internal object LocalMediaMatchConfirmSheet {
    fun show(activity: ComponentActivity,row:LocalMediaTaskRow,initial:List<LocalMediaCandidate>,
        store:LocalMediaMatchTaskStore,scheduler:LocalMediaMatchScheduler,
        search:SongSearchRepository,lyrics:LyricRepository,onChanged:()->Unit){
        val target=row.track?.song ?: return
        val item=row.item
        val sheet=LocalMediaSheet(activity,"确认词图匹配")
        sheet.paragraph("${target.name} · ${target.artist}",true)
        sheet.paragraph("本地时长：${duration(target.durationMs)}。请核对歌手、时长和歌曲版本。")
        val inputLayout=TextInputLayout(activity).apply {
            hint="搜索歌名或歌手"
            boxBackgroundMode=TextInputLayout.BOX_BACKGROUND_OUTLINE
        }
        val input=TextInputEditText(inputLayout.context).apply {setText(target.name);isSingleLine=true}
        inputLayout.addView(input,LinearLayout.LayoutParams(-1,-2))
        sheet.body.addView(inputLayout,LinearLayout.LayoutParams(-1,-2))
        val searchButton=PmBottomSheet.createActionButton(activity,"重新搜索 KG",PmBottomSheet.ButtonStyle.SECONDARY){}
        sheet.body.addView(searchButton,LinearLayout.LayoutParams(-1,sheet.dp(44)).apply{topMargin=sheet.dp(8)})
        val loading=PmLoadingAnimationView(activity)
        sheet.body.addView(loading,LinearLayout.LayoutParams(sheet.dp(56),sheet.dp(56)).apply{gravity=Gravity.CENTER})
        loading.isVisible=false
        val list=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL}
        sheet.body.addView(list)
        val details=sheet.paragraph("请选择正确的候选歌曲")
        val preview=PmBottomSheet.createActionButton(activity,"预览歌词",PmBottomSheet.ButtonStyle.SECONDARY){}
        sheet.body.addView(preview,LinearLayout.LayoutParams(-1,sheet.dp(44)).apply{topMargin=sheet.dp(6)})
        val coverPreview=PmBottomSheet.createActionButton(activity,"查看封面",PmBottomSheet.ButtonStyle.SECONDARY){}
        sheet.body.addView(coverPreview,LinearLayout.LayoutParams(-1,sheet.dp(44)).apply{topMargin=sheet.dp(6)})
        val lyricCheck=MaterialCheckBox(activity).apply{
            text="补全歌词";isChecked=!item.lyric.done;isVisible=!item.lyric.done
        }
        val coverCheck=MaterialCheckBox(activity).apply{
            text="补全封面";isChecked=!item.cover.done;isVisible=!item.cover.done
        }
        sheet.body.addView(lyricCheck);sheet.body.addView(coverCheck)
        var candidates=initial
        var selected:LocalMediaCandidate?=null
        var busy=false
        var networkJob:Job?=null
        fun setLoading(value:Boolean){
            busy=value;loading.isVisible=value
            if(value)loading.start() else loading.pauseAnimation()
        }
        lateinit var confirm:TextView
        fun update(){
            confirm.isEnabled=!busy && selected!=null && (lyricCheck.isChecked||coverCheck.isChecked)
            confirm.alpha=if(confirm.isEnabled)1f else .55f
            searchButton.isEnabled=!busy
            preview.isEnabled=!busy && selected!=null
            coverPreview.isEnabled=!busy && selected?.song?.coverUrl?.isNotBlank()==true
            details.text=selected?.let{"已选：${it.song.name} · ${it.song.artist} · ${duration(it.song.durationMs)}"} ?: "请选择正确的候选歌曲"
        }
        fun render(){
            list.removeAllViews()
            candidates.forEach{candidate->
                val b=ItemPmBatchSongBinding.inflate(activity.layoutInflater,list,false)
                val song=candidate.song
                b.titleTextView.text=song.name
                b.subtitleTextView.text="${song.artist} · ${duration(song.durationMs)}"
                SongSourceTagBinder.bind(b.sourceTagView,song.type)
                b.trailingBadgeView.isVisible=true
                b.trailingBadgeView.text=if(candidate.score>0)"${candidate.score.roundToInt()}分" else "人工搜索"
                b.coverImageView.load(SongCoverUrl.getSongCover(song,SongCoverUrl.SIZE_MEDIUM).takeIf{it.isNotBlank()}){
                    placeholder(R.drawable.default_music_cover);error(R.drawable.default_music_cover)
                }
                PmBatchSelectionController.bindCheckboxVisual(b.checkboxBox,b.checkboxTick,
                    selected?.song?.id==song.id && selected?.song?.type==song.type,!busy)
                b.root.setOnClickListener{
                    if(!busy){selected=candidate;render();update()}
                }
                list.addView(b.root)
            }
            if(candidates.isEmpty()) list.addView(TextView(activity).apply{text="没有候选，请重新搜索";setPadding(0,sheet.dp(12),0,sheet.dp(12))})
        }
        sheet.action("跳过"){
            if(busy)return@action
            PmMinimalDialog.show(activity,title="跳过匹配",message="保留已完成的词图，跳过本次待确认资源。",confirmText="跳过",onConfirm={
                activity.lifecycleScope.launch {
                    if(scheduler.skipConfirmation(item.jobId,item.recordId)){sheet.dialog.dismiss();onChanged()}
                    else PmMessage.warning(activity,"歌曲状态已变化，请刷新")
                }
            })
        }
        confirm=sheet.action("确认匹配",true){
            val candidate=selected ?:return@action
            if(busy)return@action
            setLoading(true);update()
            networkJob=activity.lifecycleScope.launch {
                try{
                    val ok=scheduler.confirm(item.jobId,item.recordId,candidate.song.type.name,candidate.song.id,
                        lyricCheck.isChecked,coverCheck.isChecked)
                    if(ok){sheet.dialog.dismiss();onChanged()}
                    else PmMessage.warning(activity,"请等待当前活动任务结束后再确认")
                }catch(e:CancellationException){throw e}
                catch(_:Exception){PmMessage.warning(activity,"确认失败，请重试")}
                finally{setLoading(false);update()}
            }
        }
        lyricCheck.setOnCheckedChangeListener{_,_->update()}
        coverCheck.setOnCheckedChangeListener{_,_->update()}
        searchButton.setOnClickListener{
            val keyword=input.text?.toString()?.trim().orEmpty()
            if(keyword.isEmpty()||busy)return@setOnClickListener
            setLoading(true);update()
            networkJob=activity.lifecycleScope.launch{
                try{
                    val results=withTimeoutOrNull(20_000){
                        check(SearchSource.KG in search.availableSources())
                        search.page(SearchSource.KG,keyword,1,20,preview=true).rows
                    } ?: error("timeout")
                    val ranked=LocalMediaMatcher().rank(target,results).associateBy{it.song.id}
                    val found=results.filter{it.playRef.isNotBlank()}.distinctBy{it.playRef}.take(5).map{
                        ranked[it.playRef] ?: LocalMediaCandidate(it.toSongInfo(),0.0,false,null)
                    }
                    if(found.isEmpty())PmMessage.info(activity,"未找到歌曲，已保留原候选")
                    else if(withContext(Dispatchers.IO){store.replacePendingCandidates(item.jobId,item.recordId,found)}){
                        selected=null;candidates=found
                    }else PmMessage.warning(activity,"任务状态已变化，请刷新")
                }catch(e:CancellationException){throw e}
                catch(_:Exception){PmMessage.warning(activity,"搜索失败，请重试")}
                finally{setLoading(false);render();update()}
            }
        }
        preview.setOnClickListener{
            val song=selected?.song ?:return@setOnClickListener
            if(busy)return@setOnClickListener
            setLoading(true);update()
            networkJob=activity.lifecycleScope.launch{
                try{
                    val raw=withTimeoutOrNull(20_000){lyrics.fetchMatchCandidate(song)}
                    val content=raw?.let(::validMatch)
                    if(sheet.dialog.isShowing){
                        val lines=content?.lines?.joinToString("\n"){it.lineText}.orEmpty()
                        PmMinimalDialog.show(activity,title=if(content?.hasWordTiming==true)"逐字歌词预览" else "歌词预览",
                            message=lines.ifBlank{"暂无有效歌词"},singleButton=true,messageMaxHeightDp=320,
                            messageGravity=Gravity.START,messageSelectable=true)
                    }
                }catch(e:CancellationException){throw e}
                catch(_:Exception){PmMessage.warning(activity,"歌词预览加载失败")}
                finally{setLoading(false);update()}
            }
        }
        coverPreview.setOnClickListener{
            val song=selected?.song ?:return@setOnClickListener
            val large=LocalMediaSheet(activity,"封面预览")
            val image=ImageView(activity).apply{
                adjustViewBounds=true;scaleType=ImageView.ScaleType.FIT_CENTER
                load(SongCoverUrl.getSongCover(song,SongCoverUrl.SIZE_PLAYER)){
                    placeholder(R.drawable.default_music_cover);error(R.drawable.default_music_cover)
                }
            }
            large.body.addView(image,LinearLayout.LayoutParams(-1,sheet.dp(280)))
            large.action("关闭"){large.dialog.dismiss()};large.show()
        }
        sheet.dialog.setOnDismissListener{networkJob?.cancel();PmMessage.unregister(sheet.dialog)}
        render();update();sheet.show()
    }
    private fun duration(ms:Long?):String=ms?.takeIf{it>0}?.let{
        "%d:%02d".format(it/60000,(it/1000)%60)
    } ?: "未知"
}
