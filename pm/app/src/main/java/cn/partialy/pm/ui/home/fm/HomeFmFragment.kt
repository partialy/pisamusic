package cn.partialy.pm.ui.home.fm

import android.graphics.Bitmap
import android.graphics.RectF
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.core.os.bundleOf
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
import cn.partialy.pm.databinding.LayoutFmPaneKBinding
import cn.partialy.pm.databinding.LayoutFmPaneQBinding
import cn.partialy.pm.databinding.LayoutFmPaneYBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.fm.FmSource
import cn.partialy.pm.network.fm.KgFmCatalog
import cn.partialy.pm.network.fm.KgFmStation
import cn.partialy.pm.network.fm.QqSimilarBundle
import cn.partialy.pm.network.fm.WyDailyStyleDimension
import cn.partialy.pm.network.fm.WyFmMood
import cn.partialy.pm.network.fm.WyFmScene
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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * FM 单音源子页（由 [FmHostFragment] 通过 `ViewPager2` 挂载 `KG / WY / QQ` 三个实例）：
 * - 共享宿主 [HomeFmViewModel] 与播控事件弹窗；
 * - 中部纯原生 Canvas `HomeFmRadioView`；
 * - 下方按 [pageSource] 通过 ViewStub 仅 inflate 对应一套控制台；
 * - 按音源切片订阅 UI 状态，非当前可见页自动停帧，零后台空转。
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

    private var paneYBinding: LayoutFmPaneYBinding? = null
    private var paneKBinding: LayoutFmPaneKBinding? = null
    private var paneQBinding: LayoutFmPaneQBinding? = null

    private var consoleBinder: HomeFmConsoleBinder? = null
    private var wideLayoutBinder: HomeFmWideLayoutBinder? = null
    private var coverRequestDisposable: Disposable? = null
    private var loadedCoverKey: String? = null
    private var isActivePage = false
    private var lastObservedSessionActive = false
    private var alignAnchorsScheduled = false
    private val alignAnchorsRunnable = Runnable {
        alignAnchorsScheduled = false
        alignDropdownAnchors()
    }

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
        inflateActiveSourcePane()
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

    private fun inflateActiveSourcePane() {
        when (pageSource) {
            FmSource.Y -> {
                paneYBinding = LayoutFmPaneYBinding.bind(binding.fmPaneYStub.inflate())
            }
            FmSource.K -> {
                paneKBinding = LayoutFmPaneKBinding.bind(binding.fmPaneKStub.inflate())
            }
            FmSource.Q -> {
                paneQBinding = LayoutFmPaneQBinding.bind(binding.fmPaneQStub.inflate())
            }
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
        alignAnchorsScheduled = false
        _binding?.fmRadioView?.removeCallbacks(alignAnchorsRunnable)
        _binding?.fmRadioView?.setHostActive(false)
        _binding?.fmRadioView?.setListener(null)
        wideLayoutBinder?.dispose()
        wideLayoutBinder = null
        consoleBinder?.dispose()
        consoleBinder = null
        paneYBinding = null
        paneKBinding = null
        paneQBinding = null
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
        radio.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (l != oldL || t != oldT || r != oldR || b != oldB) {
                scheduleAlignDropdownAnchors()
            }
        }
        if (radio.isLaidOut) {
            scheduleAlignDropdownAnchors()
        }
    }

    private fun scheduleAlignDropdownAnchors() {
        val radio = _binding?.fmRadioView ?: return
        if (alignAnchorsScheduled) return
        alignAnchorsScheduled = true
        radio.post(alignAnchorsRunnable)
    }

    private fun alignDropdownAnchors() {
        val b = _binding ?: return
        val radioLeft = b.fmRadioView.left
        val radioTop = b.fmRadioView.top

        when (pageSource) {
            FmSource.Y -> syncOverlayBounds(b.fmYMoodSegment, b.fmRadioView.getYMoodSegmentRect(), radioLeft, radioTop)
            FmSource.K -> syncOverlayBounds(b.fmKDropdownAnchor, b.fmRadioView.getKDropdownAnchorRect(), radioLeft, radioTop)
            FmSource.Q -> syncOverlayBounds(b.fmQDropdownAnchor, b.fmRadioView.getQDropdownAnchorRect(), radioLeft, radioTop)
        }
    }

    private fun syncOverlayBounds(target: View, rect: RectF, radioLeft: Int, radioTop: Int) {
        val targetW = rect.width().roundToInt().coerceAtLeast(1)
        val targetH = rect.height().roundToInt().coerceAtLeast(1)
        val lp = target.layoutParams
        if (lp.width != targetW || lp.height != targetH) {
            target.updateLayoutParams {
                width = targetW
                height = targetH
            }
        } else if (target.width != targetW || target.height != targetH) {
            target.requestLayout()
        }
        val targetX = radioLeft + rect.left
        val targetY = radioTop + rect.top
        if (target.x != targetX) target.x = targetX
        if (target.y != targetY) target.y = targetY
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
            pageSource = pageSource,
            paneY = paneYBinding,
            paneK = paneKBinding,
            paneQ = paneQBinding,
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
                        val nextTop = inset + topExtraPx
                        if (binding.fmScrollView.paddingTop != nextTop) {
                            binding.fmScrollView.updatePadding(top = nextTop)
                            wideLayoutBinder?.updateGeometry()
                        }
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { inset ->
                        val nextBottom = if (inset > 0) inset else fallbackBottomPx
                        if (binding.fmContentContainer.paddingBottom != nextBottom) {
                            binding.fmContentContainer.updatePadding(bottom = nextBottom)
                            wideLayoutBinder?.updateGeometry()
                        }
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { (left, right) ->
                        val nextLeft = contentHorizontalPadding + left
                        val nextRight = contentHorizontalPadding + right
                        if (binding.fmContentContainer.paddingLeft != nextLeft ||
                            binding.fmContentContainer.paddingRight != nextRight
                        ) {
                            binding.fmContentContainer.updatePadding(left = nextLeft, right = nextRight)
                        }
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
        wideLayoutBinder = HomeFmWideLayoutBinder(
            binding = binding,
            source = pageSource,
            paneY = paneYBinding,
            paneK = paneKBinding,
            paneQ = paneQBinding,
        ) { wide ->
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
                    viewModel.uiState
                        .map { st -> sliceForSource(st) }
                        .distinctUntilChanged()
                        .collect {
                            val st = viewModel.uiState.value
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
                        val activeNow = isThisSourceSessionActive()
                        if (activeNow || lastObservedSessionActive) {
                            lastObservedSessionActive = activeNow
                            syncPlayingVisual()
                            syncRadioSongDisplay()
                            if (pageSource == FmSource.Q) {
                                val playingId = if (activeNow) viewModel.currentSong.value?.id else null
                                consoleBinder?.render(viewModel.uiState.value, playingId, source = pageSource)
                            }
                        }
                    }
                }
                launch {
                    viewModel.currentSong.collect {
                        val activeNow = isThisSourceSessionActive()
                        if (!activeNow && !lastObservedSessionActive) return@collect
                        lastObservedSessionActive = activeNow
                        syncRadioSongDisplay()
                        if (pageSource == FmSource.Q) {
                            val playingId = if (activeNow) it?.id else null
                            consoleBinder?.render(viewModel.uiState.value, playingId, source = pageSource)
                        }
                    }
                }
                launch {
                    viewModel.isPlaying.collect {
                        syncPlayingVisual()
                    }
                }
                launch {
                    viewModel.isFetchingNext.collect {
                        if (isThisSourceSessionActive()) {
                            syncRadioSongDisplay()
                        }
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

    private fun sliceForSource(st: HomeFmUiState): SourceUiSlice = when (pageSource) {
        FmSource.Y -> SourceUiSlice.Y(
            available = st.isSourceAvailable(FmSource.Y),
            loading = st.isSourceLoading(FmSource.Y),
            mood = st.yMood,
            scene = st.yScene,
            bpm = st.yBpm,
            bpmActive = st.yBpmActive,
            styleDimensions = st.yStyleDimensions,
            selectedDimIndex = st.ySelectedDimIndex,
            selectedTagId = st.ySelectedTagId,
        )
        FmSource.K -> SourceUiSlice.K(
            available = st.isSourceAvailable(FmSource.K),
            loading = st.isSourceLoading(FmSource.K),
            catalog = st.kCatalog,
            selectedSceneIndex = st.kSelectedSceneIndex,
            selectedCategoryIndex = st.kSelectedCategoryIndex,
            activeStation = st.kActiveStation,
        )
        FmSource.Q -> SourceUiSlice.Q(
            available = st.isSourceAvailable(FmSource.Q),
            loading = st.isSourceLoading(FmSource.Q),
            seeds = st.qSeeds,
            selectedSeedIndex = st.qSelectedSeedIndex,
            similarBundle = st.qSimilarBundle,
        )
    }

    private sealed interface SourceUiSlice {
        data class Y(
            val available: Boolean,
            val loading: Boolean,
            val mood: WyFmMood,
            val scene: WyFmScene?,
            val bpm: Int,
            val bpmActive: Boolean,
            val styleDimensions: List<WyDailyStyleDimension>,
            val selectedDimIndex: Int,
            val selectedTagId: Int?,
        ) : SourceUiSlice

        data class K(
            val available: Boolean,
            val loading: Boolean,
            val catalog: KgFmCatalog,
            val selectedSceneIndex: Int,
            val selectedCategoryIndex: Int,
            val activeStation: KgFmStation?,
        ) : SourceUiSlice

        data class Q(
            val available: Boolean,
            val loading: Boolean,
            val seeds: List<SongInfo>,
            val selectedSeedIndex: Int,
            val similarBundle: QqSimilarBundle?,
        ) : SourceUiSlice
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
