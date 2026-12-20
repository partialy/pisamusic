package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.View
import android.widget.ImageButton
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityFeedbackHistoryBinding
import cn.partialy.pm.databinding.ActivityFeedbackHistoryRefreshedBinding
import cn.partialy.pm.feedback.FeedbackFormatters
import cn.partialy.pm.feedback.FeedbackFormRepository
import cn.partialy.pm.feedback.FeedbackHistoryItemDto
import cn.partialy.pm.feedback.FeedbackHistoryRepository
import cn.partialy.pm.feedback.FeedbackUnreadStore
import cn.partialy.pm.ui.feedback.FeedbackDetailBottomSheet
import cn.partialy.pm.ui.feedback.FeedbackHistoryAdapter
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmSegmentedControl
import cn.partialy.pm.ui.widget.PmStateIllustrationView
import cn.partialy.pm.ui.widget.PmTopFadingRecyclerView
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.SettingsPrefs
import com.google.android.material.bottomsheet.BottomSheetDialog
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class FeedbackHistoryActivity : BaseActivity() {

    private lateinit var layoutMode: SettingsPrefs.LayoutMode
    private lateinit var rootView: View
    private lateinit var statusBarSpacer: View
    private lateinit var backButton: ImageButton
    private lateinit var retryButton: View
    private lateinit var recyclerView: RecyclerView
    private var fadingRecyclerView: PmTopFadingRecyclerView? = null
    private var statusSegment: PmSegmentedControl? = null
    private var countTextView: TextView? = null
    private var emptyTitleView: TextView? = null
    private lateinit var loadingContainer: View
    private lateinit var emptyContainer: View
    private lateinit var errorContainer: View
    private lateinit var errorText: TextView
    private lateinit var failureIllustration: PmStateIllustrationView

    @Inject
    lateinit var repository: FeedbackHistoryRepository

    @Inject
    lateinit var formRepository: FeedbackFormRepository

    private lateinit var adapter: FeedbackHistoryAdapter
    private val items = mutableListOf<FeedbackHistoryItemDto>()
    private var selectedStatusFilter: String = FILTER_ALL
    private var nextOffset: Int = 0
    private var hasMore: Boolean = true
    private var isLoading: Boolean = false
    private var detailSheet: BottomSheetDialog? = null
    private var detailId: String? = null
    private var historyGeneration = -1L

    /** 未登录先跳登录，取消则直接关闭记录页 */
    private val loginLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (repository.isLoggedIn()) {
                loadFirstPage()
            } else {
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        layoutMode = SettingsPrefs.getLayoutMode(this)
        if (layoutMode == SettingsPrefs.LayoutMode.Refreshed) {
            val rb = ActivityFeedbackHistoryRefreshedBinding.inflate(layoutInflater)
            setDrawerContentView(rb.root, savedInstanceState)
            rootView = rb.feedbackHistoryRoot
            statusBarSpacer = rb.feedbackHistoryStatusBarSpacer
            backButton = rb.feedbackHistoryBackButton
            retryButton = rb.feedbackHistoryRetryButton
            recyclerView = rb.feedbackHistoryRecyclerView
            fadingRecyclerView = rb.feedbackHistoryRecyclerView
            statusSegment = rb.feedbackStatusSegment
            countTextView = rb.feedbackHistoryCountText
            emptyTitleView = rb.feedbackHistoryEmptyTitle
            loadingContainer = rb.feedbackHistoryLoadingContainer
            emptyContainer = rb.feedbackHistoryEmptyContainer
            errorContainer = rb.feedbackHistoryErrorContainer
            errorText = rb.feedbackHistoryErrorText
            failureIllustration = rb.feedbackHistoryFailureIllustration
        } else {
            val cb = ActivityFeedbackHistoryBinding.inflate(layoutInflater)
            setDrawerContentView(cb.root, savedInstanceState)
            rootView = cb.feedbackHistoryRoot
            statusBarSpacer = cb.feedbackHistoryStatusBarSpacer
            backButton = cb.feedbackHistoryBackButton
            retryButton = cb.feedbackHistoryRetryButton
            recyclerView = cb.feedbackHistoryRecyclerView
            loadingContainer = cb.feedbackHistoryLoadingContainer
            emptyContainer = cb.feedbackHistoryEmptyContainer
            errorContainer = cb.feedbackHistoryErrorContainer
            errorText = cb.feedbackHistoryErrorText
            failureIllustration = cb.feedbackHistoryFailureIllustration
        }
        super.onCreate(savedInstanceState)

        val isNight =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(
            lightStatusBarIcons = !isNight,
            lightNavigationBarIcons = !isNight,
        )
        ViewCompat.setOnApplyWindowInsetsListener(rootView) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val lp = statusBarSpacer.layoutParams
            lp.height = bars.top
            statusBarSpacer.layoutParams = lp
            recyclerView.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(rootView)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = finish()
            },
        )

        backButton.setOnClickListener { finish() }
        retryButton.setOnClickListener { loadFirstPage() }

        setupStatusSegment()
        setupRecyclerView()
        if (repository.isLoggedIn()) {
            loadFirstPage()
        } else {
            PmMessage.info(this, getString(R.string.feedback_login_required_history))
            loginLauncher.launch(Intent(this, LoginActivity::class.java))
        }
        lifecycleScope.launch {
            FeedbackUnreadStore.confirmed.collect {
                if (historyGeneration != repository.accountGeneration()) {
                    if (historyGeneration >= 0) finish()
                    return@collect
                }
                for (index in items.indices) items[index] = FeedbackUnreadStore.applyConfirmed(items[index])
                if (!isLoading && items.isNotEmpty()) {
                    renderFilteredList()
                }
                val current = items.find { it.id == detailId }
                if (current?.replyRead == true) {
                    detailSheet?.findViewById<View>(R.id.detailReplyUnreadTag)?.visibility = View.GONE
                }
            }
        }
        refreshFormConfig()
    }

    override fun onResume() {
        super.onResume()
        if (historyGeneration >= 0 && historyGeneration != repository.accountGeneration()) {
            finish()
            return
        }
        if (::layoutMode.isInitialized && layoutMode != SettingsPrefs.getLayoutMode(this)) {
            recreate()
            return
        }
        fadingRecyclerView?.applyAppearanceFromPrefs()
    }

    override fun onDestroy() {
        detailSheet?.dismiss()
        detailSheet = null
        super.onDestroy()
    }

    private fun setupStatusSegment() {
        val seg = statusSegment ?: return
        seg.setStyle(PmSegmentStyle.Standard)
        seg.onItemSelected = { item ->
            if (selectedStatusFilter != item.id) {
                selectedStatusFilter = item.id
                renderFilteredList()
            }
        }
        updateSegmentItems(animate = false)
    }

    private fun updateSegmentItems(animate: Boolean) {
        val seg = statusSegment ?: return
        val total = items.size
        val pendingCount = items.count {
            it.status != FeedbackFormatters.STATUS_REPLIED && it.status != FeedbackFormatters.STATUS_PROCESSED
        }
        val repliedCount = items.count { it.status == FeedbackFormatters.STATUS_REPLIED }
        val processedCount = items.count { it.status == FeedbackFormatters.STATUS_PROCESSED }
        seg.submitItems(
            listOf(
                PmSegmentItem(FILTER_ALL, formatSegLabel("全部", total)),
                PmSegmentItem(FeedbackFormatters.STATUS_PENDING, formatSegLabel(getString(R.string.feedback_status_pending), pendingCount)),
                PmSegmentItem(FeedbackFormatters.STATUS_REPLIED, formatSegLabel(getString(R.string.feedback_status_replied), repliedCount)),
                PmSegmentItem(FeedbackFormatters.STATUS_PROCESSED, formatSegLabel(getString(R.string.feedback_status_processed), processedCount)),
            ),
            selectedStatusFilter,
            animate = animate,
        )
    }

    private fun formatSegLabel(base: String, count: Int): String =
        if (count > 0) "$base $count" else base

    private fun setupRecyclerView() {
        adapter = FeedbackHistoryAdapter(
            resolveImageUrl = { repository.resolveImageUrl(it) },
            typeOptions = { formRepository.current().types },
            onItemClick = { item ->
                if (historyGeneration != repository.accountGeneration()) return@FeedbackHistoryAdapter
                detailSheet?.dismiss()
                detailId = item.id
                detailSheet = FeedbackDetailBottomSheet.show(
                    activity = this,
                    item = item,
                    resolveImageUrl = { repository.resolveImageUrl(it) },
                    typeOptions = formRepository.current().types,
                )
                if (detailSheet?.isShowing == true && item.status == FeedbackFormatters.STATUS_REPLIED && !item.replyRead) {
                    val task = repository.markReplyRead(item, historyGeneration)
                    lifecycleScope.launch {
                        if (!task.await() && historyGeneration == repository.accountGeneration()) {
                            PmMessage.error(this@FeedbackHistoryActivity, "回复已读同步失败，请重新打开记录重试")
                        }
                    }
                }
            },
            refreshed = layoutMode == SettingsPrefs.LayoutMode.Refreshed,
        )
        val layoutManager = LinearLayoutManager(this)
        recyclerView.layoutManager = layoutManager
        recyclerView.adapter = adapter
        fadingRecyclerView?.applyAppearanceFromPrefs()
        recyclerView.addOnScrollListener(
            object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    if (dy <= 0) return
                    if (isLoading || !hasMore) return
                    val lastVisible = layoutManager.findLastVisibleItemPosition()
                    val count = adapter.itemCount
                    if (count > 0 && lastVisible >= count - 4) {
                        loadNextPage()
                    }
                }
            },
        )
    }

    private fun filteredItems(): List<FeedbackHistoryItemDto> {
        if (layoutMode != SettingsPrefs.LayoutMode.Refreshed || selectedStatusFilter == FILTER_ALL) {
            return items
        }
        return when (selectedStatusFilter) {
            FeedbackFormatters.STATUS_REPLIED -> items.filter { it.status == FeedbackFormatters.STATUS_REPLIED }
            FeedbackFormatters.STATUS_PROCESSED -> items.filter { it.status == FeedbackFormatters.STATUS_PROCESSED }
            else -> items.filter {
                it.status != FeedbackFormatters.STATUS_REPLIED && it.status != FeedbackFormatters.STATUS_PROCESSED
            }
        }
    }

    private fun renderFilteredList() {
        updateSegmentItems(animate = false)
        val filtered = filteredItems()
        countTextView?.text = "共 ${filtered.size} 条"
        if (filtered.isEmpty()) {
            emptyTitleView?.text = when (selectedStatusFilter) {
                FeedbackFormatters.STATUS_PENDING -> "暂无未处理反馈"
                FeedbackFormatters.STATUS_REPLIED -> "暂无已回复反馈"
                FeedbackFormatters.STATUS_PROCESSED -> "暂无已处理反馈"
                else -> getString(R.string.feedback_history_empty)
            }
            showEmptyState()
        } else {
            showListState()
            adapter.submitItems(
                filtered,
                if (hasMore) FeedbackHistoryAdapter.FooterState.LOADING
                else FeedbackHistoryAdapter.FooterState.NO_MORE,
            )
        }
    }

    private fun loadFirstPage() {
        if (isLoading) return
        isLoading = true
        historyGeneration = repository.accountGeneration()
        nextOffset = 0
        hasMore = true
        showLoadingState()

        lifecycleScope.launch {
            try {
                val page = repository.fetchHistory(offset = 0, limit = PAGE_LIMIT)
                if (historyGeneration != repository.accountGeneration()) {
                    finish()
                    return@launch
                }
                items.clear()
                items.addAll(page.list.orEmpty().map(FeedbackUnreadStore::applyConfirmed))
                nextOffset = page.offset + page.list.orEmpty().size
                hasMore = page.hasMore
                isLoading = false
                repository.refreshUnread(historyGeneration)
                renderFilteredList()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                isLoading = false
                showErrorState(e)
            }
        }
    }

    private fun refreshFormConfig() {
        lifecycleScope.launch {
            formRepository.refresh()
            if (!isFinishing && !isDestroyed) {
                adapter.notifyDataSetChanged()
            }
        }
    }

    private fun loadNextPage() {
        if (isLoading || !hasMore) return
        isLoading = true
        adapter.setFooterState(FeedbackHistoryAdapter.FooterState.LOADING)

        lifecycleScope.launch {
            try {
                val page = repository.fetchHistory(offset = nextOffset, limit = PAGE_LIMIT)
                if (historyGeneration != repository.accountGeneration()) {
                    finish()
                    return@launch
                }
                items.addAll(page.list.orEmpty().map(FeedbackUnreadStore::applyConfirmed))
                nextOffset = page.offset + page.list.orEmpty().size
                hasMore = page.hasMore
                isLoading = false
                renderFilteredList()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                isLoading = false
                adapter.setFooterState(FeedbackHistoryAdapter.FooterState.HIDDEN)
                PmMessage.error(
                    this@FeedbackHistoryActivity,
                    e.message?.takeIf { it.isNotBlank() }
                        ?: getString(R.string.feedback_history_load_failed),
                )
            }
        }
    }

    private fun showLoadingState() {
        loadingContainer.visibility = View.VISIBLE
        recyclerView.visibility = View.GONE
        emptyContainer.visibility = View.GONE
        errorContainer.visibility = View.GONE
    }

    private fun showListState() {
        loadingContainer.visibility = View.GONE
        recyclerView.visibility = View.VISIBLE
        emptyContainer.visibility = View.GONE
        errorContainer.visibility = View.GONE
    }

    private fun showEmptyState() {
        loadingContainer.visibility = View.GONE
        recyclerView.visibility = View.GONE
        emptyContainer.visibility = View.VISIBLE
        errorContainer.visibility = View.GONE
    }

    private fun showErrorState(error: Throwable) {
        val message = error.message
        failureIllustration.stateKind = pmPageFailureKind(this, error)
        loadingContainer.visibility = View.GONE
        recyclerView.visibility = View.GONE
        emptyContainer.visibility = View.GONE
        errorContainer.visibility = View.VISIBLE
        errorText.text =
            message?.takeIf { it.isNotBlank() } ?: getString(R.string.feedback_history_load_failed)
    }

    companion object {
        private const val PAGE_LIMIT = 20
        private const val FILTER_ALL = "all"

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, FeedbackHistoryActivity::class.java),
            )
        }
    }
}
