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
class ConceptVipActivity : AppCompatActivity() {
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

    private fun login(target: String?) {
        if (activeSheet != null) return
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
            lifecycleScope.launch { service.qr.cancel(); activeSheet = null }
        }
        dialog.show()
        job = lifecycleScope.launch {
            try {
                var state = withContext(Dispatchers.IO) { service.qr.start(target) }
                while (dialog.isShowing) {
                    when (state.state) {
                        "completed" -> {
                            dialog.dismiss()
                            PmNotificationBanner.show(this@ConceptVipActivity, BannerSpec("concept-vip-login", "概念会员",
                                if (state.hasDeviceBinding) "账号登录成功" else "账号登录成功，设备尚未绑定"))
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
