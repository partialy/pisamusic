package cn.partialy.pm.ui.search

import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.databinding.FragmentPlaylistSongSearchBinding
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.resolveSecondaryListBottomPadding
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.playlistdetail.PlaylistDetailContentAdapter
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * 手机端主宿主二级栈歌单/三方红心内搜索 Fragment。
 * 直接接入 HyperOS 物理弹簧转场、共享 Mini 播放器与主搜索页同款氛围渐变样式。
 */
@AndroidEntryPoint
class PlaylistSongSearchFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: FragmentPlaylistSongSearchBinding? = null
    private val binding get() = checkNotNull(_binding)

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val musicController get() = hostActivity.musicController
    private val loveManager get() = hostActivity.loveManager
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private var session: PlaylistSongSearchSession? = null
    private var songsAdapter: PlaylistDetailContentAdapter? = null
    private var imeBinding: PmImeBindingHandle? = null
    private var filterJob: Job? = null
    private var isSecondaryForeground = false
    private var shouldRequestInitialFocus = true
    private var systemBottomInset = 0
    private var sharedBottomInset = 0
    private var query = ""

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentPlaylistSongSearchBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val token = arguments?.getString(ARG_SESSION_TOKEN)
        val resolvedSession = PlaylistSongSearchSessionStore.get(token)
        if (resolvedSession == null) {
            view.post { if (this.view === view) closePage() }
            return
        }
        session = resolvedSession
        shouldRequestInitialFocus = savedInstanceState == null
        query = savedInstanceState?.getString(STATE_QUERY).orEmpty()

        setupChrome()
        setupInput(resolvedSession)
        setupResults(resolvedSession)
        observeSession(resolvedSession)
        applyInsets()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, _binding?.searchInput?.text?.toString().orEmpty())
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

    private fun setupChrome() {
        binding.searchRoot.setOnClickListener { }
        binding.searchResultsRecyclerView.applyAppearanceFromPrefs()
        binding.playAllBar.stickyPlayAllRow.setBackgroundColor(Color.TRANSPARENT)
        binding.playAllBar.stickyPlayAllRow.setOnClickListener { }
        binding.playAllBar.sortPlaylistButton.isVisible = false
        binding.playAllBar.batchPlaylistButton.isVisible = false
        ImageViewCompat.setImageTintList(
            binding.playAllBar.btnPlayAllSticky,
            ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.primary)),
        )
    }

    private fun setupInput(activeSession: PlaylistSongSearchSession) {
        binding.searchInput.hint = activeSession.hint
        if (query.isNotEmpty()) {
            binding.searchInput.setText(query)
            binding.searchInput.setSelection(query.length)
            binding.clearSearchButton.isVisible = true
        }
        binding.searchBackButton.setOnClickListener { closePage() }
        binding.clearSearchButton.setOnClickListener {
            binding.searchInput.text?.clear()
            binding.searchInput.requestFocus()
        }
        binding.searchInput.doAfterTextChanged { editable ->
            val raw = editable?.toString().orEmpty()
            binding.clearSearchButton.isVisible = raw.isNotEmpty()
            query = raw.trim()
            filterJob?.cancel()
            if (query.isEmpty()) {
                songsAdapter?.setSearchQuery("")
                updateResultState()
            } else {
                val targetQuery = query
                filterJob = viewLifecycleOwner.lifecycleScope.launch {
                    delay(SEARCH_DEBOUNCE_MS)
                    songsAdapter?.setSearchQuery(targetQuery)
                    updateResultState()
                }
            }
        }
        binding.searchInput.setOnEditorActionListener { v, actionId, _ ->
            if (actionId != EditorInfo.IME_ACTION_SEARCH) return@setOnEditorActionListener false
            PmImeActions.hide(v, clearFocus = true)
            true
        }
    }

    private fun setupResults(activeSession: PlaylistSongSearchSession) {
        val adapter = PlaylistDetailContentAdapter(
            onSongClick = activeSession.onSongClick,
            isSongLiked = activeSession.isSongLiked,
            onLoveClick = { song ->
                activeSession.onLoveClick(song)
                songsAdapter?.notifySongChanged(song)
            },
            onMoreClick = activeSession.onMoreClick,
        ).also { songsAdapter = it }
        viewLifecycleOwner.observeSongListPlaybackState(musicController, adapter)

        binding.searchResultsRecyclerView.apply {
            layoutManager = LinearLayoutManager(requireContext())
            this.adapter = adapter
            itemAnimator = null
        }
        binding.playAllBar.btnPlayAllSticky.setOnClickListener {
            val list = adapter.currentSongs
            if (adapter.visibleSongCount > 0 && list.isNotEmpty()) {
                activeSession.onPlayAll(list)
            }
        }
        val initial = activeSession.songsFlow.value
        adapter.setStaticSongs(initial.songs, initial.emptyMessageRes)
        adapter.setSearchQuery(query.trim())
        updateResultState()
    }

    private fun observeSession(activeSession: PlaylistSongSearchSession) {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    activeSession.songsFlow.collect { snapshot ->
                        val adapter = songsAdapter ?: return@collect
                        adapter.setStaticSongs(snapshot.songs, snapshot.emptyMessageRes)
                        adapter.setSearchQuery(query.trim())
                        updateResultState()
                    }
                }
                launch {
                    activeSession.songChangedFlow.collect { song ->
                        songsAdapter?.notifySongChanged(song)
                    }
                }
                launch {
                    loveManager.loveListFlow.collect {
                        songsAdapter?.notifyDataSetChanged()
                    }
                }
            }
        }
    }

    private fun updateResultState() {
        val b = _binding ?: return
        val adapter = songsAdapter ?: return
        val hasQuery = query.trim().isNotEmpty()
        b.playAllBar.root.isVisible = hasQuery
        b.searchResultsRecyclerView.isVisible = hasQuery
        b.playAllBar.trackCountTextViewSticky.text = getString(
            R.string.playlist_track_count_compact,
            adapter.visibleSongCount,
        )
    }

    private fun applyInsets() {
        val sharedHost = secondaryHost
        if (sharedHost != null) {
            sharedBottomInset = sharedHost.secondaryBottomContentInsetFlow.value
            viewLifecycleOwner.lifecycleScope.launch {
                sharedHost.secondaryBottomContentInsetFlow.collect { inset ->
                    sharedBottomInset = inset
                    applyListBottomPadding()
                }
            }
        }
        imeBinding = binding.searchRoot.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.NONE,
            onSystemBarsChanged = { insets ->
                systemBottomInset = insets.bottom
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                applyListBottomPadding()
            },
        )
    }

    private fun applyListBottomPadding() {
        val b = _binding ?: return
        val miniHeight = resources.getDimensionPixelSize(R.dimen.home_mini_player_height)
        val miniBottomBase = resources.getDimensionPixelSize(R.dimen.home_mini_player_bottom_margin)
        val resolved = if (secondaryHost != null) {
            requireContext().resolveSecondaryListBottomPadding(
                sharedBottomInset,
                systemBottomInset + miniHeight + miniBottomBase,
            )
        } else {
            systemBottomInset + miniHeight + miniBottomBase
        }
        b.searchResultsRecyclerView.updatePadding(bottom = resolved)
    }

    private fun requestInitialSearchFocus() {
        val input = _binding?.searchInput ?: return
        if (!shouldRequestInitialFocus) return
        shouldRequestInitialFocus = false
        input.post {
            val host = activity ?: return@post
            if (_binding?.searchInput !== input || host.isFinishing || host.isDestroyed) return@post
            if (secondaryHost == null || isSecondaryForeground) {
                PmImeActions.show(input, requestFocus = true)
            }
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

    override fun onDestroyView() {
        filterJob?.cancel()
        filterJob = null
        imeBinding?.dispose()
        imeBinding = null
        binding.searchResultsRecyclerView.adapter = null
        songsAdapter = null
        session = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "playlist_song_search"
        private const val ARG_SESSION_TOKEN = "session_token"
        private const val STATE_QUERY = "query"
        private const val SEARCH_DEBOUNCE_MS = 80L

        fun newInstance(token: String): PlaylistSongSearchFragment =
            PlaylistSongSearchFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_SESSION_TOKEN, token)
                }
            }
    }
}
