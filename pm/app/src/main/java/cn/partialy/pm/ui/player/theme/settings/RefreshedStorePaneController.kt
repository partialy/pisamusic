package cn.partialy.pm.ui.player.theme.settings

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ItemPlayerThemePosterBinding
import cn.partialy.pm.ui.player.theme.model.PlayerThemeConfigSpec
import cn.partialy.pm.ui.player.theme.model.PlayerThemeDefinition
import cn.partialy.pm.ui.player.theme.model.PlayerThemeMode
import cn.partialy.pm.ui.player.theme.model.PlayerThemeProfile
import cn.partialy.pm.ui.player.theme.model.ThemeSource
import kotlin.math.roundToInt

/**
 * 主题馆条目展示状态（同时兼容 V1 内置主题与阶段 F 在线可下载主题包）。
 */
enum class StoreThemeInstallStatus {
    BUILTIN,
    INSTALLED,
    AVAILABLE,
    UPDATE_AVAILABLE,
    INCOMPATIBLE,
}

data class StoreCategoryOption(
    val id: String,
    val label: String,
)

data class StoreThemeItem(
    val id: String,
    val name: String,
    val description: String,
    val categoryId: String,
    val badgeText: String,
    val metaNote: String,
    val source: ThemeSource,
    val status: StoreThemeInstallStatus,
    val version: Int = 1,
    val installedVersion: Int? = null,
    val sizeBytes: Long = 0L,
    val config: PlayerThemeConfigSpec,
    val definition: PlayerThemeDefinition? = null,
    val downloadProgressPercent: Int? = null,
    val thumbnailUrl: String? = null,
)

/**
 * Tab 1「焕新」控制器：
 * - 顶部横向分类胶囊 + 3 列 9:16 静态矢量海报网格（0 帧耗电）
 * - 支持角标状态（使用中 / 内置 / 已安装 / 可下载 / 有更新 / 需升级）与海报内百分比下载进度条
 */
internal class RefreshedStorePaneController(
    private val context: Context,
    private val categoryStrip: LinearLayout,
    private val recyclerView: RecyclerView,
    private val onThemeClick: (StoreThemeItem) -> Unit,
) {
    private val density = context.resources.displayMetrics.density
    private var activeCategoryId: String = CATEGORY_ALL
    private var categories: List<StoreCategoryOption> = defaultCategories(context)
    private var allItems: List<StoreThemeItem> = emptyList()
    private var currentProfile: PlayerThemeProfile = PlayerThemeProfile.DEFAULT

    private val adapter = StoreGridAdapter()

    init {
        val gridLm = GridLayoutManager(context, 3)
        recyclerView.layoutManager = gridLm
        recyclerView.adapter = adapter
        recyclerView.itemAnimator = null
        cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
            recyclerView = recyclerView,
            layoutManager = gridLm,
            portraitSpan = 3,
            minCardWidthDp = 136,
        )
        renderCategories()
    }

    fun submitData(
        profile: PlayerThemeProfile,
        items: List<StoreThemeItem>,
        customCategories: List<StoreCategoryOption>? = null,
    ) {
        currentProfile = profile
        allItems = items
        if (!customCategories.isNullOrEmpty()) {
            categories = customCategories
            if (categories.none { it.id == activeCategoryId }) {
                activeCategoryId = categories.first().id
            }
        }
        renderCategories()
        refreshFilteredList()
    }

    private fun renderCategories() {
        categoryStrip.removeAllViews()
        val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
        val accentSoft = ContextCompat.getColor(context, R.color.player_theme_accent_soft)
        val secondary = ContextCompat.getColor(context, R.color.player_theme_text_secondary)

        categories.forEachIndexed { index, cat ->
            val selected = cat.id == activeCategoryId
            val pill = TextView(context).apply {
                text = cat.label
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setTextColor(if (selected) accent else secondary)
                setTypeface(typeface, if (selected) Typeface.BOLD else Typeface.NORMAL)
                setPadding(
                    (12f * density).roundToInt(),
                    (6f * density).roundToInt(),
                    (12f * density).roundToInt(),
                    (6f * density).roundToInt(),
                )
                background = if (selected) {
                    ThemeSettingsUiKit.roundedDrawable(accentSoft, 999f, density)
                } else {
                    null
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply {
                    if (index > 0) marginStart = (6f * density).roundToInt()
                }
                setOnClickListener {
                    if (activeCategoryId != cat.id) {
                        activeCategoryId = cat.id
                        renderCategories()
                        refreshFilteredList()
                    }
                }
            }
            categoryStrip.addView(pill)
        }
    }

    private fun refreshFilteredList() {
        val filtered = if (activeCategoryId == CATEGORY_ALL) {
            allItems
        } else {
            allItems.filter { it.categoryId == activeCategoryId }
        }
        adapter.submit(filtered, currentProfile)
    }

    private inner class StoreGridAdapter : RecyclerView.Adapter<StoreGridAdapter.Holder>() {
        private var items: List<StoreThemeItem> = emptyList()
        private var activeThemeId: String? = null

        fun submit(newItems: List<StoreThemeItem>, profile: PlayerThemeProfile) {
            items = newItems
            activeThemeId = if (profile.themeMode == PlayerThemeMode.REFRESHED) {
                profile.refreshed.selectedThemeId
            } else {
                null
            }
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val binding = ItemPlayerThemePosterBinding.inflate(
                LayoutInflater.from(parent.context),
                parent,
                false,
            )
            return Holder(binding)
        }

        override fun getItemCount(): Int = items.size

        override fun onBindViewHolder(holder: Holder, position: Int) {
            holder.bind(items[position], items[position].id == activeThemeId)
        }

        override fun onViewRecycled(holder: Holder) {
            holder.recycle()
            super.onViewRecycled(holder)
        }

        inner class Holder(
            private val binding: ItemPlayerThemePosterBinding,
        ) : RecyclerView.ViewHolder(binding.root) {

            fun recycle() = ThemeThumbnailBinder.clear(binding.posterImage)

            fun bind(item: StoreThemeItem, isInUse: Boolean) {
                val accent = ContextCompat.getColor(context, R.color.player_theme_accent)
                val stroke = if (isInUse) accent else Color.argb(46, 128, 148, 180)
                val strokeWidth = if (isInUse) 2.2f else 1f
                binding.posterFrame.background = ThemeSettingsUiKit.roundedDrawable(
                    fillColor = 0xFF0D1322.toInt(),
                    radiusDp = 14f,
                    density = density,
                    strokeColor = stroke,
                    strokeWidthDp = strokeWidth,
                )
                binding.posterFrame.clipToOutline = true
                ThemeThumbnailBinder.bind(binding.posterImage, ThemeThumbnailResolver.candidates(context, item.definition, item.thumbnailUrl), ThemePosterDrawable(item.config))
                binding.cardMoreButton.isVisible = false

                val (tagText, tagBg) = when {
                    isInUse -> context.getString(R.string.player_theme_tag_active) to accent
                    item.status == StoreThemeInstallStatus.UPDATE_AVAILABLE ->
                        context.getString(R.string.player_theme_tag_update) to 0xE0F59E0B.toInt()
                    item.status == StoreThemeInstallStatus.AVAILABLE ->
                        context.getString(R.string.player_theme_tag_remote) to 0xCC0EA5E9.toInt()
                    item.status == StoreThemeInstallStatus.INCOMPATIBLE ->
                        context.getString(R.string.player_theme_tag_incompat) to 0xD164748B.toInt()
                    item.status == StoreThemeInstallStatus.INSTALLED ->
                        context.getString(R.string.player_theme_tag_installed) to 0x900F172A.toInt()
                    else -> context.getString(R.string.player_theme_tag_builtin) to 0x900F172A.toInt()
                }
                binding.posterTopTag.text = tagText
                binding.posterTopTag.background = ThemeSettingsUiKit.roundedDrawable(tagBg, 6f, density)

                val dlPct = item.downloadProgressPercent
                binding.downloadOverlay.isVisible = dlPct != null
                if (dlPct != null) {
                    val safePct = dlPct.coerceIn(0, 100)
                    binding.downloadPercentText.text = "$safePct%"
                    binding.downloadBarTrack.background = ThemeSettingsUiKit.roundedDrawable(
                        fillColor = Color.argb(56, 255, 255, 255),
                        radiusDp = 999f,
                        density = density,
                    )
                    binding.downloadBarTrack.post {
                        val trackW = binding.downloadBarTrack.width
                        if (trackW > 0) {
                            binding.downloadBarFill.layoutParams =
                                (binding.downloadBarFill.layoutParams as FrameLayout.LayoutParams).apply {
                                    width = ((trackW * safePct) / 100f).roundToInt()
                                }
                            binding.downloadBarFill.background = ThemeSettingsUiKit.roundedDrawable(
                                fillColor = 0xFF38BDF8.toInt(),
                                radiusDp = 999f,
                                density = density,
                            )
                        }
                    }
                }

                binding.cardTitle.text = item.name
                binding.cardMeta.text = listOf(item.badgeText, item.metaNote)
                    .filter { it.isNotBlank() }
                    .joinToString(" · ")

                binding.root.setOnClickListener { onThemeClick(item) }
            }
        }
    }

    companion object {
        const val CATEGORY_ALL = "all"

        fun defaultCategories(context: Context): List<StoreCategoryOption> = listOf(
            StoreCategoryOption(CATEGORY_ALL, context.getString(R.string.player_theme_cat_all)),
            StoreCategoryOption("interactive", context.getString(R.string.player_theme_cat_interactive)),
            StoreCategoryOption("season", context.getString(R.string.player_theme_cat_season)),
            StoreCategoryOption("cosmic", context.getString(R.string.player_theme_cat_cosmic)),
            StoreCategoryOption("vinyl", context.getString(R.string.player_theme_cat_vinyl)),
        )

        fun fromDefinitions(definitions: List<PlayerThemeDefinition>): List<StoreThemeItem> =
            definitions.map { def ->
                val status = when {
                    !def.isEngineCompatible -> StoreThemeInstallStatus.INCOMPATIBLE
                    def.themeSource == ThemeSource.BUILTIN -> StoreThemeInstallStatus.BUILTIN
                    else -> StoreThemeInstallStatus.INSTALLED
                }
                StoreThemeItem(
                    id = def.id,
                    name = def.name,
                    description = def.description,
                    categoryId = def.categoryId,
                    badgeText = def.badgeText,
                    metaNote = def.metaNote,
                    source = def.themeSource,
                    status = status,
                    version = def.version,
                    installedVersion = def.version,
                    sizeBytes = 0L,
                    config = def.config,
                    definition = def,
                )
            }
    }
}
