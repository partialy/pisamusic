package cn.partialy.pm.conceptvip.ui

import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.conceptvip.ConceptVipService
import cn.partialy.pm.conceptvip.account.ConceptVipAccountView
import cn.partialy.pm.conceptvip.schedule.ConceptVipAutoSettings
import cn.partialy.pm.databinding.ItemConceptVipSwitchRowBinding
import cn.partialy.pm.databinding.LayoutConceptVipAutoSettingsSheetBinding
import cn.partialy.pm.ui.credentialcontribution.FireflySourceSegments
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.PmTimePickerBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * KLAUTO 自动领取设置 BottomSheet：
 * 使用歌词设置同款 Widget.Pm.SettingsSwitch + 分组卡片、萤火同款动画分段器与 PmTimePickerBottomSheet。
 */
internal object ConceptVipAutoSettingsSheet {

    private val localFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm").withZone(ZoneId.systemDefault())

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
        fun fmtMinute(minute: Int): String = "%02d:%02d".format(minute / 60, minute % 60)

        var draft = initial.copy(
            accounts = initial.accounts.filter { uid -> accounts.any { it.userid == uid } },
        )
        var saving = false

        val dialog = PmBottomSheet.createDialog(activity)
        val binding = LayoutConceptVipAutoSettingsSheetBinding.inflate(dialog.layoutInflater)

        // 分组 1：定时策略
        binding.autoEnabledSwitch.isChecked = draft.autoEnabled
        binding.scheduleDetailContainer.isVisible = draft.autoEnabled
        binding.autoEnabledSwitch.setOnCheckedChangeListener { _, enabled ->
            draft = draft.copy(autoEnabled = enabled)
            binding.scheduleDetailContainer.isVisible = enabled
        }

        binding.scheduleModeControl.setStyle(FireflySourceSegments.filterStyle)
        binding.scheduleModeControl.submitItems(
            listOf(
                PmSegmentItem("window", "窗口随机"),
                PmSegmentItem("fixed", "固定时刻"),
            ),
            selectedId = draft.mode,
            animate = false,
        )

        fun syncModeViews() {
            val isWindow = draft.mode == "window"
            binding.startTimeLabel.text = if (isWindow) "开始时间" else "执行时刻"
            binding.endTimeRow.isVisible = isWindow
        }
        syncModeViews()

        binding.scheduleModeControl.onItemSelected = { item ->
            draft = draft.copy(mode = item.id)
            binding.scheduleModeControl.setSelectedId(item.id, animate = true)
            syncModeViews()
        }

        binding.startTimeValue.text = fmtMinute(draft.startMinute)
        binding.endTimeValue.text = fmtMinute(draft.endMinute)
        binding.startTimeRow.setOnClickListener {
            val title = if (draft.mode == "window") "选择开始时间" else "选择执行时刻"
            PmTimePickerBottomSheet.show(
                context = activity,
                title = title,
                initialHour = draft.startMinute / 60,
                initialMinute = draft.startMinute % 60,
            ) { h, m ->
                draft = draft.copy(startMinute = h * 60 + m)
                binding.startTimeValue.text = fmtMinute(draft.startMinute)
            }
        }
        binding.endTimeRow.setOnClickListener {
            PmTimePickerBottomSheet.show(
                context = activity,
                title = "选择结束时间",
                initialHour = draft.endMinute / 60,
                initialMinute = draft.endMinute % 60,
            ) { h, m ->
                draft = draft.copy(endMinute = h * 60 + m)
                binding.endTimeValue.text = fmtMinute(draft.endMinute)
            }
        }

        val hasNext = draft.autoEnabled && draft.nextPickEpochMillis > System.currentTimeMillis()
        binding.nextPickText.isVisible = hasNext
        if (hasNext) {
            binding.nextPickText.text =
                "下次预计 ${localFormatter.format(Instant.ofEpochMilli(draft.nextPickEpochMillis))}"
        }

        // 分组 2：其他选项
        fun bindSwitchRow(
            rowBinding: ItemConceptVipSwitchRowBinding,
            title: String,
            subtitle: String?,
            checked: Boolean,
            onToggle: (Boolean) -> Unit,
        ) {
            rowBinding.rowTitle.text = title
            if (!subtitle.isNullOrBlank()) {
                rowBinding.rowSubtitle.text = subtitle
                rowBinding.rowSubtitle.isVisible = true
            } else {
                rowBinding.rowSubtitle.isVisible = false
            }
            rowBinding.rowSwitch.isChecked = checked
            rowBinding.rowSwitch.setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
            rowBinding.root.setOnClickListener { rowBinding.rowSwitch.toggle() }
        }

        bindSwitchRow(
            binding.openToCheckinRow,
            title = "打开应用自动补领",
            subtitle = "今日未领时自动补领",
            checked = draft.openToCheckin,
        ) { enabled -> draft = draft.copy(openToCheckin = enabled) }

        bindSwitchRow(
            binding.autoRefreshRow,
            title = "每周日自动续票",
            subtitle = "防止账号凭据过期",
            checked = draft.autoRefreshWeekly,
        ) { enabled -> draft = draft.copy(autoRefreshWeekly = enabled) }

        binding.notifySwitch.isChecked = draft.notify
        binding.notifySwitch.setOnCheckedChangeListener { _, enabled ->
            draft = draft.copy(notify = enabled)
        }

        // 分组 3：生效账号
        fun updateAccountsTitle() {
            binding.accountsSectionTitle.text = "生效账号（已选 ${draft.accounts.size}/${accounts.size}）"
        }
        updateAccountsTitle()

        if (accounts.isEmpty()) {
            binding.accountsEmptyText.isVisible = true
        } else {
            binding.accountsEmptyText.isVisible = false
            accounts.forEach { acc ->
                val rowBinding = ItemConceptVipSwitchRowBinding.inflate(
                    dialog.layoutInflater,
                    binding.accountsContainer,
                    true,
                )
                rowBinding.rowTitle.text = acc.nickname.ifBlank { "KLAUTO 账号" }
                rowBinding.rowSubtitle.text = "UID ${acc.userid}"
                rowBinding.rowSubtitle.isVisible = true
                rowBinding.rowSwitch.isChecked = acc.userid in draft.accounts
                rowBinding.rowSwitch.setOnCheckedChangeListener { _, isChecked ->
                    if (isChecked && draft.accounts.size >= 20 && acc.userid !in draft.accounts) {
                        rowBinding.rowSwitch.isChecked = false
                        PmMessage.warning(activity, "最多选择 20 个账号")
                        return@setOnCheckedChangeListener
                    }
                    draft = if (isChecked) {
                        draft.copy(accounts = (draft.accounts + acc.userid).distinct())
                    } else {
                        draft.copy(accounts = draft.accounts.filterNot { it == acc.userid })
                    }
                    updateAccountsTitle()
                }
                rowBinding.root.setOnClickListener { rowBinding.rowSwitch.toggle() }
            }
        }

        // 底部按钮
        val cancelBtn = PmBottomSheet.createActionButton(activity, "取消", PmBottomSheet.ButtonStyle.SECONDARY) {
            if (!saving) dialog.dismiss()
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f) }

        lateinit var saveBtn: TextView
        saveBtn = PmBottomSheet.createActionButton(activity, "保存", PmBottomSheet.ButtonStyle.PRIMARY) {
            if (saving) return@createActionButton
            val resolvedEnd = if (draft.mode == "window") draft.endMinute else minOf(draft.startMinute + 60, 1439)
            if (draft.autoEnabled && draft.mode == "window" && resolvedEnd <= draft.startMinute) {
                PmMessage.warning(activity, "结束时间必须晚于开始时间")
                return@createActionButton
            }
            if ((draft.autoEnabled || draft.openToCheckin || draft.autoRefreshWeekly) && draft.accounts.isEmpty()) {
                PmMessage.warning(activity, "请至少选择一个生效账号")
                return@createActionButton
            }
            saving = true
            saveBtn.isEnabled = false
            saveBtn.text = "保存中..."
            activity.lifecycleScope.launch {
                try {
                    val saved = service.saveAutoSettings(draft.copy(endMinute = resolvedEnd))
                    dialog.dismiss()
                    PmMessage.success(activity, "设置已保存")
                    onSaved(saved)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    PmMessage.warning(activity, e.message ?: "设置保存失败")
                    saving = false
                    saveBtn.isEnabled = true
                    saveBtn.text = "保存"
                }
            }
        }.apply { layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(10) } }

        binding.autoSettingsFooter.addView(cancelBtn)
        binding.autoSettingsFooter.addView(saveBtn)

        dialog.setContentView(binding.root)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.root)
        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.9f) }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
