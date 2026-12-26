package cn.partialy.pm.ui.roam.skin

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.widget.PmFloatingBottomNavView
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmSwitch
import kotlin.math.roundToInt

/**
 * 底部非遮挡唱机材质皮肤面板（挂载于 Activity 顶层 content，层级高于左下角返回圆岛）：
 * - 竖屏仅覆盖下部选碟区，上方黑胶唱机 100% 可见；
 * - 平板横屏（w>=720dp && h>=500dp）贴右下占 50% 宽，绝不遮挡左栏唱机；
 * - 使用项目通用 PmSwitch（Widget.Pm.SettingsSwitch）控制氛围灯与黑胶透光。
 */
internal class RoamSkinPickerBarController(
    private val overlayContainer: ViewGroup,
    private val onSkinSelected: (String) -> Unit,
    private val onAmbientLightToggled: (Boolean) -> Unit,
    private val onVinylTranslucentToggled: (Boolean) -> Unit,
    private val onLyricPositionChanged: (RoamLyricPosition) -> Unit = {},
) {
    private val context: Context = overlayContainer.context
    private val density = context.resources.displayMetrics.density
    private fun dp(v: Float): Int = (v * density).roundToInt()

    var isShowing: Boolean = false
        private set

    private var activeSkinId: String = BuiltinTurntableSkins.ID_OBSIDIAN
    private var activeAmbientLight: Boolean = false
    private var activeVinylTranslucent: Boolean = true
    private var activeLyricPosition: RoamLyricPosition = RoamLyricPosition.BOTTOM
    private var updatingSwitches: Boolean = false

    private var overlayRoot: FrameLayout? = null
    private var backdropView: View? = null
    private var panelView: LinearLayout? = null
    private var ambientLightSwitch: PmSwitch? = null
    private var vinylTranslucentRow: LinearLayout? = null
    private var vinylTranslucentSwitch: PmSwitch? = null
    private var lyricPositionDivider: View? = null
    private var lyricPositionRow: LinearLayout? = null
    private var lyricPositionSegment: PmSegmentedControl? = null
    private val skinCardViews = LinkedHashMap<String, LinearLayout>()

    fun show(
        currentSkinId: String,
        ambientLightEnabled: Boolean,
        vinylTranslucentEnabled: Boolean,
        lyricPosition: RoamLyricPosition = activeLyricPosition,
    ) {
        activeSkinId = currentSkinId
        activeAmbientLight = ambientLightEnabled
        activeVinylTranslucent = vinylTranslucentEnabled
        activeLyricPosition = lyricPosition
        val root = ensureOverlayBuilt()
        val panel = panelView ?: return
        applyPanelWidthPolicy(panel)
        updateSelection(currentSkinId, ambientLightEnabled, vinylTranslucentEnabled, lyricPosition)
        ViewCompat.requestApplyInsets(root)

        if (isShowing) return
        isShowing = true
        root.bringToFront()
        root.isVisible = true
        if (ValueAnimator.areAnimatorsEnabled()) {
            panel.alpha = 0f
            panel.translationY = dp(48f).toFloat()
            panel.animate().cancel()
            panel.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(260L)
                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                .start()
        } else {
            panel.alpha = 1f
            panel.translationY = 0f
        }
    }

    fun updateSelection(
        skinId: String,
        ambientLightEnabled: Boolean = activeAmbientLight,
        vinylTranslucentEnabled: Boolean = activeVinylTranslucent,
        lyricPosition: RoamLyricPosition = activeLyricPosition,
    ) {
        activeSkinId = skinId
        activeAmbientLight = ambientLightEnabled
        activeVinylTranslucent = vinylTranslucentEnabled
        activeLyricPosition = lyricPosition
        skinCardViews.forEach { (id, card) ->
            val selected = id == skinId
            card.background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14f).toFloat()
                setColor(if (selected) Color.argb(46, 56, 189, 248) else Color.argb(18, 255, 255, 255))
                setStroke(
                    dp(if (selected) 1.5f else 0.8f),
                    if (selected) Color.parseColor("#38BDF8") else Color.argb(38, 255, 255, 255),
                )
            }
        }
        updatingSwitches = true
        ambientLightSwitch?.isChecked = ambientLightEnabled
        vinylTranslucentSwitch?.isChecked = vinylTranslucentEnabled
        vinylTranslucentSwitch?.isEnabled = ambientLightEnabled
        vinylTranslucentRow?.isEnabled = ambientLightEnabled
        vinylTranslucentRow?.alpha = if (ambientLightEnabled) 1f else 0.42f
        lyricPositionSegment?.setSelectedId(lyricPosition.name, animate = false)
        updatingSwitches = false
    }

    fun dismiss() {
        if (!isShowing) return
        isShowing = false
        val root = overlayRoot
        val panel = panelView
        if (root != null && panel != null && ValueAnimator.areAnimatorsEnabled()) {
            panel.animate().cancel()
            panel.animate()
                .alpha(0f)
                .translationY(dp(48f).toFloat())
                .setDuration(210L)
                .setInterpolator(PmFloatingBottomNavView.MAC_DOCK_EASE)
                .withEndAction {
                    if (!isShowing) root.isVisible = false
                }
                .start()
        } else {
            root?.isVisible = false
        }
    }

    fun release() {
        panelView?.animate()?.cancel()
        overlayRoot?.let { root ->
            if (root.parent === overlayContainer) {
                overlayContainer.removeView(root)
            }
        }
        overlayRoot = null
        backdropView = null
        panelView = null
        ambientLightSwitch = null
        vinylTranslucentRow = null
        vinylTranslucentSwitch = null
        lyricPositionDivider = null
        lyricPositionRow = null
        lyricPositionSegment = null
        skinCardViews.clear()
        isShowing = false
    }

    private fun applyPanelWidthPolicy(panel: LinearLayout) {
        val isWideLandscape = PmAdaptiveMetrics.isLandscape(context) &&
            context.resources.configuration.screenWidthDp >= 720 &&
            context.resources.configuration.screenHeightDp >= 500
        val lp = (panel.layoutParams as? FrameLayout.LayoutParams) ?: FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        if (isWideLandscape) {
            val targetW = (context.resources.displayMetrics.widthPixels * 0.50f).roundToInt()
            lp.width = targetW
            lp.gravity = Gravity.BOTTOM or Gravity.END
            lp.marginEnd = dp(16f)
        } else {
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.gravity = Gravity.BOTTOM
            lp.marginEnd = 0
        }
        lyricPositionDivider?.isVisible = isWideLandscape
        lyricPositionRow?.isVisible = isWideLandscape
        panel.layoutParams = lp
    }

    private fun ensureOverlayBuilt(): FrameLayout {
        overlayRoot?.let { return it }
        val root = LayoutInflater.from(context)
            .inflate(R.layout.layout_roam_skin_picker_sheet, overlayContainer, false) as FrameLayout
        val backdrop = root.findViewById<View>(R.id.roamSkinPickerBackdrop)
        val panel = root.findViewById<LinearLayout>(R.id.roamSkinPickerPanel)
        val doneBtn = root.findViewById<TextView>(R.id.roamSkinPickerDoneBtn)
        val cardsRow = root.findViewById<LinearLayout>(R.id.roamSkinCardsRow)
        val switchCard = root.findViewById<LinearLayout>(R.id.roamSkinSwitchCard)
        val ambientRow = root.findViewById<LinearLayout>(R.id.roamAmbientLightRow)
        val ambientSw = root.findViewById<PmSwitch>(R.id.roamAmbientLightSwitch)
        val translucentRow = root.findViewById<LinearLayout>(R.id.roamVinylTranslucentRow)
        val translucentSw = root.findViewById<PmSwitch>(R.id.roamVinylTranslucentSwitch)
        val lyricPosDivider = root.findViewById<View>(R.id.roamLyricPositionDivider)
        val lyricPosRow = root.findViewById<LinearLayout>(R.id.roamLyricPositionRow)
        val lyricPosSegment = root.findViewById<PmSegmentedControl>(R.id.roamLyricPositionSegment)

        backdrop.setOnClickListener { dismiss() }
        doneBtn.setOnClickListener { dismiss() }

        // 4 套内置皮肤色卡
        cardsRow.removeAllViews()
        BuiltinTurntableSkins.ALL_SKINS.forEachIndexed { index, spec ->
            val card = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(6f), dp(8f), dp(6f), dp(8f))
                setOnClickListener {
                    updateSelection(spec.id, activeAmbientLight, activeVinylTranslucent)
                    onSkinSelected(spec.id)
                }
            }
            val swatch = View(context).apply {
                background = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(spec.swatchStartColor, spec.swatchEndColor),
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(10f).toFloat()
                    setStroke(dp(1f), Color.argb(65, 255, 255, 255))
                }
            }
            val label = TextView(context).apply {
                text = spec.name
                setTextColor(Color.argb(235, 255, 255, 255))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                maxLines = 1
                gravity = Gravity.CENTER
            }
            card.addView(swatch, LinearLayout.LayoutParams(dp(42f), dp(32f)))
            card.addView(
                label,
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6f) },
            )
            skinCardViews[spec.id] = card
            val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (index > 0) marginStart = dp(8f)
            }
            cardsRow.addView(card, lp)
        }

        // 圆角暗调开关容器
        switchCard.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14f).toFloat()
            setColor(Color.argb(20, 255, 255, 255))
            setStroke(dp(1f), Color.argb(32, 255, 255, 255))
        }

        ambientSw.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSwitches) return@setOnCheckedChangeListener
            activeAmbientLight = isChecked
            updateSelection(activeSkinId, isChecked, activeVinylTranslucent)
            onAmbientLightToggled(isChecked)
        }
        ambientRow.setOnClickListener {
            ambientSw.isChecked = !ambientSw.isChecked
        }

        translucentSw.setOnCheckedChangeListener { _, isChecked ->
            if (updatingSwitches || !activeAmbientLight) return@setOnCheckedChangeListener
            activeVinylTranslucent = isChecked
            updateSelection(activeSkinId, activeAmbientLight, isChecked)
            onVinylTranslucentToggled(isChecked)
        }
        translucentRow.setOnClickListener {
            if (translucentRow.isEnabled && translucentSw.isEnabled) {
                translucentSw.isChecked = !translucentSw.isChecked
            }
        }

        lyricPosSegment.setStyle(
            PmSegmentStyle(
                heightDp = 30f,
                labelPaddingDp = 16f,
                textSizeSp = 12f,
                equalWidth = true,
                trackBackgroundRes = R.drawable.bg_roam_segment_track,
                indicatorBackgroundRes = R.drawable.bg_roam_segment_indicator,
                selectedTextColorRes = android.R.color.white,
                normalTextColorRes = R.color.roam_segment_normal_text,
            ),
        )
        lyricPosSegment.submitItems(
            listOf(
                PmSegmentItem(RoamLyricPosition.TOP.name, context.getString(R.string.roam_lyric_position_top)),
                PmSegmentItem(RoamLyricPosition.BOTTOM.name, context.getString(R.string.roam_lyric_position_bottom)),
            ),
            selectedId = activeLyricPosition.name,
            animate = false,
        )
        lyricPosSegment.onItemSelected = { item ->
            if (!updatingSwitches) {
                val target = RoamLyricPosition.entries.firstOrNull { it.name == item.id }
                    ?: RoamLyricPosition.BOTTOM
                if (target != activeLyricPosition) {
                    activeLyricPosition = target
                    onLyricPositionChanged(target)
                }
            }
        }

        // 适配系统底部导航栏安全区，避免开关贴边或被手势条遮挡
        val baseBottomPad = dp(22f)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val navBottom = insets.getInsets(WindowInsetsCompat.Type.navigationBars()).bottom
            panel.setPadding(panel.paddingLeft, panel.paddingTop, panel.paddingRight, baseBottomPad + navBottom)
            insets
        }

        overlayContainer.addView(
            root,
            ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
        )
        overlayRoot = root
        backdropView = backdrop
        panelView = panel
        ambientLightSwitch = ambientSw
        vinylTranslucentRow = translucentRow
        vinylTranslucentSwitch = translucentSw
        lyricPositionDivider = lyricPosDivider
        lyricPositionRow = lyricPosRow
        lyricPositionSegment = lyricPosSegment
        return root
    }
}
