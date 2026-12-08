package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import androidx.core.view.updatePadding
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ThemePerformanceConfig
import kotlin.math.roundToInt

/**
 * 沉浸式全屏实时预览层：
 * - 仅在打开且宿主前台可见时运行独立预览 Canvas，关闭立即停帧
 * - 顶部提供「返回」与「暂停/继续」药丸，底部卡片提供「基于此自定义」与「应用此主题 / 下载并应用」双按钮
 */
class ThemeFullPreviewOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : FrameLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density
    private val previewCanvas = ThemeLivePreviewCanvasView(context)
    private val topBar: LinearLayout
    private val backPill: TextView
    private val playTogglePill: TextView
    private val titleText: TextView
    private val subtitleText: TextView
    private val footerCard: LinearLayout
    private val themeNameText: TextView
    private val themeDescText: TextView
    private val statusBadgeText: TextView
    private val customizeBtn: TextView
    private val applyBtn: TextView

    private var currentItem: StoreThemeItem? = null
    private var hostResumed: Boolean = true
    var isOverlayOpen: Boolean = false
        private set

    var onClose: (() -> Unit)? = null
    var onCustomizeFromTheme: ((StoreThemeItem) -> Unit)? = null
    var onApplyTheme: ((StoreThemeItem) -> Unit)? = null

    init {
        setBackgroundColor(0xFF070A12.toInt())
        isClickable = true
        isFocusable = true

        addView(
            previewCanvas,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )

        val contentColumn = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        }

        // 顶部返回 + 暂停/继续药丸栏
        topBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                (16f * density).roundToInt(),
                (12f * density).roundToInt(),
                (16f * density).roundToInt(),
                (8f * density).roundToInt(),
            )
        }
        backPill = buildTopPill("← ${context.getString(R.string.player_theme_preview_back)}") {
            close()
        }
        playTogglePill = buildTopPill("⏸ ${context.getString(R.string.player_theme_preview_pause)}") {
            val next = !previewCanvas.isPreviewPlaying()
            previewCanvas.setPreviewPlaying(next)
            updatePlayToggleLabel(next)
        }
        topBar.addView(backPill)
        topBar.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
            },
        )
        topBar.addView(playTogglePill)
        contentColumn.addView(topBar)

        // 顶部歌曲示例文案
        val metaCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding((20f * density).roundToInt(), (6f * density).roundToInt(), (20f * density).roundToInt(), 0)
        }
        titleText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
        }
        subtitleText = TextView(context).apply {
            text = context.getString(R.string.player_theme_preview_subtitle)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setTextColor(Color.argb(180, 255, 255, 255))
            gravity = Gravity.CENTER
            setPadding(0, (3f * density).roundToInt(), 0, 0)
        }
        metaCol.addView(titleText)
        metaCol.addView(subtitleText)
        contentColumn.addView(metaCol)

        // 中间留空透出全屏实时 Canvas
        contentColumn.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f)
            },
        )

        // 底部毛玻璃感主题信息 + 双按钮卡
        footerCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (16f * density).roundToInt(),
                (14f * density).roundToInt(),
                (16f * density).roundToInt(),
                (16f * density).roundToInt(),
            )
            background = ThemeSettingsUiKit.roundedDrawable(
                fillColor = Color.argb(214, 14, 18, 28),
                radiusDp = 20f,
                density = density,
                strokeColor = Color.argb(46, 255, 255, 255),
                strokeWidthDp = 1f,
            )
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = (14f * density).roundToInt()
                marginEnd = (14f * density).roundToInt()
                bottomMargin = (16f * density).roundToInt()
            }
        }

        val footerHeader = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val footerTextCol = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = (10f * density).roundToInt()
            }
        }
        themeNameText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
        }
        themeDescText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.argb(185, 226, 232, 240))
            setPadding(0, (3f * density).roundToInt(), 0, 0)
        }
        footerTextCol.addView(themeNameText)
        footerTextCol.addView(themeDescText)

        statusBadgeText = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextColor(0xFF7DD3FC.toInt())
            setTypeface(typeface, Typeface.BOLD)
            setPadding(
                (8f * density).roundToInt(),
                (4f * density).roundToInt(),
                (8f * density).roundToInt(),
                (4f * density).roundToInt(),
            )
            background = ThemeSettingsUiKit.roundedDrawable(Color.argb(52, 56, 189, 248), 999f, density)
        }
        footerHeader.addView(footerTextCol)
        footerHeader.addView(statusBadgeText)
        footerCard.addView(footerHeader)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT,
                LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = (14f * density).roundToInt()
            }
        }
        customizeBtn = TextView(context).apply {
            text = context.getString(R.string.player_theme_preview_customize)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = ThemeSettingsUiKit.roundedDrawable(
                fillColor = Color.argb(36, 255, 255, 255),
                radiusDp = 12f,
                density = density,
                strokeColor = Color.argb(66, 255, 255, 255),
                strokeWidthDp = 1f,
            )
            layoutParams = LinearLayout.LayoutParams(0, (44f * density).roundToInt(), 1f).apply {
                marginEnd = (8f * density).roundToInt()
            }
            setOnClickListener {
                val item = currentItem ?: return@setOnClickListener
                close()
                onCustomizeFromTheme?.invoke(item)
            }
        }
        applyBtn = TextView(context).apply {
            text = context.getString(R.string.player_theme_preview_apply)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            setTextColor(Color.WHITE)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = ThemeSettingsUiKit.roundedDrawable(0xFF2563EB.toInt(), 12f, density)
            layoutParams = LinearLayout.LayoutParams(0, (44f * density).roundToInt(), 1.25f)
            setOnClickListener {
                val item = currentItem ?: return@setOnClickListener
                onApplyTheme?.invoke(item)
            }
        }
        btnRow.addView(customizeBtn)
        btnRow.addView(applyBtn)
        footerCard.addView(btnRow)

        contentColumn.addView(footerCard)
        addView(contentColumn)
    }

    fun applySystemInsets(topPx: Int, bottomPx: Int) {
        topBar.updatePadding(top = topPx + (10f * density).roundToInt())
        val lp = footerCard.layoutParams as LinearLayout.LayoutParams
        lp.bottomMargin = bottomPx + (14f * density).roundToInt()
        footerCard.layoutParams = lp
    }

    fun open(
        item: StoreThemeItem,
        profile: PlayerThemeProfile,
        performance: ThemePerformanceConfig = profile.performance,
    ) {
        currentItem = item
        isOverlayOpen = true
        isVisible = true

        titleText.text = item.name
        themeNameText.text = item.name
        themeDescText.text = item.description.ifBlank { item.metaNote }
        bindActionButtons(item, profile)

        previewCanvas.setPreviewPlaying(true)
        updatePlayToggleLabel(true)
        previewCanvas.bindConfig(
            config = item.config,
            performance = performance,
            assetRootPath = item.definition?.assetRootPath,
            displayName = item.name,
            compact = false,
        )
        previewCanvas.setPreviewActive(hostResumed)
    }

    fun refreshItemState(item: StoreThemeItem, profile: PlayerThemeProfile) {
        if (!isOverlayOpen || currentItem?.id != item.id) return
        currentItem = item
        bindActionButtons(item, profile)
    }

    fun close() {
        if (!isOverlayOpen) return
        isOverlayOpen = false
        previewCanvas.setPreviewActive(false)
        isVisible = false
        onClose?.invoke()
    }

    fun setHostResumed(resumed: Boolean) {
        hostResumed = resumed
        previewCanvas.setPreviewActive(resumed && isOverlayOpen)
    }

    fun release() {
        isOverlayOpen = false
        previewCanvas.release()
    }

    private fun bindActionButtons(item: StoreThemeItem, profile: PlayerThemeProfile) {
        val isActive = profile.themeMode == PlayerThemeMode.REFRESHED &&
            profile.refreshed.selectedThemeId == item.id
        val dlPct = item.downloadProgressPercent
        val incompat = item.status == StoreThemeInstallStatus.INCOMPATIBLE

        customizeBtn.isEnabled = !incompat && (
            item.status == StoreThemeInstallStatus.BUILTIN ||
                item.status == StoreThemeInstallStatus.INSTALLED ||
                item.status == StoreThemeInstallStatus.UPDATE_AVAILABLE
            )
        customizeBtn.alpha = if (customizeBtn.isEnabled) 1f else 0.45f

        applyBtn.isEnabled = !incompat && dlPct == null
        applyBtn.alpha = if (applyBtn.isEnabled) 1f else 0.55f

        when {
            incompat -> {
                statusBadgeText.text = context.getString(R.string.player_theme_tag_incompat)
                applyBtn.text = context.getString(R.string.player_theme_preview_need_upgrade)
            }
            dlPct != null -> {
                statusBadgeText.text = "$dlPct%"
                applyBtn.text = "下载校验中 $dlPct%"
            }
            item.status == StoreThemeInstallStatus.AVAILABLE -> {
                statusBadgeText.text = ThemeSettingsUiKit.formatBytes(item.sizeBytes)
                applyBtn.text = context.getString(R.string.player_theme_preview_download_apply)
            }
            item.status == StoreThemeInstallStatus.UPDATE_AVAILABLE -> {
                statusBadgeText.text = "v${item.version}"
                applyBtn.text = context.getString(R.string.player_theme_preview_update_apply)
            }
            else -> {
                statusBadgeText.text = context.getString(
                    if (item.status == StoreThemeInstallStatus.BUILTIN) {
                        R.string.player_theme_tag_builtin
                    } else {
                        R.string.player_theme_tag_installed
                    },
                )
                applyBtn.text = context.getString(
                    if (isActive) R.string.player_theme_preview_in_use else R.string.player_theme_preview_apply,
                )
            }
        }
    }

    private fun updatePlayToggleLabel(playing: Boolean) {
        playTogglePill.text = if (playing) {
            "⏸ ${context.getString(R.string.player_theme_preview_pause)}"
        } else {
            "▶ ${context.getString(R.string.player_theme_preview_play)}"
        }
    }

    private fun buildTopPill(label: String, onClick: () -> Unit): TextView = TextView(context).apply {
        text = label
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        setTextColor(Color.WHITE)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(
            (12f * density).roundToInt(),
            (7f * density).roundToInt(),
            (12f * density).roundToInt(),
            (7f * density).roundToInt(),
        )
        background = ThemeSettingsUiKit.roundedDrawable(
            fillColor = Color.argb(115, 10, 14, 24),
            radiusDp = 999f,
            density = density,
            strokeColor = Color.argb(56, 255, 255, 255),
            strokeWidthDp = 1f,
        )
        setOnClickListener { onClick() }
    }
}
