package cn.partialy.pm.ui.cloudmusic

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.ActivityLovedSongsSearchBinding
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.home.HomeMiniPlayerBinder
import cn.partialy.pm.ui.insets.MiniPlayerImeLiftApplier
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** 云盘搜索页，默认展示全部云盘歌曲并支持滑动分页。 */
@AndroidEntryPoint
class CloudMusicSearchFragment : Fragment(), PmSecondaryPageFragment {

    @Inject
    lateinit var playlistCollectionManager: PlaylistCollectionManager

    private var _binding: ActivityLovedSongsSearchBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val loveManager get() = hostActivity.loveManager
    private var imeBinding: PmImeBindingHandle? = null
    private var miniPlayerLift: MiniPlayerImeLiftApplier? = null
    private var systemBottomInset = 0
    private var sharedBottomInset = 0
    private var steadyExtraImePx = 0

    private var isSecondaryForeground = false
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private val viewModel: CloudMusicViewModel by viewModels()
    private lateinit var listAdapter: CloudMusicListAdapter
    private var miniPlayerBinder: HomeMiniPlayerBinder? = null
    private var isSettingSearchText = false
    private var shouldRequestInitialFocus = true

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityLovedSongsSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        shouldRequestInitialFocus = savedInstanceState == null
        val sharedHost = secondaryHost
        binding.homeMiniPlayer.root.isVisible = sharedHost == null
        applyInsets()
        setupHeader()
        setupResults()
        viewLifecycleOwner.observeSongListPlaybackState(musicController, listAdapter)

        if (sharedHost == null) {
            miniPlayerBinder = HomeMiniPlayerBinder(hostActivity, binding.homeMiniPlayer, musicController).apply {
                setupClicks()
                startObserving(viewLifecycleOwner)
            }
        } else {
            sharedBottomInset = sharedHost.secondaryBottomContentInsetFlow.value
            applyListBottomPadding()
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect { inset ->
                    sharedBottomInset = inset
                    applyListBottomPadding()
                }
            }
        }

        observeState()
        viewModel.ensureLoaded(includeSummary = false)
    }

    internal fun requestInitialSearchFocus() {
        val input = _binding?.searchInput ?: return
        if (!shouldRequestInitialFocus) return
        shouldRequestInitialFocus = false
        input.post {
            val host = activity ?: return@post
            if (_binding?.searchInput !== input || host.isFinishing || host.isDestroyed) return@post
            if (secondaryHost == null || isSecondaryForeground) PmImeActions.show(input, requestFocus = true)
        }
    }

    override fun onResume() {
        super.onResume()
        _binding?.searchResultsRecyclerView?.applyAppearanceFromPrefs()
        if (isSecondaryForeground) applySystemBarAppearance()
    }

    override fun onSecondaryBackPressed(): Boolean {
        val input = _binding?.searchInput ?: return false
        if (!input.hasFocus() || imeBinding?.currentState?.imeVisible != true) return false
        PmImeActions.hide(input, clearFocus = true)
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applySystemBarAppearance()
            requestInitialSearchFocus()
        } else {
            _binding?.searchInput?.takeIf { it.hasFocus() }?.let { PmImeActions.hide(it, clearFocus = true) }
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val root = _binding?.root ?: return
        if (hostActivity.isEmbeddedPlayerOpen()) return
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(hostActivity.window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        PmImeActions.hide(_binding?.searchInput, clearFocus = true)
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun setupHeader() {
        binding.searchInput.hint = getString(R.string.cloud_music_search_hint)
        binding.searchBackButton.setOnClickListener { closePage() }
        binding.clearSearchButton.setOnClickListener {
            binding.searchInput.setText("")
            binding.clearSearchButton.isVisible = false
            viewModel.setKeyword("")
        }

        binding.searchInput.doAfterTextChanged { editable ->
            if (isSettingSearchText) return@doAfterTextChanged
            val query = editable?.toString().orEmpty().trim()
            binding.clearSearchButton.isVisible = !editable.isNullOrEmpty()
            viewModel.setKeyword(query)
        }

        binding.searchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                hideKeyboard(binding.searchInput)
                viewModel.searchNow()
                true
            } else {
                false
            }
        }
    }

    private fun setupResults() {
        listAdapter = CloudMusicListAdapter(
            isSongLiked = loveManager::isSongInLoveList,
            onLoveClick = { song ->
                loveManager.toggleLikeStatus(song)
                listAdapter.notifySongChanged(song)
            },
            onSongClick = ::playSong,
            onMoreClick = ::showMoreMenu,
            onRetryFirstPage = viewModel::retryFirstPage,
            onRetryLoadMore = viewModel::loadMore,
        )

        binding.searchResultsRecyclerView.apply {
            applyAppearanceFromPrefs()
            layoutManager = LinearLayoutManager(requireContext())
            adapter = listAdapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    val lastVisible = (layoutManager as? LinearLayoutManager)
                        ?.findLastVisibleItemPosition()
                        ?: return
                    if (lastVisible >= listAdapter.itemCount - LOAD_MORE_THRESHOLD) {
                        viewModel.loadMore()
                    }
                }
            })
        }

        binding.playAllBar.sortPlaylistButton.isVisible = false
        binding.playAllBar.batchPlaylistButton.isVisible = false
        binding.playAllBar.stickyPlayAllRow.setBackgroundColor(Color.TRANSPARENT)
        binding.playAllBar.stickyPlayAllRow.setOnClickListener { }
        binding.playAllBar.btnPlayAllSticky.setOnClickListener {
            val songs = viewModel.state.value.items.filter { it.playable }
            if (songs.isNotEmpty()) {
                musicController.setPlayListLazy(songs, origin = QueueOriginMetadata("cloud_search", "云端音乐"))
            }
        }
        ImageViewCompat.setImageTintList(
            binding.playAllBar.btnPlayAllSticky,
            ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.primary)),
        )
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.state.collectLatest { state ->
                        binding.playAllBar.root.isVisible = state.items.isNotEmpty()
                        binding.searchResultsRecyclerView.isVisible = true
                        binding.playAllBar.trackCountTextViewSticky.text = getString(
                            R.string.playlist_track_count_compact,
                            state.items.size,
                        )

                        if (!binding.searchInput.hasFocus() && binding.searchInput.text?.toString() != state.keyword) {
                            isSettingSearchText = true
                            binding.searchInput.setText(state.keyword)
                            binding.searchInput.setSelection(state.keyword.length)
                            binding.clearSearchButton.isVisible = state.keyword.isNotEmpty()
                            isSettingSearchText = false
                        }

                        listAdapter.submitState(state)
                    }
                }

                launch {
                    loveManager.loveListFlow.collectLatest {
                        listAdapter.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun playSong(song: SongInfo) {
        if (!song.playable) {
            PmMessage.warning(this, R.string.cloud_music_disabled_play)
            return
        }
        val allPlayable = viewModel.state.value.items.filter { it.playable }
        val startIndex = allPlayable.indexOfFirst { it.type == song.type && it.id == song.id }
        if (startIndex >= 0) {
            musicController.setPlayListLazy(allPlayable, startIndex, origin = QueueOriginMetadata("cloud_search", "云端音乐"))
        } else {
            musicController.addToPlayList(song, autoPlay = true)
        }
    }

    private fun downloadSong(song: SongInfo) {
        if (!song.playable) {
            PmMessage.warning(this, R.string.cloud_music_disabled_download)
            return
        }
        hostActivity.startSongDownloadFlow(song)
    }

    private fun showMoreMenu(song: SongInfo) {
        SongMoreMenu.show(
            hostActivity,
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

    private fun applyInsets() {
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val overlapPx = resources.getDimensionPixelSize(R.dimen.home_mini_player_overlap)
        val sharedHost = secondaryHost
        if (sharedHost == null) {
            miniPlayerLift = MiniPlayerImeLiftApplier(
                binding.homeMiniPlayer.root,
                binding.homeMiniPlayer.miniPlayerGlassView,
            )
        }
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = if (sharedHost != null) PmImeAnimationStrategy.NONE else PmImeAnimationStrategy.ANIMATED_PADDING,
            onSystemBarsChanged = { insets ->
                systemBottomInset = insets.bottom
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                if (sharedHost == null) {
                    binding.homeMiniPlayer.root.updateLayoutParams<FrameLayout.LayoutParams> {
                        bottomMargin = miniBottomBase + overlapPx + insets.bottom
                    }
                }
                applyListBottomPadding()
            },
            onInsetsApplied = { _, ime ->
                if (sharedHost == null) {
                    miniPlayerLift?.onImeStateChanged(ime)
                    if (!ime.animating && steadyExtraImePx != ime.targetExtraImePx) {
                        steadyExtraImePx = ime.targetExtraImePx
                        applyListBottomPadding()
                    }
                }
            },
            onFrameUpdate = { ime ->
                if (sharedHost == null) {
                    miniPlayerLift?.onImeStateChanged(ime)
                }
            },
        )
    }

    private fun applyListBottomPadding() {
        val miniHeight = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val resolved = if (secondaryHost != null) {
            requireContext().resolveSecondaryListBottomPadding(
                sharedBottomInset,
                systemBottomInset + miniHeight + miniBottomBase,
            )
        } else {
            systemBottomInset + miniHeight + miniBottomBase + steadyExtraImePx
        }
        binding.searchResultsRecyclerView.updatePadding(bottom = resolved)
    }

    private fun hideKeyboard(view: android.view.View) {
        PmImeActions.hide(view)
    }

    override fun onDestroyView() {
        miniPlayerLift?.reset()
        miniPlayerLift = null
        imeBinding?.dispose()
        imeBinding = null
        binding.searchResultsRecyclerView.clearOnScrollListeners()
        binding.searchResultsRecyclerView.adapter = null
        miniPlayerBinder?.onDestroy()
        miniPlayerBinder = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "cloud_music_search"
        private const val LOAD_MORE_THRESHOLD = 5
    }
}
