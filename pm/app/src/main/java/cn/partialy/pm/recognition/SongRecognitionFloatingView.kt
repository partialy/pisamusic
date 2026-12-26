package cn.partialy.pm.recognition

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.animation.AccelerateDecelerateInterpolator
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.graphics.drawable.DrawableCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import java.util.Locale
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * 听歌识曲系统悬浮窗 View（黑色透明底）：
 * - 收起态：48dp 圆形浮球，支持上下左右自由拖动、松手自动贴边、点击展开；
 * - 展开态：248dp 紧凑卡片，顶栏支持上下拖动调位，状态文案后提供红色关闭叉，右侧提供「返回 APP 弯曲箭头」与「收起」按钮，
 *   结果态仅展示最匹配一条的歌名与歌手，右侧复用 [R.drawable.ic_microphone_24] 重新识别。
 */
internal class SongRecognitionFloatingView(
    context: Context,
    private val callbacks: Callbacks,
) : FrameLayout(context) {

    interface Callbacks {
        fun onOrbDragged(rawDx: Float, rawDy: Float)
        fun onOrbDragEnd()
        fun onOrbClick()
        fun onPanelDragged(rawDy: Float)
        fun onPanelDragEnd()
        fun onStartOrRestartClick()
        fun onStopClick()
        fun onReturnAppClick()
        fun onCollapseClick()
        fun onCloseClick()
    }

    private val density = resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()

    // 收起态：圆形浮球
    private val orbContainer: FrameLayout
    private val orbBg: GradientDrawable
    private val orbIcon: ImageView
    private val orbBadgeDot: View

    // 展开态：紧凑面板
    private val panelContainer: LinearLayout
    private val panelHeader: LinearLayout
    private val statusDot: View
    private val statusDotBg: GradientDrawable
    private val statusText: TextView

    // 展开态内容区：待机/识别中行 vs 结果/异常行
    private val actionRow: LinearLayout
    private val mainActionButton: FrameLayout
    private val mainActionBg: GradientDrawable
    private val mainActionIcon: ImageView
    private val actionTitleRow: LinearLayout
    private val actionTitle: TextView
    private val miniWaveBars: LinearLayout
    private val actionSubtitle: TextView

    private val resultRow: LinearLayout
    private val resultMetaBox: LinearLayout
    private val resultSongName: TextView
    private val resultSongArtist: TextView
    private val recheckButton: ImageButton

    private val waveAnimators = mutableListOf<ObjectAnimator>()
    private var orbPulseAnimator: ValueAnimator? = null
    private var expanded: Boolean = false

    init {
        clipChildren = false
        clipToPadding = false

        // ===== 1. 收起态圆形浮球 =====
        orbBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_FLOAT_BG)
            setStroke(dp(1), COLOR_FLOAT_BORDER)
        }
        orbContainer = FrameLayout(context).apply {
            background = orbBg
            elevation = dpF(8f)
            layoutParams = LayoutParams(dp(ORB_SIZE_DP), dp(ORB_SIZE_DP))
        }
        orbIcon = ImageView(context).apply {
            setImageDrawable(tintedIcon(R.drawable.ic_microphone_24, COLOR_TEXT_PRIMARY))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LayoutParams(dp(22), dp(22), Gravity.CENTER)
        }
        orbBadgeDot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(COLOR_OK)
                setStroke(dp(1.5f), COLOR_FLOAT_BG_SOLID)
            }
            isVisible = false
            layoutParams = LayoutParams(dp(9), dp(9), Gravity.TOP or Gravity.END).apply {
                topMargin = dp(7)
                marginEnd = dp(7)
            }
        }
        orbContainer.addView(orbIcon)
        orbContainer.addView(orbBadgeDot)
        bindOrbTouch(orbContainer)
        addView(orbContainer)

        // ===== 2. 展开态紧凑卡片 =====
        val panelBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(20f)
            setColor(COLOR_FLOAT_BG)
            setStroke(dp(1), COLOR_FLOAT_BORDER)
        }
        panelContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = panelBg
            elevation = dpF(10f)
            isVisible = false
            layoutParams = LayoutParams(dp(PANEL_WIDTH_DP), LayoutParams.WRAP_CONTENT)
        }

        // 顶栏（支持上下拖动调整位置）
        panelHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(13), 0, dp(8), 0)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(38))
        }
        statusDotBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_DOT_IDLE)
        }
        statusDot = View(context).apply {
            background = statusDotBg
            layoutParams = LinearLayout.LayoutParams(dp(6), dp(6))
        }
        statusText = TextView(context).apply {
            text = "识曲浮窗"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_TEXT_SECONDARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(112)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(6)
            }
        }

        // 状态文案后的红色关闭叉（复用已有 close 图标）
        val closeBtn = createHeaderIconButton(
            iconRes = R.drawable.ic_close_24dp,
            cd = "关闭浮窗",
            tint = COLOR_CLOSE_ICON,
            paddingDp = 3,
            marginStartDp = 4,
        ) { callbacks.onCloseClick() }

        // 撑开文案与右侧按钮组之间的间距
        val headerSpacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 0, 1f)
        }

        // 返回 APP 按钮（放在收起按钮左边，复用图片编辑撤回图标）
        val returnBtn = createHeaderIconButton(
            iconRes = R.drawable.ic_editor_undo_24,
            cd = "返回应用",
        ) { callbacks.onReturnAppClick() }

        // 收起为圆形按钮（复用数字加减器减号图标）
        val collapseBtn = createHeaderIconButton(
            iconRes = R.drawable.ic_minus_24,
            cd = "收起为圆形",
        ) { callbacks.onCollapseClick() }

        panelHeader.addView(statusDot)
        panelHeader.addView(statusText)
        panelHeader.addView(closeBtn)
        panelHeader.addView(headerSpacer)
        panelHeader.addView(returnBtn)
        panelHeader.addView(collapseBtn)
        bindPanelHeaderTouch(panelHeader)
        panelContainer.addView(panelHeader)

        // 顶栏底部分割线
        val divider = View(context).apply {
            setBackgroundColor(COLOR_FLOAT_DIVIDER)
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(0.75f).coerceAtLeast(1))
        }
        panelContainer.addView(divider)

        // 内容区宿主
        val bodyHost = FrameLayout(context).apply {
            setPadding(dp(13), dp(12), dp(13), dp(13))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            )
        }

        // --- A. 待机 / 识别中行 ---
        actionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        mainActionBg = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(COLOR_BRAND_LIGHT, COLOR_BRAND),
        ).apply {
            shape = GradientDrawable.OVAL
        }
        mainActionButton = FrameLayout(context).apply {
            background = mainActionBg
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        mainActionIcon = ImageView(context).apply {
            setImageDrawable(tintedIcon(R.drawable.ic_microphone_24, Color.WHITE))
            scaleType = ImageView.ScaleType.FIT_CENTER
            layoutParams = LayoutParams(dp(21), dp(21), Gravity.CENTER)
        }
        mainActionButton.addView(mainActionIcon)

        val actionCopy = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(11)
            }
        }
        actionTitleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        actionTitle = TextView(context).apply {
            text = "点击开始识曲"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(COLOR_TEXT_PRIMARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniWaveBars = buildMiniWaveBars()
        actionTitleRow.addView(actionTitle)
        actionTitleRow.addView(miniWaveBars)

        actionSubtitle = TextView(context).apply {
            text = "支持在外部应用直接收音"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(COLOR_TEXT_SECONDARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(2) }
        }
        actionCopy.addView(actionTitleRow)
        actionCopy.addView(actionSubtitle)
        actionRow.addView(mainActionButton)
        actionRow.addView(actionCopy)

        // --- B. 识别结果 / 未识别行 ---
        resultRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isVisible = false
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        resultMetaBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(2), dp(2), dp(6), dp(2))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            setOnClickListener { callbacks.onReturnAppClick() }
        }
        resultSongName = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        resultSongArtist = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(COLOR_TEXT_SECONDARY)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(3) }
        }
        resultMetaBox.addView(resultSongName)
        resultMetaBox.addView(resultSongArtist)

        val recheckBg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(COLOR_BTN_MUTED)
            setStroke(dp(1), COLOR_BTN_STROKE)
        }
        recheckButton = ImageButton(context).apply {
            background = recheckBg
            contentDescription = "重新识别"
            setImageDrawable(tintedIcon(R.drawable.ic_microphone_24, COLOR_TEXT_PRIMARY))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(9), dp(9), dp(9), dp(9))
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(8) }
            setOnClickListener { callbacks.onStartOrRestartClick() }
        }
        resultRow.addView(resultMetaBox)
        resultRow.addView(recheckButton)

        bodyHost.addView(actionRow)
        bodyHost.addView(resultRow)
        panelContainer.addView(bodyHost)
        addView(panelContainer)
    }
    fun setExpanded(expand: Boolean) {
        if (expanded == expand) return
        expanded = expand
        orbContainer.isVisible = !expand
        panelContainer.isVisible = expand
        if (expand) {
            stopOrbPulse()
        }
    }

    fun bindSnapshot(snap: SongRecognitionSessionSnapshot) {
        val listening = snap.phase == RecognitionPhase.LISTENING
        val matched = snap.phase == RecognitionPhase.SUCCESS && snap.primary != null

        // 收起态圆球视觉状态
        orbBadgeDot.isVisible = matched
        when {
            listening -> {
                orbBg.setStroke(dp(1.5f), COLOR_BRAND_LIGHT)
                if (!expanded) startOrbPulse() else stopOrbPulse()
            }
            matched -> {
                stopOrbPulse()
                orbBg.setStroke(dp(1.5f), COLOR_OK)
            }
            else -> {
                stopOrbPulse()
                orbBg.setStroke(dp(1), COLOR_FLOAT_BORDER)
            }
        }

        // 展开态顶栏状态点与文字
        when (snap.phase) {
            RecognitionPhase.LISTENING -> {
                statusDotBg.setColor(COLOR_BRAND_LIGHT)
                statusText.text = String.format(Locale.US, "聆听中 %.1fs", snap.elapsedSec)
            }
            RecognitionPhase.SUCCESS -> {
                statusDotBg.setColor(COLOR_OK)
                statusText.text = "识别完成"
            }
            RecognitionPhase.UNMATCHED -> {
                statusDotBg.setColor(COLOR_WARN)
                statusText.text = "未识别出"
            }
            RecognitionPhase.ERROR -> {
                statusDotBg.setColor(COLOR_DANGER)
                statusText.text = "录音失败"
            }
            RecognitionPhase.IDLE -> {
                statusDotBg.setColor(COLOR_DOT_IDLE)
                statusText.text = "识曲浮窗"
            }
        }

        // 展开态主体内容
        when (snap.phase) {
            RecognitionPhase.SUCCESS -> {
                val track = snap.primary
                if (track != null) {
                    stopWaveBars()
                    actionRow.isVisible = false
                    resultRow.isVisible = true
                    resultSongName.text = track.name.ifBlank { "未知歌曲" }
                    resultSongArtist.text = track.artist.ifBlank {
                        track.artists.joinToString(" / ").ifBlank { "未知歌手" }
                    }
                    return
                }
                bindIdleActionRow()
            }
            RecognitionPhase.UNMATCHED -> {
                stopWaveBars()
                actionRow.isVisible = false
                resultRow.isVisible = true
                resultSongName.text = "暂未识别出这首歌"
                resultSongArtist.text = "点击右侧麦克风重试"
            }
            RecognitionPhase.ERROR -> {
                stopWaveBars()
                actionRow.isVisible = false
                resultRow.isVisible = true
                resultSongName.text = "录音采集失败"
                resultSongArtist.text = snap.errorMessage?.takeIf { it.isNotBlank() } ?: "请点击重试或检查权限"
            }
            RecognitionPhase.LISTENING -> {
                actionRow.isVisible = true
                resultRow.isVisible = false
                mainActionBg.colors = intArrayOf(COLOR_DANGER, COLOR_DANGER)
                mainActionIcon.setImageDrawable(buildStopSquareDrawable())
                mainActionButton.setOnClickListener { callbacks.onStopClick() }
                actionTitle.text = "正在识别"
                miniWaveBars.isVisible = true
                startWaveBars()
                actionSubtitle.text = when {
                    snap.pendingCandidates.isNotEmpty() -> {
                        val preview = snap.pendingCandidates.first()
                        "候选：${preview.name}"
                    }
                    snap.elapsedSec < 3.0 -> "正在采集音频指纹..."
                    else -> "正在匹配最佳结果..."
                }
            }
            RecognitionPhase.IDLE -> {
                bindIdleActionRow()
            }
        }
    }

    private fun bindIdleActionRow() {
        stopWaveBars()
        actionRow.isVisible = true
        resultRow.isVisible = false
        mainActionBg.colors = intArrayOf(COLOR_BRAND_LIGHT, COLOR_BRAND)
        mainActionIcon.setImageDrawable(tintedIcon(R.drawable.ic_microphone_24, Color.WHITE))
        mainActionButton.setOnClickListener { callbacks.onStartOrRestartClick() }
        actionTitle.text = "点击开始识曲"
        miniWaveBars.isVisible = false
        actionSubtitle.text = "支持在外部应用直接收音"
    }

    override fun onDetachedFromWindow() {
        stopWaveBars()
        stopOrbPulse()
        super.onDetachedFromWindow()
    }

    private fun createHeaderIconButton(
        iconRes: Int,
        cd: String,
        tint: Int = COLOR_HEADER_ICON,
        paddingDp: Int = 6,
        marginStartDp: Int = 2,
        onClick: () -> Unit,
    ): ImageButton {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(Color.TRANSPARENT)
        }
        return ImageButton(context).apply {
            background = bg
            contentDescription = cd
            setImageDrawable(tintedIcon(iconRes, tint))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setPadding(dp(paddingDp), dp(paddingDp), dp(paddingDp), dp(paddingDp))
            layoutParams = LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginStart = dp(marginStartDp) }
            setOnClickListener { onClick() }
        }
    }

    private fun tintedIcon(iconRes: Int, color: Int): Drawable? {
        val raw = AppCompatResources.getDrawable(context, iconRes) ?: return null
        val wrapped = DrawableCompat.wrap(raw.mutate())
        DrawableCompat.setTint(wrapped, color)
        return wrapped
    }

    private fun buildStopSquareDrawable(): GradientDrawable =
        GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dpF(3f)
            setColor(Color.WHITE)
            setSize(dp(14), dp(14))
        }

    private fun buildMiniWaveBars(): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isVisible = false
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(14)).apply {
                marginStart = dp(6)
            }
        }
        val heightsDp = intArrayOf(6, 12, 8, 13)
        val delays = longArrayOf(0L, 160L, 320L, 480L)
        heightsDp.forEachIndexed { idx, hDp ->
            val bar = View(context).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dpF(2f)
                    setColor(COLOR_BRAND_LIGHT)
                }
                layoutParams = LinearLayout.LayoutParams(dp(2.5f).coerceAtLeast(2), dp(hDp)).apply {
                    if (idx > 0) marginStart = dp(2.5f).coerceAtLeast(2)
                }
            }
            val anim = ObjectAnimator.ofFloat(bar, View.SCALE_Y, 0.45f, 1.0f, 0.45f).apply {
                duration = 900L
                startDelay = delays[idx]
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
            }
            waveAnimators.add(anim)
            row.addView(bar)
        }
        return row
    }

    private fun startWaveBars() {
        waveAnimators.forEach { if (!it.isStarted) it.start() }
    }

    private fun stopWaveBars() {
        waveAnimators.forEach { if (it.isStarted) it.cancel() }
    }

    private fun startOrbPulse() {
        if (orbPulseAnimator?.isStarted == true) return
        orbPulseAnimator = ValueAnimator.ofFloat(0.45f, 1f, 0.45f).apply {
            duration = 1400L
            repeatCount = ValueAnimator.INFINITE
            interpolator = AccelerateDecelerateInterpolator()
            addUpdateListener { anim ->
                val alpha = ((anim.animatedValue as Float) * 255).roundToInt().coerceIn(80, 255)
                val c = Color.argb(alpha, 56, 189, 248)
                orbBg.setStroke(dp(1.8f), c)
            }
            start()
        }
    }

    private fun stopOrbPulse() {
        orbPulseAnimator?.cancel()
        orbPulseAnimator = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindOrbTouch(target: View) {
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        target.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = downRawX
                    lastRawY = downRawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val totalDx = event.rawX - downRawX
                    val totalDy = event.rawY - downRawY
                    if (!dragging && hypot(totalDx, totalDy) > touchSlop) {
                        dragging = true
                        target.animate().scaleX(1.06f).scaleY(1.06f).setDuration(120L).start()
                    }
                    if (dragging) {
                        callbacks.onOrbDragged(event.rawX - lastRawX, event.rawY - lastRawY)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    target.animate().scaleX(1f).scaleY(1f).setDuration(140L).start()
                    if (dragging) {
                        callbacks.onOrbDragEnd()
                    } else if (event.actionMasked == MotionEvent.ACTION_UP) {
                        callbacks.onOrbClick()
                    }
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindPanelHeaderTouch(header: View) {
        var downRawY = 0f
        var lastRawY = 0f
        var dragging = false

        header.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = event.rawY
                    lastRawY = downRawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && kotlin.math.abs(event.rawY - downRawY) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        callbacks.onPanelDragged(event.rawY - lastRawY)
                        lastRawY = event.rawY
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) callbacks.onPanelDragEnd()
                    dragging = false
                    true
                }
                else -> false
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).roundToInt()
    private fun dp(value: Float): Int = (value * density).roundToInt()
    private fun dpF(value: Float): Float = value * density

    companion object {
        const val ORB_SIZE_DP = 48
        const val PANEL_WIDTH_DP = 248

        private const val COLOR_FLOAT_BG = 0x9E0E1117.toInt()
        private const val COLOR_FLOAT_BG_SOLID = 0xFF0E1117.toInt()
        private const val COLOR_FLOAT_BORDER = 0x2EFFFFFF
        private const val COLOR_FLOAT_DIVIDER = 0x16FFFFFF
        private const val COLOR_TEXT_PRIMARY = 0xFFF8FAFC.toInt()
        private const val COLOR_TEXT_SECONDARY = 0xA8F8FAFC.toInt()
        private const val COLOR_HEADER_ICON = 0xD8F8FAFC.toInt()
        private const val COLOR_CLOSE_ICON = 0xFFEF4444.toInt()
        private const val COLOR_DOT_IDLE = 0x66FFFFFF
        private const val COLOR_BRAND = 0xFF0077FF.toInt()
        private const val COLOR_BRAND_LIGHT = 0xFF38BDF8.toInt()
        private const val COLOR_OK = 0xFF10B981.toInt()
        private const val COLOR_WARN = 0xFFF59E0B.toInt()
        private const val COLOR_DANGER = 0xE6EF4444.toInt()
        private const val COLOR_BTN_MUTED = 0x1AFFFFFF
        private const val COLOR_BTN_STROKE = 0x22FFFFFF
    }
}
