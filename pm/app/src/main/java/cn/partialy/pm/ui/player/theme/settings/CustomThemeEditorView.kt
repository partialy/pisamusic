package cn.partialy.pm.ui.player.theme.settings

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import android.graphics.drawable.GradientDrawable
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.ui.widget.PmRetainedViewPagerAdapter
import android.view.MotionEvent
import android.view.ViewConfiguration
import kotlin.math.abs
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.model.ButtonIconPackId
import cn.partialy.pm.ui.player.theme.model.ButtonShellStyle
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.FpsTier
import cn.partialy.pm.ui.player.theme.model.ParticlePresetId
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.ThemeIds
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import cn.partialy.pm.ui.player.theme.model.VinylFrameId
import java.util.Locale
import kotlin.math.roundToInt

/**
 * 同 Activity 内置「自定义搭配编辑器」子页（严格对齐 player-theme-center.html 交互动线）：
 * - 从右侧滑入，拦截系统返回键退回外层列表，不销毁 Activity
 * - 顶部极简栏（< 返回 + 可点击改名标题 + 右侧播放/暂停预览键）
 * - 中间悬浮 9:16 实时播放页预览卡（可点击试水波）+ 上方迷你播放器封面联动状态胶囊
 * - 底部白色圆角工作台：6 分类 Tab（背景 / 封面 / 粒子 / 播放按钮 / 进度条 / 参数）
 *   + 固定高度横向圆角方形选卡（背景首位为虚线相册选图卡；参数等高不跳动）+ 通栏蓝色主按钮「立即使用」
 */
class CustomThemeEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : LinearLayout(context, attrs, defStyleAttr) {

    enum class EditorCategory(val titleRes: Int) {
        BACKGROUND(R.string.player_theme_editor_cat_bg),
        COVER(R.string.player_theme_editor_cat_cover),
        PARTICLES(R.string.player_theme_editor_cat_particles),
        BUTTONS(R.string.player_theme_editor_cat_buttons),
        PROGRESS(R.string.player_theme_editor_cat_progress),
        PARAMS(R.string.player_theme_editor_cat_params),
    }

    private data class TileOption(
        val id: String,
        val label: String,
        val icon: String = "",
        val badge: String? = null,
        val dashed: Boolean = false,
        val swatchColor: Int = 0,
        val onDark: Boolean = false,
        val selected: Boolean = false,
        val onSelect: () -> Unit,
    )

    private val density = resources.displayMetrics.density

    private val topBar: LinearLayout
    private val titleText: TextView
    private val playToggleBtn: ImageButton
    private val linkagePill: TextView
    private val previewCardFrame: FrameLayout
    private val previewCanvas: ThemeLivePreviewCanvasView
    private val dockContainer: LinearLayout
    private val catTabsRow: LinearLayout
    private val categoryPager: ViewPager2
    private val categoryPages: List<FrameLayout>
    private lateinit var animatedTabs: PmAnimatedTextTabs
    private val categoryCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            animatedTabs.setProgress(position + positionOffset)
        }

    }
    private val applyButton: TextView

    private var editingCustomId: String? = null
    private var draftName: String = ""
    private var draftConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec()
    private var draftPerformance: ThemePerformanceConfig = ThemePerformanceConfig()
    private var hostResumed: Boolean = true
    private var bottomInsetPx: Int = 0

    var isEditorOpen: Boolean = false
        private set

    var onRequestPickPhoto: (() -> Unit)? = null
    var onRequestRename: ((currentName: String, onRenamed: (String) -> Unit) -> Unit)? = null
    var onSaveAndApply: ((editingId: String?, name: String, config: PlayerThemeConfigSpec, performance: ThemePerformanceConfig) -> Unit)? = null
    var onClosed: (() -> Unit)? = null

    init {
        orientation = VERTICAL
        setBackgroundColor(ContextCompat.getColor(context, R.color.player_theme_editor_stage_bg))
        isClickable = true
        isFocusable = true

        val primaryText = ContextCompat.getColor(context, R.color.player_theme_text_primary)
        val secondaryText = ContextCompat.getColor(context, R.color.player_theme_text_secondary)
        val cardBg = ContextCompat.getColor(context, R.color.player_theme_card_bg)
        val cardStroke = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)

        // 1. 顶部极简栏
        topBar = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((6f * density).roundToInt(), 0, (6f * density).roundToInt(), 0)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val backBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_back_24)
            imageTintList = android.content.res.ColorStateList.valueOf(primaryText)
            background = null
            contentDescription = context.getString(R.string.cancel)
            setPadding((9f * density).roundToInt(), (9f * density).roundToInt(), (9f * density).roundToInt(), (9f * density).roundToInt())
            layoutParams = LayoutParams((44f * density).roundToInt(), (44f * density).roundToInt())
            setOnClickListener { close() }
        }
        val titleWrap = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LayoutParams(0, (44f * density).roundToInt(), 1f)
            setOnClickListener {
                onRequestRename?.invoke(draftName) { renamed ->
                    draftName = renamed
                    titleText.text = renamed
                }
            }
        }
        titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            setTextColor(primaryText)
            setTypeface(typeface, Typeface.BOLD)
            maxLines = 1
        }
        val editHint = TextView(context).apply {
            text = " ✎"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(secondaryText)
        }
        titleWrap.addView(titleText)
        titleWrap.addView(editHint)

        playToggleBtn = ImageButton(context).apply {
            setImageResource(R.drawable.ic_pause_24)
            imageTintList = android.content.res.ColorStateList.valueOf(primaryText)
            background = null
            contentDescription = context.getString(R.string.player_theme_preview_pause)
            setPadding((10f * density).roundToInt(), (10f * density).roundToInt(), (10f * density).roundToInt(), (10f * density).roundToInt())
            layoutParams = LayoutParams((44f * density).roundToInt(), (44f * density).roundToInt())
            setOnClickListener {
                val next = !previewCanvas.isPreviewPlaying()
                previewCanvas.setPreviewPlaying(next)
                updatePlayToggleIcon(next)
            }
        }
        topBar.addView(backBtn)
        topBar.addView(titleWrap)
        topBar.addView(playToggleBtn)
        addView(topBar)

        // 2. 中间悬浮舞台（联动状态胶囊 + 9:16 实时预览卡）
        val stage = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER
            setPadding(
                (16f * density).roundToInt(),
                (4f * density).roundToInt(),
                (16f * density).roundToInt(),
                (12f * density).roundToInt(),
            )
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        linkagePill = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTypeface(typeface, Typeface.BOLD)
            setPadding(
                (10f * density).roundToInt(),
                (4f * density).roundToInt(),
                (10f * density).roundToInt(),
                (4f * density).roundToInt(),
            )
            layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = (8f * density).roundToInt()
            }
        }
        stage.addView(linkagePill)

        previewCardFrame = object : FrameLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val availH = MeasureSpec.getSize(heightMeasureSpec).coerceAtLeast(1)
                val availW = MeasureSpec.getSize(widthMeasureSpec).coerceAtLeast(1)
                val ratio = 9f / 16f
                var targetH = availH.coerceAtMost((420f * density).roundToInt())
                var targetW = (targetH * ratio).roundToInt()
                if (targetW > availW) {
                    targetW = availW
                    targetH = (targetW / ratio).roundToInt()
                }
                super.onMeasure(
                    MeasureSpec.makeMeasureSpec(targetW, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(targetH, MeasureSpec.EXACTLY),
                )
            }
        }.apply {
            background = ThemeSettingsUiKit.roundedDrawable(
                fillColor = 0xFF0A1426.toInt(),
                radiusDp = 18f,
                density = density,
                strokeColor = Color.argb(56, 255, 255, 255),
                strokeWidthDp = 1f,
            )
            clipToOutline = true
            elevation = 10f * density
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        previewCanvas = ThemeLivePreviewCanvasView(context)
        previewCardFrame.addView(
            previewCanvas,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        stage.addView(previewCardFrame)
        addView(stage)

        // 3. 底部圆角工作台（分类 Tab + 固定高度选项区 + 通栏蓝色主按钮）
        dockContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            background = ThemeSettingsUiKit.roundedDrawable(cardBg, 22f, density, cardStroke, 1f)
            setPadding(0, (10f * density).roundToInt(), 0, (14f * density).roundToInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        // 六分类固定等宽，不再压缩为单字或横向滚动。
        catTabsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (40f * density).roundToInt())
            setPadding((8f * density).roundToInt(), 0, (8f * density).roundToInt(), 0)
        }
        val tabItems = mutableListOf<View>()
        val tabLabels = mutableListOf<TextView>()
        EditorCategory.entries.forEach { category ->
            val tab = FrameLayout(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
                isClickable = true
                isFocusable = true
            }
            val label = TextView(context).apply {
                text = context.getString(category.titleRes)
                gravity = Gravity.CENTER
                maxLines = 1
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 8, 14, 1, TypedValue.COMPLEX_UNIT_SP)
                layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                    bottomMargin = (7f * density).roundToInt()
                }
            }
            tab.addView(label)
            catTabsRow.addView(tab)
            tabItems.add(tab)
            tabLabels.add(label)
        }
        dockContainer.addView(catTabsRow)
        animatedTabs = PmAnimatedTextTabs(
            strip = catTabsRow, items = tabItems, labels = tabLabels,
            selectedColor = primaryText, normalColor = secondaryText,
            normalScale = 0.92f, indicatorWidth = (18f * density).roundToInt(),
            indicatorHeight = (3f * density).roundToInt(), indicatorBottom = (3f * density).roundToInt(),
            indicator = GradientDrawable().apply { setColor(accent); cornerRadius = 2f * density },
            updateWeight = true,
        )
        categoryPages = EditorCategory.entries.map { FrameLayout(context) }
        categoryPager = ViewPager2(context).apply {
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (108f * density).roundToInt())
            adapter = PmRetainedViewPagerAdapter(categoryPages)
            offscreenPageLimit = 1
            registerOnPageChangeCallback(categoryCallback)
        }
        tabItems.forEachIndexed { index, tab ->
            tab.setOnClickListener { categoryPager.setCurrentItem(index, ValueAnimator.areAnimatorsEnabled()) }
        }
        dockContainer.addView(categoryPager)
        animatedTabs.setProgress(0f)

        applyButton = TextView(context).apply {
            text = context.getString(R.string.player_theme_editor_apply_new)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = ThemeSettingsUiKit.roundedDrawable(accent, 999f, density)
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (44f * density).roundToInt()).apply {
                marginStart = (16f * density).roundToInt()
                marginEnd = (16f * density).roundToInt()
                topMargin = (10f * density).roundToInt()
            }
            setOnClickListener {
                if (!isEditorOpen) return@setOnClickListener
                onSaveAndApply?.invoke(
                    editingCustomId,
                    draftName.ifBlank { context.getString(R.string.player_theme_editor_default_title) },
                    draftConfig.normalized(),
                    draftPerformance.normalized(),
                )
            }
        }
        dockContainer.addView(applyButton)
        addView(dockContainer)
    }

    fun applySystemInsets(topPx: Int, bottomPx: Int) {
        topBar.updatePadding(top = topPx)
        bottomInsetPx = bottomPx
        dockContainer.updatePadding(bottom = bottomPx + (14f * density).roundToInt())
    }

    fun open(
        editingId: String?,
        initialName: String,
        seedConfig: PlayerThemeConfigSpec,
        performance: ThemePerformanceConfig,
    ) {
        editingCustomId = editingId
        draftName = initialName.trim().ifEmpty { context.getString(R.string.player_theme_editor_default_title) }
        draftConfig = seedConfig.normalized()
        draftPerformance = performance.normalized()
        categoryPager.setCurrentItem(0, false)
        animatedTabs.setProgress(0f)
        categoryPages.forEach { it.removeAllViews() }

        titleText.text = if (editingId != null) draftName else context.getString(R.string.player_theme_editor_default_title)
        applyButton.text = context.getString(
            if (editingId != null) R.string.player_theme_editor_apply_save else R.string.player_theme_editor_apply_new,
        )

        isEditorOpen = true
        isVisible = true
        previewCanvas.setPreviewPlaying(true)
        updatePlayToggleIcon(true)
        syncAll()
        previewCanvas.setPreviewActive(hostResumed)

        if (ValueAnimator.areAnimatorsEnabled()) {
            post {
                if (!isEditorOpen) return@post
                animate().cancel()
                translationX = width.toFloat().coerceAtLeast(360f * density)
                animate().translationX(0f).setDuration(260L).start()
            }
        } else {
            translationX = 0f
        }
    }

    fun applySelectedPhotoRelativePath(relativePath: String) {
        if (!isEditorOpen) return
        draftConfig = draftConfig.copy(
            background = draftConfig.background.copy(
                rendererId = ThemeIds.BG_CUSTOM_PHOTO,
                imageUri = relativePath,
            ),
        ).normalized()
        syncAll()
    }

    fun currentDraftPhotoPath(): String? =
        if (isEditorOpen) draftConfig.background.imageUri else null

    fun close() {
        if (!isEditorOpen) return
        isEditorOpen = false
        previewCanvas.setPreviewActive(false)
        if (ValueAnimator.areAnimatorsEnabled() && width > 0) {
            animate().cancel()
            animate()
                .translationX(width.toFloat())
                .setDuration(220L)
                .withEndAction {
                    if (!isEditorOpen) {
                        isVisible = false
                        translationX = 0f
                        onClosed?.invoke()
                    }
                }
                .start()
        } else {
            isVisible = false
            translationX = 0f
            onClosed?.invoke()
        }
    }

    fun setHostResumed(resumed: Boolean) {
        hostResumed = resumed
        previewCanvas.setPreviewActive(resumed && isEditorOpen)
    }

    fun release() {
        isEditorOpen = false
        animate().cancel()
        categoryPager.unregisterOnPageChangeCallback(categoryCallback)
        animatedTabs.dispose()
        categoryPager.adapter = null
        previewCanvas.release()
    }

    private fun syncAll() {
        syncLinkagePill()
        EditorCategory.entries.forEach { renderStripContent(it) }
        previewCanvas.bindConfig(
            config = draftConfig,
            performance = draftPerformance,
            displayName = draftName,
            compact = true,
        )
    }

    private fun syncLinkagePill() {
        val allowsLinkage = draftConfig.coverStage.stageType.allowsCoverLinkage
        if (allowsLinkage) {
            linkagePill.text = "✓ ${context.getString(R.string.player_theme_editor_linkage_enabled)}"
            linkagePill.setTextColor(ContextCompat.getColor(context, R.color.player_theme_ok))
            linkagePill.background = ThemeSettingsUiKit.roundedDrawable(
                ContextCompat.getColor(context, R.color.player_theme_ok_soft),
                999f,
                density,
            )
        } else {
            linkagePill.text = "! ${context.getString(R.string.player_theme_editor_linkage_disabled)}"
            linkagePill.setTextColor(ContextCompat.getColor(context, R.color.player_theme_warn))
            linkagePill.background = ThemeSettingsUiKit.roundedDrawable(
                ContextCompat.getColor(context, R.color.player_theme_warn_soft),
                999f,
                density,
            )
        }
    }

    private fun renderStripContent(category: EditorCategory) {
        val viewport = categoryPages[category.ordinal]
        val oldScrollX = (viewport.getChildAt(0) as? HorizontalScrollView)?.scrollX ?: 0
        viewport.removeAllViews()
        if (category == EditorCategory.PARAMS) {
            viewport.addView(buildParamsPanel())
            return
        }

        val options = buildOptionsFor(category)
        val scroll = ThemeOptionStrip(context).apply {
            isHorizontalScrollBarEnabled = false
            clipToPadding = false
            setPadding((14f * density).roundToInt(), (4f * density).roundToInt(), (14f * density).roundToInt(), (4f * density).roundToInt())
            layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val cardSubtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)
        val cardStroke = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val accentSoft = ContextCompat.getColor(context, R.color.player_theme_accent_soft)
        val accentStroke = ContextCompat.getColor(context, R.color.player_theme_accent_stroke)
        val primaryText = ContextCompat.getColor(context, R.color.player_theme_text_primary)

        options.forEachIndexed { idx, opt ->
            val tile = FrameLayout(context).apply {
                layoutParams = LayoutParams((74f * density).roundToInt(), (88f * density).roundToInt()).apply {
                    if (idx > 0) marginStart = (8f * density).roundToInt()
                }
                background = when {
                    opt.dashed -> ThemeSettingsUiKit.dashedRoundedDrawable(
                        fillColor = if (opt.selected) accentSoft else cardSubtle,
                        radiusDp = 14f,
                        density = density,
                        strokeColor = if (opt.selected) accent else accentStroke,
                        strokeWidthDp = 1.6f,
                    )
                    opt.swatchColor != 0 -> ThemeSettingsUiKit.roundedDrawable(
                        fillColor = opt.swatchColor,
                        radiusDp = 14f,
                        density = density,
                        strokeColor = if (opt.selected) accent else Color.argb(46, 255, 255, 255),
                        strokeWidthDp = if (opt.selected) 2.2f else 1f,
                    )
                    else -> ThemeSettingsUiKit.roundedDrawable(
                        fillColor = if (opt.selected) accentSoft else cardSubtle,
                        radiusDp = 14f,
                        density = density,
                        strokeColor = if (opt.selected) accent else cardStroke,
                        strokeWidthDp = if (opt.selected) 1.8f else 1f,
                    )
                }
                setOnClickListener { opt.onSelect() }
            }

            if (!opt.badge.isNullOrBlank()) {
                tile.addView(
                    TextView(context).apply {
                        text = opt.badge
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 9f)
                        setTextColor(Color.WHITE)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding((5f * density).roundToInt(), (1.5f * density).roundToInt(), (5f * density).roundToInt(), (1.5f * density).roundToInt())
                        background = ThemeSettingsUiKit.roundedDrawable(Color.argb(180, 14, 165, 233), 5f, density)
                        layoutParams = FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                            gravity = Gravity.TOP or Gravity.END
                            topMargin = (5f * density).roundToInt()
                            marginEnd = (5f * density).roundToInt()
                        }
                    },
                )
            }

            val inner = LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            }
            if (opt.icon.isNotEmpty()) {
                inner.addView(
                    TextView(context).apply {
                        text = opt.icon
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
                        gravity = Gravity.CENTER
                    },
                )
            }
            inner.addView(
                TextView(context).apply {
                    text = opt.label
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(if (opt.onDark) Color.WHITE else if (opt.selected) accent else primaryText)
                    setTypeface(null, if (opt.selected) Typeface.BOLD else Typeface.NORMAL)
                    gravity = Gravity.CENTER
                    setPadding((4f * density).roundToInt(), (4f * density).roundToInt(), (4f * density).roundToInt(), 0)
                },
            )
            tile.addView(inner)
            row.addView(tile)
        }

        scroll.addView(row)
        viewport.addView(scroll)
        scroll.post { scroll.scrollTo(oldScrollX, 0) }
    }

    private fun buildOptionsFor(category: EditorCategory): List<TileOption> = when (category) {
        EditorCategory.BACKGROUND -> listOf(
            TileOption(
                id = ThemeIds.BG_CUSTOM_PHOTO,
                label = "相册选图",
                icon = "🖼",
                badge = "相册",
                dashed = true,
                selected = draftConfig.background.rendererId == ThemeIds.BG_CUSTOM_PHOTO,
                onSelect = { onRequestPickPhoto?.invoke() },
            ),
            bgTile(ThemeIds.BG_WINTER, "冬日雪夜", 0xFF1A3A63.toInt()),
            bgTile(ThemeIds.BG_UNDERWATER, "动态水下", 0xFF0A568C.toInt(), badge = "水波"),
            bgTile(ThemeIds.BG_COSMIC, "星球深空", 0xFF1F1B4D.toInt()),
            bgTile(ThemeIds.BG_IMAGE, "落日插画", 0xFF6B3654.toInt()),
            bgTile(ThemeIds.BG_FLOWING, "动态流光", 0xFF1E3266.toInt()),
            bgTile(ThemeIds.BG_BLUR, "模糊封面", 0xFF1E3A5F.toInt()),
            bgTile(ThemeIds.BG_BLACK, "纯黑省电", 0xFF080A0F.toInt()),
        )

        EditorCategory.COVER -> listOf(
            coverTile(CoverStageType.CLASSIC_DISC, VinylFrameId.NONE, "默认方封", "💿", badge = "联动"),
            coverTile(CoverStageType.VINYL_PLAYER, VinylFrameId.NONE, "黑胶无框", "⚫"),
            coverTile(CoverStageType.VINYL_PLAYER, VinylFrameId.ICE_CRYSTAL, "冰晶黑胶", "❄"),
            coverTile(CoverStageType.VINYL_PLAYER, VinylFrameId.WATER_RING, "水滴黑胶", "🫧"),
            coverTile(CoverStageType.VINYL_PLAYER, VinylFrameId.GOLD_RING, "星轨黑胶", "🪐"),
        )

        EditorCategory.PARTICLES -> listOf(
            particleTile(ParticlePresetId.SNOW, "精细雪花", "❄"),
            particleTile(ParticlePresetId.BUBBLES, "气泡上浮", "🫧"),
            particleTile(ParticlePresetId.LEAVES, "落叶飘散", "🍂"),
            particleTile(ParticlePresetId.RAIN, "细雨斜落", "🌧"),
            particleTile(ParticlePresetId.STARDUST, "微光星尘", "✨"),
            particleTile(ParticlePresetId.NONE, "关闭粒子", "⊘"),
        )

        EditorCategory.BUTTONS -> listOf(
            shellTile(ButtonShellStyle.FROZEN, "冰冻结霜", "🧊", badge = "积雪", iconTint = "#D8F3FF"),
            shellTile(ButtonShellStyle.LIQUID, "液态玻璃", "💧", iconTint = "#E6F9FF"),
            shellTile(ButtonShellStyle.FROSTED, "磨砂玻璃", "🌫", iconTint = "#FFFFFF"),
            shellTile(ButtonShellStyle.NONE, "经典无底", "○", iconTint = "#FFFFFF"),
            iconPackTile(ButtonIconPackId.PM, "原生线框", "▷"),
            iconPackTile(ButtonIconPackId.BUBBLE, "圆润气泡", "●"),
            iconPackTile(ButtonIconPackId.FROST, "冬日棱角", "◆"),
        )

        EditorCategory.PROGRESS -> listOf(
            progressTile(ThemeIds.PROGRESS_WINTER, "冬日结冰", "❄"),
            progressTile(ThemeIds.PROGRESS_WATER, "气泡水轨", "🫧"),
            progressTile(ThemeIds.PROGRESS_PLANET, "星球星轨", "🪐"),
            progressTile(ThemeIds.PROGRESS_CLASSIC, "经典原生", "━"),
        )

        EditorCategory.PARAMS -> emptyList()
    }

    private fun bgTile(rendererId: String, label: String, color: Int, badge: String? = null) = TileOption(
        id = rendererId,
        label = label,
        badge = badge,
        swatchColor = color,
        onDark = true,
        selected = draftConfig.background.rendererId == rendererId,
        onSelect = {
            draftConfig = draftConfig.copy(
                background = draftConfig.background.copy(rendererId = rendererId),
            ).normalized()
            syncAll()
            if (rendererId == ThemeIds.BG_UNDERWATER) {
                previewCanvas.triggerRippleAt(previewCanvas.width * 0.5f, previewCanvas.height * 0.45f)
            }
        },
    )

    private fun coverTile(
        type: CoverStageType,
        frame: VinylFrameId,
        label: String,
        icon: String,
        badge: String? = null,
    ) = TileOption(
        id = "${type.id}:${frame.id}",
        label = label,
        icon = icon,
        badge = badge,
        selected = draftConfig.coverStage.stageType == type &&
            (type == CoverStageType.CLASSIC_DISC || draftConfig.coverStage.vinylFrameId == frame),
        onSelect = {
            draftConfig = draftConfig.copy(
                coverStage = draftConfig.coverStage.copy(type = type.id, vinylFrame = frame.id),
            ).normalized()
            syncAll()
        },
    )

    private fun particleTile(preset: ParticlePresetId, label: String, icon: String) = TileOption(
        id = preset.id,
        label = label,
        icon = icon,
        selected = draftConfig.particles.presetId == preset,
        onSelect = {
            val nextDensity = if (preset != ParticlePresetId.NONE && draftConfig.particles.density == 0) {
                42
            } else {
                draftConfig.particles.density
            }
            draftConfig = draftConfig.copy(
                particles = draftConfig.particles.copy(preset = preset.id, density = nextDensity),
            ).normalized()
            syncAll()
        },
    )

    private fun shellTile(
        shell: ButtonShellStyle,
        label: String,
        icon: String,
        badge: String? = null,
        iconTint: String,
    ) = TileOption(
        id = "shell:${shell.id}",
        label = label,
        icon = icon,
        badge = badge,
        selected = draftConfig.buttons.shellStyle == shell,
        onSelect = {
            draftConfig = draftConfig.copy(
                buttons = draftConfig.buttons.copy(shell = shell.id, iconTint = iconTint),
            ).normalized()
            syncAll()
        },
    )

    private fun iconPackTile(pack: ButtonIconPackId, label: String, icon: String) = TileOption(
        id = "pack:${pack.id}",
        label = label,
        icon = icon,
        selected = draftConfig.buttons.iconPackId == pack,
        onSelect = {
            draftConfig = draftConfig.copy(
                buttons = draftConfig.buttons.copy(iconPack = pack.id),
            ).normalized()
            syncAll()
        },
    )

    private fun progressTile(rendererId: String, label: String, icon: String) = TileOption(
        id = rendererId,
        label = label,
        icon = icon,
        selected = draftConfig.progress.rendererId == rendererId,
        onSelect = {
            draftConfig = draftConfig.copy(
                progress = draftConfig.progress.copy(rendererId = rendererId),
            ).normalized()
            syncAll()
        },
    )

    private fun buildParamsPanel(): View {
        val secondary = ContextCompat.getColor(context, R.color.player_theme_text_secondary)
        val primary = ContextCompat.getColor(context, R.color.player_theme_text_primary)
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val accentSoft = ContextCompat.getColor(context, R.color.player_theme_accent_soft)
        val cardSubtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)

        val panel = LinearLayout(context).apply {
            orientation = VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding((16f * density).roundToInt(), (2f * density).roundToInt(), (16f * density).roundToInt(), (2f * density).roundToInt())
            layoutParams = FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // 上行：粒子密度 & 动效速率双滑块
        val slidersRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

        val densityValText = TextView(context).apply {
            text = draftConfig.particles.density.toString()
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(primary)
            setTypeface(typeface, Typeface.BOLD)
        }
        slidersRow.addView(
            buildCompactSliderBox(
                label = context.getString(R.string.player_theme_editor_density),
                valueView = densityValText,
                max = 75,
                progress = draftConfig.particles.density,
                secondaryColor = secondary,
            ) { progress ->
                densityValText.text = progress.toString()
                draftConfig = draftConfig.copy(
                    particles = draftConfig.particles.copy(density = progress),
                ).normalized()
                previewCanvas.bindConfig(draftConfig, draftPerformance, displayName = draftName, compact = true)
            }.apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (12f * density).roundToInt()
                }
            },
        )

        val speedValText = TextView(context).apply {
            text = String.format(Locale.US, "%.2f×", draftConfig.particles.speed)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(primary)
            setTypeface(typeface, Typeface.BOLD)
        }
        val speedProgress = ((draftConfig.particles.speed - 0.4f) / 0.05f).roundToInt().coerceIn(0, 32)
        slidersRow.addView(
            buildCompactSliderBox(
                label = context.getString(R.string.player_theme_editor_speed),
                valueView = speedValText,
                max = 32,
                progress = speedProgress,
                secondaryColor = secondary,
            ) { progress ->
                val nextSpeed = 0.4f + progress * 0.05f
                speedValText.text = String.format(Locale.US, "%.2f×", nextSpeed)
                draftConfig = draftConfig.copy(
                    particles = draftConfig.particles.copy(speed = nextSpeed),
                ).normalized()
                previewCanvas.bindConfig(draftConfig, draftPerformance, displayName = draftName, compact = true)
            }.apply {
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        panel.addView(slidersRow)

        // 下行：帧率档位胶囊 + 减弱动效胶囊
        val pillsRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = (8f * density).roundToInt()
            }
        }
        val tierSpecs = listOf(
            FpsTier.ECO to R.string.player_theme_editor_fps_eco,
            FpsTier.BALANCED to R.string.player_theme_editor_fps_balanced,
            FpsTier.SMOOTH to R.string.player_theme_editor_fps_smooth,
        )
        tierSpecs.forEach { (tier, resId) ->
            val selected = draftPerformance.tier == tier
            pillsRow.addView(
                buildParamPill(context.getString(resId), selected, accent, accentSoft, cardSubtle, secondary) {
                    draftPerformance = ThemePerformanceConfig.fromTier(tier, draftPerformance.reduceMotion)
                    syncAll()
                }.apply {
                    layoutParams = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        marginEnd = (6f * density).roundToInt()
                    }
                },
            )
        }
        pillsRow.addView(View(context).apply { layoutParams = LayoutParams(0, 1, 1f) })
        pillsRow.addView(
            buildParamPill(
                label = context.getString(R.string.player_theme_editor_reduce_motion),
                selected = draftPerformance.reduceMotion,
                accent = accent,
                accentSoft = accentSoft,
                cardSubtle = cardSubtle,
                secondary = secondary,
            ) {
                draftPerformance = draftPerformance.copy(reduceMotion = !draftPerformance.reduceMotion)
                syncAll()
            },
        )
        panel.addView(pillsRow)
        return panel
    }

    private fun buildCompactSliderBox(
        label: String,
        valueView: TextView,
        max: Int,
        progress: Int,
        secondaryColor: Int,
        onChanged: (Int) -> Unit,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = VERTICAL
        val header = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        header.addView(
            TextView(context).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                setTextColor(secondaryColor)
                layoutParams = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            },
        )
        header.addView(valueView)
        addView(header)

        addView(
            SeekBar(context).apply {
                setOnTouchListener { view, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> view.parent?.requestDisallowInterceptTouchEvent(true)
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> view.parent?.requestDisallowInterceptTouchEvent(false)
                    }
                    false
                }
                this.max = max
                this.progress = progress.coerceIn(0, max)
                setPadding(0, (4f * density).roundToInt(), 0, 0)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, p: Int, fromUser: Boolean) {
                        if (fromUser) onChanged(p)
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) { seekBar?.parent?.requestDisallowInterceptTouchEvent(true) }
                    override fun onStopTrackingTouch(seekBar: SeekBar?) { seekBar?.parent?.requestDisallowInterceptTouchEvent(false) }
                })
            },
        )
    }

    private fun buildParamPill(
        label: String,
        selected: Boolean,
        accent: Int,
        accentSoft: Int,
        cardSubtle: Int,
        secondary: Int,
        onClick: () -> Unit,
    ): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        setTextColor(if (selected) accent else secondary)
        setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
        setPadding(
            (9f * density).roundToInt(),
            (5f * density).roundToInt(),
            (9f * density).roundToInt(),
            (5f * density).roundToInt(),
        )
        background = ThemeSettingsUiKit.roundedDrawable(
            fillColor = if (selected) accentSoft else cardSubtle,
            radiusDp = 999f,
            density = density,
            strokeColor = if (selected) accent else 0,
            strokeWidthDp = if (selected) 1f else 0f,
        )
        setOnClickListener { onClick() }
    }

    private fun updatePlayToggleIcon(playing: Boolean) {
        playToggleBtn.setImageResource(if (playing) R.drawable.ic_pause_24 else R.drawable.ic_play_24)
        playToggleBtn.contentDescription = context.getString(
            if (playing) R.string.player_theme_preview_pause else R.string.player_theme_preview_play,
        )
    }
}

/** 优先滚动横向选项；到达边缘或没有溢出时，将继续横滑交还给外层 Pager。 */
private class ThemeOptionStrip(context: Context) : HorizontalScrollView(context) {
    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private var startX = 0f
    private var startY = 0f

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            startX = event.x
            startY = event.y
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        val handled = super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - startX
                val dy = event.y - startY
                if (abs(dx) > touchSlop && abs(dx) > abs(dy)) {
                    parent?.requestDisallowInterceptTouchEvent(canScrollHorizontally(if (dx > 0f) -1 else 1))
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                parent?.requestDisallowInterceptTouchEvent(false)
        }
        return handled
    }
}
