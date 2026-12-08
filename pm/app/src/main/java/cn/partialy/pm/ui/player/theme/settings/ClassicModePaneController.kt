package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.ui.player.theme.model.ClassicBackgroundStyle
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import kotlin.math.roundToInt

/**
 * Tab 2「经典」控制器：
 * - 展示「动态流光 / 动态封面 / 纯黑背景」3 张大卡，选中即切换至 mode = classic
 * - 仅当选中动态流光时在下方展示既有 DynamicBackgroundSettingsSheet 入口
 */
internal class ClassicModePaneController(
    private val context: Context,
    private val introCard: View,
    private val cardsContainer: LinearLayout,
    private val flowSettingsCard: View,
    private val onSelectClassicBackground: (ClassicBackgroundStyle) -> Unit,
    private val onOpenFlowAdvanced: () -> Unit,
) {
    private data class ClassicOption(
        val style: ClassicBackgroundStyle,
        val titleRes: Int,
        val tagRes: Int,
        val descRes: Int,
    )

    private val density = context.resources.displayMetrics.density
    private val options = listOf(
        ClassicOption(
            ClassicBackgroundStyle.COVER_FLOW,
            R.string.player_theme_classic_flow_title,
            R.string.player_theme_classic_flow_tag,
            R.string.player_theme_classic_flow_desc,
        ),
        ClassicOption(
            ClassicBackgroundStyle.COVER_BLUR,
            R.string.player_theme_classic_blur_title,
            R.string.player_theme_classic_blur_tag,
            R.string.player_theme_classic_blur_desc,
        ),
        ClassicOption(
            ClassicBackgroundStyle.BLACK,
            R.string.player_theme_classic_black_title,
            R.string.player_theme_classic_black_tag,
            R.string.player_theme_classic_black_desc,
        ),
    )

    init {
        val cardBg = ContextCompat.getColor(context, R.color.player_theme_card_bg)
        val cardStroke = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        introCard.background = ThemeSettingsUiKit.roundedDrawable(cardBg, 16f, density, cardStroke, 1f)
        flowSettingsCard.background = ThemeSettingsUiKit.roundedDrawable(cardBg, 16f, density, cardStroke, 1f)
        flowSettingsCard.setOnClickListener { onOpenFlowAdvanced() }
    }

    fun render(profile: PlayerThemeProfile) {
        val isClassic = profile.themeMode == PlayerThemeMode.CLASSIC
        val activeStyle = profile.classic.backgroundStyle
        cardsContainer.removeAllViews()

        val cardBg = ContextCompat.getColor(context, R.color.player_theme_card_bg)
        val cardSubtle = ContextCompat.getColor(context, R.color.player_theme_card_subtle)
        val cardStroke = ContextCompat.getColor(context, R.color.player_theme_card_stroke)
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val primaryText = ContextCompat.getColor(context, R.color.player_theme_text_primary)
        val secondaryText = ContextCompat.getColor(context, R.color.player_theme_text_secondary)

        options.forEachIndexed { index, opt ->
            val selected = isClassic && activeStyle == opt.style
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (12f * density).roundToInt(),
                    (12f * density).roundToInt(),
                    (14f * density).roundToInt(),
                    (12f * density).roundToInt(),
                )
                background = ThemeSettingsUiKit.roundedDrawable(
                    fillColor = cardBg,
                    radiusDp = 18f,
                    density = density,
                    strokeColor = if (selected) accent else cardStroke,
                    strokeWidthDp = if (selected) 1.6f else 1f,
                )
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = (10f * density).roundToInt()
                }
                setOnClickListener { onSelectClassicBackground(opt.style) }
            }

            val thumb = ImageView(context).apply {
                layoutParams = LinearLayout.LayoutParams(
                    (58f * density).roundToInt(),
                    (82f * density).roundToInt(),
                )
                background = ThemeSettingsUiKit.roundedDrawable(Color.BLACK, 12f, density, Color.argb(30, 255, 255, 255), 1f)
                clipToOutline = true
                scaleType = ImageView.ScaleType.FIT_XY
                ThemeThumbnailBinder.bind(this, ThemeThumbnailResolver.classic(context, opt.style), ClassicThumbDrawable(opt.style))
            }
            row.addView(thumb)

            val infoCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = (12f * density).roundToInt()
                    marginEnd = (10f * density).roundToInt()
                }
            }

            val titleRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            titleRow.addView(
                TextView(context).apply {
                    text = context.getString(opt.titleRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
                    setTextColor(primaryText)
                    setTypeface(typeface, Typeface.BOLD)
                },
            )
            titleRow.addView(
                TextView(context).apply {
                    text = context.getString(opt.tagRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    setTextColor(secondaryText)
                    setTypeface(typeface, Typeface.BOLD)
                    setPadding(
                        (6f * density).roundToInt(),
                        (2f * density).roundToInt(),
                        (6f * density).roundToInt(),
                        (2f * density).roundToInt(),
                    )
                    background = ThemeSettingsUiKit.roundedDrawable(cardSubtle, 999f, density)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        marginStart = (6f * density).roundToInt()
                    }
                },
            )
            infoCol.addView(titleRow)

            infoCol.addView(
                TextView(context).apply {
                    text = context.getString(opt.descRes)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setTextColor(secondaryText)
                    setLineSpacing(2f * density, 1f)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (4f * density).roundToInt()
                    }
                },
            )
            row.addView(infoCol)

            // 右侧单选指示环
            val radioOuter = LinearLayout(context).apply {
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    (22f * density).roundToInt(),
                    (22f * density).roundToInt(),
                )
                background = ThemeSettingsUiKit.circleDrawable(
                    fillColor = if (selected) accent else Color.TRANSPARENT,
                    strokeColor = if (selected) accent else cardStroke,
                    strokeWidthDp = 2f,
                    density = density,
                )
            }
            if (selected) {
                radioOuter.addView(
                    View(context).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            (8f * density).roundToInt(),
                            (8f * density).roundToInt(),
                        )
                        background = ThemeSettingsUiKit.circleDrawable(Color.WHITE)
                    },
                )
            }
            row.addView(radioOuter)

            cardsContainer.addView(row)
        }

        // 仅当选中经典「动态流光」时展示原有流光高级参数入口
        flowSettingsCard.isVisible = activeStyle == ClassicBackgroundStyle.COVER_FLOW
    }
}
