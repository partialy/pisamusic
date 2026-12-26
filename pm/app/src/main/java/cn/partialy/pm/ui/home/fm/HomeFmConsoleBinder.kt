package cn.partialy.pm.ui.home.fm

import android.annotation.SuppressLint
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentHomeFmBinding
import cn.partialy.pm.databinding.LayoutFmPaneKBinding
import cn.partialy.pm.databinding.LayoutFmPaneQBinding
import cn.partialy.pm.databinding.LayoutFmPaneYBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.network.fm.WyDailyStyleTag
import cn.partialy.pm.network.fm.WyFmScene
import coil.load
import com.google.android.material.chip.Chip
import kotlin.math.roundToInt

/**
 * 首页 FM 下方三源硬件质感控制台绑定器：
 * - Y：3 场景按键（内凹图标井 + LED 灯）+ 100–180 BPM 推子 + 每日风格小卡片；
 * - K：场景卡片 + 精选频道横滑 + 分类分页；
 * - Q：猜你喜欢 5 种子圆封胶囊 + 推荐理由徽章 + 相似曲目一键漫游。
 */
internal class HomeFmConsoleBinder(
    private val binding: FragmentHomeFmBinding,
    private val pageSource: FmSource,
    private val paneY: LayoutFmPaneYBinding?,
    private val paneK: LayoutFmPaneKBinding?,
    private val paneQ: LayoutFmPaneQBinding?,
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

    private var wyStyleBinder: HomeFmWyStyleBinder? = null
    private var kgConsoleBinder: HomeFmKgConsoleBinder? = null
    private var wideLayout = false
    private var lastQSeedKey = ""
    private var lastQSimilarKey = ""
    private var lastYSceneRenderedKey: Int = Int.MIN_VALUE

    fun bindControls() {
        paneY?.let { y ->
            y.fmYSceneExercise.setOnClickListener { onYSceneClick(WyFmScene.EXERCISE) }
            y.fmYSceneFocus.setOnClickListener { onYSceneClick(WyFmScene.FOCUS) }
            y.fmYSceneNight.setOnClickListener { onYSceneClick(WyFmScene.NIGHT_EMO) }

            y.fmYBpmSeekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val bpm = 100 + progress * 5
                    y.fmYBpmValue.text = bpm.toString()
                    if (fromUser) onYBpmChanged(bpm)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
            })
            y.fmYBpmLaunchBtn.setOnClickListener { onYBpmLaunch() }
            disallowParentPagerIntercept(y.fmYBpmSeekBar)
        }
        paneQ?.let { q ->
            q.fmQRefreshSeedsBtn.setOnClickListener { onQRefreshSeeds() }
            disallowParentPagerIntercept(q.fmQSeedScroll)
        }
    }

    fun setWideLayout(wide: Boolean) {
        if (wideLayout == wide) return
        wideLayout = wide
        kgConsoleBinder?.setWideLayout(wide)
        paneQ?.fmQSeedScroll?.let { scroll ->
            if (wide) scroll.setOnTouchListener(null)
            else disallowParentPagerIntercept(scroll)
        }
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
        source: FmSource = pageSource,
    ) {
        val available = state.isSourceAvailable(source)
        binding.fmLoadingView.isVisible = state.isSourceLoading(source)
        binding.fmUnavailableHint.isVisible = !available

        paneY?.fmPaneY?.isVisible = available && source == FmSource.Y
        paneK?.fmPaneK?.isVisible = available && source == FmSource.K
        paneQ?.fmPaneQ?.isVisible = available && source == FmSource.Q

        if (!available) return
        when (source) {
            FmSource.Y -> renderY(state)
            FmSource.K -> renderK(state)
            FmSource.Q -> renderQ(state, currentPlayingId)
        }
    }

    private fun renderY(state: HomeFmUiState) {
        val y = paneY ?: return
        val isDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val sceneKey = ((state.yScene?.ordinal ?: -1) shl 1) or (if (isDark) 1 else 0)
        if (sceneKey != lastYSceneRenderedKey) {
            lastYSceneRenderedKey = sceneKey
            bindSceneKey(
                container = y.fmYSceneExercise,
                well = y.fmYExerciseIconWell,
                icon = y.fmYExerciseIcon,
                led = y.fmYExerciseLed,
                active = state.yScene == WyFmScene.EXERCISE,
                startColor = ContextCompat.getColor(context, R.color.fm_scene_exercise_start),
                endColor = ContextCompat.getColor(context, R.color.fm_scene_exercise_end),
            )
            bindSceneKey(
                container = y.fmYSceneFocus,
                well = y.fmYFocusIconWell,
                icon = y.fmYFocusIcon,
                led = y.fmYFocusLed,
                active = state.yScene == WyFmScene.FOCUS,
                startColor = ContextCompat.getColor(context, R.color.fm_scene_focus_start),
                endColor = ContextCompat.getColor(context, R.color.fm_scene_focus_end),
            )
            bindSceneKey(
                container = y.fmYSceneNight,
                well = y.fmYNightIconWell,
                icon = y.fmYNightIcon,
                led = y.fmYNightLed,
                active = state.yScene == WyFmScene.NIGHT_EMO,
                startColor = ContextCompat.getColor(context, R.color.fm_scene_night_start),
                endColor = ContextCompat.getColor(context, R.color.fm_scene_night_end),
            )
        }

        val expectedProgress = ((state.yBpm - 100) / 5).coerceIn(0, 16)
        if (y.fmYBpmSeekBar.progress != expectedProgress) {
            y.fmYBpmSeekBar.progress = expectedProgress
        }
        val bpmText = state.yBpm.toString()
        if (y.fmYBpmValue.text.toString() != bpmText) {
            y.fmYBpmValue.text = bpmText
        }

        val binder = wyStyleBinder ?: HomeFmWyStyleBinder(
            binding = y,
            onDimensionClick = onYStyleDimClick,
            onTagClick = onYStyleTagClick,
        ).also { wyStyleBinder = it }
        binder.render(state)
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
        val k = paneK ?: return
        val binder = kgConsoleBinder ?: HomeFmKgConsoleBinder(
            binding = binding,
            paneK = k,
            onSceneClick = onKSceneClick,
            onCategoryClick = onKCategoryClick,
            onStationClick = onKStationClick,
        ).also {
            kgConsoleBinder = it
            it.setWideLayout(wideLayout)
        }
        binder.render(state)
    }

    fun dispose() {
        wyStyleBinder?.dispose()
        wyStyleBinder = null
        kgConsoleBinder?.dispose()
        kgConsoleBinder = null
    }

    private fun renderQ(state: HomeFmUiState, currentPlayingId: String?) {
        val q = paneQ ?: return
        val qPrimary = ContextCompat.getColor(context, R.color.fm_q_primary)
        val qLight = ContextCompat.getColor(context, R.color.fm_q_light)
        val qSoft = ContextCompat.getColor(context, R.color.fm_q_soft)
        val qBorder = ContextCompat.getColor(context, R.color.fm_q_border)

        val seedKey = "${state.qSeeds.joinToString(",") { it.id }}:${state.qSelectedSeedIndex}:$wideLayout"
        if (seedKey != lastQSeedKey) {
            lastQSeedKey = seedKey
            q.fmQSeedRow.removeAllViews()
            state.qSeeds.forEachIndexed { idx, song ->
                val layout = if (wideLayout) R.layout.item_fm_q_seed_wide else R.layout.item_fm_q_seed_chip
                val chip = inflater.inflate(layout, q.fmQSeedRow, false)
                val active = idx == state.qSelectedSeedIndex
                val label = chip.findViewById<TextView>(R.id.fmSeedLabel)
                label.text = song.name
                val cover = chip.findViewById<ImageView>(R.id.fmSeedCover)
                cover.load(song.coverUrl.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover) {
                    crossfade(true)
                    placeholder(R.drawable.default_music_cover)
                    error(R.drawable.default_music_cover)
                }
                if (wideLayout) {
                    chip.findViewById<TextView>(R.id.fmSeedArtist).text = song.artist.ifBlank { "未知歌手" }
                    chip.isSelected = active
                    chip.background = if (active) GradientDrawable().apply {
                        cornerRadius = 10f * density
                        setColor(qSoft)
                        setStroke((1f * density).roundToInt(), qBorder)
                    } else null
                    label.setTextColor(if (active) qPrimary else ContextCompat.getColor(context, R.color.mine_refreshed_text_primary))
                } else if (active) {
                    chip.background = GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(qLight, qPrimary))
                        .apply { cornerRadius = 999f * density }
                    label.setTextColor(android.graphics.Color.WHITE)
                } else {
                    chip.setBackgroundResource(R.drawable.bg_fm_hw_chip)
                    label.setTextColor(ContextCompat.getColor(context, R.color.mine_refreshed_text_secondary))
                }
                chip.setOnClickListener { onQSeedClick(idx) }
                q.fmQSeedRow.addView(chip)
            }
        }

        val bundle = state.qSimilarBundle
        q.fmQReasonTitle.text = bundle?.reasonTitle ?: "相似推荐"
        val similarKey = "${bundle?.seedSong?.id}:${bundle?.songs?.size}:$currentPlayingId"
        if (similarKey != lastQSimilarKey) {
            lastQSimilarKey = similarKey
            q.fmQReasonTagsGroup.removeAllViews()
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
                q.fmQReasonTagsGroup.addView(tag)
            }

            q.fmQSimilarList.removeAllViews()
            bundle?.songs.orEmpty().forEachIndexed { idx, song ->
                val row = inflater.inflate(R.layout.item_fm_q_song, q.fmQSimilarList, false)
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
                q.fmQSimilarList.addView(row)
            }
        }
    }
}
