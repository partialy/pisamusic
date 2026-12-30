package cn.partialy.pm.ui.search

import android.content.res.Configuration
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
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
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * 主宿主二级栈中的歌单与三方红心内搜索。
 * 直接接入 HyperOS 物理弹簧转场、共享 Mini 播放器与主搜索页同款氛围渐变样式。
 */
@AndroidEntryPoint
class PlaylistSongSearchFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: FragmentPlaylistSongSearchBinding? = null
    private val binding get() = checkNotNull(_binding)

    private val hostActivity get() = requireActivity() as BaseDownloadActivity
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private var results: PlaylistSongSearchResults? = null
    private var imeBinding: PmImeBindingHandle? = null
    private val isSecondaryForeground = MutableStateFlow(false)
    private var shouldRequestInitialFocus = true
    private var systemBottomInset = 0
    private var sharedBottomInset = 0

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
        val ownerTag = arguments?.getString(ARG_OWNER_TAG)
        val owner = ownerTag?.let(parentFragmentManager::findFragmentByTag) as? PlaylistSongSearchOwnerFragment
        if (owner == null) {
            view.post { if (this.view === view) closePage() }
            return
        }
        shouldRequestInitialFocus = savedInstanceState == null
        binding.root.setOnClickListener { }
        val content = binding.searchContent
        content.searchInput.hint = arguments?.getCharSequence(ARG_HINT)
        val searchResults = PlaylistSongSearchResults(
            binding = content,
            activity = hostActivity,
            lifecycleOwner = viewLifecycleOwner,
            currentSource = { owner.playlistSongSearchSource.value },
            initialQuery = savedInstanceState?.getString(STATE_QUERY).orEmpty(),
            onClose = ::closePage,
        ).also { results = it }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(owner.playlistSongSearchSource, isSecondaryForeground) { source, foreground ->
                    source.takeIf { foreground }
                }.collectLatest { source ->
                    if (source != null) searchResults.collect(source)
                }
            }
        }
        applyInsets()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(STATE_QUERY, _binding?.searchContent?.searchInput?.text?.toString().orEmpty())
    }

    override fun onResume() {
        super.onResume()
        _binding?.searchContent?.searchResultsRecyclerView?.applyAppearanceFromPrefs()
        if (isSecondaryForeground.value) applySystemBarAppearance()
    }

    override fun onSecondaryBackPressed(): Boolean {
        val input = _binding?.searchContent?.searchInput ?: return false
        if (!input.hasFocus() || imeBinding?.currentState?.imeVisible != true) return false
        PmImeActions.hide(input, clearFocus = true)
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground.value = isForeground
        if (isForeground) {
            applySystemBarAppearance()
            requestInitialSearchFocus()
        } else {
            _binding?.searchContent?.searchInput?.takeIf { it.hasFocus() }?.let { PmImeActions.hide(it, clearFocus = true) }
        }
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
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.NONE,
            onSystemBarsChanged = { insets ->
                systemBottomInset = insets.bottom
                binding.searchContent.statusBarSpacer.updateLayoutParams { height = insets.top }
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
        b.searchContent.searchResultsRecyclerView.updatePadding(bottom = resolved)
    }

    private fun requestInitialSearchFocus() {
        val input = _binding?.searchContent?.searchInput ?: return
        if (!shouldRequestInitialFocus) return
        shouldRequestInitialFocus = false
        input.post {
            val host = activity ?: return@post
            if (_binding?.searchContent?.searchInput !== input || host.isFinishing || host.isDestroyed) return@post
            if (secondaryHost == null || isSecondaryForeground.value) {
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
        PmImeActions.hide(_binding?.searchContent?.searchInput, clearFocus = true)
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    override fun onDestroyView() {
        imeBinding?.dispose()
        imeBinding = null
        results?.detach()
        results = null
        _binding = null
        super.onDestroyView()
    }

    companion object {
        const val ROUTE_TAG = "playlist_song_search"
        private const val ARG_OWNER_TAG = "owner_tag"
        private const val ARG_HINT = "hint"
        private const val STATE_QUERY = "query"

        fun newInstance(ownerTag: String, hint: CharSequence): PlaylistSongSearchFragment =
            PlaylistSongSearchFragment().apply {
                arguments = Bundle().apply {
                    putString(ARG_OWNER_TAG, ownerTag)
                    putCharSequence(ARG_HINT, hint)
                }
            }
    }
}
