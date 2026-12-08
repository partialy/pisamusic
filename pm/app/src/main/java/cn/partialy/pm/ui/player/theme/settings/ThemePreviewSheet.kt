package cn.partialy.pm.ui.player.theme.settings

import android.graphics.Typeface
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.FragmentActivity
import cn.partialy.pm.R
import cn.partialy.pm.ui.dialog.PmBottomSheet
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.widget.PmSheetLayout
import kotlin.math.roundToInt

/** 焕新与自定义列表共用的实时主题预览，正文可滚动，操作栏固定。 */
internal class ThemePreviewSheet(
    private val activity: FragmentActivity,
    private var storeItem: StoreThemeItem?,
    private var customEntry: CustomThemeEntry?,
    profile: PlayerThemeProfile,
    private val onEdit: () -> Unit,
    private val onApplyStore: (StoreThemeItem) -> Unit,
    private val onApplyCustom: (CustomThemeEntry) -> Unit,
    private val onClosed: () -> Unit,
) {
    private val density = activity.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).roundToInt()
    private val dialog = PmBottomSheet.createDialog(activity)
    private val canvas = ThemeLivePreviewCanvasView(activity)
    private val title = text(17f, true)
    private val status = text(12f)
    private val description = text(12f)
    private val toggle = PmBottomSheet.createActionButton(
        activity, activity.getString(R.string.player_theme_preview_pause), PmBottomSheet.ButtonStyle.SECONDARY,
    ) {
        val playing = !canvas.isPreviewPlaying()
        canvas.setPreviewPlaying(playing)
        updateToggle(playing)
    }
    private val edit = PmBottomSheet.createActionButton(
        activity, "", PmBottomSheet.ButtonStyle.SECONDARY,
    ) {
        dismiss()
        onEdit()
    }
    private val apply = PmBottomSheet.createActionButton(
        activity, "", PmBottomSheet.ButtonStyle.PRIMARY,
    ) {
        storeItem?.let(onApplyStore) ?: customEntry?.let(onApplyCustom)
    }
    private var hostResumed = true
    private var closed = false
    val itemId: String get() = storeItem?.id ?: requireNotNull(customEntry).id
    val isStore: Boolean get() = storeItem != null

    init {
        val root = PmSheetLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundResource(R.drawable.bg_bottom_sheet)
            setPadding(dp(16), 0, dp(16), dp(12))
        }
        LayoutInflater.from(activity).inflate(R.layout.include_pm_bottom_sheet_handle, root, true)
        val header = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(8))
            val column = LinearLayout(activity).apply {
                orientation = LinearLayout.VERTICAL
                addView(title)
                addView(status)
            }
            addView(column, LinearLayout.LayoutParams(0, -2, 1f))
            addView(toggle, LinearLayout.LayoutParams(-2, dp(44)))
        }
        root.addView(header)
        val body = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(description, LinearLayout.LayoutParams(-1, -2))
            addView(text(12f).apply {
                text = activity.getString(R.string.player_theme_preview_subtitle)
                gravity = Gravity.CENTER
                setPadding(0, dp(6), 0, dp(8))
            }, LinearLayout.LayoutParams(-1, -2))
            val availableWidth = (activity.resources.displayMetrics.widthPixels - dp(40)).coerceAtLeast(dp(80))
            val height = minOf(dp(430), (activity.resources.displayMetrics.heightPixels * 0.58f).roundToInt(), (availableWidth * 16f / 9f).roundToInt())
            val width = (height * 9f / 16f).roundToInt()
            canvas.background = ThemeSettingsUiKit.roundedDrawable(0xFF0D1322.toInt(), 14f, density)
            canvas.clipToOutline = true
            addView(canvas, LinearLayout.LayoutParams(width, height).apply { bottomMargin = dp(12) })
        }
        root.addView(NestedScrollView(activity).apply {
            tag = "pm_sheet_body"
            isVerticalScrollBarEnabled = false
            addView(body)
        }, LinearLayout.LayoutParams(-1, -2))
        root.addView(LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(edit, LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(8) })
            addView(apply, LinearLayout.LayoutParams(0, dp(44), 1f))
        }, LinearLayout.LayoutParams(-1, -2))
        dialog.setContentView(root)
        PmBottomSheet.applyNavigationBarInsetPadding(root)
        dialog.setOnShowListener {
            PmBottomSheet.configureExpanded(dialog, maxHeightFraction = 0.92f)
            canvas.setPreviewActive(hostResumed)
        }
        dialog.setOnDismissListener {
            if (!closed) {
                closed = true
                canvas.setPreviewActive(false)
                canvas.release()
                PmMessage.unregister(dialog)
                onClosed()
            }
        }
        bind(profile, rebindCanvas = true)
    }

    fun show() {
        dialog.show()
        PmMessage.register(dialog)
    }

    fun dismiss() {
        canvas.setPreviewActive(false)
        dialog.dismiss()
    }

    fun setHostResumed(resumed: Boolean) {
        hostResumed = resumed
        canvas.setPreviewActive(resumed && dialog.isShowing && !closed)
    }

    fun refreshStore(item: StoreThemeItem, profile: PlayerThemeProfile) {
        if (closed || !isStore || item.id != itemId) return
        val previous = storeItem
        storeItem = item
        bind(profile, previous?.config != item.config || previous?.definition != item.definition)
    }

    fun refreshCustom(entry: CustomThemeEntry, profile: PlayerThemeProfile) {
        if (closed || isStore || entry.id != itemId) return
        val previous = customEntry
        customEntry = entry
        bind(profile, previous?.config != entry.config || previous?.name != entry.name)
    }

    private fun bind(profile: PlayerThemeProfile, rebindCanvas: Boolean) {
        val item = storeItem
        val entry = customEntry
        val name = item?.name ?: requireNotNull(entry).name
        val active = profile.themeMode == PlayerThemeMode.REFRESHED && profile.refreshed.selectedThemeId == itemId
        val incompatible = item?.status == StoreThemeInstallStatus.INCOMPATIBLE
        val downloading = item?.downloadProgressPercent
        title.text = name
        description.text = item?.let { it.description.ifBlank { it.metaNote } }.orEmpty()
        description.visibility = if (description.text.isEmpty()) View.GONE else View.VISIBLE
        status.text = when {
            downloading != null -> "下载校验中 ${downloading}%"
            incompatible -> activity.getString(R.string.player_theme_tag_incompat)
            active -> activity.getString(R.string.player_theme_tag_active)
            item?.status == StoreThemeInstallStatus.UPDATE_AVAILABLE -> activity.getString(R.string.player_theme_tag_update)
            item?.status == StoreThemeInstallStatus.AVAILABLE -> ThemeSettingsUiKit.formatBytes(item.sizeBytes)
            item?.status == StoreThemeInstallStatus.BUILTIN -> activity.getString(R.string.player_theme_tag_builtin)
            item != null -> activity.getString(R.string.player_theme_tag_installed)
            else -> activity.getString(R.string.player_theme_tag_custom)
        }
        edit.text = activity.getString(if (item == null) R.string.player_theme_action_edit else R.string.player_theme_preview_customize)
        edit.isEnabled = !incompatible && downloading == null && item?.status != StoreThemeInstallStatus.AVAILABLE
        apply.isEnabled = !incompatible && downloading == null
        edit.alpha = if (edit.isEnabled) 1f else 0.55f
        apply.alpha = if (apply.isEnabled) 1f else 0.55f
        apply.text = when {
            incompatible -> activity.getString(R.string.player_theme_preview_need_upgrade)
            downloading != null -> "${downloading}%"
            item?.status == StoreThemeInstallStatus.AVAILABLE -> activity.getString(R.string.player_theme_preview_download_apply)
            item?.status == StoreThemeInstallStatus.UPDATE_AVAILABLE -> activity.getString(R.string.player_theme_preview_update_apply)
            active -> activity.getString(R.string.player_theme_preview_in_use)
            else -> activity.getString(R.string.player_theme_editor_apply_new)
        }
        if (rebindCanvas) canvas.bindConfig(
            config = item?.config ?: requireNotNull(entry).config,
            performance = profile.performance,
            assetRootPath = item?.definition?.assetRootPath,
            displayName = name,
            compact = true,
        )
    }

    private fun updateToggle(playing: Boolean) {
        toggle.text = activity.getString(if (playing) R.string.player_theme_preview_pause else R.string.player_theme_preview_play)
    }

    private fun text(size: Float, bold: Boolean = false) = TextView(activity).apply {
        textSize = size
        setTextColor(ContextCompat.getColor(activity, if (bold) R.color.player_theme_text_primary else R.color.player_theme_text_secondary))
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }
}
