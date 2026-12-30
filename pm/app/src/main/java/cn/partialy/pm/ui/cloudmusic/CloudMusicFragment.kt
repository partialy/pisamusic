package cn.partialy.pm.ui.cloudmusic

import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.ui.message.PmMessage
import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.CloudMusicSubmissionActivity
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.databinding.FragmentCloudMusicBinding
import cn.partialy.pm.databinding.ItemSongListBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.cloudmusic.submission.CloudMusicSubmissionSection
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedFragment
import cn.partialy.pm.ui.home.refreshed.HomeRefreshedTabHost
import cn.partialy.pm.ui.widget.SongListItemActions
import cn.partialy.pm.ui.widget.SongListItemBinder
import cn.partialy.pm.ui.widget.SongListItemOptions
import cn.partialy.pm.ui.widget.SongListPlaybackState
import cn.partialy.pm.ui.widget.SongListPlaybackStateTarget
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.inject.Inject
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class CloudMusicFragment : Fragment() {

    @Inject
    lateinit var musicController: MusicController

    @Inject
    lateinit var loveManager: LoveManager

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private var _binding: FragmentCloudMusicBinding? = null
    private val binding get() = _binding!!
    private val viewModel: CloudMusicViewModel by viewModels()
    private var currentRecentSongs: List<SongInfo> = emptyList()
    private var recentPlaybackState: SongListPlaybackState = SongListPlaybackState()
    private var latestState: CloudMusicUiState? = null
    private var twoColumnActive: Boolean? = null
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0

    private val submissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            viewModel.refresh()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentCloudMusicBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRefreshedHostIfNeeded()
        setupResponsiveColumns()
        setupActions()
        viewLifecycleOwner.observeSongListPlaybackState(
            musicController,
            SongListPlaybackStateTarget { state ->
                recentPlaybackState = state
                if (_binding != null && currentRecentSongs.isNotEmpty()) {
                    bindRecentSongsContainer(currentRecentSongs)
                }
            },
        )
        observeState()
    }

    override fun onResume() {
        super.onResume()
        viewModel.ensureLoaded(includeSummary = true)
    }

    private fun setupRefreshedHostIfNeeded() {
        val host = parentFragment as? HomeRefreshedTabHost ?: return
        val density = resources.displayMetrics.density
        val baseTopPx = (12f * density).roundToInt()
        val fallbackBottomPadPx = (128f * density).roundToInt()
        binding.cloudMusicSwipeRefresh.setBackgroundColor(Color.TRANSPARENT)
        binding.cloudMusicScrollView.updatePadding(bottom = fallbackBottomPadPx)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { inset ->
                        binding.cloudMusicScrollView.updatePadding(
                            top = inset + baseTopPx,
                        )
                        binding.cloudMusicSwipeRefresh.setProgressViewOffset(
                            false,
                            inset,
                            inset + (48f * density).roundToInt(),
                        )
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { inset ->
                        binding.cloudMusicScrollView.updatePadding(
                            bottom = if (inset > 0) inset else fallbackBottomPadPx,
                        )
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        syncResponsiveColumns()
                    }
                }
            }
        }
        binding.cloudMusicScrollView.setOnScrollChangeListener { _, _, scrollY, _, _ ->
            host.onTabScrolled(HomeRefreshedFragment.TAB_CLOUD, scrollY)
        }
    }

    private fun setupResponsiveColumns() {
        binding.cloudMusicScrollView.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                syncResponsiveColumns()
            }
        }
        syncResponsiveColumns()
    }

    private fun syncResponsiveColumns() {
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val isLandscape = PmAdaptiveMetrics.isLandscape(ctx)

        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = isLandscape,
            density = density,
        )
        val baseItemMarginPx = resources.getDimensionPixelSize(R.dimen.pm_page_content_start)
        val extraPadPx = if (useTabletWidePad) {
            ((PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP * density).roundToInt() - baseItemMarginPx)
                .coerceAtLeast(0)
        } else {
            0
        }
        val targetLeft = horizontalSafeInsets.first + extraPadPx
        val targetRight = horizontalSafeInsets.second + extraPadPx
        if (b.cloudMusicScrollView.paddingLeft != targetLeft ||
            b.cloudMusicScrollView.paddingRight != targetRight
        ) {
            b.cloudMusicScrollView.updatePadding(
                left = targetLeft,
                right = targetRight,
            )
        }

        val contentW = (rootW - targetLeft - targetRight).coerceAtLeast(1)
        val twoCol = PmAdaptiveMetrics.shouldUseCloudTwoColumn(
            containerWidthPx = contentW,
            isLandscape = isLandscape,
            density = density,
        )
        if (twoColumnActive == twoCol) return
        twoColumnActive = twoCol

        val dpInt = { value: Int -> (value * density).roundToInt() }
        if (twoCol) {
            b.cloudMusicContentColumns.orientation = LinearLayout.HORIZONTAL
            b.cloudMusicPrimaryColumn.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                1.05f,
            )
            b.cloudMusicRecentColumn.layoutParams = LinearLayout.LayoutParams(
                0,
                ViewGroup.LayoutParams.WRAP_CONTENT,
                0.95f,
            ).apply {
                marginStart = dpInt(8)
            }
            b.cloudMusicRecentHeader.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = dpInt(2)
            }
        } else {
            b.cloudMusicContentColumns.orientation = LinearLayout.VERTICAL
            b.cloudMusicPrimaryColumn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            b.cloudMusicRecentColumn.layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = 0
            }
            b.cloudMusicRecentHeader.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                topMargin = dpInt(22)
            }
        }
        latestState?.let(::renderRecentSongs)
    }

    private fun setupActions() = with(binding) {
        cloudMusicSearchCard.setOnClickListener {
            requireActivity().findSecondaryPageHost()?.pushSecondaryPage(
                CloudMusicSearchFragment(),
                CloudMusicSearchFragment.ROUTE_TAG,
            )
        }

        cloudMusicSubmitCard.setOnClickListener {
            AppActivityTransitions.launchDrawerPage(
                requireActivity(),
                submissionLauncher,
                CloudMusicSubmissionActivity.createIntent(
                    requireContext(),
                    CloudMusicSubmissionSection.SUBMIT,
                ),
            )
        }

        cloudMusicHistoryCard.setOnClickListener {
            AppActivityTransitions.launchDrawerPage(
                requireActivity(),
                submissionLauncher,
                CloudMusicSubmissionActivity.createIntent(
                    requireContext(),
                    CloudMusicSubmissionSection.HISTORY,
                ),
            )
        }

        cloudMusicViewAllButton.setOnClickListener {
            requireActivity().findSecondaryPageHost()?.pushSecondaryPage(
                CloudMusicSearchFragment(),
                CloudMusicSearchFragment.ROUTE_TAG,
            )
        }

        cloudMusicRecentRetryButton.setOnClickListener {
            viewModel.retryFirstPage()
        }

        cloudMusicSwipeRefresh.setOnRefreshListener {
            (activity as? MainActivity)?.refreshStartupFromHome()
            viewModel.refresh()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collectLatest { state ->
                        binding.cloudMusicSwipeRefresh.isRefreshing = state.refreshing

                        binding.cloudMusicTotalSongsText.text = state.total.toString()
                        binding.cloudMusicMyContributionsText.text = state.myContributions.toString()

                        val dateStr = state.latestUpdatedAt?.let {
                            val pattern = getString(R.string.cloud_music_date_pattern_short)
                            SimpleDateFormat(pattern, Locale.getDefault()).format(Date(it))
                        } ?: getString(R.string.cloud_music_no_update_short)
                        binding.cloudMusicLatestUpdateText.text = dateStr

                        renderRecentSongs(state)
                    }
                }

                launch {
                    loveManager.loveListFlow.collectLatest {
                        if (currentRecentSongs.isNotEmpty()) {
                            bindRecentSongsContainer(currentRecentSongs)
                        }
                    }
                }
            }
        }
    }

    private fun renderRecentSongs(state: CloudMusicUiState) = with(binding) {
        latestState = state
        val previewLimit = if (twoColumnActive == true) MAX_RECENT_PREVIEW_COUNT_WIDE else MAX_RECENT_PREVIEW_COUNT
        val recentList = state.items.take(previewLimit)
        currentRecentSongs = recentList

        cloudMusicRecentProgress.isVisible = state.initialLoading && recentList.isEmpty()
        cloudMusicRecentErrorLayout.isVisible = state.error != null && recentList.isEmpty()
        state.error?.let { cloudMusicRecentErrorText.stateKind = pmPageFailureKind(root.context, it.cause) }
        cloudMusicRecentEmptyText.isVisible = !state.initialLoading && state.error == null && recentList.isEmpty()
        cloudMusicRecentSongsContainer.isVisible = recentList.isNotEmpty()

        if (recentList.isNotEmpty()) {
            bindRecentSongsContainer(recentList)
        } else {
            cloudMusicRecentSongsContainer.removeAllViews()
        }
    }

    private fun bindRecentSongsContainer(songs: List<SongInfo>) = with(binding.cloudMusicRecentSongsContainer) {
        removeAllViews()
        val inflater = LayoutInflater.from(context)
        songs.forEach { song ->
            val itemBinding = ItemSongListBinding.inflate(inflater, this, false)
            bindSongItem(itemBinding, song)
            addView(itemBinding.root)
        }
    }

    private fun bindSongItem(itemBinding: ItemSongListBinding, song: SongInfo) {
        val playable = song.playable
        SongListItemBinder(itemBinding).bind(
            song = song,
            liked = loveManager.isSongInLoveList(song),
            options = SongListItemOptions(),
            playbackState = recentPlaybackState,
            actions = SongListItemActions(
                onClick = ::playSong,
                onLoveClick = {
                    loveManager.toggleLikeStatus(it)
                    bindRecentSongsContainer(currentRecentSongs)
                },
                onMoreClick = ::showMoreMenu,
            ),
        )
        itemBinding.root.alpha = if (playable) 1f else DISABLED_ALPHA
    }

    private fun playSong(song: SongInfo) {
        if (!song.playable) {
            PmMessage.warning(this@CloudMusicFragment, R.string.cloud_music_disabled_play)
            return
        }
        musicController.addToPlayList(song, autoPlay = true)
    }

    private fun downloadSong(song: SongInfo) {
        if (!song.playable) {
            PmMessage.warning(this@CloudMusicFragment, R.string.cloud_music_disabled_download)
            return
        }
        val activity = activity as? MainActivity
        if (activity == null) {
            PmMessage.error(this@CloudMusicFragment, R.string.download_failed_retry)
            return
        }
        activity.downloadSong(song)
    }

    private fun showMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            requireActivity(),
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = ::downloadSong,
                showPlayNext = song.playable,
                showDownload = song.playable,
                allowQueueTarget = song.playable,
            ),
        )
    }

    override fun onDestroyView() {
        currentRecentSongs = emptyList()
        recentPlaybackState = SongListPlaybackState()
        latestState = null
        twoColumnActive = null
        horizontalSafeInsets = 0 to 0
        _binding = null
        super.onDestroyView()
    }

    private companion object {
        const val MAX_RECENT_PREVIEW_COUNT = 3
        const val MAX_RECENT_PREVIEW_COUNT_WIDE = 5
        const val DISABLED_ALPHA = 0.56f
    }
}
