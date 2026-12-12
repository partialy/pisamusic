package cn.partialy.pm.activity

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.api.ConceptVipResponse
import cn.partialy.pm.conceptvip.auth.DeviceBindingResult
import cn.partialy.pm.conceptvip.contribution.ConceptContributionClient
import cn.partialy.pm.network.discovery.ServiceDiscoveryManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import cn.partialy.pm.databinding.ActivityConceptVipBinding
import cn.partialy.pm.ui.banner.BannerSpec
import cn.partialy.pm.ui.banner.PmNotificationBanner
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Local account page remains independent of the Pisa user session. */
@AndroidEntryPoint
class ConceptVipActivity : AppCompatActivity() {
    @Inject lateinit var discovery: ServiceDiscoveryManager
    private lateinit var contribution: ConceptContributionClient
    private var contributionBusy = false
    private lateinit var binding: ActivityConceptVipBinding
    private lateinit var service: ConceptVipService
    private var activeSheet: com.google.android.material.bottomsheet.BottomSheetDialog? = null
    private var refreshJob: Job? = null
    private val formatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.of("Asia/Shanghai"))
    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityConceptVipBinding.inflate(layoutInflater)
        setContentView(binding.root)
        service = ConceptVipService(this)
        contribution = ConceptContributionClient(this, discovery)
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK == android.content.res.Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        binding.root.applySystemBarsInsets { bars -> binding.root.updatePadding(top = bars.top, bottom = bars.bottom) }
        binding.backButton.setOnClickListener { finish() }
        binding.actionRow.addView(PmBottomSheet.createActionButton(this, "添加账号", PmBottomSheet.ButtonStyle.PRIMARY) { login(null) })
        refresh()
    }

    private fun label(value: String, size: Float = 14f, secondary: Boolean = false) = TextView(this).apply {
        text = value; textSize = size
        setTextColor(ContextCompat.getColor(this@ConceptVipActivity, if (secondary) R.color.text_secondary else R.color.colorOnBgNormal))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun queryHistory(uid: String) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result = service.history(uid)
                val month = java.time.YearMonth.parse(result.month)
                val byDate = result.records.associateBy { it.date }
                val message = buildString {
                    append("仅显示上游明确返回的状态，— 表示未确认。\n")
                    if (result.state == "unknown") append("暂未取得可确认的记录，不代表本月没有领取。\n")
                    for(day in 1..month.lengthOfMonth()){
                        val key=month.atDay(day).toString()
                        append("\n$day 日  ")
                        append(when(byDate[key]?.received){true->"已领";false->"未领";null->"—"})
                    }
                }
                PmMinimalDialog.show(this@ConceptVipActivity,title="${result.month} 领取记录",message=message,
                    singleButton=true,messageMaxHeightDp=400,messageGravity=Gravity.START)
            } catch(c:CancellationException){throw c}
            catch(_:Exception){PmMessage.warning(this@ConceptVipActivity,"领取记录查询失败，请稍后重试")}
            finally{contributionBusy=false}
        }
    }

    private fun querySync(uid: String) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result=contribution.syncState(uid)
                if(result==null){
                    PmMessage.warning(this@ConceptVipActivity,"当前设备暂无可关联的已审核投稿")
                    contributionBusy=false
                    return@launch
                }
                val state=result.state
                val ticket=result.revokeTicket
                val message=buildString{
                    append("投稿登录方式："+when(state.loginMode){"client_login"->"客户端";"server_login"->"Server";else->"未知"})
                    append("\n刷新责任方："+if(state.refreshOwner=="client")"客户端" else "Server")
                    append("\n自动同步："+if(state.autoSync)"已启用" else "未启用")
                    append("\n当前凭据版本：${state.revision}")
                    append(if(ticket!=null)"\n\n本地自动换票尚未通过联调。撤销客户端同步授权后，不会自动恢复管理员暂停的 Server 刷新任务。" else "\n\n本地自动换票未验证，暂不开放接管。")
                }
                if(ticket==null){
                    PmMinimalDialog.show(this@ConceptVipActivity,title="凭据同步",message=message,singleButton=true)
                    contributionBusy=false
                }else{
                    val dialog=PmMinimalDialog.show(this@ConceptVipActivity,title="凭据同步",message=message,
                        cancelText="关闭",confirmText="撤销授权",
                        onCancel={contribution.cancelRevoke(ticket);contributionBusy=false},
                        onConfirm={
                            lifecycleScope.launch {
                                try{contribution.revokeSync(ticket);PmMessage.success(this@ConceptVipActivity,"已撤销客户端同步授权")}
                                catch(c:CancellationException){throw c}
                                catch(_:Exception){PmMessage.warning(this@ConceptVipActivity,"撤销未确认，请重新查询状态")}
                                finally{contribution.cancelRevoke(ticket);contributionBusy=false}
                            }
                        })
                    dialog.setOnCancelListener { contribution.cancelRevoke(ticket);contributionBusy=false }
                }
            }catch(c:CancellationException){contributionBusy=false;throw c}
            catch(_:Exception){contributionBusy=false;PmMessage.warning(this@ConceptVipActivity,"同步状态查询失败")}
        }
    }

    private fun prepareRenewal(uid:String) {
        if(contributionBusy||activeSheet!=null)return
        contributionBusy=true
        lifecycleScope.launch {
            try{
                val result=contribution.syncState(uid)
                val ticket=result?.revokeTicket
                if(ticket==null||!result.state.autoSync||result.pendingConflict){
                    ticket?.let{contribution.cancelRevoke(it)}
                    PmMessage.warning(this@ConceptVipActivity,if(result?.pendingConflict==true)"同步已停止，请重新授权投稿" else "客户端同步尚未获授权")
                    contributionBusy=false
                    return@launch
                }
                val retry=result.pendingSync
                val dialog=PmMinimalDialog.show(this@ConceptVipActivity,title=if(retry)"重试原同步" else "扫码续登并同步",
                    message=if(retry)"仅重试上一笔未确认的同步请求，不更换原凭据版本或幂等编号。" else "继续后将重新扫码登录，并把本人账号的新凭据提交至已授权的 Pisa Music Server，不会新建投稿。",
                    cancelText="取消",confirmText="继续",
                    onCancel={contribution.cancelRevoke(ticket);contributionBusy=false},
                    onConfirm={
                        contributionBusy=false
                        if(retry)lifecycleScope.launch{
                            contributionBusy=true
                            try{notifyRenewal(contribution.retryRenewal(ticket))}
                            catch(c:CancellationException){throw c}
                            catch(_:Exception){PmMessage.warning(this@ConceptVipActivity,"同步未确认，请查询状态")}
                            finally{contribution.cancelRevoke(ticket);contributionBusy=false}
                        }else login(uid,ticket)
                    })
                dialog.setOnCancelListener { contribution.cancelRevoke(ticket);contributionBusy=false }
            }catch(c:CancellationException){contributionBusy=false;throw c}
            catch(_:Exception){contributionBusy=false;PmMessage.warning(this@ConceptVipActivity,"同步授权查询失败")}
        }
    }

    private fun notifyRenewal(result:String){
        if(result=="synced")PmMessage.success(this,"凭据同步已确认")
        else if(result=="unchanged")PmMessage.success(this,"凭据未变更，无需同步")
        else PmMessage.warning(this,if(result=="conflict")"同步已停止，请核对授权或重新授权投稿" else "同步未确认，请查询凭据同步状态")
    }

    private fun queryContribution(uid: String) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val result = contribution.status(uid)
                val message = when(result?.decision) {
                    null -> "当前设备暂无关联投稿"
                    "approved" -> if(result.enabled) "投稿已通过" else "投稿已通过，当前未启用"
                    "pending" -> "等待审核"
                    "unknown" -> "投稿结果尚未确认"
                    "expired" -> "凭据失效"
                    "no_vip" -> "会员条件不满足"
                    else -> "投稿未通过"
                }
                PmMinimalDialog.show(this@ConceptVipActivity,title="投稿状态",message=message,singleButton=true)
            } catch(c:CancellationException){throw c}
            catch(_:Exception){PmMessage.warning(this@ConceptVipActivity,"投稿状态查询失败，请检查登录及网络")}
            finally{contributionBusy=false}
        }
    }

    private fun prepareContribution(uid: String, reauthorize:Boolean=false) {
        if (contributionBusy) return
        contributionBusy = true
        lifecycleScope.launch {
            try {
                val consent = contribution.prepare(uid,reauthorize)
                val dialog = PmMinimalDialog.show(this@ConceptVipActivity, title = if(consent.updating) "重新授权投稿" else "投稿萤火",
                    message = "账号 UID：${consent.userid}\n确认后将向 Pisa Music Server 提交此账号的完整登录凭据及设备标识。请仅授权本人账号。\n${if(consent.updating) "将更新原投稿，自动同步保持关闭。\n" else ""}\n${consent.consentText}",
                    cancelText = "取消", confirmText = "同意并投稿", messageMaxHeightDp = 320,
                    onCancel = { contribution.cancel(consent.id); contributionBusy = false },
                    onConfirm = {
                        lifecycleScope.launch {
                            try {
                                val result = contribution.submit(consent.id)
                                val message = when (result.decision) {
                                    "approved" -> if(result.enabled) "投稿已通过" else "投稿已通过，当前未启用"
                                    "pending" -> "投稿已提交，等待审核"
                                    "no_vip" -> "会员权益不满足投稿条件"
                                    "expired" -> "账号凭据已失效"
                                    else -> "投稿未通过"
                                }
                                if(result.decision in setOf("approved","pending")) PmMessage.success(this@ConceptVipActivity,message)
                                else PmMessage.warning(this@ConceptVipActivity,message)
                            } catch(c:CancellationException){throw c}
                            catch(e:Exception){
                                PmMessage.warning(this@ConceptVipActivity,"投稿结果未确认，请到萤火计划查询记录")
                            } finally { contributionBusy = false }
                        }
                    })
                // Cancel outside the dialog also releases the preparation lock.
                dialog.setOnCancelListener { contribution.cancel(consent.id); contributionBusy = false }
            } catch(c:CancellationException){contributionBusy = false;throw c}
            catch(e:Exception){contributionBusy = false;PmMessage.warning(this@ConceptVipActivity,e.message ?: "暂时无法投稿")}
        }
    }

    private fun refresh() {
        refreshJob?.cancel()
        refreshJob = lifecycleScope.launch {
            try {
                val accounts = service.list()
                binding.accounts.removeAllViews()
                if (accounts.isEmpty()) binding.accounts.addView(label("暂无概念版账号", secondary = true))
                accounts.forEach { renderAccount(it) }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "无法读取本地概念会员账号") }
        }
    }

    private fun renderAccount(account: ConceptVipAccountView) {
        val group = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            setBackgroundColor(ContextCompat.getColor(this@ConceptVipActivity, R.color.white_black_bg))
        }
        val params = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) }
        binding.accounts.addView(group, params)
        group.addView(label(account.nickname.ifBlank { "概念版账号" }, 16f))
        group.addView(label("UID：${account.userid} · " + if (account.hasDeviceBinding) "设备已绑定" else "设备待绑定", secondary = true))
        val status = label("会员状态：尚未查询", secondary = true)
        group.addView(status)
        if (!account.hasDeviceBinding) group.addView(PmBottomSheet.createActionButton(this, "补绑设备", PmBottomSheet.ButtonStyle.SECONDARY) {
            lifecycleScope.launch {
                try {
                    when (service.bindDevice(account.userid)) {
                        DeviceBindingResult.BOUND, DeviceBindingResult.ALREADY_BOUND -> { PmMessage.success(this@ConceptVipActivity, "设备绑定成功"); refresh() }
                        DeviceBindingResult.BUSY -> PmMessage.warning(this@ConceptVipActivity, "设备注册正在进行或处于冷却期")
                        else -> PmMessage.warning(this@ConceptVipActivity, "设备注册未确认，请稍后重试")
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "设备注册失败") }
            }
        })
        group.addView(PmBottomSheet.createActionButton(this, "查询会员", PmBottomSheet.ButtonStyle.SECONDARY) {
            lifecycleScope.launch {
                status.text = "正在查询会员"
                try {
                    status.text = when (val result = service.vip(account.userid)) {
                        is ConceptVipResponse.VipSnapshot.Unknown -> "会员状态暂无法确认"
                        is ConceptVipResponse.VipSnapshot.Known -> result.entries.joinToString("\n") {
                            val end = it.endAt?.let { ms -> formatter.format(Instant.ofEpochMilli(ms)) + "（北京时间）" } ?: "暂无到期时间"
                            "${it.productType} · ${if (it.active) "有效" else "未生效"} · $end"
                        }.ifBlank { "未查询到会员权益" }
                    }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { status.text = "会员状态查询失败，请重试" }
            }
        })
        if (account.hasDeviceBinding) group.addView(PmBottomSheet.createActionButton(this, "领取记录", PmBottomSheet.ButtonStyle.SECONDARY) { queryHistory(account.userid) })
        if (account.hasDeviceBinding) group.addView(PmBottomSheet.createActionButton(this, "投稿萤火", PmBottomSheet.ButtonStyle.SECONDARY) { prepareContribution(account.userid) })
        if (account.hasDeviceBinding) group.addView(PmBottomSheet.createActionButton(this, "重新授权投稿", PmBottomSheet.ButtonStyle.SECONDARY) { prepareContribution(account.userid,true) })
        group.addView(PmBottomSheet.createActionButton(this, "投稿状态", PmBottomSheet.ButtonStyle.SECONDARY) { queryContribution(account.userid) })
        group.addView(PmBottomSheet.createActionButton(this, "凭据同步", PmBottomSheet.ButtonStyle.SECONDARY) { querySync(account.userid) })
        if(account.hasDeviceBinding)group.addView(PmBottomSheet.createActionButton(this, "续登同步", PmBottomSheet.ButtonStyle.SECONDARY) { prepareRenewal(account.userid) })
        group.addView(PmBottomSheet.createActionButton(this, "重新登录", PmBottomSheet.ButtonStyle.SECONDARY) { login(account.userid) })
        group.addView(PmBottomSheet.createActionButton(this, "删除本地账号", PmBottomSheet.ButtonStyle.WEAK) {
            PmMinimalDialog.show(this, title = "删除账号", message = "仅删除本地账号，不撤回已有萤火投稿。",
                cancelText = "取消", confirmText = "删除", confirmColor = ContextCompat.getColor(this, R.color.pm_dialog_danger),
                onConfirm = {
                    lifecycleScope.launch {
                        try { service.remove(account.userid); refresh() }
                        catch (cancelled: CancellationException) { throw cancelled }
                        catch (_: Exception) { PmMessage.warning(this@ConceptVipActivity, "删除账号失败") }
                    }
                })
        })
    }

    private fun login(target: String?,syncTicket:String?=null) {
        if (activeSheet != null) {syncTicket?.let{contribution.cancelRevoke(it)};return}
        val dialog = PmBottomSheet.createDialog(this)
        activeSheet = dialog
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(20), dp(16), dp(20), dp(16))
        }
        content.addView(label("扫码登录", 18f))
        val status = label("正在获取登录二维码", secondary = true)
        content.addView(status)
        val image = ImageView(this).apply { contentDescription = "概念版登录二维码"; isVisible = false; setBackgroundColor(Color.WHITE) }
        content.addView(image, LinearLayout.LayoutParams(dp(216), dp(216)))
        content.addView(PmBottomSheet.createActionButton(this, "关闭", PmBottomSheet.ButtonStyle.SECONDARY) { dialog.dismiss() })
        dialog.setContentView(content)
        PmBottomSheet.applyNavigationBarInsetPadding(content)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = .9f) }
        var job: Job? = null
        dialog.setOnDismissListener {
            job?.cancel()
            image.setImageDrawable(null)
            syncTicket?.let{contribution.cancelRevoke(it)}
            lifecycleScope.launch { service.qr.cancel(); activeSheet = null }
        }
        dialog.show()
        job = lifecycleScope.launch {
            try {
                val context=syncTicket?.let{contribution.beginRenewal(requireNotNull(target),it)}
                var state = withContext(Dispatchers.IO) { service.qr.start(target,context?.capture?.localRevision) }
                while (dialog.isShowing) {
                    when (state.state) {
                        "completed" -> {
                            val syncResult=if(context!=null){status.text="正在确认凭据同步";state.committedRevision?.let{contribution.finishRenewal(context,it)}?:"skipped"}else null
                            dialog.dismiss()
                            PmNotificationBanner.show(this@ConceptVipActivity, BannerSpec("concept-vip-login", "概念会员",
                                if (state.hasDeviceBinding) "账号登录成功" else "账号登录成功，设备尚未绑定"))
                            syncResult?.let{notifyRenewal(it)}
                            refresh()
                            return@launch
                        }
                        "expired" -> { status.text = "二维码已过期，请关闭后重新获取"; image.isVisible = false; return@launch }
                        "confirming" -> status.text = "已扫码，请在手机上确认"
                        "unknown" -> status.text = "登录状态暂无法确认"
                        else -> status.text = "请使用酷狗扫码登录"
                    }
                    if (!image.isVisible && state.qrUrl != null) {
                        val qrUrl = requireNotNull(state.qrUrl)
                        val bitmap = withContext(Dispatchers.Default) { qrBitmap(qrUrl) }
                        image.setImageBitmap(bitmap); image.isVisible = true
                    }
                    delay(maxOf(500L, state.nextPollAt - System.currentTimeMillis()))
                    state = service.pollQr(state.id)
                }
            } catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { status.text = "登录请求失败，请关闭后重新尝试"; image.isVisible = false }
        }
    }

    private fun qrBitmap(value: String): Bitmap {
        val size = 540
        val matrix = QRCodeWriter().encode(value, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 3))
        val pixels = IntArray(size * size) { if (matrix[it % size, it / size]) Color.BLACK else Color.WHITE }
        return Bitmap.createBitmap(pixels, size, size, Bitmap.Config.RGB_565)
    }
    override fun onDestroy() { activeSheet?.dismiss(); super.onDestroy() }
}
