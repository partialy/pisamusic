package cn.partialy.pm.ui.dialog

import android.app.Activity
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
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
        private val primaryDefaultLabel: String? = null,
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
                    btn.text = primaryDefaultLabel?.takeIf { it.isNotBlank() }
                        ?: btn.context.getString(R.string.startup_update_now)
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
        latestVersion: String?,
        updateTime: String?,
        updateContent: String?,
        forceUpdate: Boolean,
        appName: String? = null,
        appIconUrl: String? = null,
        previewImages: List<String>? = null,
        skipButtonText: String? = null,
        skipButtonColor: String? = null,
        updateButtonText: String? = null,
        updateButtonColor: String? = null,
        backupButtonText: String? = null,
        backupButtonColor: String? = null,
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
        skipButton?.text = skipButtonText?.trim().takeUnless { it.isNullOrEmpty() }
            ?: activity.getString(R.string.startup_update_skip_action)
        if (forceUpdate) {
            skipButton?.setBackgroundResource(R.drawable.bg_pm_sheet_secondary_button)
            skipButton?.setTextColor(ContextCompat.getColor(activity, R.color.home_mini_player_subtitle))
            skipButton?.alpha = 0.72f
        } else {
            val skipBaseColor = parseHexColorOrNull(skipButtonColor)
            if (skipBaseColor != null && skipButton != null) {
                applySingleColorGradientButton(skipButton, skipBaseColor)
            } else {
                skipButton?.setBackgroundResource(R.drawable.bg_pm_sheet_primary_button)
                skipButton?.setTextColor(ContextCompat.getColor(activity, android.R.color.white))
            }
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
        val normalizedVersion = latestVersion?.trim().orEmpty()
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

        val resolvedUpdateLabel = updateButtonText?.trim().takeUnless { it.isNullOrEmpty() }
            ?: activity.getString(R.string.startup_update_now)
        primaryButton?.text = resolvedUpdateLabel
        parseHexColorOrNull(updateButtonColor)?.let { baseColor ->
            primaryButton?.let { applySingleColorGradientButton(it, baseColor) }
        }

        val resolvedBackupLabel = backupButtonText?.trim().takeUnless { it.isNullOrEmpty() }
            ?: activity.getString(R.string.startup_update_backup_action)
        backupButton?.text = resolvedBackupLabel
        parseHexColorOrNull(backupButtonColor)?.let { baseColor ->
            backupButton?.let { applySingleColorGradientButton(it, baseColor) }
        }

        val enableBackup = backupDownloadAvailable && onBackupClick != null
        backupButton?.isVisible = enableBackup
        secondarySpacer?.isVisible = enableBackup

        // 2d. 更新日志说明（默认最多显示约 6 行，超出提供展开/收起，确保下方截图预览可见）
        val notesSection = root.findViewById<View>(R.id.updateSheetNotesSection)
        val notesText = root.findViewById<TextView>(R.id.updateSheetNotesText)
        val notesToggle = root.findViewById<TextView>(R.id.updateSheetNotesToggle)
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
        if (notesText != null) {
            val collapsedMaxLines = 6
            var expanded = false
            notesText.setTextColor(resolveTextColor(activity))
            notesText.text = lines.joinToString("\n") { "•  $it" }
            notesText.maxLines = collapsedMaxLines
            notesText.ellipsize = TextUtils.TruncateAt.END
            notesToggle?.isVisible = false
            notesText.post {
                val layout = notesText.layout
                val isOverflowing = if (layout != null && layout.lineCount > 0) {
                    layout.lineCount > collapsedMaxLines ||
                        layout.getEllipsisCount(layout.lineCount - 1) > 0
                } else {
                    lines.size > collapsedMaxLines
                }
                notesToggle?.isVisible = isOverflowing
            }
            notesToggle?.setOnClickListener {
                expanded = !expanded
                if (expanded) {
                    notesText.maxLines = Int.MAX_VALUE
                    notesText.ellipsize = null
                    notesToggle.setText(R.string.startup_update_notes_collapse)
                } else {
                    notesText.maxLines = collapsedMaxLines
                    notesText.ellipsize = TextUtils.TruncateAt.END
                    notesToggle.setText(R.string.startup_update_notes_expand)
                }
            }
        }

        // 2e. 新功能截图：独立横向滚动图片画廊组件（点击放大复用 ImagePreviewDialog）
        val cleanedPreviews = previewImages.orEmpty().mapNotNull { it?.trim()?.takeIf(String::isNotEmpty) }.distinct()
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
            primaryDefaultLabel = resolvedUpdateLabel,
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

        dialog.setOnShowListener { PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.70f) }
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

    @ColorInt
    private fun parseHexColorOrNull(raw: String?): Int? {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val hex = if (trimmed.startsWith("#")) trimmed.substring(1) else trimmed
        val normalized = when {
            hex.length == 3 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } ->
                buildString {
                    append('#')
                    hex.forEach {
                        append(it)
                        append(it)
                    }
                }
            hex.length == 6 && hex.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' } ->
                "#$hex"
            else -> return null
        }
        return runCatching { Color.parseColor(normalized) }.getOrNull()
    }

    @ColorInt
    private fun mixColor(@ColorInt base: Int, @ColorInt target: Int, ratio: Float): Int {
        val r = (Color.red(base) + (Color.red(target) - Color.red(base)) * ratio).roundToInt().coerceIn(0, 255)
        val g = (Color.green(base) + (Color.green(target) - Color.green(base)) * ratio).roundToInt().coerceIn(0, 255)
        val b = (Color.blue(base) + (Color.blue(target) - Color.blue(base)) * ratio).roundToInt().coerceIn(0, 255)
        return Color.rgb(r, g, b)
    }

    private fun applySingleColorGradientButton(button: TextView, @ColorInt baseColor: Int) {
        val startColor = mixColor(baseColor, Color.WHITE, 0.24f)
        val endColor = mixColor(baseColor, Color.BLACK, 0.12f)
        val radiusPx = 999.dp(button.context).toFloat()
        val gradient = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(startColor, endColor),
        ).apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = radiusPx
        }
        val luminance = (0.299f * Color.red(baseColor) + 0.587f * Color.green(baseColor) + 0.114f * Color.blue(baseColor)) / 255f
        val isLight = luminance > 0.72f
        val rippleColor = if (isLight) Color.parseColor("#22000000") else Color.parseColor("#33FFFFFF")
        button.background = RippleDrawable(ColorStateList.valueOf(rippleColor), gradient, null)
        button.setTextColor(if (isLight) Color.parseColor("#111827") else Color.WHITE)
    }

    private fun Int.dp(context: Context): Int =
        (this * context.resources.displayMetrics.density).roundToInt()
}
