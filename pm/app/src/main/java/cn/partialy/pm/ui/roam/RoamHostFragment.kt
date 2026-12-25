package cn.partialy.pm.ui.roam

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.viewpager2.widget.ViewPager2
import cn.partialy.pm.databinding.FragmentRoamHostBinding
import cn.partialy.pm.localmedia.LocalMediaCoverRepository
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.songIdentityKey
import cn.partialy.pm.ui.player.background.CoverFlowPaletteExtractor
import cn.partialy.pm.ui.player.background.CoverFlowPaletteRules
import cn.partialy.pm.ui.player.cdswitcher.ClassicCoverFlyingDiscView
import cn.partialy.pm.ui.roam.skin.RoamSkinPickerBarController
import cn.partialy.pm.ui.widget.PmAnimatedTextTabs
import cn.partialy.pm.utils.SongCoverUrl
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 随听空间顶层宿主：
 * 底层硬件加速动态流光 + 顶栏 PmAnimatedTextTabs 三 Tab + 右上换肤按钮 + ViewPager2 + 非遮挡换肤预览条。
 */
@OptIn(UnstableApi::class)
@AndroidEntryPoint
class RoamHostFragment : Fragment() {
    private var _binding: FragmentRoamHostBinding? = null
    private val binding get() = _binding!!

    private val viewModel: RoamViewModel by viewModels()

    @Inject lateinit var musicController: MusicController
    @Inject lateinit var localMediaCovers: LocalMediaCoverRepository

    var isRoamForeground: Boolean = false
        private set

    private var pendingTab: Int = RoamPagerAdapter.TAB_ROAM
    private var currentTab: Int = RoamPagerAdapter.TAB_ROAM
    private var animatedTabs: PmAnimatedTextTabs? = null
    private var skinPickerController: RoamSkinPickerBarController? = null
    private var coverJob: Job? = null
    private var coverGeneration = 0L
    private var lastLoadedSongKey: String? = null
    private var lastCoverBitmap: Bitmap? = null
    private var lastAccentColor: Int? = null
    private val paletteExtractor = CoverFlowPaletteExtractor()

    private val pageChangeCallback = object : ViewPager2.OnPageChangeCallback() {
        override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {
            animatedTabs?.setProgress(position + positionOffset)
        }

        override fun onPageSelected(position: Int) {
            currentTab = position
            _binding?.roamSkinButton?.isVisible = position == RoamPagerAdapter.TAB_ROAM
            if (position != RoamPagerAdapter.TAB_ROAM) {
                skinPickerController?.dismiss()
            }
            syncChildForeground()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentRoamHostBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        ViewCompat.setOnApplyWindowInsetsListener(binding.roamHostRoot) { _, windowInsets ->
            val top = maxOf(
                windowInsets.getInsets(WindowInsetsCompat.Type.statusBars()).top,
                windowInsets.getInsets(WindowInsetsCompat.Type.displayCutout()).top,
            )
            binding.roamStatusBarSpacer.updateLayoutParams { height = top }
            windowInsets
        }
        ViewCompat.requestApplyInsets(binding.roamHostRoot)

        setupTabsAndPager()
        setupSkinPicker()
        observeCoverAndSkin()
        syncBackgroundMotion()
    }

    fun ambientBackdropView(): View? = _binding?.roamFlowingBackground

    fun isTurntableTabForeground(): Boolean =
        isRoamForeground && isResumed && currentTab == RoamPagerAdapter.TAB_ROAM

    internal fun flightOverlayHost(): Triple<View, ClassicCoverFlyingDiscView, ClassicCoverFlyingDiscView>? {
        val b = _binding ?: return null
        return Triple(b.roamHostRoot, b.roamFlyingDiscView, b.roamEjectedDiscView)
    }

    fun cachedCoverArtwork(): Pair<Bitmap?, Int?> = lastCoverBitmap to lastAccentColor

    fun selectTab(tab: Int, smoothScroll: Boolean = false) {
        val clamped = tab.coerceIn(0, 2)
        pendingTab = clamped
        currentTab = clamped
        _binding?.roamViewPager?.setCurrentItem(clamped, smoothScroll)
        if (smoothScroll) {
            animatedTabs?.animateTo(clamped)
        } else {
            animatedTabs?.setProgress(clamped.toFloat())
        }
        _binding?.roamSkinButton?.isVisible = clamped == RoamPagerAdapter.TAB_ROAM
        syncChildForeground()
    }

    fun onRoamForegroundChanged(active: Boolean) {
        if (isRoamForeground == active) return
        isRoamForeground = active
        if (!active) {
            skinPickerController?.dismiss()
        }
        syncBackgroundMotion()
        syncChildForeground()
    }

    fun dismissSkinPickerIfOpen(): Boolean {
        val picker = skinPickerController ?: return false
        if (!picker.isShowing) return false
        picker.dismiss()
        return true
    }

    fun handleBackPressed(): Boolean = dismissSkinPickerIfOpen()

    private fun setupTabsAndPager() {
        val density = resources.displayMetrics.density
        val indicator = GradientDrawable(
            GradientDrawable.Orientation.LEFT_RIGHT,
            intArrayOf(Color.parseColor("#38BDF8"), Color.WHITE),
        ).apply {
            cornerRadius = 2f * density
        }
        animatedTabs = PmAnimatedTextTabs(
            strip = binding.roamTabsStrip,
            items = listOf(binding.roamTabRoam, binding.roamTabRadio, binding.roamTabRank),
            labels = listOf(binding.roamTabRoamLabel, binding.roamTabRadioLabel, binding.roamTabRankLabel),
            selectedColor = Color.WHITE,
            normalColor = Color.argb(118, 255, 255, 255),
            normalScale = 16f / 19f,
            indicatorWidth = (20f * density).roundToInt(),
            indicatorHeight = (3f * density).roundToInt(),
            indicatorBottom = (6f * density).roundToInt(),
            indicator = indicator,
            updateWeight = true,
        )

        binding.roamTabRoam.setOnClickListener { selectTab(RoamPagerAdapter.TAB_ROAM, smoothScroll = true) }
        binding.roamTabRadio.setOnClickListener { selectTab(RoamPagerAdapter.TAB_RADIO, smoothScroll = true) }
        binding.roamTabRank.setOnClickListener { selectTab(RoamPagerAdapter.TAB_RANK, smoothScroll = true) }

        binding.roamViewPager.adapter = RoamPagerAdapter(this)
        binding.roamViewPager.offscreenPageLimit = 1
        binding.roamViewPager.registerOnPageChangeCallback(pageChangeCallback)
        if (pendingTab != RoamPagerAdapter.TAB_ROAM) {
            binding.roamViewPager.setCurrentItem(pendingTab, false)
            animatedTabs?.setProgress(pendingTab.toFloat())
            binding.roamSkinButton.isVisible = pendingTab == RoamPagerAdapter.TAB_ROAM
        } else {
            animatedTabs?.setProgress(0f)
        }
    }

    private fun setupSkinPicker() {
        val overlayContainer = requireActivity().findViewById<ViewGroup>(android.R.id.content)
        skinPickerController = RoamSkinPickerBarController(
            overlayContainer = overlayContainer,
            onSkinSelected = { skinId -> viewModel.selectSkin(skinId) },
            onAmbientLightToggled = { enabled -> viewModel.setAmbientLightEnabled(enabled) },
            onVinylTranslucentToggled = { enabled -> viewModel.setVinylTranslucentEnabled(enabled) },
        )
        binding.roamSkinButton.setOnClickListener {
            val picker = skinPickerController ?: return@setOnClickListener
            if (picker.isShowing) {
                picker.dismiss()
            } else {
                val s = viewModel.uiState.value
                picker.show(s.activeSkinId, s.ambientLightEnabled, s.vinylTranslucentEnabled)
            }
        }
    }

    private fun observeCoverAndSkin() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        if (skinPickerController?.isShowing == true) {
                            skinPickerController?.updateSelection(
                                state.activeSkinId,
                                state.ambientLightEnabled,
                                state.vinylTranslucentEnabled,
                            )
                        }
                    }
                }
                launch {
                    viewModel.roamActiveSong.collect { song ->
                        loadCoverPaletteForSong(song)
                    }
                }
            }
        }
    }

    private fun loadCoverPaletteForSong(song: SongInfo?) {
        val songKey = song?.let(::songIdentityKey)
        if (songKey == lastLoadedSongKey) return
        lastLoadedSongKey = songKey
        val gen = ++coverGeneration
        coverJob?.cancel()

        if (song == null) {
            lastCoverBitmap = null
            lastAccentColor = null
            binding.roamFlowingBackground.submitPalette(
                CoverFlowPaletteRules.fromCandidates(emptyList()),
                seed = 0L,
                animateTransition = isRoamForeground,
            )
            findTurntableFragment()?.applyCoverArtwork(null, null)
            return
        }

        coverJob = viewLifecycleOwner.lifecycleScope.launch {
            val candidates: List<Any> = if (song.type == SongType.LOCAL && song.embeddedCoverArt == null) {
                val bytes = withContext(Dispatchers.IO) { localMediaCovers.read(song) }
                if (bytes != null && bytes.isNotEmpty()) listOf(bytes) else emptyList()
            } else {
                SongCoverUrl.getPlayerCoverCandidates(song)
            }

            var drawable: android.graphics.drawable.Drawable? = null
            val loader = requireContext().imageLoader
            for (candidate in candidates) {
                val request = ImageRequest.Builder(requireContext())
                    .data(candidate)
                    .size(480, 480)
                    .allowHardware(false)
                    .build()
                val res = try {
                    loader.execute(request)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    null
                }
                if (res is SuccessResult) {
                    drawable = res.drawable
                    break
                }
            }
            if (gen != coverGeneration || _binding == null) return@launch

            val bmp = (drawable as? BitmapDrawable)?.bitmap
            val colors = if (drawable != null) {
                try {
                    paletteExtractor.extractColors(drawable)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Throwable) {
                    emptyList()
                }
            } else {
                emptyList()
            }
            if (gen != coverGeneration || _binding == null) return@launch

            val palette = CoverFlowPaletteRules.fromCandidates(colors)
            val accent = colors.firstOrNull()
            lastCoverBitmap = bmp
            lastAccentColor = accent
            binding.roamFlowingBackground.submitPalette(
                palette = palette,
                seed = songKey.hashCode().toLong(),
                animateTransition = isRoamForeground,
            )
            findTurntableFragment()?.applyCoverArtwork(bmp, accent)
        }
    }

    private fun syncBackgroundMotion() {
        val b = _binding ?: return
        if (isRoamForeground && isResumed) {
            b.roamFlowingBackground.startMotion()
        } else {
            b.roamFlowingBackground.stopMotion()
        }
    }

    private fun syncChildForeground() {
        val active = isRoamForeground && isResumed && currentTab == RoamPagerAdapter.TAB_ROAM
        findTurntableFragment()?.apply {
            onTabForegroundChanged(active)
            if (lastCoverBitmap != null || lastAccentColor != null) {
                applyCoverArtwork(lastCoverBitmap, lastAccentColor)
            }
        }
    }

    private fun findTurntableFragment(): RoamTurntableSubFragment? =
        childFragmentManager.fragments.firstOrNull { it is RoamTurntableSubFragment } as? RoamTurntableSubFragment

    override fun onResume() {
        super.onResume()
        syncBackgroundMotion()
        syncChildForeground()
    }

    override fun onPause() {
        _binding?.roamFlowingBackground?.stopMotion()
        findTurntableFragment()?.onTabForegroundChanged(false)
        super.onPause()
    }

    override fun onDestroyView() {
        coverJob?.cancel()
        coverJob = null
        binding.roamViewPager.unregisterOnPageChangeCallback(pageChangeCallback)
        animatedTabs?.dispose()
        animatedTabs = null
        skinPickerController?.release()
        skinPickerController = null
        binding.roamFlowingBackground.release()
        _binding = null
        super.onDestroyView()
    }
}
