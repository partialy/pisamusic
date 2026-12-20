package cn.partialy.pm.activity.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.viewModels
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.FeedbackActivity
import cn.partialy.pm.activity.PlaylistDetailActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityHomePlaylistListBinding
import cn.partialy.pm.ui.home.adapters.HomePlaylistGridAdapter
import cn.partialy.pm.ui.home.viewModels.HomePlaylistListViewModel
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.widget.pmPageFailureKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HomePlaylistListActivity : BaseActivity() {

    private lateinit var binding: ActivityHomePlaylistListBinding
    private val viewModel: HomePlaylistListViewModel by viewModels()
    private lateinit var adapter: HomePlaylistGridAdapter
    private var categoryId: Int = 0
    private var categoryName: String = ""
    private var loadingState = false
    private var refreshingState = false
    private var itemsEmpty = true
    private var loadFailedState = false

    override fun onCreate(savedInstanceState: Bundle?) {
        binding = ActivityHomePlaylistListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        super.onCreate(savedInstanceState)

        categoryId = intent.getIntExtra(EXTRA_CATEGORY_ID, 0)
        categoryName = intent.getStringExtra(EXTRA_CATEGORY_NAME).orEmpty()
            .ifBlank { getString(R.string.playlist_default_title) }

        enableEdgeToEdgeSystemBars(lightStatusBarIcons = true, lightNavigationBarIcons = true)
        setupInsets()
        setupHeader()
        setupList()
        setupErrorView()
        observe()
        viewModel.init(categoryId)
    }

    private fun setupInsets() {
        binding.root.applySystemBarsInsets { insets ->
            binding.statusBarSpacer.updateLayoutParams { height = insets.top }
            binding.playlistRecyclerView.updatePadding(bottom = insets.bottom + dp(20))
            binding.backToTopFab.updateLayoutParams<androidx.constraintlayout.widget.ConstraintLayout.LayoutParams> {
                bottomMargin = insets.bottom + dp(20)
            }
        }
    }

    private fun setupHeader() {
        binding.titleTextView.text = categoryName
        binding.backButton.setOnClickListener { finish() }
        binding.searchButton.setOnClickListener { SearchActivity.start(this) }
        binding.swipeRefreshLayout.setOnRefreshListener { viewModel.refresh() }
    }

    private fun setupList() {
        adapter = HomePlaylistGridAdapter { item ->
            PlaylistDetailActivity.start(
                context = this,
                playlistId = item.id,
                title = item.name,
                coverUrl = item.coverUrl,
                playCountLabel = item.playCountLabel,
                publicOnly = true,
            )
        }
        binding.playlistRecyclerView.apply {
            val gridLm = GridLayoutManager(this@HomePlaylistListActivity, 3)
            layoutManager = gridLm
            adapter = this@HomePlaylistListActivity.adapter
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
            onSecondary = { FeedbackActivity.start(this) },
        )
    }

    private fun observe() {
        lifecycleScope.launch {
            viewModel.playlists.collectLatest {
                itemsEmpty = it.isEmpty()
                adapter.submitList(it)
                renderState()
            }
        }
        lifecycleScope.launch {
            viewModel.isLoading.collectLatest { loading ->
                loadingState = loading
                binding.progressBar.isVisible = loading
                renderState()
            }
        }
        lifecycleScope.launch {
            viewModel.isRefreshing.collectLatest { refreshing ->
                refreshingState = refreshing
                binding.swipeRefreshLayout.isRefreshing = refreshing
                renderState()
                if (refreshing) binding.playlistRecyclerView.scrollToPosition(0)
            }
        }
        lifecycleScope.launch {
            viewModel.isLoadingMore.collectLatest { loadingMore ->
                binding.loadMoreProgressBar.isVisible = loadingMore
            }
        }
        lifecycleScope.launch {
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
            binding.errorView.showFailure(pmPageFailureKind(this, viewModel.loadError))
        } else {
            binding.errorView.isVisible = false
        }
    }

    override fun finish() {
        super.finish()
        AppActivityTransitions.applyBack(this)
    }

    private fun dp(v: Int): Int = (resources.displayMetrics.density * v).toInt()

    companion object {
        private const val EXTRA_CATEGORY_ID = "category_id"
        private const val EXTRA_CATEGORY_NAME = "category_name"

        fun start(context: Context, categoryId: Int, categoryName: String) {
            val intent = Intent(context, HomePlaylistListActivity::class.java).apply {
                putExtra(EXTRA_CATEGORY_ID, categoryId)
                putExtra(EXTRA_CATEGORY_NAME, categoryName)
            }
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }
}
