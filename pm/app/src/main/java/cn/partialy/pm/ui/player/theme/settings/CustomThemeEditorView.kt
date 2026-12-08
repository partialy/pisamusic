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
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import androidx.core.widget.TextViewCompat
import cn.partialy.pm.ui.dialog.ColorPickerBottomSheet
import cn.partialy.pm.ui.player.theme.model.ThemeProgressSpec
import android.app.Activity
import android.content.ContextWrapper
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.widget.PmSwitch
import cn.partialy.pm.ui.player.theme.themes.planet.PlanetThumbRenderer
import android.view.MotionEvent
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
 * - 预览两侧七个独立设置入口，共用设置 Sheet；底部仅保留「立即使用」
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
        ICONS(R.string.player_theme_editor_cat_icons),
        BUTTONS(R.string.player_theme_editor_cat_buttons),
        PROGRESS(R.string.player_theme_editor_cat_progress),
        PERFORMANCE(R.string.player_theme_editor_cat_params),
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
    private val planetThumbnailRenderer = PlanetThumbRenderer()
    private var optionsSheet: ThemeEditorOptionsSheet? = null
    private val applyButton: TextView

    private var editingCustomId: String? = null
    private var draftName: String = ""
    private var draftConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec()
    private var draftPerformance: ThemePerformanceConfig = ThemePerformanceConfig()
    private var initialName: String = ""
    private var initialConfig: PlayerThemeConfigSpec = PlayerThemeConfigSpec()
    private var initialPerformance: ThemePerformanceConfig = ThemePerformanceConfig()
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
            setOnClickListener { requestClose() }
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
                var targetH = availH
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
            layoutParams = LayoutParams(0, LayoutParams.MATCH_PARENT, 1f)
        }
        previewCanvas = ThemeLivePreviewCanvasView(context)
        previewCardFrame.addView(
            previewCanvas,
            FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        val workbench = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
        }
        workbench.addView(buildSideColumn(listOf(EditorCategory.BACKGROUND, EditorCategory.COVER, EditorCategory.PARTICLES, EditorCategory.ICONS)))
        workbench.addView(previewCardFrame)
        workbench.addView(buildSideColumn(listOf(EditorCategory.BUTTONS, EditorCategory.PROGRESS, EditorCategory.PERFORMANCE)))
        stage.addView(workbench)
        addView(stage)

        dockContainer = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(0, 0, 0, (14f * density).roundToInt())
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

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
        draftConfig = seedConfig.normalized().let { cfg ->
            if (cfg.background.cosmicColors.isEmpty()) cfg.copy(background = cfg.background.copy(cosmicColors = listOf(cfg.progress.particleColor, cfg.progress.particleSubColor, cfg.progress.orbColor))) else cfg
        }
        draftPerformance = performance.normalized()
        this.initialName = draftName
        initialConfig = draftConfig
        initialPerformance = draftPerformance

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
        optionsSheet?.refresh()
    }

    fun currentDraftPhotoPath(): String? =
        if (isEditorOpen) draftConfig.background.imageUri else null

    fun requestClose() {
        if (!isEditorOpen) return
        if (draftName == initialName && draftConfig == initialConfig && draftPerformance == initialPerformance) {
            close()
            return
        }
        PmMinimalDialog.show(context, title = "放弃修改？", message = "当前主题修改尚未应用。",
            cancelText = "继续编辑", confirmText = "放弃",
            confirmColor = ContextCompat.getColor(context, R.color.pm_dialog_danger), onConfirm = ::close)
    }

    fun close() {
        if (!isEditorOpen) return
        isEditorOpen = false
        optionsSheet?.dismiss()
        optionsSheet = null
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
        optionsSheet?.dismiss()
        optionsSheet = null
        previewCanvas.release()
    }

    private fun syncAll() {
        syncLinkagePill()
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

    private fun buildSideColumn(categories: List<EditorCategory>): View = LinearLayout(context).apply {
        orientation = VERTICAL
        gravity = Gravity.CENTER
        layoutParams = LayoutParams((52f * density).roundToInt(), LayoutParams.MATCH_PARENT)
        val icons = mapOf(EditorCategory.BACKGROUND to "▧", EditorCategory.COVER to "◉",
            EditorCategory.PARTICLES to "✧", EditorCategory.ICONS to "◇", EditorCategory.BUTTONS to "⊙",
            EditorCategory.PROGRESS to "━", EditorCategory.PERFORMANCE to "◴")
        categories.forEach { category ->
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = (52f * density).roundToInt()
                contentDescription = context.getString(category.titleRes)
                addView(TextView(context).apply {
                    text = icons[category]
                    gravity = Gravity.CENTER
                    textSize = 23f
                    setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_primary))
                    background = ThemeSettingsUiKit.roundedDrawable(ContextCompat.getColor(context, R.color.player_theme_card_subtle), 12f, density)
                }, LayoutParams((40f * density).roundToInt(), (40f * density).roundToInt()))
                addView(TextView(context).apply {
                    text = context.getString(category.titleRes)
                    gravity = Gravity.CENTER
                    maxLines = 1
                    TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 8, 12, 1, TypedValue.COMPLEX_UNIT_SP)
                    setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_secondary))
                }, LayoutParams(LayoutParams.MATCH_PARENT, (22f * density).roundToInt()))
                setOnClickListener { openOptions(category) }
            }, LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = (4f * density).roundToInt() })
        }
    }

    private fun openOptions(category: EditorCategory) {
        optionsSheet?.dismiss()
        optionsSheet = ThemeEditorOptionsSheet(context, context.getString(category.titleRes) + "设置",
            onReset = { resetCategory(category) },
            buildContent = { buildOptionsContent(category) },
            onClosed = { optionsSheet = null },
        ).also { it.show() }
    }

    private fun resetCategory(category: EditorCategory) {
        val defaults = PlayerThemeConfigSpec()
        draftConfig = when (category) {
            EditorCategory.BACKGROUND -> draftConfig.copy(background = defaults.background.copy(cosmicColors = listOf("#F6D38B", "#7C9CF5", "#FFD98A")))
            EditorCategory.COVER -> draftConfig.copy(coverStage = defaults.coverStage)
            EditorCategory.PARTICLES -> draftConfig.copy(particles = defaults.particles)
            EditorCategory.ICONS -> draftConfig.copy(buttons = draftConfig.buttons.copy(iconPack = defaults.buttons.iconPack, iconTint = defaults.buttons.iconTint, iconAssets = emptyMap()))
            EditorCategory.BUTTONS -> draftConfig.copy(buttons = draftConfig.buttons.copy(shell = defaults.buttons.shell, shellTint = defaults.buttons.shellTint, scope = defaults.buttons.scope))
            EditorCategory.PROGRESS -> draftConfig.copy(progress = defaults.progress)
            EditorCategory.PERFORMANCE -> draftConfig
        }.normalized()
        if (category == EditorCategory.PERFORMANCE) draftPerformance = ThemePerformanceConfig()
        syncAll()
    }

    private fun buildOptionsContent(category: EditorCategory): View = LinearLayout(context).apply {
        orientation = VERTICAL
        val options = buildOptionsFor(category)
        if (options.isNotEmpty()) {
            addView(sectionTitle("样式"))
            options.chunked(4).forEach { group ->
                val row = LinearLayout(context).apply { orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                group.forEach { opt -> row.addView(buildOptionTile(opt), LayoutParams(0, (88f * density).roundToInt(), 1f).apply { marginEnd = (4f * density).roundToInt(); bottomMargin = (6f * density).roundToInt() }) }
                repeat(4 - group.size) { row.addView(View(context), LayoutParams(0, 1, 1f)) }
                addView(row)
            }
        }
        addParameters(this, category)
    }

    private fun buildOptionTile(opt: TileOption): View {
        val cardSubtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)
        val cardStroke = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val accentSoft = ContextCompat.getColor(context, R.color.player_theme_accent_soft)
        val accentStroke = ContextCompat.getColor(context, R.color.player_theme_accent_stroke)
        val primaryText = ContextCompat.getColor(context, R.color.player_theme_text_primary)

        val tile = FrameLayout(context).apply {
                background = when {
                    opt.dashed -> ThemeSettingsUiKit.dashedRoundedDrawable(
                        fillColor = if (opt.selected) accentSoft else cardSubtle, radiusDp = 14f, density = density,
                        strokeColor = if (opt.selected) accent else accentStroke, strokeWidthDp = 1.6f)
                    opt.swatchColor != 0 -> ThemeSettingsUiKit.roundedDrawable(
                        fillColor = opt.swatchColor, radiusDp = 14f, density = density,
                        strokeColor = if (opt.selected) accent else Color.argb(46, 255, 255, 255),
                        strokeWidthDp = if (opt.selected) 2.2f else 1f)
                    else -> ThemeSettingsUiKit.roundedDrawable(
                        fillColor = if (opt.selected) accentSoft else cardSubtle, radiusDp = 14f, density = density,
                        strokeColor = if (opt.selected) accent else cardStroke, strokeWidthDp = if (opt.selected) 1.8f else 1f)
                }
                setOnClickListener { opt.onSelect(); optionsSheet?.refresh() }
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
        return tile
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
            bgTile(ThemeIds.BG_GRADIENT, "自定义渐变", 0xFF465A86.toInt()),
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
            shellTile(ButtonShellStyle.FROZEN, "冰冻结霜", "🧊", badge = "积雪"),
            shellTile(ButtonShellStyle.LIQUID, "液态玻璃", "💧"),
            shellTile(ButtonShellStyle.FROSTED, "磨砂玻璃", "🌫"),
            shellTile(ButtonShellStyle.NONE, "经典无底", "○"),
        )

        EditorCategory.ICONS -> listOf(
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

        EditorCategory.PERFORMANCE -> emptyList()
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
                background = draftConfig.background.copy(rendererId = rendererId, cosmicColors = draftConfig.background.cosmicColors.ifEmpty { listOf(draftConfig.progress.particleColor, draftConfig.progress.particleSubColor, draftConfig.progress.orbColor) }),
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
    ) = TileOption(
        id = "shell:${shell.id}",
        label = label,
        icon = icon,
        badge = badge,
        selected = draftConfig.buttons.shellStyle == shell,
        onSelect = {
            draftConfig = draftConfig.copy(
                buttons = draftConfig.buttons.copy(shell = shell.id),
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
                buttons = draftConfig.buttons.copy(iconPack = pack.id, iconAssets = emptyMap()),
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

    private fun sectionTitle(label: String) = TextView(context).apply {
        text = label
        textSize = 14f
        setTypeface(typeface, Typeface.BOLD)
        setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_primary))
        setPadding(0, (12f * density).roundToInt(), 0, (8f * density).roundToInt())
    }

    private fun slider(parent: LinearLayout, label: String, value: Float, low: Float, high: Float, step: Float, suffix: String = "", change: (Float) -> Unit) {
        val valueText = TextView(context).apply {
            text = String.format(Locale.US, "%.2f%s", value, suffix)
            setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_primary))
        }
        parent.addView(buildCompactSliderBox(label, valueText, ((high-low)/step).roundToInt(),
            ((value-low)/step).roundToInt(), ContextCompat.getColor(context, R.color.player_theme_text_secondary)) { p ->
            val next = (low + p * step).coerceIn(low, high)
            valueText.text = String.format(Locale.US, "%.2f%s", next, suffix)
            change(next)
            syncAll()
        })
    }

    private fun choices(parent: LinearLayout, label: String, values: List<Pair<String,String>>, selected: String, change: (String) -> Unit) {
        parent.addView(sectionTitle(label))
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val soft = ContextCompat.getColor(context, R.color.player_theme_accent_soft)
        val subtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)
        val secondary = ContextCompat.getColor(context, R.color.player_theme_text_secondary)
        values.chunked(3).forEach { group ->
            parent.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                group.forEach { (id, title) ->
                    addView(buildParamPill(title, id == selected, accent, soft, subtle, secondary) {
                        change(id); syncAll(); optionsSheet?.refresh()
                    }.apply { gravity = Gravity.CENTER }, LayoutParams(0, (38f * density).roundToInt(), 1f).apply { marginEnd = (6f * density).roundToInt(); bottomMargin = (6f * density).roundToInt() })
                }
                repeat(3-group.size) { addView(View(context), LayoutParams(0, 1, 1f)) }
            })
        }
    }

    private fun color(parent: LinearLayout, label: String, value: String, change: (String) -> Unit) {
        parent.addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply { text = label; textSize = 14f; setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_primary)) }, LayoutParams(0, (44f * density).roundToInt(), 1f))
            val argb = runCatching { Color.parseColor(value) }.getOrDefault(Color.WHITE)
            addView(View(context).apply { background = ThemeSettingsUiKit.roundedDrawable(argb, 999f, density) }, LayoutParams((24f * density).roundToInt(), (24f * density).roundToInt()))
            addView(TextView(context).apply { text = "  " + value; setTextColor(ContextCompat.getColor(context, R.color.player_theme_text_secondary)) })
            setOnClickListener {
                val activity = generateSequence(context) { (it as? ContextWrapper)?.baseContext?.takeUnless { base -> base === it } }.filterIsInstance<Activity>().firstOrNull() ?: return@setOnClickListener
                ColorPickerBottomSheet.show(activity, argb, false, label) {
                    change(String.format(Locale.US, "#%06X", it and 0xFFFFFF)); syncAll(); optionsSheet?.refresh()
                }
            }
        })
    }

    private fun planetShapeChoices(parent: LinearLayout, values: List<Pair<String, String>>, selected: String, change: (String) -> Unit) {
        parent.addView(sectionTitle("滑块形态"))
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val primary = ContextCompat.getColor(context, R.color.player_theme_text_primary)
        val subtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)
        val border = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        values.chunked(4).forEach { group ->
            parent.addView(LinearLayout(context).apply {
                orientation = HORIZONTAL
                group.forEach { (id, title) ->
                    addView(LinearLayout(context).apply {
                        orientation = VERTICAL
                        gravity = Gravity.CENTER
                        background = ThemeSettingsUiKit.roundedDrawable(subtle, 12f, density, if (id == selected) accent else border, if (id == selected) 2f else 1f)
                        addView(object : View(context) {
                            override fun onDraw(canvas: android.graphics.Canvas) {
                                super.onDraw(canvas)
                                planetThumbnailRenderer.draw(canvas, width*.5f, height*.5f, minOf(width,height)*.22f, 1f, 0f, id, "realistic", 0xFFFFD98A.toInt(), .65f, isScrubbing = false, density = density)
                            }
                        }, LayoutParams(LayoutParams.MATCH_PARENT, (45*density).roundToInt()))
                        addView(TextView(context).apply {
                            text = title; textSize = 11f; gravity = Gravity.CENTER; setTextColor(if (id == selected) accent else primary)
                        })
                        setOnClickListener { change(id); syncAll(); optionsSheet?.refresh() }
                    }, LayoutParams(0, (72*density).roundToInt(), 1f).apply { marginEnd = (5*density).roundToInt(); bottomMargin = (6*density).roundToInt() })
                }
            })
        }
    }

    private fun addParameters(panel: LinearLayout, category: EditorCategory) {
        val cfg = draftConfig
        fun progress(update: (ThemeProgressSpec) -> ThemeProgressSpec) {
            draftConfig = draftConfig.copy(progress = update(draftConfig.progress)).normalized()
        }
        when (category) {
            EditorCategory.BACKGROUND -> {
                panel.addView(sectionTitle("参数"))
                if (cfg.background.rendererId != ThemeIds.BG_BLACK) slider(panel, "背景遮罩", cfg.background.scrimAlpha, 0f, .85f, .01f) {
                    draftConfig = draftConfig.copy(background = draftConfig.background.copy(scrimAlpha = it)).normalized()
                }
                if (cfg.background.rendererId == ThemeIds.BG_COSMIC || cfg.background.rendererId == ThemeIds.BG_GRADIENT) {
                    val cosmic = cfg.background.rendererId == ThemeIds.BG_COSMIC
                    val defaults = if (cosmic) listOf(cfg.progress.particleColor, cfg.progress.particleSubColor, cfg.progress.orbColor) else listOf("#0E172A","#1E293B","#090D16")
                    val colors = (if (cosmic) cfg.background.cosmicColors else cfg.background.colors).let { list -> List(3) { i -> list.getOrNull(i) ?: defaults[i] } }
                    val labels = if (cosmic) listOf("星空主色","星空辅色","星空光色") else listOf("顶部颜色","中间颜色","底部颜色")
                    labels.forEachIndexed { index, label ->
                        color(panel, label, colors[index]) { value ->
                            val next = colors.toMutableList().apply { set(index, value) }
                            draftConfig = draftConfig.copy(background = if (cosmic) draftConfig.background.copy(cosmicColors = next) else draftConfig.background.copy(colors = next)).normalized()
                        }
                    }
                }
            }
            EditorCategory.COVER -> Unit
            EditorCategory.PARTICLES -> if (cfg.particles.presetId != ParticlePresetId.NONE) {
                panel.addView(sectionTitle("参数"))
                slider(panel, "粒子密度", cfg.particles.density.toFloat(), 0f, 75f, 1f) { draftConfig = draftConfig.copy(particles = draftConfig.particles.copy(density = it.roundToInt())).normalized() }
                slider(panel, "动效速率", cfg.particles.speed, .4f, 2f, .05f, "×") { draftConfig = draftConfig.copy(particles = draftConfig.particles.copy(speed = it)).normalized() }
                slider(panel, "风力", cfg.particles.wind, -2f, 2f, .1f) { draftConfig = draftConfig.copy(particles = draftConfig.particles.copy(wind = it)).normalized() }
            }
            EditorCategory.ICONS -> {
                panel.addView(sectionTitle("参数"))
                color(panel, "图标着色", cfg.buttons.iconTint) { draftConfig = draftConfig.copy(buttons = draftConfig.buttons.copy(iconTint = it)).normalized() }
            }
            EditorCategory.BUTTONS -> if (cfg.buttons.shellStyle != ButtonShellStyle.NONE) {
                panel.addView(sectionTitle("参数"))
                choices(panel, "应用范围", listOf("all" to "全部13键", "lower" to "下方11键", "controls" to "底部5键"), cfg.buttons.scope) { draftConfig = draftConfig.copy(buttons = draftConfig.buttons.copy(scope = it)).normalized() }
                color(panel, "底壳着色", cfg.buttons.shellTint) { draftConfig = draftConfig.copy(buttons = draftConfig.buttons.copy(shellTint = it)).normalized() }
            }
            EditorCategory.PROGRESS -> if (cfg.progress.rendererId == ThemeIds.PROGRESS_PLANET) {
                panel.addView(sectionTitle("参数"))
                planetShapeChoices(panel, listOf(
                    ThemeIds.SHAPE_MOON_FULL to "满月", ThemeIds.SHAPE_MOON_CRESCENT to "弯月",
                    ThemeIds.SHAPE_STAR_CHUBBY to "胖星星", ThemeIds.SHAPE_SUN to "太阳",
                    ThemeIds.SHAPE_MERCURY to "水星", ThemeIds.SHAPE_VENUS to "金星",
                    ThemeIds.SHAPE_EARTH to "地球", ThemeIds.SHAPE_MARS to "火星",
                    ThemeIds.SHAPE_JUPITER to "木星", ThemeIds.SHAPE_SATURN to "土星",
                    ThemeIds.SHAPE_URANUS to "天王星", ThemeIds.SHAPE_NEPTUNE to "海王星"
                ), cfg.progress.planetShape) { v -> progress { it.copy(planetShape = v) } }
                slider(panel, "滑块大小", cfg.progress.sizeDp, 8f, 15.5f, .5f, " dp") { v -> progress { it.copy(sizeDp = v) } }
                slider(panel, "光晕强度", cfg.progress.glow, .4f, 1.7f, .05f) { v -> progress { it.copy(glow = v) } }
                slider(panel, "光晕大小", cfg.progress.haloScale, .5f, 1.5f, .1f, "×") { v -> progress { it.copy(haloScale = v) } }
                slider(panel, "冲击波强度", cfg.progress.shockwave, 0f, 1.5f, .05f) { v -> progress { it.copy(shockwave = v) } }
                choices(panel, "星体着色模式", listOf("realistic" to "真实星体", "custom" to "自定义"), cfg.progress.bodyTint) { v -> progress { it.copy(bodyTint = v) } }
                color(panel, "星体颜色", cfg.progress.orbColor) { v -> progress { it.copy(orbColor = v) } }
                color(panel, "拖尾主色", cfg.progress.particleColor) { v -> progress { it.copy(particleColor = v) } }
                color(panel, "拖尾辅色", cfg.progress.particleSubColor) { v -> progress { it.copy(particleSubColor = v) } }
            }
            EditorCategory.PERFORMANCE -> {
                choices(panel, "性能档位", listOf("eco" to "省电", "balanced" to "均衡", "smooth" to "流畅"), draftPerformance.fpsTier) { draftPerformance = ThemePerformanceConfig.fromTier(FpsTier.fromId(it), draftPerformance.reduceMotion) }
                choices(panel, "背景帧率", listOf("15" to "15 FPS", "30" to "30 FPS", "60" to "60 FPS"), draftPerformance.backgroundFps.toString()) { draftPerformance = draftPerformance.copy(backgroundFps = it.toInt()) }
                choices(panel, "进度条帧率", listOf("30" to "30 FPS", "60" to "60 FPS", "120" to "120 FPS"), draftPerformance.progressFps.toString()) { draftPerformance = draftPerformance.copy(progressFps = it.toInt()) }
                panel.addView(PmSwitch(context).apply {
                    text = "减弱动效"
                    isChecked = draftPerformance.reduceMotion
                    setOnCheckedChangeListener { _, value ->
                        draftPerformance = draftPerformance.copy(reduceMotion = value)
                        syncAll()
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, (48*density).roundToInt()))
            }
        }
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
