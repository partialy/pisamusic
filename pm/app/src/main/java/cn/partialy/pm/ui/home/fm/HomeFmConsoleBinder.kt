package cn.partialy.pm.ui.home.fm

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentHomeFmBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.network.fm.WyDailyStyleTag
import cn.partialy.pm.network.fm.WyFmScene
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import com.google.android.material.chip.Chip
import kotlin.math.roundToInt

/**
 * 首页 FM 下方三源硬件质感控制台绑定器：
 * - Y：3 场景按键（内凹图标井 + LED 灯）+ 100–180 BPM 推子 + 每日风格；
 * - K：9 场景波段胶囊 + 精选频道海报横滑卡 + 14 类双列电台卡；
 * - Q：猜你喜欢 5 种子圆封胶囊 + 推荐理由徽章 + 相似曲目一键漫游。
 */
internal class HomeFmConsoleBinder(
    private val binding: FragmentHomeFmBinding,
    private val onYSceneClick: (WyFmScene) -> Unit,
    private val onYBpmChanged: (Int) -> Unit,
    private val onYBpmLaunch: () -> Unit,
    private val onYStyleDimClick: (Int) -> Unit,
    private val onYStyleTagClick: (WyDailyStyleTag) -> Unit,
    private val onKSceneClick: (Int) -> Unit,
    private val onKCategoryClick: (Int) -> Unit,
    private val onKStationClick: (KgFmStation) -> Unit,
    private val onQRefreshSeeds: () -> Unit,
    private val onQSeedClick: (Int) -> Unit,
    private val onQSongClick: (Int) -> Unit,
    private val onQRoamClick: (SongInfo) -> Unit,
) {
    private val context = binding.root.context
    private val inflater = LayoutInflater.from(context)
    private val density = context.resources.displayMetrics.density

    private var lastYStyleKey = ""
    private var lastKSceneKey = ""
    private var lastKFeaturedKey = ""
    private var lastKCatKey = ""
    private var lastQSeedKey = ""
    private var lastQSimilarKey = ""

    fun bindControls() {
        binding.fmYSceneExercise.setOnClickListener { onYSceneClick(WyFmScene.EXERCISE) }
        binding.fmYSceneFocus.setOnClickListener { onYSceneClick(WyFmScene.FOCUS) }
        binding.fmYSceneNight.setOnClickListener { onYSceneClick(WyFmScene.NIGHT_EMO) }

        binding.fmYBpmSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                val bpm = 100 + progress * 5
                binding.fmYBpmValue.text = bpm.toString()
                if (fromUser) onYBpmChanged(bpm)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
        })
        binding.fmYBpmLaunchBtn.setOnClickListener { onYBpmLaunch() }
        binding.fmQRefreshSeedsBtn.setOnClickListener { onQRefreshSeeds() }

        // 防止水平拖动 SeekBar 或横向滚动条时误触 ViewPager2 切页
        disallowParentPagerIntercept(binding.fmYBpmSeekBar)
        listOf(
            binding.fmYStyleDimsRow.parent as? View,
            binding.fmKSceneRow.parent as? View,
            binding.fmKFeaturedRow.parent as? View,
            binding.fmKCategoryRow.parent as? View,
            binding.fmQSeedRow.parent as? View,
        ).forEach { it?.let(::disallowParentPagerIntercept) }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun disallowParentPagerIntercept(target: View) {
        target.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                    view.parent?.requestDisallowInterceptTouchEvent(true)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    view.parent?.requestDisallowInterceptTouchEvent(false)
            }
            false
        }
    }

    fun render(
        state: HomeFmUiState,
        currentPlayingId: String?,
        source: FmSource = state.activeSource,
    ) {
        val available = state.isSourceAvailable(source)
        binding.fmLoadingView.isVisible = state.isSourceLoading(source)
        binding.fmUnavailableHint.isVisible = !available

        binding.fmPaneY.isVisible = available && source == FmSource.Y
        binding.fmPaneK.isVisible = available && source == FmSource.K
        binding.fmPaneQ.isVisible = available && source == FmSource.Q

        if (!available) return
        when (source) {
            FmSource.Y -> renderY(state)
            FmSource.K -> renderK(state)
            FmSource.Q -> renderQ(state, currentPlayingId)
        }
    }

    private fun renderY(state: HomeFmUiState) {
        val yPrimary = ContextCompat.getColor(context, R.color.fm_y_primary)
        val yLight = ContextCompat.getColor(context, R.color.fm_y_light)
        val yBorder = ContextCompat.getColor(context, R.color.fm_y_border)
        val ySoft = ContextCompat.getColor(context, R.color.fm_y_soft)

        bindSceneKey(
            container = binding.fmYSceneExercise,
            well = binding.fmYExerciseIconWell,
            icon = binding.fmYExerciseIcon,
            led = binding.fmYExerciseLed,
            active = state.yScene == WyFmScene.EXERCISE,
            startColor = ContextCompat.getColor(context, R.color.fm_scene_exercise_start),
            endColor = ContextCompat.getColor(context, R.color.fm_scene_exercise_end),
        )
        bindSceneKey(
            container = binding.fmYSceneFocus,
            well = binding.fmYFocusIconWell,
            icon = binding.fmYFocusIcon,
            led = binding.fmYFocusLed,
            active = state.yScene == WyFmScene.FOCUS,
            startColor = ContextCompat.getColor(context, R.color.fm_scene_focus_start),
            endColor = ContextCompat.getColor(context, R.color.fm_scene_focus_end),
        )
        bindSceneKey(
            container = binding.fmYSceneNight,
            well = binding.fmYNightIconWell,
            icon = binding.fmYNightIcon,
            led = binding.fmYNightLed,
            active = state.yScene == WyFmScene.NIGHT_EMO,
            startColor = ContextCompat.getColor(context, R.color.fm_scene_night_start),
            endColor = ContextCompat.getColor(context, R.color.fm_scene_night_end),
        )

        val expectedProgress = ((state.yBpm - 100) / 5).coerceIn(0, 16)
        if (binding.fmYBpmSeekBar.progress != expectedProgress) {
            binding.fmYBpmSeekBar.progress = expectedProgress
        }
        binding.fmYBpmValue.text = state.yBpm.toString()

        val dimSig = state.yStyleDimensions.joinToString(",") { "${it.categoryId}:${it.tags.size}" }
        val styleKey = "$dimSig|${state.ySelectedDimIndex}|${state.ySelectedTagId}"
        if (styleKey != lastYStyleKey) {
            lastYStyleKey = styleKey
            binding.fmYStyleDimsRow.removeAllViews()
            state.yStyleDimensions.forEachIndexed { idx, dim ->
                val chip = inflater.inflate(R.layout.item_fm_chip, binding.fmYStyleDimsRow, false) as TextView
                chip.text = dim.categoryName
                applyCapsuleActiveStyle(chip, idx == state.ySelectedDimIndex, yLight, yPrimary)
                chip.setOnClickListener { onYStyleDimClick(idx) }
                binding.fmYStyleDimsRow.addView(chip)
            }
            binding.fmYStyleTagsGroup.removeAllViews()
            val tags = state.yStyleDimensions.getOrNull(state.ySelectedDimIndex)?.tags.orEmpty()
            tags.forEach { tag ->
                val active = state.ySelectedTagId == tag.tagId
                val chip = Chip(context).apply {
                    text = tag.tagName
                    isCheckable = false
                    textSize = 12f
                    chipCornerRadius = 12f * density
                    chipStrokeWidth = 1f * density
                    chipBackgroundColor = ColorStateList.valueOf(
                        if (active) ySoft else ContextCompat.getColor(context, R.color.fm_hw_panel_top),
                    )
                    chipStrokeColor = ColorStateList.valueOf(
                        if (active) yBorder else ContextCompat.getColor(context, R.color.fm_hw_panel_stroke),
                    )
                    setTextColor(
                        if (active) yPrimary else ContextCompat.getColor(context, R.color.mine_refreshed_text_primary),
                    )
                    setOnClickListener { onYStyleTagClick(tag) }
                }
                binding.fmYStyleTagsGroup.addView(chip)
            }
        }
    }

    private fun bindSceneKey(
        container: View,
        well: View,
        icon: ImageView,
        led: View,
        active: Boolean,
        startColor: Int,
        endColor: Int,
    ) {
        container.background = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(startColor, endColor),
        ).apply {
            cornerRadius = 18f * density
            if (active) {
                setStroke((2f * density).roundToInt(), ContextCompat.getColor(context, R.color.fm_scene_stroke_active))
            }
        }
        well.background = GradientDrawable().apply {
            cornerRadius = 10f * density
            setColor(
                ContextCompat.getColor(
                    context,
                    if (active) R.color.fm_scene_icon_well_active else R.color.fm_scene_icon_well,
                ),
            )
        }
        icon.setColorFilter(android.graphics.Color.WHITE)
        led.backgroundTintList = ColorStateList.valueOf(
            if (active) android.graphics.Color.WHITE else ContextCompat.getColor(context, R.color.fm_scene_led_off),
        )
    }

    private fun renderK(state: HomeFmUiState) {
        val kPrimary = ContextCompat.getColor(context, R.color.fm_k_primary)
        val kLight = ContextCompat.getColor(context, R.color.fm_k_light)
        val kSoft = ContextCompat.getColor(context, R.color.fm_k_soft)
        val kBorder = ContextCompat.getColor(context, R.color.fm_k_border)

        val sceneKey = "${state.kCatalog.scenes.size}:${state.kSelectedSceneIndex}:${state.kActiveStation?.fmId}"
        if (sceneKey != lastKSceneKey) {
            lastKSceneKey = sceneKey
            binding.fmKSceneRow.removeAllViews()
            state.kCatalog.scenes.forEachIndexed { idx, scene ->
                val chip = inflater.inflate(R.layout.item_fm_chip, binding.fmKSceneRow, false) as TextView
                chip.text = scene.name
                val active = state.kActiveStation == null && state.kSelectedSceneIndex == idx
                applyCapsuleActiveStyle(chip, active, kLight, kPrimary)
                chip.setOnClickListener { onKSceneClick(idx) }
                binding.fmKSceneRow.addView(chip)
            }
        }

        val featuredKey = "${state.kCatalog.recommended.size}:${state.kCatalog.recommended.firstOrNull()?.fmId}"
        if (featuredKey != lastKFeaturedKey) {
            lastKFeaturedKey = featuredKey
            binding.fmKFeaturedRow.removeAllViews()
            state.kCatalog.recommended.take(12).forEach { station ->
                val card = inflater.inflate(R.layout.item_fm_k_poster, binding.fmKFeaturedRow, false)
                val cover = card.findViewById<ImageView>(R.id.fmPosterCover)
                card.findViewById<TextView>(R.id.fmPosterTitle).text = station.name
                card.findViewById<TextView>(R.id.fmPosterSub).text = station.previewSongName?.takeIf(String::isNotBlank) ?: station.className
                val coverUrl = SongCoverUrl.getKgImageUrl(station.coverUrl, SongCoverUrl.SIZE_MEDIUM)
                cover.load(coverUrl.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                card.setOnClickListener { onKStationClick(station) }
                binding.fmKFeaturedRow.addView(card)
            }
        }

        val catKey = "${state.kCatalog.categories.size}:${state.kSelectedCategoryIndex}:${state.kActiveStation?.fmId}"
        if (catKey != lastKCatKey) {
            lastKCatKey = catKey
            binding.fmKCategoryRow.removeAllViews()
            state.kCatalog.categories.forEachIndexed { idx, cat ->
                val chip = inflater.inflate(R.layout.item_fm_chip, binding.fmKCategoryRow, false) as TextView
                chip.text = cat.className
                applyCapsuleActiveStyle(chip, idx == state.kSelectedCategoryIndex, kLight, kPrimary)
                chip.setOnClickListener { onKCategoryClick(idx) }
                binding.fmKCategoryRow.addView(chip)
            }
            binding.fmKStationGrid.removeAllViews()
            val stations = state.kCatalog.categories.getOrNull(state.kSelectedCategoryIndex)?.stations.orEmpty().take(16)
            val gap = (9f * density).roundToInt()
            var i = 0
            while (i < stations.size) {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                    ).apply { bottomMargin = gap }
                }
                val left = buildKStationCard(stations[i], state.kActiveStation?.fmId == stations[i].fmId, kSoft, kBorder)
                row.addView(left, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = gap / 2 })
                val rightStation = stations.getOrNull(i + 1)
                if (rightStation != null) {
                    val right = buildKStationCard(rightStation, state.kActiveStation?.fmId == rightStation.fmId, kSoft, kBorder)
                    row.addView(right, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = gap / 2 })
                } else {
                    row.addView(View(context), LinearLayout.LayoutParams(0, 0, 1f).apply { marginStart = gap / 2 })
                }
                binding.fmKStationGrid.addView(row)
                i += 2
            }
        }
    }

    private fun buildKStationCard(station: KgFmStation, active: Boolean, soft: Int, border: Int): View {
        val card = inflater.inflate(R.layout.item_fm_k_station, binding.fmKStationGrid, false)
        if (active) {
            card.background = GradientDrawable().apply {
                cornerRadius = 16f * density
                setColor(soft)
                setStroke((1.1f * density).roundToInt(), border)
            }
        } else {
            card.setBackgroundResource(R.drawable.bg_fm_hw_panel)
        }
        val cover = card.findViewById<ImageView>(R.id.fmStationCover)
        card.findViewById<TextView>(R.id.fmStationTitle).text = station.name
        card.findViewById<TextView>(R.id.fmStationSub).text = station.previewSongName?.takeIf(String::isNotBlank) ?: station.className
        val url = SongCoverUrl.getKgImageUrl(station.coverUrl, SongCoverUrl.SIZE_SMALL)
        cover.load(url.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
            crossfade(true)
            placeholder(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
        }
        card.setOnClickListener { onKStationClick(station) }
        return card
    }

    private fun renderQ(state: HomeFmUiState, currentPlayingId: String?) {
        val qPrimary = ContextCompat.getColor(context, R.color.fm_q_primary)
        val qLight = ContextCompat.getColor(context, R.color.fm_q_light)
        val qSoft = ContextCompat.getColor(context, R.color.fm_q_soft)
        val qBorder = ContextCompat.getColor(context, R.color.fm_q_border)

        val seedKey = "${state.qSeeds.joinToString(",") { it.id }}:${state.qSelectedSeedIndex}"
        if (seedKey != lastQSeedKey) {
            lastQSeedKey = seedKey
            binding.fmQSeedRow.removeAllViews()
            state.qSeeds.forEachIndexed { idx, song ->
                val chip = inflater.inflate(R.layout.item_fm_q_seed_chip, binding.fmQSeedRow, false)
                val active = idx == state.qSelectedSeedIndex
                val label = chip.findViewById<TextView>(R.id.fmSeedLabel)
                label.text = song.name
                val cover = chip.findViewById<ImageView>(R.id.fmSeedCover)
                cover.load(song.coverUrl.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                if (active) {
                    chip.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(qLight, qPrimary))
                        .apply { cornerRadius = 999f * density }
                    label.setTextColor(android.graphics.Color.WHITE)
                } else {
                    chip.setBackgroundResource(R.drawable.bg_fm_hw_chip)
                    label.setTextColor(ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary))
                }
                chip.setOnClickListener { onQSeedClick(idx) }
                binding.fmQSeedRow.addView(chip)
            }
        }

        val bundle = state.qSimilarBundle
        binding.fmQReasonTitle.text = bundle?.reasonTitle ?: "相似推荐"
        val similarKey = "${bundle?.seedSong?.id}:${bundle?.songs?.size}:$currentPlayingId"
        if (similarKey != lastQSimilarKey) {
            lastQSimilarKey = similarKey
            binding.fmQReasonTagsGroup.removeAllViews()
            bundle?.tags.orEmpty().forEach { tagText ->
                val tag = Chip(context).apply {
                    text = tagText
                    isCheckable = false
                    isClickable = false
                    textSize = 11f
                    chipCornerRadius = 999f * density
                    chipStrokeWidth = 0.8f * density
                    chipBackgroundColor = ColorStateList.valueOf(qSoft)
                    chipStrokeColor = ColorStateList.valueOf(qBorder)
                    setTextColor(qPrimary)
                }
                binding.fmQReasonTagsGroup.addView(tag)
            }

            binding.fmQSimilarList.removeAllViews()
            bundle?.songs.orEmpty().forEachIndexed { idx, song ->
                val row = inflater.inflate(R.layout.item_fm_q_song, binding.fmQSimilarList, false)
                val playing = currentPlayingId != null && currentPlayingId == song.id
                val titleView = row.findViewById<TextView>(R.id.fmQSongTitle)
                titleView.text = song.name
                titleView.setTextColor(
                    if (playing) qPrimary else ContextCompat.getColor(context, R.color.mine_refreshed_text_primary),
                )
                row.findViewById<TextView>(R.id.fmQSongArtist).text = song.artist.ifBlank { "未知歌手" }
                if (playing) {
                    row.background = GradientDrawable().apply {
                        cornerRadius = 16f * density
                        setColor(qSoft)
                        setStroke((1.1f * density).roundToInt(), qBorder)
                    }
                } else {
                    row.setBackgroundResource(R.drawable.bg_fm_hw_panel)
                }
                val cover = row.findViewById<ImageView>(R.id.fmQSongCover)
                cover.load(song.coverUrl.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                row.setOnClickListener { onQSongClick(idx) }
                row.findViewById<View>(R.id.fmQRoamBtn).setOnClickListener { onQRoamClick(song) }
                binding.fmQSimilarList.addView(row)
            }
        }
    }

    private fun applyCapsuleActiveStyle(view: TextView, active: Boolean, light: Int, primary: Int) {
        if (active) {
            view.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(light, primary))
                .apply { cornerRadius = 999f * density }
            view.setTextColor(android.graphics.Color.WHITE)
        } else {
            view.setBackgroundResource(R.drawable.bg_fm_hw_chip)
            view.setTextColor(ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary))
        }
    }
}
