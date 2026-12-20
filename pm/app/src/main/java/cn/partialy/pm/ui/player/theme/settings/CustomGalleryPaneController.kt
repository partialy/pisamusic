package cn.partialy.pm.ui.player.theme.settings

import android.graphics.Color
import android.view.LayoutInflater
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.fragment.app.FragmentActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlayerThemeCreateCustomBinding
import cn.partialy.pm.databinding.ItemPlayerThemePosterBinding
import cn.partialy.pm.ui.dialog.ActionMenuBottomSheet
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.player.theme.model.CoverStageType
import cn.partialy.pm.ui.player.theme.model.CustomThemeEntry
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile

/**
 * Tab 3「自定义」外层多搭配网格控制器：
 * - 第 1 格固定为虚线 `+` 新建搭配卡
 * - 其余格展示用户已保存的多套搭配海报（0 帧耗电静态矢量），右上角 `⋯` 打开操作菜单 Sheet
 */
internal class CustomGalleryPaneController(
    private val activity: FragmentActivity,
    private val countTextView: TextView,
    private val recyclerView: RecyclerView,
    private val onCreateNew: () -> Unit,
    private val onPreviewCustom: (CustomThemeEntry) -> Unit,
    private val onEditCustom: (CustomThemeEntry) -> Unit,
    private val onUseCustom: (CustomThemeEntry) -> Unit,
    private val onRenameCustom: (CustomThemeEntry) -> Unit,
    private val onDuplicateCustom: (CustomThemeEntry) -> Unit,
    private val onExportCustom: (CustomThemeEntry) -> Unit,
    private val onDeleteCustom: (CustomThemeEntry) -> Unit,
) {
    private val density = activity.resources.displayMetrics.density
    private val adapter = CustomGridAdapter()

    init {
        val gridLm = GridLayoutManager(activity, 3)
        recyclerView.layoutManager = gridLm
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null
        cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
            recyclerView = recyclerView,
            layoutManager = gridLm,
            portraitSpan = 3,
            minCardWidthDp = 136,
        )
    }

    fun render(profile: PlayerThemeProfile) {
        countTextView.text = activity.getString(R.string.player_theme_custom_count, profile.customThemes.size)
        val activeId = if (profile.themeMode == PlayerThemeMode.REFRESHED) {
            profile.refreshed.selectedThemeId
        } else {
            null
        }
        adapter.submit(profile.customThemes, activeId)
    }

    private fun openMoreSheet(entry: CustomThemeEntry) {
        val coverLabel = if (entry.config.coverStage.stageType == CoverStageType.VINYL_PLAYER) "黑胶" else "方封"
        val subtitle = "$coverLabel · ${ThemeSettingsUiKit.shellDisplayName(activity, entry.config.buttons.shellStyle)}"
        ActionMenuBottomSheet.show(
            activity = activity,
            items = listOf(
                ActionMenuItem(
                    iconRes = R.drawable.ic_check_24,
                    text = activity.getString(R.string.player_theme_action_use),
                    onClick = { onUseCustom(entry) },
                ),
                ActionMenuItem(
                    iconRes = R.drawable.ic_edit_24,
                    text = activity.getString(R.string.player_theme_action_edit),
                    onClick = { onEditCustom(entry) },
                ),
                ActionMenuItem(
                    iconRes = R.drawable.ic_settings_24,
                    text = activity.getString(R.string.player_theme_action_rename),
                    onClick = { onRenameCustom(entry) },
                ),
                ActionMenuItem(
                    iconRes = R.drawable.ic_copy_24,
                    text = activity.getString(R.string.player_theme_action_duplicate),
                    onClick = { onDuplicateCustom(entry) },
                ),
                ActionMenuItem(
                    iconRes = R.drawable.ic_download_24,
                    text = "导出主题包",
                    onClick = { onExportCustom(entry) },
                ),
                ActionMenuItem(
                    iconRes = R.drawable.ic_delete_24,
                    text = activity.getString(R.string.player_theme_action_delete),
                    colorRes = R.color.pm_dialog_danger,
                    onClick = { onDeleteCustom(entry) },
                ),
            ),
            bindHeader = { root ->
                root.findViewById<TextView>(R.id.songInfoTitleView)?.text = entry.name
                root.findViewById<TextView>(R.id.songInfoArtistView)?.text = subtitle
                root.findViewById<ImageView>(R.id.songInfoCoverView)?.apply {
                    scaleType = ImageView.ScaleType.FIT_XY
                    setImageDrawable(ThemePosterDrawable(entry.config))
                }
            },
        )
    }

    private inner class CustomGridAdapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var items: List<CustomThemeEntry> = emptyList()
        private var activeThemeId: String? = null

        fun submit(newItems: List<CustomThemeEntry>, activeId: String?) {
            items = newItems
            activeThemeId = activeId
            notifyDataSetChanged()
        }

        override fun getItemViewType(position: Int): Int =
            if (position == 0) VIEW_TYPE_CREATE else VIEW_TYPE_CUSTOM

        override fun getItemCount(): Int = items.size + 1

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == VIEW_TYPE_CREATE) {
                CreateHolder(ItemPlayerThemeCreateCustomBinding.inflate(inflater, parent, false))
            } else {
                CustomHolder(ItemPlayerThemePosterBinding.inflate(inflater, parent, false))
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is CreateHolder) {
                holder.bind()
            } else if (holder is CustomHolder) {
                val entry = items[position - 1]
                holder.bind(entry, entry.id == activeThemeId)
            }
        }

        private inner class CreateHolder(
            private val binding: ItemPlayerThemeCreateCustomBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind() {
                val cardBg = ContextCompat.getColor(activity, R.color.player_theme_card_bg)
                val accentSoft = ContextCompat.getColor(activity, R.color.player_theme_accent_soft)
                val accentStroke = ContextCompat.getColor(activity, R.color.player_theme_accent_stroke)
                binding.createPosterBox.background = ThemeSettingsUiKit.dashedRoundedDrawable(
                    fillColor = cardBg,
                    radiusDp = 14f,
                    density = density,
                    strokeColor = accentStroke,
                    strokeWidthDp = 1.6f,
                )
                binding.createPlusCircle.background = ThemeSettingsUiKit.circleDrawable(accentSoft)
                binding.root.setOnClickListener { onCreateNew() }
            }
        }

        private inner class CustomHolder(
            private val binding: ItemPlayerThemePosterBinding,
        ) : RecyclerView.ViewHolder(binding.root) {
            fun bind(entry: CustomThemeEntry, isInUse: Boolean) {
                val accent = ContextCompat.getColor(activity, R.color.player_theme_accent)
                val stroke = if (isInUse) accent else Color.argb(46, 128, 148, 180)
                binding.posterFrame.background = ThemeSettingsUiKit.roundedDrawable(
                    fillColor = 0xFF0D1322.toInt(),
                    radiusDp = 14f,
                    density = density,
                    strokeColor = stroke,
                    strokeWidthDp = if (isInUse) 2.2f else 1f,
                )
                binding.posterFrame.clipToOutline = true
                ThemeThumbnailBinder.bind(binding.posterImage, emptyList(), ThemePosterDrawable(entry.config))

                val tagText = activity.getString(
                    if (isInUse) R.string.player_theme_tag_active else R.string.player_theme_tag_custom,
                )
                val tagBg = if (isInUse) accent else 0x900F172A.toInt()
                binding.posterTopTag.text = tagText
                binding.posterTopTag.background = ThemeSettingsUiKit.roundedDrawable(tagBg, 6f, density)

                binding.downloadOverlay.isVisible = false
                binding.cardMoreButton.isVisible = true
                binding.cardMoreButton.background = ThemeSettingsUiKit.circleDrawable(Color.argb(145, 10, 16, 30))
                binding.cardMoreButton.setOnClickListener { openMoreSheet(entry) }

                val coverLabel = if (entry.config.coverStage.stageType == CoverStageType.VINYL_PLAYER) "黑胶" else "方封"
                binding.cardTitle.text = entry.name
                binding.cardMeta.text = "$coverLabel · ${ThemeSettingsUiKit.shellDisplayName(activity, entry.config.buttons.shellStyle)}"
                binding.root.setOnClickListener { onPreviewCustom(entry) }
            }
        }
    }

    private companion object {
        const val VIEW_TYPE_CREATE = 0
        const val VIEW_TYPE_CUSTOM = 1
    }
}
