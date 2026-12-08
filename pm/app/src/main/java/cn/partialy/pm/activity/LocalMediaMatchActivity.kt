package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.LinearLayout
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityLocalMediaMatchBinding
import cn.partialy.pm.localmedia.*
import cn.partialy.pm.lyric.LyricRepository
import cn.partialy.pm.network.search.SongSearchRepository
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.local.LocalCoverLoader
import cn.partialy.pm.ui.localmedia.*
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelect
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredSelectOption
import cn.partialy.pm.utils.LocalSongStore
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.core.view.updatePadding
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class LocalMediaMatchActivity:BaseActivity(){
    @Inject lateinit var tasks:LocalMediaMatchTaskStore
    @Inject lateinit var scheduler:LocalMediaMatchScheduler
    @Inject lateinit var songs:LocalSongStore
    @Inject lateinit var search:SongSearchRepository
    @Inject lateinit var lyrics:LyricRepository
    private lateinit var b:ActivityLocalMediaMatchBinding
    private lateinit var adapter:LocalMediaMatchTaskAdapter
    private var jobId:String?=null
    private var filter=Filter.ALL
    private var count=60
    private var refreshing:Job?=null
    private var busy=false
    private var totalFiltered=0
    private var actionSignature:String?=null

    private enum class Filter(val label:String,val states:Set<LocalMediaItemState>){
        ALL("全部",emptySet()),
        SUCCESS("成功",setOf(LocalMediaItemState.SUCCESS)),
        CONFIRM("待确认",setOf(LocalMediaItemState.WAITING_CONFIRMATION)),
        ERROR("异常",setOf(LocalMediaItemState.PARTIAL_SUCCESS,LocalMediaItemState.FAILED)),
        SKIPPED("跳过",setOf(LocalMediaItemState.SKIPPED))
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        b=ActivityLocalMediaMatchBinding.inflate(layoutInflater)
        setContentView(b.root)
        val night=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK==Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons=!night,lightNavigationBarIcons=!night)
        b.content.applySystemBarsInsets { bars -> b.content.updatePadding(top=bars.top,bottom=bars.bottom,left=bars.left,right=bars.right) }
        jobId=savedInstanceState?.getString("job") ?: intent.getStringExtra("job")
        filter=savedInstanceState?.getString("filter")?.let{runCatching{Filter.valueOf(it)}.getOrNull()} ?:Filter.ALL
        count=savedInstanceState?.getInt("count",60) ?:60
        b.backButton.setOnClickListener{finish()}
        b.historyButton.setOnClickListener{history()}
        b.filterButton.text=filter.label+" ▾"
        b.filterButton.setOnClickListener{
            PmAnchoredSelect.show(anchor=it,options=Filter.entries.map{f->PmAnchoredSelectOption(f,f.label)},
                selectedValue=filter,onSelected={f->
                    filter=f;count=60;b.filterButton.text=f.label+" ▾";b.taskList.scrollToPosition(0);refresh()
                })
        }
        adapter=LocalMediaMatchTaskAdapter(LocalCoverLoader(applicationContext,lifecycleScope),::openRow)
        b.taskList.layoutManager=LinearLayoutManager(this)
        b.taskList.adapter=adapter
        b.taskList.itemAnimator=null
        b.taskList.addOnScrollListener(object:RecyclerView.OnScrollListener(){
            override fun onScrolled(recyclerView:RecyclerView,dx:Int,dy:Int){
                if(dy<=0 || count>=totalFiltered)return
                val lm=recyclerView.layoutManager as LinearLayoutManager
                if(lm.findLastVisibleItemPosition()>=adapter.itemCount-8){
                    count=(count+60).coerceAtMost(totalFiltered)
                    refresh()
                }
            }
        })
        b.summary.isVisible=false
        b.filterBar.isVisible=false
        b.loading.start()
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED){
                tasks.revision.collect {
                    refresh()
                    refreshing?.join()
                    delay(250)
                }
            }
        }
    }

    override fun onSaveInstanceState(outState:Bundle){
        outState.putString("job",jobId);outState.putString("filter",filter.name);outState.putInt("count",count)
        super.onSaveInstanceState(outState)
    }

    private data class Snapshot(val progress:LocalMediaJobProgress?,val rows:List<LocalMediaTaskRow>,val total:Int)
    private fun refresh(){
        refreshing?.cancel()
        val wanted=jobId
        val selectedFilter=filter
        val limit=count
        refreshing=lifecycleScope.launch {
            try{
                val snapshot=withContext(Dispatchers.IO){
                    val id=wanted ?: tasks.activeJob()?.id ?: tasks.history(1).firstOrNull()?.id
                    val progress=id?.let(tasks::progress)
                    if(progress==null)Snapshot(null,emptyList(),0)
                    else {
                        val total=if(selectedFilter.states.isEmpty())progress.job.total else
                            progress.counts.filterKeys{it in selectedFilter.states}.values.sum()
                        val items=buildList{
                            var offset=0
                            val desired=minOf(limit,total)
                            while(offset<desired){
                                val page=tasks.items(progress.job.id,selectedFilter.states,minOf(100,desired-offset),offset)
                                if(page.isEmpty())break
                                addAll(page);offset+=page.size
                            }
                        }
                        val tracks=songs.queryTracksByIds(items.mapTo(hashSetOf()){it.recordId})
                        Snapshot(progress,items.map{LocalMediaTaskRow(it,tracks[it.recordId],tasks.matchLabel(it.recordId,it.signature))},total)
                    }
                }
                render(snapshot)
            }catch(e:CancellationException){throw e}
            catch(_:Exception){
                b.loading.isVisible=false
                b.emptyView.isVisible=true;b.emptyView.stateKind=PmStateKind.LIST_EMPTY;b.emptyView.text="任务读取失败，请重新进入"
            }
        }
    }

    private fun render(snapshot:Snapshot){
        val progress=snapshot.progress
        b.loading.isVisible=false
        b.summary.isVisible=progress!=null
        b.filterBar.isVisible=progress!=null
        totalFiltered=snapshot.total
        adapter.submitList(snapshot.rows)
        b.emptyView.isVisible=snapshot.rows.isEmpty()
        b.emptyView.stateKind=PmStateKind.LIST_EMPTY
        b.emptyView.text=if(progress==null)"暂无词图任务，可在本地音乐页面发起批量词图" else "当前筛选暂无歌曲"
        if(progress==null)return
        val job=progress.job;jobId=job.id
        val percent=if(job.total==0)0 else (progress.processed.toLong()*100/job.total).toInt().coerceIn(0,100)
        b.scopeText.text="${job.scopeLabel} · ${if(job.options.lyrics && job.options.covers)"歌词和封面" else if(job.options.lyrics)"仅歌词" else "仅封面"}"
        b.progressText.text="$percent%  ·  ${progress.processed}/${job.total}"
        b.progressBar.setProgressCompat(percent,false)
        fun n(state:LocalMediaItemState)=progress.counts[state]?:0
        b.countText.text="成功 ${n(LocalMediaItemState.SUCCESS)}  跳过 ${n(LocalMediaItemState.SKIPPED)}  待确认 ${n(LocalMediaItemState.WAITING_CONFIRMATION)}  异常 ${n(LocalMediaItemState.FAILED)+n(LocalMediaItemState.PARTIAL_SUCCESS)}"
        b.jobStatus.text=listOfNotNull(job.state.label(),if(progress.running>0)"${progress.running} 首处理中" else null,mediaError(job.error)).joinToString(" · ")
        val signature="${job.id}|${job.state}|${n(LocalMediaItemState.FAILED)+n(LocalMediaItemState.PARTIAL_SUCCESS)}|$busy"
        if(signature!=actionSignature){
            actionSignature=signature
            b.jobActions.removeAllViews()
            when{
                job.state==LocalMediaJobState.PAUSED -> action("继续",true){perform{scheduler.resume(job.id)}}
                job.state.runnable -> action("暂停",true){perform{scheduler.pause(job.id)}}
            }
            if(job.state.active)action("取消任务",false){
                PmMinimalDialog.show(this,title="取消词图任务",message="已经保存的词图将保留，未完成部分停止处理。",
                    confirmText="取消任务",confirmColor=getColor(R.color.pm_dialog_danger),onConfirm={perform{scheduler.cancel(job.id)}})
            }
            else if(n(LocalMediaItemState.FAILED)+n(LocalMediaItemState.PARTIAL_SUCCESS)>0)
                action("重试异常",true){perform{scheduler.retry(job.id)}}
            b.jobActions.isVisible=b.jobActions.childCount>0
        }
    }

    private fun action(label:String,primary:Boolean,click:()->Unit){
        val view=PmBottomSheet.createActionButton(this,label,if(primary)PmBottomSheet.ButtonStyle.PRIMARY else PmBottomSheet.ButtonStyle.SECONDARY,
            enabled=!busy,onClick=click)
        val dp=resources.displayMetrics.density
        b.jobActions.addView(view,LinearLayout.LayoutParams(0,(44*dp+.5f).toInt(),1f).apply{
            if(b.jobActions.childCount>0)marginStart=(8*dp+.5f).toInt()
        })
    }
    private fun perform(block:suspend()->Boolean){
        if(busy)return
        busy=true
        lifecycleScope.launch{
            try{if(!block())PmMessage.warning(this@LocalMediaMatchActivity,"任务状态已变化，或有其他活动任务")}
            catch(e:CancellationException){throw e}
            catch(_:Exception){PmMessage.warning(this@LocalMediaMatchActivity,"操作失败，请重试")}
            finally{busy=false;refresh()}
        }
    }
    private fun openRow(row:LocalMediaTaskRow){
        val item=row.item
        if(item.state==LocalMediaItemState.WAITING_CONFIRMATION && row.track!=null){
            lifecycleScope.launch{
                val candidates=withContext(Dispatchers.IO){tasks.candidates(item.jobId,item.recordId)}
                LocalMediaMatchConfirmSheet.show(this@LocalMediaMatchActivity,row,candidates,tasks,scheduler,search,lyrics,::refresh)
            }
        }else{
            val retry=item.state in setOf(LocalMediaItemState.FAILED,LocalMediaItemState.PARTIAL_SUCCESS)
            PmMinimalDialog.show(this,title=row.track?.song?.name ?: "歌曲详情",
                message=listOfNotNull("歌词：${item.lyric.label()}","封面：${item.cover.label()}",row.matchLabel,mediaError(item.error)).joinToString("\n"),
                singleButton=!retry,confirmText=if(retry)"重试" else "关闭",onConfirm={
                    if(retry)perform{scheduler.retry(item.jobId,item.recordId)}
                })
        }
    }

    private fun history(){
        val sheet=LocalMediaSheet(this,"词图任务历史")
        var offset=0
        var loading=false
        val more=sheet.action("加载更多"){}
        fun load(){
            if(loading)return
            loading=true;more.isEnabled=false
            lifecycleScope.launch {
                try{
                    val page=withContext(Dispatchers.IO){tasks.history(20,offset)}
                    if(!sheet.dialog.isShowing)return@launch
                    if(page.isEmpty()&&offset==0)sheet.paragraph("暂无历史任务")
                    page.forEach{job->
                        val time=java.text.SimpleDateFormat("MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(job.createdAt))
                        val line=sheet.paragraph("${job.scopeLabel} · ${job.total} 首\n$time · ${job.state.label()}",true)
                        line.setOnClickListener{
                            jobId=job.id;filter=Filter.ALL;count=60;b.filterButton.text="全部 ▾"
                            actionSignature=null;b.taskList.scrollToPosition(0);sheet.dialog.dismiss();refresh()
                        }
                    }
                    offset+=page.size
                    more.isVisible=page.size==20
                }finally{loading=false;more.isEnabled=true}
            }
        }
        more.setOnClickListener{load()}
        sheet.action("关闭",true){sheet.dialog.dismiss()}
        sheet.show();load()
    }
    companion object{
        fun open(context:Context,id:String?=null){
            context.startActivity(Intent(context,LocalMediaMatchActivity::class.java).apply{
                putExtra("job",id)
            })
        }
    }
}
