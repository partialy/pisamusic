package cn.partialy.pm.ui.localmedia

import android.graphics.drawable.GradientDrawable
import android.view.View
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.R
import cn.partialy.pm.activity.LocalMediaMatchActivity
import cn.partialy.pm.databinding.BottomSheetLocalMediaMatchOptionsBinding
import cn.partialy.pm.databinding.IncludePmCheckboxRowBinding
import cn.partialy.pm.localmedia.LocalMediaMatchOptions
import cn.partialy.pm.localmedia.LocalMediaMatchScheduler
import cn.partialy.pm.localmedia.LocalMediaMatchTaskStore
import cn.partialy.pm.ui.dialog.OptionPickerRows
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.anchoredmenu.AnchoredPressHelper
import cn.partialy.pm.ui.widget.batchselection.PmBatchSelectionController
import cn.partialy.pm.utils.LocalLibraryTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** 统一复用 PmBatchSelectionController.bindCheckboxVisual 的复选行控制器。 */
internal class PmCheckboxRowState(
    private val binding: IncludePmCheckboxRowBinding,
    title: String,
    subtitle: String? = null,
    initialChecked: Boolean = false,
    private val onToggle: () -> Unit = {},
) {
    var isChecked: Boolean = initialChecked
        private set
    var isEnabled: Boolean = true
        private set

    init {
        binding.checkboxTitle.text = title
        binding.checkboxSubtitle.text = subtitle.orEmpty()
        binding.checkboxSubtitle.isVisible = !subtitle.isNullOrBlank()
        AnchoredPressHelper.attach(binding.root, pressedScale = 0.98f, pressedAlpha = 0.86f) {
            if (isEnabled) 1f else 0.45f
        }
        binding.root.setOnClickListener {
            if (!isEnabled) return@setOnClickListener
            isChecked = !isChecked
            render()
            onToggle()
        }
        render()
    }

    fun setVisible(visible: Boolean) {
        binding.root.isVisible = visible
    }

    fun setEnabled(enabled: Boolean) {
        if (isEnabled == enabled) return
        isEnabled = enabled
        render()
    }

    fun setIndentStartDp(dp: Int) {
        val density = binding.root.resources.displayMetrics.density
        val startPx = (dp * density + 0.5f).toInt()
        binding.root.setPadding(
            startPx,
            binding.root.paddingTop,
            binding.root.paddingRight,
            binding.root.paddingBottom,
        )
    }

    private fun render() {
        PmBatchSelectionController.bindCheckboxVisual(
            box = binding.checkboxBox,
            tick = binding.checkboxTick,
            selected = isChecked,
            enabled = isEnabled,
        )
        binding.root.isEnabled = isEnabled
        binding.root.alpha = if (isEnabled) 1f else 0.45f
    }
}

internal object LocalMediaMatchOptionsSheet {
    /** Query the full DB scope before opening, not the RecyclerView's loaded window. */
    fun open(
        activity: ComponentActivity,
        scheduler: LocalMediaMatchScheduler,
        store: LocalMediaMatchTaskStore,
        scopeType: String,
        scopeLabel: String,
        tracks: List<LocalLibraryTrack>,
        all: List<LocalLibraryTrack>? = null,
    ) {
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) return
        activity.lifecycleScope.launch {
            val active = try {
                withContext(Dispatchers.IO) { store.activeJob() }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PmMessage.warning(activity, "词图任务读取失败")
                return@launch
            }
            if (activity.isFinishing || activity.isDestroyed) return@launch
            if (active != null) {
                PmMessage.info(activity, "已有词图任务")
                LocalMediaMatchActivity.open(activity, active.id)
                return@launch
            }
            if (tracks.isEmpty() && all.isNullOrEmpty()) {
                PmMessage.info(activity, "没有可匹配的本地歌曲")
                return@launch
            }
            show(activity, scheduler, store, scopeType, scopeLabel, tracks, all)
        }
    }

    private fun show(
        activity: ComponentActivity,
        scheduler: LocalMediaMatchScheduler,
        store: LocalMediaMatchTaskStore,
        scopeType: String,
        scopeLabel: String,
        tracks: List<LocalLibraryTrack>,
        all: List<LocalLibraryTrack>?,
    ) {
        val dialog = PmBottomSheet.createDialog(activity)
        val b = BottomSheetLocalMediaMatchOptionsBinding.inflate(activity.layoutInflater)
        dialog.setContentView(b.root)
        PmBottomSheet.applyNavigationBarInsetPadding(b.root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.88f)
            PmMessage.register(dialog)
        }
        dialog.setOnDismissListener { PmMessage.unregister(dialog) }

        var chosen = tracks
        var chosenType = scopeType
        var chosenLabel = scopeLabel
        var submitting = false
        var refreshAuto = false
        lateinit var updateState: () -> Unit

        // 1. 匹配范围：多范围复用 OptionPickerRows，单范围展示精简摘要卡片
        val hasDualScope = all != null && all.map { it.recordId }.toSet() != tracks.map { it.recordId }.toSet()
        if (hasDualScope && all != null) {
            b.scopePickerCard.isVisible = true
            b.scopeSummaryCard.isVisible = false
            val scopeOptions = listOf(
                SettingsOption(id = "current", label = scopeLabel, badge = "${tracks.size} 首"),
                SettingsOption(id = "all", label = "全部本地歌曲", badge = "${all.size} 首"),
            )
            OptionPickerRows.bindOptions(
                context = activity,
                container = b.scopePickerCard,
                options = scopeOptions,
                selectedIndex = 0,
                onOptionClick = { index, _ ->
                    if (index == 1) {
                        chosen = all
                        chosenType = "all"
                        chosenLabel = "全部本地歌曲"
                    } else {
                        chosen = tracks
                        chosenType = scopeType
                        chosenLabel = scopeLabel
                    }
                    updateState()
                },
            )
            stripChildRipples(b.scopePickerCard)
        } else {
            b.scopePickerCard.isVisible = false
            b.scopeSummaryCard.isVisible = true
            b.scopeSummaryLabel.text = scopeLabel
            b.scopeSummaryCount.text = "${tracks.size} 首"
            b.scopeSummaryCount.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 999f
                setColor(ContextCompat.getColor(activity, R.color.search_brand_soft))
            }
        }

        // 2. 补全内容：复用统一圆角复选框组件
        val lyricCheck = PmCheckboxRowState(
            binding = b.checkLyric,
            title = "歌词",
            subtitle = "匹配并保存本地时间轴歌词",
            initialChecked = true,
            onToggle = { updateState() },
        )
        val wordCheck = PmCheckboxRowState(
            binding = b.checkWord,
            title = "优先补充逐字歌词",
            subtitle = "已有普通歌词时尝试升级为逐字同步",
            initialChecked = true,
            onToggle = { updateState() },
        ).apply { setIndentStartDp(32) }
        val coverCheck = PmCheckboxRowState(
            binding = b.checkCover,
            title = "封面",
            subtitle = "匹配高清专辑封面用于本地展示",
            initialChecked = true,
            onToggle = { updateState() },
        )

        // 3. 匹配方式：复用 OptionPickerRows
        val modeOptions = listOf(
            SettingsOption(
                id = "missing",
                label = "仅补全缺失",
                summary = "跳过已有歌词或封面的歌曲，速度更快",
            ),
            SettingsOption(
                id = "refresh",
                label = "重新匹配自动获取的词图",
                summary = "刷新之前自动匹配的结果，保留手动修改",
            ),
        )
        OptionPickerRows.bindOptions(
            context = activity,
            container = b.modeOptionsContainer,
            options = modeOptions,
            selectedIndex = 0,
            onOptionClick = { index, _ ->
                refreshAuto = index == 1
            },
        )
        stripChildRipples(b.modeOptionsContainer)

        // 4. 底部主次操作按钮（轻缩放反馈）
        AnchoredPressHelper.attach(b.cancelButton, pressedScale = 0.96f, pressedAlpha = 0.85f)
        AnchoredPressHelper.attach(b.startButton, pressedScale = 0.96f, pressedAlpha = 0.88f) {
            if (b.startButton.isEnabled) 1f else 0.55f
        }

        updateState = {
            wordCheck.setEnabled(lyricCheck.isChecked)
            val canStart = chosen.isNotEmpty() && (lyricCheck.isChecked || coverCheck.isChecked) && !submitting
            b.startButton.isEnabled = canStart
            b.startButton.alpha = if (canStart) 1f else 0.55f
        }

        b.cancelButton.setOnClickListener { dialog.dismiss() }
        b.startButton.setOnClickListener {
            if (submitting || chosen.isEmpty() || (!lyricCheck.isChecked && !coverCheck.isChecked)) return@setOnClickListener
            submitting = true
            updateState()
            val options = LocalMediaMatchOptions(
                lyrics = lyricCheck.isChecked,
                covers = coverCheck.isChecked,
                preferWord = wordCheck.isChecked,
                refreshAuto = refreshAuto,
            )
            val ids = chosen.mapTo(hashSetOf()) { it.recordId }
            val type = chosenType
            val label = chosenLabel
            activity.lifecycleScope.launch {
                try {
                    val job = scheduler.start(type, label, options, ids)
                    dialog.dismiss()
                    LocalMediaMatchActivity.open(activity, job.id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    val active = withContext(Dispatchers.IO) { store.activeJob() }
                    if (active != null) {
                        dialog.dismiss()
                        LocalMediaMatchActivity.open(activity, active.id)
                    } else {
                        PmMessage.warning(activity, "创建词图任务失败，请重试")
                    }
                } finally {
                    submitting = false
                    updateState()
                }
            }
        }

        updateState()
        dialog.show()
    }

    internal fun stripChildRipples(container: LinearLayout) {
        for (i in 0 until container.childCount) {
            val child: View = container.getChildAt(i)
            child.foreground = null
            AnchoredPressHelper.attach(child, pressedScale = 0.985f, pressedAlpha = 0.88f)
        }
    }
}
