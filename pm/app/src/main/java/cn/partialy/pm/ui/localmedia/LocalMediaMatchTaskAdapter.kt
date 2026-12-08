package cn.partialy.pm.ui.localmedia

import android.view.LayoutInflater
import android.view.ViewGroup
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemLocalMediaMatchTaskBinding
import cn.partialy.pm.localmedia.*
import cn.partialy.pm.utils.LocalLibraryTrack
import cn.partialy.pm.ui.local.LocalCoverLoader
import kotlinx.coroutines.Job

internal data class LocalMediaTaskRow(val item: LocalMediaMatchItem,val track: LocalLibraryTrack?,val matchLabel: String?)

internal fun LocalMediaItemState.label(): String = when(this){
    LocalMediaItemState.PENDING->"待处理"
    LocalMediaItemState.RUNNING->"匹配中"
    LocalMediaItemState.WAITING_CONFIRMATION->"待确认"
    LocalMediaItemState.SUCCESS->"已完成"
    LocalMediaItemState.PARTIAL_SUCCESS->"部分成功"
    LocalMediaItemState.SKIPPED->"已跳过"
    LocalMediaItemState.FAILED->"异常"
    LocalMediaItemState.CANCELLED->"已取消"
}
internal fun LocalMediaResourceState.label():String = when(this){
    LocalMediaResourceState.PENDING->"待补全"
    LocalMediaResourceState.SUCCESS->"成功"
    LocalMediaResourceState.SKIPPED->"无需处理"
    LocalMediaResourceState.FAILED->"未补全"
    LocalMediaResourceState.WAITING_CONFIRMATION->"待确认"
}
internal fun LocalMediaJobState.label():String=when(this){
    LocalMediaJobState.QUEUED->"等待调度 / 连接网络"
    LocalMediaJobState.RUNNING->"匹配中"
    LocalMediaJobState.WAITING_NETWORK->"等待网络或退避"
    LocalMediaJobState.PAUSED->"已暂停"
    LocalMediaJobState.COMPLETED->"已完成"
    LocalMediaJobState.PARTIAL_COMPLETED->"处理结束，存在待确认或异常"
    LocalMediaJobState.CANCELLED->"已取消"
}
internal fun mediaError(code:String?):String?=when(code){
    null->null
    "FILE_CHANGED"->"文件已变更，请重新创建任务"
    "FILE_UNREADABLE"->"文件无法读取，请检查授权"
    "SOURCE_UNAVAILABLE"->"酷狗搜索已停用，请检查音源配置"
    "NO_CANDIDATE"->"未找到匹配歌曲"
    "LOW_CONFIDENCE"->"匹配置信度不足"
    "LYRIC_NOT_FOUND"->"未找到有效歌词"
    "WORD_LYRIC_NOT_FOUND"->"未找到逐字歌词，保留原词"
    "COVER_NOT_FOUND"->"未找到封面"
    "LYRIC_AND_COVER_NOT_FOUND"->"未找到有效词图"
    "NETWORK_RETRY"->"网络异常，等待重试"
    "NETWORK_FAILED"->"网络异常，重试次数已用完"
    "STORAGE_FULL"->"存储空间不足"
    else->"匹配失败"
}

internal class LocalMediaMatchTaskAdapter(private val covers:LocalCoverLoader,
    private val onClick:(LocalMediaTaskRow)->Unit):ListAdapter<LocalMediaTaskRow,LocalMediaMatchTaskAdapter.Holder>(Diff){
    override fun onCreateViewHolder(parent:ViewGroup,viewType:Int)=Holder(
        ItemLocalMediaMatchTaskBinding.inflate(LayoutInflater.from(parent.context),parent,false))
    override fun onBindViewHolder(holder:Holder,position:Int)=holder.bind(getItem(position))
    override fun onViewRecycled(holder:Holder){holder.coverJob?.cancel();super.onViewRecycled(holder)}
    inner class Holder(private val b:ItemLocalMediaMatchTaskBinding):RecyclerView.ViewHolder(b.root){
        var coverJob:Job?=null
        fun bind(row:LocalMediaTaskRow){
            val item=row.item
            val song=row.track?.song
            b.title.text=song?.name?.ifBlank { row.track?.displayName.orEmpty() } ?: "歌曲已移除"
            b.subtitle.text=listOfNotNull(song?.artist?.takeIf{it.isNotBlank()},row.matchLabel,mediaError(item.error))
                .joinToString(" · ").ifBlank{"本地歌曲"}
            b.resourceStatus.text="词：${item.lyric.label()}    图：${item.cover.label()}"
            b.status.text=item.state.label()
            b.status.setTextColor(b.root.context.getColor(when(item.state){
                LocalMediaItemState.SUCCESS,LocalMediaItemState.RUNNING->R.color.blue_selected
                LocalMediaItemState.FAILED,LocalMediaItemState.PARTIAL_SUCCESS->R.color.pm_dialog_danger
                else->R.color.search_text_secondary
            }))
            coverJob?.cancel()
            b.cover.setImageResource(R.drawable.default_music_cover)
            coverJob=row.track?.reference?.let{covers.bind(b.cover,it)}
            b.root.setOnClickListener{onClick(row)}
        }
    }
    private object Diff:DiffUtil.ItemCallback<LocalMediaTaskRow>(){
        override fun areItemsTheSame(a:LocalMediaTaskRow,b:LocalMediaTaskRow)=a.item.jobId==b.item.jobId && a.item.recordId==b.item.recordId
        override fun areContentsTheSame(a:LocalMediaTaskRow,b:LocalMediaTaskRow)=a==b
    }
}
