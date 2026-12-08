package cn.partialy.pm.ui.player.theme.settings

import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import cn.partialy.pm.ui.widget.PmSheetLayout
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlin.math.roundToInt

/**
 * 右上角「已下载主题管理」Sheet：
 * - 严格复用 PmBottomSheet + PmSheetLayout（pm_sheet_body 滚动区 + 手柄）
 * - 内置主题标注「内置保护」不可删除；在线主题展示本地体积与版本，支持删除并安全回退活跃主题
 */
internal object ThemePackageManagerSheet {

    fun show(
        activity: FragmentActivity,
        items: List<StoreThemeItem>,
        onDeletePackage: (StoreThemeItem) -> Unit,
    ): BottomSheetDialog {
        val density = activity.resources.displayMetrics.density
        val dialog = PmBottomSheet.createDialog(activity)
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(0, 0, 0, (16f * density).roundToInt())
        }

        // 顶部拖拽手柄
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)

        val primaryText = ContextCompat.getColor(activity, R.color.player_theme_text_primary)
        val secondaryText = ContextCompat.getColor(activity, R.color.player_theme_text_secondary)
        val cardSubtle = ContextCompat.getColor(activity, R.color.player_theme_card_subtle)
        val cardStroke = ContextCompat.getColor(activity, R.color.player_theme_card_stroke)
        val danger = ContextCompat.getColor(activity, R.color.player_theme_danger)

        val installedItems = items.filter {
            it.status == StoreThemeInstallStatus.BUILTIN ||
                it.status == StoreThemeInstallStatus.INSTALLED ||
                it.status == StoreThemeInstallStatus.UPDATE_AVAILABLE
        }
        val remoteTotalBytes = installedItems
            .filter { it.source == ThemeSource.REMOTE }
            .sumOf { it.sizeBytes.coerceAtLeast(0L) }

        // 标题与占用摘要
        root.addView(
            TextView(activity).apply {
                text = activity.getString(R.string.player_theme_pkg_sheet_title)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
                setTextColor(primaryText)
                setTypeface(typeface, Typeface.BOLD)
                setPadding(
                    (18f * density).roundToInt(),
                    (6f * density).roundToInt(),
                    (18f * density).roundToInt(),
                    (4f * density).roundToInt(),
                )
            },
        )
        root.addView(
            TextView(activity).apply {
                text = activity.getString(
                    R.string.player_theme_pkg_sheet_summary,
                    ThemeSettingsUiKit.formatBytes(remoteTotalBytes),
                )
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(secondaryText)
                setPadding(
                    (18f * density).roundToInt(),
                    0,
                    (18f * density).roundToInt(),
                    (12f * density).roundToInt(),
                )
            },
        )

        // 可滚动列表体（遵循 PmSheetLayout 规范标记 tag="pm_sheet_body"）
        val listContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(
                (16f * density).roundToInt(),
                0,
                (16f * density).roundToInt(),
                (8f * density).roundToInt(),
            )
        }
        installedItems.forEachIndexed { index, item ->
            val isBuiltin = item.source == ThemeSource.BUILTIN
            val row = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(
                    (12f * density).roundToInt(),
                    (11f * density).roundToInt(),
                    (12f * density).roundToInt(),
                    (11f * density).roundToInt(),
                )
                background = ThemeSettingsUiKit.roundedDrawable(cardSubtle, 14f, density, cardStroke, 1f)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) topMargin = (8f * density).roundToInt()
                }
            }

            val info = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = (10f * density).roundToInt()
                }
            }
            info.addView(
                TextView(activity).apply {
                    text = item.name
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    setTextColor(primaryText)
                    setTypeface(typeface, Typeface.BOLD)
                },
            )
            info.addView(
                TextView(activity).apply {
                    text = if (isBuiltin) {
                        activity.getString(R.string.player_theme_pkg_builtin_desc)
                    } else {
                        activity.getString(
                            R.string.player_theme_pkg_remote_desc,
                            ThemeSettingsUiKit.formatBytes(item.sizeBytes),
                            item.installedVersion ?: item.version,
                        )
                    }
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
                    setTextColor(secondaryText)
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply {
                        topMargin = (2f * density).roundToInt()
                    }
                },
            )
            row.addView(info)

            if (isBuiltin) {
                row.addView(
                    TextView(activity).apply {
                        text = activity.getString(R.string.player_theme_pkg_builtin_badge)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        setTextColor(secondaryText)
                        setPadding(
                            (8f * density).roundToInt(),
                            (4f * density).roundToInt(),
                            (8f * density).roundToInt(),
                            (4f * density).roundToInt(),
                        )
                        background = ThemeSettingsUiKit.roundedDrawable(
                            ContextCompat.getColor(activity, R.color.player_theme_card_bg),
                            8f,
                            density,
                            cardStroke,
                            1f,
                        )
                    },
                )
            } else {
                row.addView(
                    TextView(activity).apply {
                        text = activity.getString(R.string.player_theme_pkg_delete)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setTextColor(danger)
                        setTypeface(typeface, Typeface.BOLD)
                        setPadding(
                            (10f * density).roundToInt(),
                            (6f * density).roundToInt(),
                            (10f * density).roundToInt(),
                            (6f * density).roundToInt(),
                        )
                        background = ThemeSettingsUiKit.roundedDrawable(
                            fillColor = android.graphics.Color.argb(26, 239, 68, 68),
                            radiusDp = 8f,
                            density = density,
                        )
                        setOnClickListener {
                            dialog.dismiss()
                            onDeletePackage(item)
                        }
                    },
                )
            }
            listContainer.addView(row)
        }

        val scroll = NestedScrollView(activity).apply {
            tag = "pm_sheet_body"
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_IF_CONTENT_SCROLLS
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(listContainer)
        }
        root.addView(scroll)

        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.72f)
        }
        dialog.show()
        PmMessage.register(dialog)
        return dialog
    }
}
