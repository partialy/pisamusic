package cn.partialy.pm.ui.home.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.constraintlayout.widget.ConstraintLayout
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.FeedbackFragment
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityHomePlaylistListBinding
import cn.partialy.pm.ui.home.adapters.HomePlaylistGridAdapter
import cn.partialy.pm.ui.home.viewModels.HomePlaylistListViewModel
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HomePlaylistListFragment : Fragment(), PmSecondaryPageFragment {

    private var _binding: ActivityHomePlaylistListBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val viewModel: HomePlaylistListViewModel by viewModels()
    private lateinit var adapter: HomePlaylistGridAdapter
    private var categoryId: Int = 0
    private var categoryName: String = ""
    private var loadingState = false
    private var refreshingState = false
    private var itemsEmpty = true
    private var loadFailedState = false

    private var imeBinding: PmImeBindingHandle? = null
    private var sharedBottomInsetPx = 0
    private var systemBottomInsetPx = 0
    private var isSecondaryForeground = false
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityHomePlaylistListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        categoryId = arguments?.getInt(EXTRA_CATEGORY_ID, 0) ?: 0
        categoryName = arguments?.getString(EXTRA_CATEGORY_NAME).orEmpty()
            .ifBlank { getString(R.string.playlist_default_title) }

        setupInsets()
        setupHeader()
        setupList()
        setupErrorView()
        observe()
        viewModel.init(categoryId)
        observeSharedBottomInset()
    }

    override fun onResume() {
        super.onResume()
        if (isSecondaryForeground) applySystemBarAppearance()
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        imeBinding?.dispose()
        imeBinding = null
        binding.playlistRecyclerView.clearOnScrollListeners()
        binding.playlistRecyclerView.adapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun setupInsets() {
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.OBSERVE_ONLY,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.NONE,
            onSystemBarsChanged = { insets ->
                binding.statusBarSpacer.updateLayoutParams { height = insets.top }
                systemBottomInsetPx = insets.bottom
                applyBottomInset()
            },
        )
    }

    private fun applyBottomInset() {
        val contentBottom = maxOf(systemBottomInsetPx + dp(20), sharedBottomInsetPx)
        binding.playlistRecyclerView.updatePadding(bottom = contentBottom)
        binding.backToTopFab.updateLayoutParams<ConstraintLayout.LayoutParams> {
            bottomMargin = contentBottom
        }
        binding.loadMoreProgressBar.updateLayoutParams<ConstraintLayout.LayoutParams> {
            bottomMargin = maxOf(systemBottomInsetPx + dp(8), sharedBottomInsetPx)
        }
    }

    private fun setupHeader() {
        binding.titleTextView.text = categoryName
        binding.backButton.setOnClickListener { closePage() }
        binding.searchButton.setOnClickListener { SearchActivity.start(requireActivity()) }
        binding.swipeRefreshLayout.setOnRefreshListener { viewModel.refresh() }
    }

    private fun setupList() {
        adapter = HomePlaylistGridAdapter { item ->
            PlaylistDetailActivity.start(
                context = requireActivity(),
                playlistId = item.id,
                title = item.name,
                coverUrl = item.coverUrl,
                playCountLabel = item.playCountLabel,
                publicOnly = true,
            )
        }
        binding.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(requireContext(), 3)
            layoutManager = gridLm
            adapter = this@HomePlaylistListFragment.adapter
            cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics.attachAdaptiveGrid(
                recyclerView = this,
                layoutManager = gridLm,
                portraitSpan = 3,
                minCardWidthDp = 152,
            )
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    super.onScrolled(recyclerView, dx, dy)
                    val lm = recyclerView.layoutManager as? GridLayoutManager ?: return
                    val total = lm.itemCount
                    val last = lm.findLastVisibleItemPosition()
                    if (total > 0 && last >= total - 6) viewModel.loadMore()
                    binding.backToTopFab.isVisible = lm.findFirstVisibleItemPosition() > 8
                }
            })
        }
        binding.backToTopFab.setOnClickListener {
            binding.playlistRecyclerView.smoothScrollToPosition(0)
        }
    }

    private fun setupErrorView() {
        binding.errorView.setActions(
            onRetry = { viewModel.refresh() },
            secondaryLabel = R.string.drawer_feedback,
            onSecondary = { FeedbackFragment.start(requireActivity()) },
        )
    }

    private fun observe() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.playlists.collectLatest {
                itemsEmpty = it.isEmpty()
                val ready = it.isNotEmpty() || (!loadingState && !refreshingState && loadFailedState)
                enterTransitionDeferrer.runOrDeferLatest(
                    key = "playlists",
                    fragment = this@HomePlaylistListFragment,
                    host = secondaryHost,
                    markReady = ready,
                ) {
                    if (_binding == null) return@runOrDeferLatest
                    adapter.submitList(it)
                    renderState()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoading.collectLatest { loading ->
                loadingState = loading
                binding.progressBar.isVisible = loading
                val ready = !loading && (!itemsEmpty || loadFailedState)
                enterTransitionDeferrer.runOrDeferLatest(
                    key = "state",
                    fragment = this@HomePlaylistListFragment,
                    host = secondaryHost,
                    markReady = ready,
                ) {
                    if (_binding != null) renderState()
                }
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isRefreshing.collectLatest { refreshing ->
                refreshingState = refreshing
                binding.swipeRefreshLayout.isRefreshing = refreshing
                renderState()
                if (refreshing) binding.playlistRecyclerView.scrollToPosition(0)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.isLoadingMore.collectLatest { loadingMore ->
                binding.loadMoreProgressBar.isVisible = loadingMore
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.loadFailed.collectLatest { failed ->
                loadFailedState = failed
                renderState()
            }
        }
    }

    private fun renderState() {
        val busy = loadingState || refreshingState
        val fatalError = !busy && loadFailedState && itemsEmpty
        binding.emptyView.isVisible = !busy && !loadFailedState && itemsEmpty
        binding.swipeRefreshLayout.isVisible = !fatalError
        if (fatalError) {
            binding.errorView.showFailure(pmPageFailureKind(requireContext(), viewModel.loadError))
        } else {
            binding.errorView.isVisible = false
        }
    }

    private fun dp(v: Int): Int = (resources.displayMetrics.density * v).toInt()

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (_binding == null) return
        if (isForeground) {
            applySystemBarAppearance()
        }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val view = _binding?.root ?: return
        val host = activity as? BaseActivity ?: return
        if (host.isEmbeddedPlayerOpen()) return
        val night = (resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(host.window, view).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    private fun observeSharedBottomInset() {
        val host = secondaryHost ?: return
        sharedBottomInsetPx = host.secondaryBottomContentInsetFlow.value
        applyBottomInset()
        viewLifecycleOwner.lifecycleScope.launch {
            host.secondaryBottomContentInsetFlow.collect { inset ->
                sharedBottomInsetPx = inset
                applyBottomInset()
            }
        }
    }

    companion object {
        private const val EXTRA_CATEGORY_ID = "category_id"
        private const val EXTRA_CATEGORY_NAME = "category_name"

        const val ROUTE_TAG = "home_playlist_list"

        fun newArguments(categoryId: Int, categoryName: String): Bundle = Bundle().apply {
            putInt(EXTRA_CATEGORY_ID, categoryId)
            putString(EXTRA_CATEGORY_NAME, categoryName)
        }
    }
}
