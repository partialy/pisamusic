package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityCredentialContributionHistoryBinding
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.cookie.MusicCredentialContributionRepository
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CredentialContributionHistoryActivity : BaseActivity() {
    @Inject lateinit var repository: MusicCredentialContributionRepository
    private lateinit var binding: ActivityCredentialContributionHistoryBinding
    private var job: Job?=null
    private var currentUser=""
    private var offset=0
    private var rewardMode=false
    private var loadGeneration=0L
    private val rendered=mutableSetOf<String>()
    override fun onCreate(savedInstanceState:Bundle?) {
        binding=ActivityCredentialContributionHistoryBinding.inflate(layoutInflater)
        setContentView(binding.root);super.onCreate(savedInstanceState)
        val night=resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons=!night,lightNavigationBarIcons=!night)
        binding.root.applySystemBarsInsets(protectIme=true){bars->binding.statusBarSpacer.updateLayoutParams{height=bars.top};binding.contentScroll.updatePadding(bottom=bars.bottom)}
        binding.backButton.setOnClickListener{finish()}
        binding.refreshButton.setOnClickListener{load(true)}
        binding.rewardModeButton.setOnClickListener{
            rewardMode=!rewardMode
            binding.rewardModeButton.text=if(rewardMode)"返回投稿记录" else "查看已发放奖励"
            load(true)
        }
        binding.loadMoreButton.setOnClickListener{load(false)}
    }
    override fun onResume(){super.onResume();load(true)}
    private fun load(reset:Boolean){
        val user=AccountSessionStore.read(this).user.id
        if(reset){loadGeneration++;job?.cancel();binding.historyRows.removeAllViews();rendered.clear();offset=0;currentUser=user}
        val generation=loadGeneration
        val accountGeneration=AccountSessionStore.libraryGeneration
        val rewardsOnly=rewardMode
        fun current()=generation==loadGeneration && AccountSessionStore.libraryGeneration==accountGeneration && currentUser==user && AccountSessionStore.read(this).user.id==user
        if(user.isBlank()){binding.summaryText.text="请先登录 Pisa Music";binding.loadMoreButton.isVisible=false;return}
        if(job?.isActive==true&&!reset)return
        binding.loadingView.isVisible=true
        binding.loadMoreButton.isEnabled=false
        job=lifecycleScope.launch{
            try{
                if(rewardsOnly){
                    val data=repository.rewards(offset)
                    if(!current())return@launch
                    binding.summaryText.text=if(data.total==0L)"暂无已发放奖励" else "已发放奖励 · 共 ${data.total} 条"
                    data.list.forEach { r ->
                        if(rendered.add("reward:"+r.credentialId+":"+r.dayKey)){
                            val time=if(r.updatedAt>0) java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",java.util.Locale.CHINA).format(java.util.Date(r.updatedAt)) else ""
                            addRow(sourceName(r.source)+" · +${r.amount} 次","结算 ${r.dayKey} · 有效请求 ${r.eligibleCount} 次"+(if(time.isNotEmpty())"\n发放时间：$time" else ""),null)
                        }
                    }
                    offset=data.offset+data.limit
                    binding.loadMoreButton.isVisible=data.hasMore
                    return@launch
                }
                val data=repository.mine(offset)
                if(!current())return@launch
                binding.summaryText.text="有效投稿 ${data.summary?.activeAccountCount?:0} 个 · 累计获得 ${data.summary?.totalDownloadsEarned?:0} 次"
                data.list.forEach { a ->
                    if(rendered.add("account:"+a.id)) addRow(sourceName(a.source),if(a.withdrawnAt!=null)"已撤回" else if(a.enabled==1)"生效中 · 今日 ${a.todayCount} 次" else "已停用",
                        if(a.withdrawnAt==null) a.id else null)
                }
                data.submissions.forEach{s->
                    if(rendered.add("submission:"+s.submissionId)) addRow(sourceName(s.source),decision(s.decision)+(s.reason?.let{"\n"+it}?:""),if(s.decision=="pending")s.submissionId else null)
                }
                if(rendered.isEmpty())binding.summaryText.text="暂无投稿记录"
                offset+=100
                binding.loadMoreButton.isVisible=data.hasMore||data.submissions.size>=100
            }catch(c:CancellationException){throw c}
            catch(e:Exception){if(current())PmMessage.error(this@CredentialContributionHistoryActivity,e.message?:"查询记录失败")}
            finally{if(generation==loadGeneration){binding.loadingView.isVisible=false;binding.loadMoreButton.isEnabled=true}}
        }
    }
    private fun addRow(title:String,subtitle:String,withdrawId:String?){
        val card=MaterialCardView(this).apply{
            radius=dp(16).toFloat();cardElevation=0f;strokeWidth=0;setCardBackgroundColor(androidx.core.content.ContextCompat.getColor(context,R.color.white_black_bg))
            layoutParams=LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,ViewGroup.LayoutParams.WRAP_CONTENT).apply{bottomMargin=dp(10)}
        }
        val body=LinearLayout(this).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(16),dp(12),dp(16),dp(12))}
        body.addView(TextView(this).apply{text=title;textSize=16f;setTypeface(typeface,android.graphics.Typeface.BOLD)})
        body.addView(TextView(this).apply{text=subtitle;textSize=13f;setTextColor(androidx.core.content.ContextCompat.getColor(context,R.color.text_secondary));setPadding(0,dp(5),0,0)})
        if(withdrawId!=null)body.addView(MaterialButton(this,null,com.google.android.material.R.attr.materialButtonOutlinedStyle).apply{
            text="撤回投稿";setOnClickListener{withdraw(withdrawId)}
        },LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,dp(48)).apply{topMargin=dp(6)})
        card.addView(body);binding.historyRows.addView(card)
    }
    private fun withdraw(id:String){
        val user=currentUser
        PmMinimalDialog.show(this,title="撤回投稿",message="撤回后停止使用此账号并清除服务端凭据，已获得的权益保留。",cancelText=getString(R.string.cancel),confirmText="确认撤回",onConfirm={
            lifecycleScope.launch{
                try{repository.withdraw(id,user);PmMessage.success(this@CredentialContributionHistoryActivity,"投稿已撤回");load(true)}
                catch(c:CancellationException){throw c}
                catch(e:Exception){PmMessage.error(this@CredentialContributionHistoryActivity,e.message?:"撤回失败")}
            }
        })
    }
    private fun sourceName(source:String)=when(source){"kg"->"酷狗音乐";"wy"->"网易云音乐";"qq"->"QQ 音乐";else->source.uppercase()}
    private fun decision(value:String)=when(value){"approved"->"审核通过";"pending"->"待审核";"rejected"->"未通过";"expired"->"已过期";"no_vip"->"未开通会员";"withdrawn"->"已撤回";"granted"->"已发放";"zero"->"无奖励";"skipped"->"已跳过";"failed"->"失败";else->"处理中"}
    private fun dp(value:Int)=(resources.displayMetrics.density*value).toInt()
    companion object{fun start(context:Context){context.startActivity(Intent(context,CredentialContributionHistoryActivity::class.java));AppActivityTransitions.applyForward(context)}}
}
