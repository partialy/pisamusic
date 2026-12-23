package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmImageGalleryView
import coil.load
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 启动页多操作底部面板（方案3）：
 * 用于承载断网、版本更新等具备多操作按钮的复杂场景。
 *
 * 按钮布局规则：
 * - 按钮数 == 2 时：左右水平排列（1:1 等宽均分）；
 * - 按钮数 >= 3 时：垂直全宽堆叠排列；
 * - 按钮数 == 1 时：单按钮全宽排列；
 * - 支持按钮背景与文字样式定制（强调色、普通浅灰/深灰底色、弱化底色），更新场景支持动态更新下载进度文本并防重禁用。
 */
object SplashActionBottomSheet {

    enum class ActionStyle {
        PRIMARY,
        SECONDARY,
        WEAK,
    }

    data class Action(
        val id: String,
        val text: String,
        val style: ActionStyle = ActionStyle.SECONDARY,
        val isEnabled: Boolean = true,
        val onClick: (handle: Handle) -> Unit,
    )

    class Handle internal constructor(
        val dialog: BottomSheetDialog,
        private val primaryButton: TextView?,
        private val allButtons: List<TextView>,
        private val backupButton: TextView? = null,
    ) {
        fun updateDownloadProgress(
            downloading: Boolean,
            progress: Int,
            customText: String = "",
            isBackup: Boolean = false,
        ) {
            primaryButton?.let { btn ->
                if (downloading) {
                    val label = if (progress >= 0) {
                        btn.context.getString(
                            if (isBackup) R.string.startup_backup_downloading_progress else R.string.startup_downloading_progress,
                            progress,
                        )
                    } else {
                        customText.ifBlank {
                            btn.context.getString(
                                if (isBackup) R.string.startup_backup_downloading_default else R.string.startup_downloading_default,
                            )
                        }
                    }
                    btn.text = label
                    btn.isEnabled = false
                    btn.alpha = 0.65f
                    allButtons.forEach { other ->
                        if (other != btn) {
                            other.isEnabled = false
                            other.alpha = 0.65f
                        }
                    }
                } else {
                    btn.text = btn.context.getString(R.string.startup_update_now)
                    btn.isEnabled = true
                    btn.alpha = 1.0f
                    allButtons.forEach { other ->
                        other.isEnabled = true
                        other.alpha = 1.0f
                    }
                }
            }
            backupButton?.let { btn ->
                val backupEnabled = !downloading || !isBackup
                btn.isEnabled = backupEnabled
                btn.alpha = if (backupEnabled) 1.0f else 0.65f
            }
        }

        fun dismiss() {
            if (dialog.isShowing) {
                dialog.dismiss()
            }
        }
    }

    fun show(
        activity: Activity,
        title: String,
        meta: String? = null,
        contentLines: List<String> = emptyList(),
        actions: List<Action>,
        cancelable: Boolean = false,
        showBackupAction: Boolean = false,
        onBackupClick: ((handle: Handle) -> Unit)? = null,
        onDismiss: () -> Unit = {},
    ): Handle {
        val dialog = PmBottomSheet.createDialog(
            activity,
            cancelable = cancelable,
            draggable = cancelable,
        )
        val root = activity.layoutInflater.inflate(R.layout.layout_splash_action_bottom_sheet, null)
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        val dragHandle = root.findViewById<View>(R.id.splashActionDragHandle)
        dragHandle?.isVisible = cancelable
        if (!cancelable) {
            root.findViewById<View>(R.id.splashActionHeader)?.updatePadding(top = 20.dp(activity))
        }

        // 标题与时间
        val titleView = dialog.findViewById<TextView>(R.id.splashActionSheetTitle)
        titleView?.text = title

        val metaView = dialog.findViewById<TextView>(R.id.splashActionSheetMeta)
        val hasMeta = !meta.isNullOrBlank()
        metaView?.isVisible = hasMeta
        if (hasMeta) {
            metaView?.text = meta
        }

        val backupRow = root.findViewById<View>(R.id.splashActionBackupRow)
        val backupButton = root.findViewById<TextView>(R.id.splashActionBackupButton)
        val enableBackup = showBackupAction && onBackupClick != null
        backupRow?.isVisible = enableBackup

        // 内容卡片列表
        val contentContainer = dialog.findViewById<ViewGroup>(R.id.splashActionSheetContentContainer)
        contentContainer?.removeAllViews()
        if (contentLines.isNotEmpty()) {
            contentLines.forEachIndexed { index, line ->
                val rowTextView = TextView(activity).apply {
                    text = line
                    textSize = 14f
                    setTextColor(resolveTextColor(activity))
                    setLineSpacing(4.dp(activity).toFloat(), 1f)
                    if (index > 0) {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            topMargin = 6.dp(activity)
                        }
                    } else {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        )
                    }
                }
                contentContainer?.addView(rowTextView)
            }
        }

        // 底部按钮排布
        val buttonContainer = dialog.findViewById<LinearLayout>(R.id.splashActionSheetButtonContainer)
        buttonContainer?.removeAllViews()

        val buttonViews = mutableListOf<TextView>()
        var primaryBtn: TextView? = null
        var handleRef: Handle? = null

        val isHorizontal = actions.size == 2

        if (isHorizontal) {
            buttonContainer?.orientation = LinearLayout.HORIZONTAL
            buttonContainer?.gravity = Gravity.CENTER_VERTICAL
            actions.forEachIndexed { index, action ->
                if (index > 0) {
                    val spacer = Space(activity).apply {
                        layoutParams = LinearLayout.LayoutParams(10.dp(activity), 1)
                    }
                    buttonContainer?.addView(spacer)
                }
                val btn = createButton(activity, action) {
                    handleRef?.let { h -> action.onClick(h) }
                }
                btn.layoutParams = LinearLayout.LayoutParams(
                    0,
                    44.dp(activity),
                    1f,
                )
                buttonViews.add(btn)
                if (action.style == ActionStyle.PRIMARY && primaryBtn == null) {
                    primaryBtn = btn
                }
                buttonContainer?.addView(btn)
            }
        } else {
            buttonContainer?.orientation = LinearLayout.VERTICAL
            actions.forEachIndexed { index, action ->
                val btn = createButton(activity, action) {
                    handleRef?.let { h -> action.onClick(h) }
                }
                btn.layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    44.dp(activity),
                ).apply {
                    if (index > 0) {
                        topMargin = 10.dp(activity)
                    }
                }
                buttonViews.add(btn)
                if (action.style == ActionStyle.PRIMARY && primaryBtn == null) {
                    primaryBtn = btn
                }
                buttonContainer?.addView(btn)
            }
        }

        val handle = Handle(
            dialog = dialog,
            primaryButton = primaryBtn,
            allButtons = buttonViews,
            backupButton = if (enableBackup) backupButton else null,
        )
        handleRef = handle
        if (enableBackup) {
            backupButton?.setOnClickListener {
                onBackupClick?.invoke(handle)
            }
        }

        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.85f) }
        dialog.setOnDismissListener { onDismiss() }
        dialog.show()
        PmMessage.register(dialog)
        return handle
    }

    /**
     * 快捷方法：展示 App Store 风格版本更新底部面板（首页启动与设置页共用）。
     */
    fun showUpdate(
        activity: Activity,
        latestVersion: String,
        updateTime: String?,
        updateContent: String?,
        forceUpdate: Boolean,
        appName: String? = null,
        appIconUrl: String? = null,
        previewImages: List<String> = emptyList(),
        backupDownloadAvailable: Boolean = false,
        onUpdateClick: (handle: Handle) -> Unit,
        onBackupClick: ((handle: Handle) -> Unit)? = null,
        onOfficialClick: (handle: Handle) -> Unit,
        onSkipClick: (handle: Handle) -> Unit,
    ): Handle {
        val dialog = PmBottomSheet.createDialog(
            activity,
            cancelable = false,
            draggable = false,
        )
        val root = activity.layoutInflater.inflate(R.layout.layout_app_update_bottom_sheet, null)
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)

        val dragHandle = root.findViewById<View>(R.id.updateSheetDragHandle)
        dragHandle?.isVisible = false
        root.findViewById<View>(R.id.updateSheetHeader)?.updatePadding(top = 18.dp(activity))

        // 1. 顶部标题区：左“发现新版本”+ 更新时间 / 右“跳过更新”按钮
        val timeView = root.findViewById<TextView>(R.id.updateSheetTime)
        val trimmedTime = updateTime?.trim().orEmpty()
        timeView?.isVisible = trimmedTime.isNotEmpty()
        if (trimmedTime.isNotEmpty()) {
            timeView?.text = trimmedTime
        }

        val skipButton = root.findViewById<TextView>(R.id.updateSheetSkipButton)
        if (forceUpdate) {
            skipButton?.setBackgroundResource(R.drawable.bg_pm_sheet_secondary_button)
            skipButton?.setTextColor(ContextCompat.getColor(activity, R.color.home_mini_player_subtitle))
            skipButton?.alpha = 0.72f
        } else {
            skipButton?.setBackgroundResource(R.drawable.bg_pm_sheet_primary_button)
            skipButton?.setTextColor(ContextCompat.getColor(activity, android.R.color.white))
            skipButton?.alpha = 1f
        }

        // 2a/2b. App Store 信息行：图标（缺失兜底默认图标）+ APP 名称（缺失兜底 Pisa Music）+ 版本号
        val appIconView = root.findViewById<ImageView>(R.id.updateSheetAppIcon)
        val iconUrl = appIconUrl?.trim().orEmpty()
        if (iconUrl.isNotEmpty()) {
            appIconView?.load(iconUrl) {
                crossfade(true)
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
            }
        } else {
            appIconView?.setImageResource(R.drawable.ic_pm_icon)
        }

        val appNameView = root.findViewById<TextView>(R.id.updateSheetAppName)
        appNameView?.text = appName?.trim().takeUnless { it.isNullOrEmpty() }
            ?: activity.getString(R.string.startup_update_default_app_name)

        val versionView = root.findViewById<TextView>(R.id.updateSheetVersionPill)
        val normalizedVersion = latestVersion.trim()
        versionView?.text = if (normalizedVersion.startsWith("v", ignoreCase = true) || normalizedVersion.isEmpty()) {
            normalizedVersion
        } else {
            "v$normalizedVersion"
        }

        // 2c. 立即更新渐变长条药丸 + 对半开“加速下载 / 官网更新”
        val primaryButton = root.findViewById<TextView>(R.id.updateSheetPrimaryButton)
        val backupButton = root.findViewById<TextView>(R.id.updateSheetBackupButton)
        val officialButton = root.findViewById<TextView>(R.id.updateSheetOfficialButton)
        val secondarySpacer = root.findViewById<View>(R.id.updateSheetSecondarySpacer)

        val enableBackup = backupDownloadAvailable && onBackupClick != null
        backupButton?.isVisible = enableBackup
        secondarySpacer?.isVisible = enableBackup

        // 2d. 更新日志说明
        val notesSection = root.findViewById<View>(R.id.updateSheetNotesSection)
        val notesContainer = root.findViewById<LinearLayout>(R.id.updateSheetNotesContainer)
        notesContainer?.removeAllViews()
        val rawLines = updateContent.orEmpty()
            .split('\n', ';', '；')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
        val lines = if (rawLines.isEmpty()) {
            listOf(activity.getString(R.string.startup_update_no_notes))
        } else {
            rawLines
        }
        notesSection?.isVisible = lines.isNotEmpty()
        lines.forEachIndexed { index, line ->
            val rowTextView = TextView(activity).apply {
                text = "•  $line"
                textSize = 14f
                setTextColor(resolveTextColor(activity))
                setLineSpacing(4.dp(activity).toFloat(), 1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = 6.dp(activity)
                }
            }
            notesContainer?.addView(rowTextView)
        }

        // 2e. 新功能截图：独立横向滚动图片画廊组件（点击放大复用 ImagePreviewDialog）
        val cleanedPreviews = previewImages.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        val gallerySection = root.findViewById<View>(R.id.updateSheetGallerySection)
        val galleryView = root.findViewById<PmImageGalleryView>(R.id.updateSheetGalleryView)
        gallerySection?.isVisible = cleanedPreviews.isNotEmpty()
        if (cleanedPreviews.isNotEmpty()) {
            galleryView?.setImages(
                urls = cleanedPreviews,
                title = activity.getString(R.string.startup_update_gallery_section),
            )
        }

        val allButtons = buildList {
            primaryButton?.let { add(it) }
            officialButton?.let { add(it) }
            if (!forceUpdate) {
                skipButton?.let { add(it) }
            }
        }
        val handle = Handle(
            dialog = dialog,
            primaryButton = primaryButton,
            allButtons = allButtons,
            backupButton = if (enableBackup) backupButton else null,
        )

        primaryButton?.setOnClickListener { onUpdateClick(handle) }
        if (enableBackup) {
            backupButton?.setOnClickListener { onBackupClick?.invoke(handle) }
        }
        officialButton?.setOnClickListener { onOfficialClick(handle) }
        skipButton?.setOnClickListener {
            if (forceUpdate) {
                PmMessage.warning(activity, R.string.startup_update_cannot_skip)
            } else {
                onSkipClick(handle)
            }
        }

        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.87f) }
        dialog.show()
        PmMessage.register(dialog)
        return handle
    }

    /**
     * 快捷方法：展示网络异常面板
     */
    fun showNetwork(
        activity: Activity,
        message: String?,
        onRetryClick: (handle: Handle) -> Unit,
        onOfficialClick: (handle: Handle) -> Unit,
        onSettingsClick: (handle: Handle) -> Unit,
    ): Handle {
        val title = activity.getString(R.string.startup_network_title)
        val desc = message?.ifBlank { null }
            ?: activity.getString(R.string.startup_network_message)

        val actions = listOf(
            Action(
                id = "retry",
                text = activity.getString(R.string.startup_retry),
                style = ActionStyle.PRIMARY,
                onClick = onRetryClick,
            ),
            Action(
                id = "official",
                text = activity.getString(R.string.startup_official_home),
                style = ActionStyle.SECONDARY,
                onClick = onOfficialClick,
            ),
            Action(
                id = "settings",
                text = activity.getString(R.string.startup_check_settings),
                style = ActionStyle.SECONDARY,
                onClick = onSettingsClick,
            ),
        )

        return show(
            activity = activity,
            title = title,
            meta = null,
            contentLines = listOf(desc),
            actions = actions,
            cancelable = false,
            onDismiss = {},
        )
    }

    private fun createButton(
        context: Context,
        action: Action,
        onClick: () -> Unit,
    ): TextView {
        val style = when (action.style) {
            ActionStyle.PRIMARY -> PmBottomSheet.ButtonStyle.PRIMARY
            ActionStyle.SECONDARY -> PmBottomSheet.ButtonStyle.SECONDARY
            ActionStyle.WEAK -> PmBottomSheet.ButtonStyle.WEAK
        }
        return PmBottomSheet.createActionButton(
            context = context,
            text = action.text,
            style = style,
            enabled = action.isEnabled,
            onClick = onClick,
        )
    }

    @ColorInt
    private fun resolveTextColor(context: Context): Int {
        val typedValue = TypedValue()
        val resolved = context.theme.resolveAttribute(android.R.attr.textColorSecondary, typedValue, true)
        return if (resolved) {
            if (typedValue.resourceId != 0) {
                ContextCompat.getColor(context, typedValue.resourceId)
            } else {
                typedValue.data
            }
        } else {
            ContextCompat.getColor(context, R.color.action_secondary_text)
        }
    }

    private fun Int.dp(context: Context): Int =
        (this * context.resources.displayMetrics.density).roundToInt()
}
