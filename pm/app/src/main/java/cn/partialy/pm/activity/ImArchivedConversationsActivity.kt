package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityImArchivedConversationsBinding
import cn.partialy.pm.im.ImApiException
import cn.partialy.pm.im.ImConversationDto
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.ui.im.ImConversationAdapter
import cn.partialy.pm.ui.im.ImConversationListItem
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmStateKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

/**
 * 历史归档会话列表页（范式一：淡蓝白顶底 + 滚动磨砂 16dp 羽化、无 MiniPlayer）。
 * 展示换绑作者后留存的历史只读会话，点击以只读模式进入聊天详情页。
 */
@AndroidEntryPoint
class ImArchivedConversationsActivity : BaseActivity() {

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    private lateinit var binding: ActivityImArchivedConversationsBinding
    private lateinit var adapter: ImConversationAdapter

    private var statusBarTopPx = 0
    private var navBottomPx = 0
    private var scrolledPx = 0

    private var archivedItems: List<ImConversationDto> = emptyList()
    private var hasMore = false
    private var loading = false

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityImArchivedConversationsBinding.inflate(layoutInflater)
        setDrawerContentView(binding.root, savedInstanceState)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsetsAndGlass()
        setupList()
        binding.backButton.setOnClickListener { finish() }

        loadFirstPage(showSpinner = true)
    }

    override fun onStart() {
        super.onStart()
        imSessionCoordinator.enterImModule()
    }

    override fun onResume() {
        super.onResume()
        if (::binding.isInitialized) {
            binding.headerGlassView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = true)
            if (archivedItems.isNotEmpty()) {
                loadFirstPage(showSpinner = false)
            }
        }
    }

    override fun onStop() {
        imSessionCoordinator.leaveImModule()
        super.onStop()
    }

    override fun onDestroy() {
        if (::binding.isInitialized) {
            binding.headerGlassView.bindBackdropSource(null)
        }
        super.onDestroy()
    }

    private fun setupInsetsAndGlass() {
        binding.imArchivedRoot.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            navBottomPx = insets.bottom
            binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            syncContentPadding()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = true)
        }
        binding.topChrome.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncContentPadding()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = false)
        }
    }

    private fun syncContentPadding() {
        val topPad = binding.topChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(52))
        val bottomPad = navBottomPx + dp(20)
        if (binding.imArchivedRecycler.paddingTop != topPad ||
            binding.imArchivedRecycler.paddingBottom != bottomPad
        ) {
            binding.imArchivedRecycler.updatePadding(top = topPad, bottom = bottomPad)
            binding.imArchivedSwipeRefresh.setProgressViewOffset(false, topPad, topPad + dp(48))
        }
    }

    private fun updateGlassBounds() {
        val solidHeight = binding.topChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(52))
        val featherPx = ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        val totalHeight = solidHeight + featherPx
        binding.headerGlassView.activeSolidHeightPx = solidHeight.toFloat()
        if (binding.headerGlassView.layoutParams.height != totalHeight) {
            binding.headerGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass(notifyBackdrop: Boolean) {
        val startPx = dp(4).toFloat()
        val rangePx = dp(32).toFloat()
        val progress = ((scrolledPx - startPx) / rangePx).coerceIn(0f, 1f)
        binding.headerGlassView.glassProgress = progress
        if (notifyBackdrop) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun setupList() {
        adapter = ImConversationAdapter(
            onConversationClick = { conv -> ImChatActivity.start(this, conv.copy(archived = true)) },
            onArchiveEntryClick = {},
        )
        val lm = LinearLayoutManager(this)
        binding.imArchivedRecycler.apply {
            layoutManager = lm
            adapter = this@ImArchivedConversationsActivity.adapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    scrolledPx = (scrolledPx + dy).coerceAtLeast(0)
                    if (!recyclerView.canScrollVertically(-1)) scrolledPx = 0
                    syncHeaderGlass(notifyBackdrop = true)
                    if (dy > 0 && hasMore && !loading) {
                        if (lm.findLastVisibleItemPosition() >= this@ImArchivedConversationsActivity.adapter.itemCount - 4) {
                            loadMore()
                        }
                    }
                }
            })
        }
        binding.imArchivedSwipeRefresh.setOnRefreshListener {
            loadFirstPage(showSpinner = false)
        }
    }

    private fun loadFirstPage(showSpinner: Boolean) {
        if (loading) return
        loading = true
        if (showSpinner && archivedItems.isEmpty()) {
            binding.imArchivedLoading.isVisible = true
            binding.imArchivedState.isVisible = false
            binding.imArchivedRecycler.isVisible = false
        }
        lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.refreshConversations(
                    offset = 0,
                    limit = PAGE_LIMIT,
                    archived = true,
                )
                archivedItems = page.list
                hasMore = page.hasMore
                render(errorMsg = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                val message = ex.message.takeIf { it.isNotBlank() } ?: getString(R.string.im_load_failed)
                if (archivedItems.isEmpty()) {
                    render(errorMsg = message)
                } else {
                    PmMessage.error(this@ImArchivedConversationsActivity, message)
                }
            } catch (_: Exception) {
                val message = getString(R.string.im_load_failed)
                if (archivedItems.isEmpty()) {
                    render(errorMsg = message)
                } else {
                    PmMessage.error(this@ImArchivedConversationsActivity, message)
                }
            } finally {
                loading = false
                binding.imArchivedLoading.isVisible = false
                binding.imArchivedSwipeRefresh.isRefreshing = false
            }
        }
    }

    private fun loadMore() {
        if (loading || !hasMore) return
        loading = true
        val offset = archivedItems.size
        lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.refreshConversations(
                    offset = offset,
                    limit = PAGE_LIMIT,
                    archived = true,
                )
                archivedItems = (archivedItems + page.list).distinctBy { it.stableKey }
                hasMore = page.hasMore
                render(errorMsg = null)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* ignore */
            } finally {
                loading = false
            }
        }
    }

    private fun render(errorMsg: String?) {
        if (archivedItems.isEmpty()) {
            binding.imArchivedRecycler.isVisible = false
            binding.imArchivedState.isVisible = true
            if (errorMsg != null) {
                binding.imArchivedIllustration.stateKind = PmStateKind.ERROR
                binding.imArchivedStateTitle.text = errorMsg
                binding.imArchivedStateDesc.text = ""
            } else {
                binding.imArchivedIllustration.stateKind = PmStateKind.LIST_EMPTY
                binding.imArchivedStateTitle.setText(R.string.im_archived_empty_title)
                binding.imArchivedStateDesc.setText(R.string.im_archived_empty_desc)
            }
            return
        }
        binding.imArchivedState.isVisible = false
        binding.imArchivedRecycler.isVisible = true
        val isAuthor = imSessionCoordinator.unreadState.value.isAuthorRole
        adapter.submitList(archivedItems.map { ImConversationListItem.Conversation(it, isAuthorViewer = isAuthor) })
    }

    companion object {
        private const val PAGE_LIMIT = 30

        fun start(context: Context) {
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, ImArchivedConversationsActivity::class.java),
            )
        }
    }
}
