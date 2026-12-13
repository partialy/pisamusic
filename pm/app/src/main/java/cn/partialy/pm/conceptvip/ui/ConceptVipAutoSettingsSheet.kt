package cn.partialy.pm.conceptvip.ui

import android.app.TimePickerDialog
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.schedule.ConceptVipAlarmScheduler
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSheetLayout
import cn.partialy.pm.ui.widget.PmSwitch
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.checkbox.MaterialCheckBox
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 概念会员自动领取设置 BottomSheet（升级替换原只读状态检查）：
 * 支持每日定时开关、时间窗口随机 / 固定时刻、打开即领、系统通知、单账号开关与精确闹钟权限引导。
 */
internal object ConceptVipAutoSettingsSheet {

    private val localFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    fun show(
        activity: FragmentActivity,
        service: ConceptVipService,
        accounts: List<ConceptVipAccountView>,
        initial: ConceptVipAutoSettings,
        onSaved: (ConceptVipAutoSettings) -> Unit,
        onDismiss: () -> Unit = {},
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        fun dp(v: Int) = (v * density + 0.5f).toInt()

        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(20), dp(8), dp(20), dp(14))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        fun label(text: String, size: Float = 14f, secondary: Boolean = false, bold: Boolean = false) =
            TextView(activity).apply {
                this.text = text
                textSize = size
                if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (secondary) R.color.text_secondary else R.color.colorOnBgNormal,
                    )
                )
                setPadding(0, dp(4), 0, dp(4))
            }

        root.addView(label("自动领取设置", size = 18f, bold = true))

        val scroll = ScrollView(activity).apply { tag = "pm_sheet_body" }
        val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(body, ViewGroup.LayoutParams(-1, -2))
        root.addView(scroll, LinearLayout.LayoutParams(-1, -2))

        body.addView(
            label(
                "在设备本地直连官方接口自动执行每日概念会员领取（听歌、广告、一天 VIP 与升级）。默认关闭，开启后仅对勾选账号生效。",
                size = 13f,
                secondary = true,
            )
        )

        var mode = initial.mode
        var startMin = initial.startMinute
        var endMin = initial.endMinute
        val selected = initial.accounts.intersect(accounts.map { it.userid }.toSet()).toMutableSet()

        fun switchRow(title: String, subtitle: String?, checked: Boolean): PmSwitch {
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            val texts = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(12) }
            }
            texts.addView(label(title, size = 15f))
            if (!subtitle.isNullOrBlank()) texts.addView(label(subtitle, size = 12f, secondary = true))
            val sw = PmSwitch(activity).apply { isChecked = checked }
            row.addView(texts)
            row.addView(sw)
            body.addView(row)
            return sw
        }

        val dailySwitch = switchRow(
            "每日定时自动领取",
            "通过系统闹钟与前台服务在息屏时自动执行，每日仅领取一次",
            initial.autoEnabled,
        )

        val modeControl = PmSegmentedControl(activity).apply {
            setStyle(PmSegmentStyle(heightDp = 36f))
            submitItems(
                listOf(
                    PmSegmentItem(ConceptVipAutoSettings.MODE_WINDOW, "时间窗口随机"),
                    PmSegmentItem(ConceptVipAutoSettings.MODE_FIXED, "固定时刻"),
                ),
                selectedId = mode,
                animate = false,
            )
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = dp(6)
                bottomMargin = dp(8)
            }
        }
        body.addView(modeControl)

        fun fmt(minute: Int) = "%02d:%02d".format(minute / 60, minute % 60)

        val timeRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(6) }
        }
        lateinit var startBtn: TextView
        lateinit var endBtn: TextView
        startBtn = PmBottomSheet.createActionButton(
            activity,
            if (mode == ConceptVipAutoSettings.MODE_WINDOW) "开始 ${fmt(startMin)}" else "时刻 ${fmt(startMin)}",
            PmBottomSheet.ButtonStyle.SECONDARY,
        ) {
            TimePickerDialog(
                activity,
                { _, h, m ->
                    startMin = h * 60 + m
                    if (mode == ConceptVipAutoSettings.MODE_WINDOW && endMin <= startMin) {
                        endMin = minOf(startMin + 60, 1439)
                        endBtn.text = "结束 ${fmt(endMin)}"
                    }
                    startBtn.text = if (mode == ConceptVipAutoSettings.MODE_WINDOW) "开始 ${fmt(startMin)}" else "时刻 ${fmt(startMin)}"
                },
                startMin / 60,
                startMin % 60,
                true,
            ).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f)
        }
        endBtn = PmBottomSheet.createActionButton(
            activity,
            "结束 ${fmt(endMin)}",
            PmBottomSheet.ButtonStyle.SECONDARY,
        ) {
            TimePickerDialog(
                activity,
                { _, h, m ->
                    val candidate = h * 60 + m
                    if (candidate <= startMin) {
                        PmMessage.warning(activity, "结束时间必须晚于开始时间")
                    } else {
                        endMin = candidate
                        endBtn.text = "结束 ${fmt(endMin)}"
                    }
                },
                endMin / 60,
                endMin % 60,
                true,
            ).show()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(42), 1f).apply { marginStart = dp(8) }
        }
        timeRow.addView(startBtn)
        timeRow.addView(endBtn)
        body.addView(timeRow)

        val nextPickLabel = label(
            if (initial.autoEnabled && initial.nextPickEpochMillis > System.currentTimeMillis()) {
                val formatted = localFormatter.withZone(ZoneId.systemDefault())
                    .format(Instant.ofEpochMilli(initial.nextPickEpochMillis))
                "下次预计执行：$formatted（设备本地时间）"
            } else {
                "开启后将在窗口内随机抽定每日执行时刻并持久化保存"
            },
            size = 12f,
            secondary = true,
        )
        body.addView(nextPickLabel)

        fun refreshTimeControls() {
            val enabled = dailySwitch.isChecked
            modeControl.isEnabled = enabled
            startBtn.isEnabled = enabled
            endBtn.isEnabled = enabled && mode == ConceptVipAutoSettings.MODE_WINDOW
            endBtn.isVisible = mode == ConceptVipAutoSettings.MODE_WINDOW
            startBtn.text = if (mode == ConceptVipAutoSettings.MODE_WINDOW) "开始 ${fmt(startMin)}" else "时刻 ${fmt(startMin)}"
        }
        modeControl.onItemSelected = { item ->
            mode = item.id
            if (mode == ConceptVipAutoSettings.MODE_WINDOW && endMin <= startMin) {
                endMin = minOf(startMin + 60, 1439)
                endBtn.text = "结束 ${fmt(endMin)}"
            }
            refreshTimeControls()
        }
        dailySwitch.setOnCheckedChangeListener { _, _ -> refreshTimeControls() }
        refreshTimeControls()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !ConceptVipAlarmScheduler.canScheduleExact(activity)) {
            body.addView(
                PmBottomSheet.createActionButton(
                    activity,
                    "授权精确闹钟（推荐息屏准点触发）",
                    PmBottomSheet.ButtonStyle.SECONDARY,
                ) {
                    runCatching {
                        activity.startActivity(
                            Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM)
                                .setData(Uri.parse("package:${activity.packageName}"))
                        )
                    }.onFailure {
                        PmMessage.warning(activity, "请在系统应用设置中允许闹钟和提醒权限")
                    }
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(-1, dp(40)).apply { topMargin = dp(4); bottomMargin = dp(4) }
                }
            )
        }

        val openSwitch = switchRow(
            "打开应用时自动补领",
            "启动应用时若检测到勾选账号今日尚未领取，自动在后台补领",
            initial.openToCheckin,
        )
        val notifySwitch = switchRow(
            "领取完成发送系统通知",
            "显示成功/失败汇总与定时跳过提醒，不含凭据",
            initial.notify,
        )
        val refreshWeeklySwitch = switchRow(
            "每周日自动刷新 Token（保活防掉登）",
            "北京时间每周日自动续票（超 6 天未刷自动补偿）；已投稿且由 Server 维护的账号自动避让",
            initial.autoRefreshWeekly,
        )

        body.addView(label("参与自动领取的账号（最多 ${ConceptVipAutoSettings.MAX_ACCOUNTS} 个）", size = 15f, bold = true).apply {
            setPadding(0, dp(10), 0, dp(4))
        })
        if (accounts.isEmpty()) {
            body.addView(label("暂无本地账号，请先扫码添加账号", size = 13f, secondary = true))
        } else {
            accounts.forEach { acc ->
                val box = MaterialCheckBox(activity).apply {
                    val title = acc.nickname.ifBlank { "概念版账号" }
                    text = "$title（UID ${acc.userid}）"
                    isChecked = acc.userid in selected
                    setTextColor(ContextCompat.getColor(activity, R.color.colorOnBgNormal))
                }
                box.setOnCheckedChangeListener { _, checked ->
                    if (checked && selected.size >= ConceptVipAutoSettings.MAX_ACCOUNTS && acc.userid !in selected) {
                        box.isChecked = false
                        PmMessage.warning(activity, "最多选择 ${ConceptVipAutoSettings.MAX_ACCOUNTS} 个账号")
                    } else if (checked) {
                        selected.add(acc.userid)
                    } else {
                        selected.remove(acc.userid)
                    }
                }
                body.addView(box)
            }
        }

        val footer = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        val cancelBtn = PmBottomSheet.createActionButton(activity, "取消", PmBottomSheet.ButtonStyle.SECONDARY) {
            dialog.dismiss()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f)
        }
        lateinit var saveBtn: TextView
        saveBtn = PmBottomSheet.createActionButton(activity, "保存设置", PmBottomSheet.ButtonStyle.PRIMARY) {
            val enableAny = dailySwitch.isChecked || openSwitch.isChecked || refreshWeeklySwitch.isChecked
            if (enableAny && selected.isEmpty()) {
                PmMessage.warning(activity, "请至少选择一个参与自动领取的账号")
                return@createActionButton
            }
            if (dailySwitch.isChecked && mode == ConceptVipAutoSettings.MODE_WINDOW && endMin <= startMin) {
                PmMessage.warning(activity, "时间窗口结束时间必须晚于开始时间")
                return@createActionButton
            }
            saveBtn.isEnabled = false
            cancelBtn.isEnabled = false
            dialog.setCancelable(false)
            val candidate = ConceptVipAutoSettings(
                autoEnabled = dailySwitch.isChecked,
                openToCheckin = openSwitch.isChecked,
                autoRefreshWeekly = refreshWeeklySwitch.isChecked,
                mode = mode,
                startMinute = startMin,
                endMinute = endMin,
                nextPickEpochMillis = initial.nextPickEpochMillis,
                notify = notifySwitch.isChecked,
                accounts = selected.toList(),
            )
            activity.lifecycleScope.launch {
                try {
                    val saved = service.saveAutoSettings(candidate)
                    dialog.dismiss()
                    onSaved(saved)
                    PmMessage.success(activity, "自动领取设置已保存")
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PmMessage.warning(activity, e.message ?: "自动领取设置保存失败")
                } finally {
                    saveBtn.isEnabled = true
                    cancelBtn.isEnabled = true
                    dialog.setCancelable(true)
                }
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(10) }
        }
        footer.addView(cancelBtn)
        footer.addView(saveBtn)
        root.addView(footer)

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.9f) }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
