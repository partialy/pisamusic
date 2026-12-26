package cn.partialy.pm.ui.home.fm

import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
import androidx.core.view.doOnLayout
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.databinding.FragmentHomeFmBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.WyFmMood
import cn.partialy.pm.ui.home.fm.radio.HomeFmRadioView
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.utils.SongCoverUrl
import coil.imageLoader
import coil.request.Disposable
import coil.request.ImageRequest
import dagger.hilt.android.AndroidEntryPoint
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * FM 单音源子页（由 [FmHostFragment] 通过 `ViewPager2` 挂载 `KG / WY / QQ` 三个实例）：
 * - 共享宿主 [HomeFmViewModel] 与播控事件弹窗；
 * - 中部纯原生 Canvas `HomeFmRadioView`；
 * - 下方配套硬件质感控制台与 `PmAnchoredSelect` 下拉选择框；
 * - 非当前可见页自动停帧，零后台空转。
 */
@AndroidEntryPoint
class HomeFmFragment : Fragment() {

    private val viewModel: HomeFmViewModel by viewModels({ requireParentFragment() })

    private val pageSource: FmSource by lazy {
        FmSource.fromBadgeOrNull(arguments?.getString(ARG_SOURCE)) ?: FmSource.K
    }

    private val pageIndex: Int
        get() = FmHostFragment.sourceToTabIndex(pageSource)

    private var _binding: FragmentHomeFmBinding? = null
    private val binding get() = _binding!!

    private var consoleBinder: HomeFmConsoleBinder? = null
    private var wideLayoutBinder: HomeFmWideLayoutBinder? = null
    private var coverRequestDisposable: Disposable? = null
    private var loadedCoverKey: String? = null
    private var isActivePage = false

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentHomeFmBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupYMoodSegment()
        setupRadioView()
        setupConsoleBinder()
        setupHostInsetsAndScroll()
        setupWideLayout()
        observeState()
        if ((parentFragment as? FmTabHost)?.activePageSourceFlow?.value == pageSource) {
            viewModel.ensureSourceLoaded(pageSource)
        }
    }

    override fun onResume() {
        super.onResume()
        val hostActive = (parentFragment as? FmTabHost)?.activePageSourceFlow?.value == pageSource
        setPageActive(hostActive)
        if (hostActive) {
            viewModel.ensureSourceLoaded(pageSource)
        }
    }

    override fun onPause() {
        setPageActive(false)
        super.onPause()
    }

    override fun onDestroyView() {
        coverRequestDisposable?.dispose()
        coverRequestDisposable = null
        loadedCoverKey = null
        _binding?.fmRadioView?.setHostActive(false)
        _binding?.fmRadioView?.setListener(null)
        wideLayoutBinder?.dispose()
        wideLayoutBinder = null
        consoleBinder?.dispose()
        consoleBinder = null
        super.onDestroyView()
        _binding = null
    }

    private fun setPageActive(active: Boolean) {
        isActivePage = active
        _binding?.fmRadioView?.setHostActive(active)
    }

    private fun setupYMoodSegment() {
        if (pageSource != FmSource.Y) {
            binding.fmYMoodSegment.isVisible = false
            return
        }
        // Y 右上角 4 档心态切换器：复用原生动画 PmSegmentedControl，选中胶囊为亮底深字/暗底亮字高对比
        binding.fmYMoodSegment.setStyle(
            PmSegmentStyle(
                heightDp = 28f,
                insetDp = 2f,
                spacingDp = 1f,
                labelPaddingDp = 2f,
                textSizeSp = 10.5f,
                equalWidth = true,
                trackBackgroundRes = R.drawable.bg_fm_y_mood_track,
                indicatorBackgroundRes = R.drawable.bg_pm_segment_indicator,
                selectedTextColorRes = R.color.mine_refreshed_text_primary,
                normalTextColorRes = R.color.mine_refreshed_text_secondary,
            ),
        )
        binding.fmYMoodSegment.submitItems(
            value = WyFmMood.entries.map { mood ->
                PmSegmentItem(id = mood.wireMode, label = mood.label)
            },
            selectedId = viewModel.uiState.value.yMood.wireMode,
            animate = false,
        )
        binding.fmYMoodSegment.autoSelect = false
        binding.fmYMoodSegment.onItemSelected = { item ->
            WyFmMood.entries.firstOrNull { it.wireMode == item.id }?.let(viewModel::selectYMood)
        }
        binding.fmYMoodSegment.isVisible = true
    }

    private fun setupRadioView() {
        val radio = binding.fmRadioView
        radio.setSource(pageSource)
        radio.setListener(object : HomeFmRadioView.Listener {
            override fun onPlayPauseClicked() = viewModel.onPlayPauseClicked(pageSource)
            override fun onNextClicked() = viewModel.onNextClicked(pageSource)
            override fun onSecondaryActionClicked() = viewModel.onSecondaryActionClicked(pageSource)
            override fun onYMoodSelected(mood: WyFmMood) = viewModel.selectYMood(mood)
            override fun onKDropdownClicked() = showKDropdown()
            override fun onQDropdownClicked() = showQDropdown()
            override fun onKnobTapHint() {
                PmMessage.info(this@HomeFmFragment, getString(R.string.fm_knob_tap_hint))
            }
        })
        radio.doOnLayout { alignDropdownAnchors() }
        radio.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> alignDropdownAnchors() }
    }

    private fun alignDropdownAnchors() {
        val b = _binding ?: return
        val radioLeft = b.fmRadioView.left
        val radioTop = b.fmRadioView.top

        val yRect = b.fmRadioView.getYMoodSegmentRect()
        b.fmYMoodSegment.updateLayoutParams {
            width = yRect.width().roundToInt().coerceAtLeast(1)
            height = yRect.height().roundToInt().coerceAtLeast(1)
        }
        b.fmYMoodSegment.x = radioLeft + yRect.left
        b.fmYMoodSegment.y = radioTop + yRect.top

        val kRect = b.fmRadioView.getKDropdownAnchorRect()
        b.fmKDropdownAnchor.updateLayoutParams {
            width = kRect.width().roundToInt().coerceAtLeast(1)
            height = kRect.height().roundToInt().coerceAtLeast(1)
        }
        b.fmKDropdownAnchor.x = radioLeft + kRect.left
        b.fmKDropdownAnchor.y = radioTop + kRect.top

        val qRect = b.fmRadioView.getQDropdownAnchorRect()
        b.fmQDropdownAnchor.updateLayoutParams {
            width = qRect.width().roundToInt().coerceAtLeast(1)
            height = qRect.height().roundToInt().coerceAtLeast(1)
        }
        b.fmQDropdownAnchor.x = radioLeft + qRect.left
        b.fmQDropdownAnchor.y = radioTop + qRect.top
    }

    private fun showKDropdown() {
        val b = _binding ?: return
        val st = viewModel.uiState.value
        alignDropdownAnchors()
        HomeFmDropdownHelper.showKDropdown(
            anchor = b.fmKDropdownAnchor,
            scenes = st.kCatalog.scenes,
            featuredStations = st.kCatalog.recommended,
            selectedSceneIndex = st.kSelectedSceneIndex,
            activeStationId = st.kActiveStation?.fmId,
            onSceneSelected = viewModel::selectKScene,
            onStationSelected = viewModel::selectKStation,
        )
    }

    private fun showQDropdown() {
        val b = _binding ?: return
        val st = viewModel.uiState.value
        alignDropdownAnchors()
        HomeFmDropdownHelper.showQSeedDropdown(
            anchor = b.fmQDropdownAnchor,
            seeds = st.qSeeds,
            selectedIndex = st.qSelectedSeedIndex,
            onSeedSelected = { idx -> viewModel.startQSeed(idx, autoPlay = true) },
        )
    }

    private fun setupConsoleBinder() {
        consoleBinder = HomeFmConsoleBinder(
            binding = binding,
            onYSceneClick = viewModel::selectYScene,
            onYBpmChanged = viewModel::updateYBpm,
            onYBpmLaunch = viewModel::startYBpmRadio,
            onYStyleDimClick = viewModel::selectYStyleDimension,
            onYStyleTagClick = viewModel::selectYStyleTag,
            onKSceneClick = viewModel::selectKScene,
            onKCategoryClick = viewModel::selectKCategory,
            onKStationClick = viewModel::selectKStation,
            onQRefreshSeeds = viewModel::refreshQSeeds,
            onQSeedClick = { idx -> viewModel.startQSeed(idx, autoPlay = true) },
            onQSongClick = viewModel::playQSimilarSong,
            onQRoamClick = viewModel::roamFromQSong,
        ).also(HomeFmConsoleBinder::bindControls)
    }

    private fun setupHostInsetsAndScroll() {
        val host = parentFragment as? FmTabHost ?: return
        val density = resources.displayMetrics.density
        val topExtraPx = (8f * density).roundToInt()
        val baseHPx = (15f * density).roundToInt()
        val fallbackBottomPx = (128f * density).roundToInt()
        val contentHorizontalPadding = if (pageSource == FmSource.K) 0 else baseHPx
        if (pageSource == FmSource.K) {
            binding.fmContentContainer.updatePadding(left = 0, right = 0)
            listOf(binding.fmTopRow, binding.fmUnavailableHint).forEach { view ->
                view.updateLayoutParams<LinearLayout.LayoutParams> {
                    marginStart = baseHPx
                    marginEnd = baseHPx
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { inset ->
                        binding.fmScrollView.updatePadding(top = inset + topExtraPx)
                        wideLayoutBinder?.updateGeometry()
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { inset ->
                        binding.fmContentContainer.updatePadding(bottom = if (inset > 0) inset else fallbackBottomPx)
                        wideLayoutBinder?.updateGeometry()
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { (left, right) ->
                        binding.fmContentContainer.updatePadding(
                            left = contentHorizontalPadding + left,
                            right = contentHorizontalPadding + right,
                        )
                    }
                }
                launch {
                    host.activePageSourceFlow.collectLatest { activeSource ->
                        val active = activeSource == pageSource && isResumed
                        setPageActive(active)
                        if (active) {
                            viewModel.ensureSourceLoaded(pageSource)
                        }
                    }
                }
            }
        }
        binding.fmScrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            host.onTabScrolled(pageIndex, scrollY)
        }
    }

    private fun setupWideLayout() {
        wideLayoutBinder = HomeFmWideLayoutBinder(binding, pageSource) { wide ->
            val binder = consoleBinder ?: return@HomeFmWideLayoutBinder
            binder.setWideLayout(wide)
            val playingId = if (isThisSourceSessionActive()) viewModel.currentSong.value?.id else null
            binder.render(viewModel.uiState.value, playingId, source = pageSource)
        }.also { it.setSourceAvailable(viewModel.uiState.value.isSourceAvailable(pageSource)) }
    }

    private fun isThisSourceSessionActive(): Boolean =
        viewModel.isFmQueueActive() && viewModel.activeSession.value?.source == pageSource

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { st ->
                        wideLayoutBinder?.setSourceAvailable(st.isSourceAvailable(pageSource))
                        binding.fmRadioView.setSource(pageSource)
                        when (pageSource) {
                            FmSource.Y -> {
                                val ySceneActive = st.yScene != null || st.yBpmActive || st.ySelectedTagId != null
                                binding.fmRadioView.setYState(st.yMood, sceneActive = ySceneActive)
                                binding.fmYMoodSegment.isVisible = true
                                binding.fmYMoodSegment.setSelectedId(
                                    id = if (ySceneActive) null else st.yMood.wireMode,
                                    animate = true,
                                )
                            }
                            FmSource.K -> {
                                val kScene = st.kCatalog.scenes.getOrNull(st.kSelectedSceneIndex)
                                val kLabel = st.kActiveStation?.name ?: kScene?.name ?: "专注"
                                val kFreq = kScene?.freqMHz ?: 96.4f
                                binding.fmRadioView.setKDropdownLabel(kLabel, kFreq)
                            }
                            FmSource.Q -> {
                                val qSeed = st.qSeeds.getOrNull(st.qSelectedSeedIndex)
                                val qArtist = qSeed?.artist?.takeIf(String::isNotBlank) ?: qSeed?.name ?: "推荐"
                                binding.fmRadioView.setQDropdownLabel("相似 · $qArtist")
                            }
                        }
                        val playingId = if (isThisSourceSessionActive()) viewModel.currentSong.value?.id else null
                        consoleBinder?.render(st, playingId, source = pageSource)
                        syncRadioSongDisplay()
                    }
                }
                launch {
                    viewModel.activeSession.collect {
                        syncPlayingVisual()
                        syncRadioSongDisplay()
                    }
                }
                launch {
                    viewModel.currentSong.collect {
                        syncRadioSongDisplay()
                        val playingId = if (isThisSourceSessionActive()) it?.id else null
                        consoleBinder?.render(viewModel.uiState.value, playingId, source = pageSource)
                    }
                }
                launch {
                    viewModel.isPlaying.collect {
                        syncPlayingVisual()
                    }
                }
                launch {
                    viewModel.isFetchingNext.collect {
                        syncRadioSongDisplay()
                    }
                }
                launch {
                    viewModel.playbackClockSnapshot.collect { snap ->
                        if (isThisSourceSessionActive()) {
                            binding.fmRadioView.setPlaybackSnapshot(
                                snapshot = snap,
                                playbackState = viewModel.playbackState.value,
                                playWhenReady = viewModel.playWhenReadyFlow.value,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun syncPlayingVisual() {
        val active = isThisSourceSessionActive() && viewModel.isPlaying.value
        _binding?.fmRadioView?.setPlaying(active)
    }

    private fun syncRadioSongDisplay() {
        val b = _binding ?: return
        val st = viewModel.uiState.value
        val activeHere = isThisSourceSessionActive()
        val activeSong = if (activeHere) viewModel.currentSong.value else null
        val previewSong = activeSong ?: when (pageSource) {
            FmSource.Q -> st.qSimilarBundle?.seedSong ?: st.qSeeds.getOrNull(st.qSelectedSeedIndex)
            else -> null
        }
        val title = previewSong?.name ?: when (pageSource) {
            FmSource.Y -> if (st.yBpmActive) "跑步步频 ${st.yBpm} BPM" else st.yScene?.label ?: "私人 FM · ${st.yMood.label}"
            FmSource.K -> st.kActiveStation?.name ?: st.kCatalog.scenes.getOrNull(st.kSelectedSceneIndex)?.name ?: "频道 FM"
            FmSource.Q -> "猜你喜欢"
        }
        val sub = when {
            previewSong != null -> {
                val base = previewSong.artist.ifBlank { "未知歌手" }
                if (pageSource == FmSource.Y && st.yBpmActive) "$base · ${st.yBpm} BPM" else base
            }
            pageSource == FmSource.Y -> "点击播放键开启调频"
            pageSource == FmSource.K -> "点击场景或频道开始收听"
            else -> "点击种子开始相似漫游"
        }
        b.fmRadioView.setSongInfo(title, sub, isFetching = activeHere && viewModel.isFetchingNext.value)
        loadCoverBitmap(previewSong)
    }

    private fun loadCoverBitmap(song: SongInfo?) {
        val ctx = context ?: return
        val url = song?.let {
            SongCoverUrl.getSongCover(it, SongCoverUrl.SIZE_LARGE)
                .ifBlank { it.coverUrl }
        }.orEmpty()
        val key = if (url.isNotBlank()) url else "__default__"
        if (key == loadedCoverKey) return
        loadedCoverKey = key
        coverRequestDisposable?.dispose()
        val request = ImageRequest.Builder(ctx)
            .data(url.takeIf(String::isNotBlank) ?: R.drawable.default_music_cover)
            .allowHardware(false)
            .error(R.drawable.default_music_cover)
            .target(
                onSuccess = { drawable ->
                    val bmp: Bitmap? = (drawable as? BitmapDrawable)?.bitmap
                    _binding?.fmRadioView?.setCoverBitmap(bmp)
                },
                onError = { drawable ->
                    val bmp: Bitmap? = (drawable as? BitmapDrawable)?.bitmap
                    _binding?.fmRadioView?.setCoverBitmap(bmp)
                },
            )
            .build()
        coverRequestDisposable = ctx.imageLoader.enqueue(request)
    }

    companion object {
        private const val ARG_SOURCE = "arg.fm.source"

        fun newInstance(source: FmSource): HomeFmFragment = HomeFmFragment().apply {
            arguments = bundleOf(ARG_SOURCE to source.badge)
        }
    }
}
