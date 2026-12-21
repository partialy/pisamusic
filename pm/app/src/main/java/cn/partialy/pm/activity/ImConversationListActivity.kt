package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.inputmethod.EditorInfo
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.ImageViewCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivityImConversationsBinding
import cn.partialy.pm.im.ImApiException
import cn.partialy.pm.im.ImConnectionState
import cn.partialy.pm.im.ImConversationDto
import cn.partialy.pm.im.ImRealtimeUiEvent
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.ui.im.ImConversationAdapter
import cn.partialy.pm.ui.im.ImConversationListItem
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.applySystemBarsInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.PmSearchExpandController
import cn.partialy.pm.ui.widget.PmStateKind
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

/**
 * 联系作者 / 通用 IM 消息列表页：
 * - 范式一（顶部淡蓝白氛围渐变 + 滚动清透磨砂与底部 16dp 羽化、零多层卡片嵌套、无 MiniPlayer）；
 * - 普通用户视角：标题「联系作者」，官方置顶柔和淡蓝行，点击虚拟会话先 ensureAuthorConversation 再入聊天；
 * - 作者视角：标题「消息」，顶栏右侧放大镜触发展开 12dp 页内搜索框，实时呈现普通用户单向在线绿点；
 * - 列表底部无外框直铺「历史归档会话」入口（存在归档或归档未读时展示）；
 * - 成功打开列表后消除本次侧栏入口气泡，保留列表内各会话真实未读数。
 */
@AndroidEntryPoint
open class ImConversationListActivity : BaseActivity() {
    protected open val openAsDrawer = false

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    private lateinit var binding: ActivityImConversationsBinding
    private lateinit var adapter: ImConversationAdapter
    private lateinit var searchExpand: PmSearchExpandController

    private var statusBarTopPx = 0
    private var navBottomPx = 0
    private var scrolledPx = 0

    private var searchOpen = false
    private var searchKeyword = ""
    private var searchJob: Job? = null

    private var activeConversations: List<ImConversationDto> = emptyList()
    private var searchResults: List<ImConversationDto>? = null
    private var hasMoreActive = false
    private var isLoadingMore = false
    private var isInitialLoading = true
    private var loadErrorMessage: String? = null
    private var hasArchivedConversations = false
    private var openingVirtualConversation = false
    private var pendingAutoOpenAuthorChat = false

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AccountSessionStore.read(this).loggedIn) {
            PmMessage.warning(this, R.string.im_login_required)
            finish()
            return
        }
        pendingAutoOpenAuthorChat =
            savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTO_OPEN_AUTHOR_CHAT, false)

        binding = ActivityImConversationsBinding.inflate(layoutInflater)
        if (openAsDrawer) setDrawerContentView(binding.root, savedInstanceState) else setContentView(binding.root)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsetsAndHeaderGlass()
        setupRecycler()
        setupSearchAndClicks()
        observeState()

        // 成功打开消息列表：立即消除本次侧栏入口气泡（保留列表内真实未读数）
        imSessionCoordinator.markEntryBadgeDismissed()
        loadInitialData()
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
            refreshSilently()
        }
    }

    override fun onStop() {
        imSessionCoordinator.leaveImModule()
        super.onStop()
    }

    override fun onDestroy() {
        searchJob?.cancel()
        if (::searchExpand.isInitialized) searchExpand.dispose()
        if (::binding.isInitialized) {
            binding.headerGlassView.bindBackdropSource(null)
        }
        super.onDestroy()
    }

    private fun setupInsetsAndHeaderGlass() {
        binding.imConversationsRoot.applySystemBarsInsets { insets ->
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
        if (binding.imConversationRecycler.paddingTop != topPad ||
            binding.imConversationRecycler.paddingBottom != bottomPad
        ) {
            binding.imConversationRecycler.updatePadding(top = topPad, bottom = bottomPad)
            binding.imSwipeRefresh.setProgressViewOffset(false, topPad, topPad + dp(48))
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

    private fun setupRecycler() {
        adapter = ImConversationAdapter(
            onConversationClick = ::handleConversationClick,
            onArchiveEntryClick = { ImArchivedConversationsActivity.start(this) },
        )
        val lm = LinearLayoutManager(this)
        binding.imConversationRecycler.apply {
            layoutManager = lm
            adapter = this@ImConversationListActivity.adapter
            itemAnimator = null
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    scrolledPx = (scrolledPx + dy).coerceAtLeast(0)
                    if (!recyclerView.canScrollVertically(-1)) scrolledPx = 0
                    syncHeaderGlass(notifyBackdrop = true)

                    // 作者端分页加载更多
                    if (dy > 0 && hasMoreActive && !isLoadingMore && searchKeyword.isEmpty()) {
                        val lastVisible = lm.findLastVisibleItemPosition()
                        if (lastVisible >= this@ImConversationListActivity.adapter.itemCount - 4) {
                            loadMoreConversations()
                        }
                    }
                }
            })
        }

        binding.imSwipeRefresh.setOnRefreshListener {
            refreshManually()
        }
    }

    private fun setupSearchAndClicks() {
        binding.backButton.setOnClickListener {
            if (searchOpen) closeSearch() else finish()
        }

        searchExpand = PmSearchExpandController(binding.inlineSearchWrap)
        binding.btnInlineSearch.setOnClickListener {
            if (searchOpen) closeSearch() else openSearch()
        }
        binding.inlineSearchClear.setOnClickListener {
            binding.inlineSearchInput.text?.clear()
        }
        binding.inlineSearchInput.doAfterTextChanged { editable ->
            val next = editable?.toString()?.trim().orEmpty()
            binding.inlineSearchClear.isVisible = !editable.isNullOrEmpty()
            if (searchKeyword != next) {
                searchKeyword = next
                scheduleKeywordSearch(next)
            }
        }
        binding.inlineSearchInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH) {
                PmImeActions.hide(binding.inlineSearchInput)
                true
            } else {
                false
            }
        }
    }

    private fun openSearch() {
        searchOpen = true
        searchExpand.show(open = true, animate = true)
        updateSearchIconTint()
        binding.inlineSearchInput.requestFocus()
        PmImeActions.show(binding.inlineSearchInput)
    }

    private fun closeSearch() {
        searchOpen = false
        searchJob?.cancel()
        searchKeyword = ""
        searchResults = null
        binding.inlineSearchInput.setText("")
        PmImeActions.hide(binding.inlineSearchInput)
        searchExpand.show(open = false, animate = true)
        updateSearchIconTint()
        renderList()
    }

    private fun updateSearchIconTint() {
        val tintColor = if (searchOpen) {
            val tv = TypedValue()
            theme.resolveAttribute(android.R.attr.colorPrimary, tv, true)
            if (tv.resourceId != 0) ContextCompat.getColor(this, tv.resourceId) else tv.data
        } else {
            ContextCompat.getColor(this, R.color.im_text_secondary)
        }
        ImageViewCompat.setImageTintList(binding.btnInlineSearch, ColorStateList.valueOf(tintColor))
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    imSessionCoordinator.unreadState.collect { snap ->
                        val isAuthor = snap.isAuthorRole
                        binding.headerTitle.setText(
                            if (isAuthor) R.string.im_conversations_author_title
                            else R.string.im_conversations_title,
                        )
                        binding.btnInlineSearch.isVisible = isAuthor && snap.enabled
                        if (!isAuthor && searchOpen) {
                            closeSearch()
                        }
                        if (snap.archivedUnreadCount > 0) {
                            hasArchivedConversations = true
                        }
                        renderList()
                    }
                }
                launch {
                    imSessionCoordinator.connectionState.collect { connState ->
                        when (connState) {
                            ImConnectionState.CONNECTING -> {
                                binding.headerConnStatus.isVisible = true
                                binding.headerConnStatus.setText(R.string.im_status_connecting)
                            }
                            ImConnectionState.RECONNECTING -> {
                                binding.headerConnStatus.isVisible = true
                                binding.headerConnStatus.setText(R.string.im_status_reconnecting)
                            }
                            else -> {
                                binding.headerConnStatus.isVisible = false
                            }
                        }
                    }
                }
                launch {
                    imSessionCoordinator.conversations.collect { list ->
                        if (list.isNotEmpty() || !isInitialLoading) {
                            activeConversations = list
                            renderList()
                        }
                    }
                }
                launch {
                    imSessionCoordinator.events.collect { event ->
                        when (event) {
                            is ImRealtimeUiEvent.ConfigChanged -> {
                                if (event.epochChanged) {
                                    hasArchivedConversations = true
                                    refreshSilently()
                                } else {
                                    renderList()
                                }
                            }
                            is ImRealtimeUiEvent.Synced -> {
                                isInitialLoading = false
                                loadErrorMessage = null
                                renderList()
                            }
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    private fun loadInitialData() {
        isInitialLoading = activeConversations.isEmpty()
        loadErrorMessage = null
        renderList()
        lifecycleScope.launch {
            try {
                imSessionCoordinator.refreshConfig()
                val page = imSessionCoordinator.refreshConversations(offset = 0, limit = PAGE_LIMIT, archived = false)
                activeConversations = page.list
                hasMoreActive = page.hasMore
                loadErrorMessage = null
                probeArchivedEntry()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                loadErrorMessage = ex.message.takeIf { it.isNotBlank() } ?: getString(R.string.im_load_failed)
            } catch (_: Exception) {
                loadErrorMessage = getString(R.string.im_load_failed)
            } finally {
                isInitialLoading = false
                renderList()
                maybeAutoOpenAuthorChat()
            }
        }
    }

    private fun maybeAutoOpenAuthorChat() {
        if (!pendingAutoOpenAuthorChat) return
        pendingAutoOpenAuthorChat = false
        if (isFinishing || isDestroyed) return
        val snap = imSessionCoordinator.unreadState.value
        if (snap.isAuthorRole || !snap.enabled || !snap.hasValidAuthor) return
        val target = activeConversations.firstOrNull { !it.archived }
        if (target != null) {
            handleConversationClick(target)
            return
        }
        if (openingVirtualConversation) return
        openingVirtualConversation = true
        lifecycleScope.launch {
            try {
                val ensured = imSessionCoordinator.ensureAuthorConversation()
                if (!isFinishing && !isDestroyed) {
                    ImChatActivity.start(this@ImConversationListActivity, ensured.conversation)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                PmMessage.error(this@ImConversationListActivity, ex.message)
            } catch (_: Exception) {
                PmMessage.error(this@ImConversationListActivity, R.string.im_open_conversation_failed)
            } finally {
                openingVirtualConversation = false
            }
        }
    }

    private fun refreshManually() {
        lifecycleScope.launch {
            try {
                imSessionCoordinator.refreshConfig()
                imSessionCoordinator.refreshUnread()
                if (searchKeyword.isNotEmpty()) {
                    val page = imSessionCoordinator.refreshConversations(
                        offset = 0,
                        limit = PAGE_LIMIT,
                        archived = false,
                        keyword = searchKeyword,
                    )
                    searchResults = page.list
                } else {
                    val page = imSessionCoordinator.refreshConversations(offset = 0, limit = PAGE_LIMIT, archived = false)
                    activeConversations = page.list
                    hasMoreActive = page.hasMore
                }
                probeArchivedEntry()
                loadErrorMessage = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                PmMessage.error(
                    this@ImConversationListActivity,
                    ex.message.takeIf { it.isNotBlank() } ?: getString(R.string.im_load_failed),
                )
            } catch (_: Exception) {
                PmMessage.error(this@ImConversationListActivity, getString(R.string.im_load_failed))
            } finally {
                binding.imSwipeRefresh.isRefreshing = false
                isInitialLoading = false
                renderList()
            }
        }
    }

    private fun refreshSilently() {
        lifecycleScope.launch {
            runCatching {
                val page = imSessionCoordinator.refreshConversations(
                    offset = 0,
                    limit = PAGE_LIMIT,
                    archived = false,
                    keyword = searchKeyword.takeIf { it.isNotEmpty() },
                )
                if (searchKeyword.isNotEmpty()) {
                    searchResults = page.list
                } else {
                    activeConversations = page.list
                    hasMoreActive = page.hasMore
                }
                probeArchivedEntry()
                isInitialLoading = false
                loadErrorMessage = null
                renderList()
            }
        }
    }

    private fun loadMoreConversations() {
        if (isLoadingMore || !hasMoreActive) return
        isLoadingMore = true
        val offset = activeConversations.size
        lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.refreshConversations(
                    offset = offset,
                    limit = PAGE_LIMIT,
                    archived = false,
                )
                val merged = (activeConversations + page.list).distinctBy { it.stableKey }
                activeConversations = merged
                hasMoreActive = page.hasMore
                renderList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* 静默保留既有分页，下次滑动可再尝试 */
            } finally {
                isLoadingMore = false
            }
        }
    }

    private fun scheduleKeywordSearch(keyword: String) {
        searchJob?.cancel()
        if (keyword.isEmpty()) {
            searchResults = null
            renderList()
            return
        }
        searchJob = lifecycleScope.launch {
            delay(250L)
            try {
                val page = imSessionCoordinator.refreshConversations(
                    offset = 0,
                    limit = PAGE_LIMIT,
                    archived = false,
                    keyword = keyword,
                )
                if (searchKeyword == keyword) {
                    searchResults = page.list
                    renderList()
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* ignore */
            }
        }
    }

    private suspend fun probeArchivedEntry() {
        if (imSessionCoordinator.unreadState.value.archivedUnreadCount > 0) {
            hasArchivedConversations = true
            return
        }
        runCatching {
            val archivedPage = imSessionCoordinator.refreshConversations(
                offset = 0,
                limit = 1,
                archived = true,
            )
            hasArchivedConversations = archivedPage.total > 0 || archivedPage.list.isNotEmpty()
        }
    }

    private fun handleConversationClick(conv: ImConversationDto) {
        val realId = conv.id?.trim().orEmpty()
        if (realId.isNotEmpty() && !conv.isVirtual) {
            ImChatActivity.start(this, conv)
            return
        }
        // 普通用户首次点击虚拟官方会话：调用 ensureAuthorConversation 落库后再进入聊天详情
        if (openingVirtualConversation) return
        openingVirtualConversation = true
        lifecycleScope.launch {
            try {
                val ensured = imSessionCoordinator.ensureAuthorConversation()
                ImChatActivity.start(this@ImConversationListActivity, ensured.conversation)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                PmMessage.error(this@ImConversationListActivity, ex.message)
            } catch (_: Exception) {
                PmMessage.error(this@ImConversationListActivity, R.string.im_open_conversation_failed)
            } finally {
                openingVirtualConversation = false
            }
        }
    }

    private fun renderList() {
        if (!::binding.isInitialized) return
        val snap = imSessionCoordinator.unreadState.value
        val isAuthor = snap.isAuthorRole
        val showDisabled = snap.available && (!snap.enabled || !snap.hasValidAuthor)
        val sourceList = if (searchKeyword.isNotEmpty()) searchResults.orEmpty() else activeConversations
        val showArchiveFooter = searchKeyword.isEmpty() && (hasArchivedConversations || snap.archivedUnreadCount > 0)

        val rows = buildList {
            if (!showDisabled) {
                sourceList.forEach { conv ->
                    add(ImConversationListItem.Conversation(conv, isAuthorViewer = isAuthor))
                }
            }
            if (showArchiveFooter) {
                add(ImConversationListItem.ArchiveEntry(snap.archivedUnreadCount))
            }
        }

        val showLoading = isInitialLoading && rows.isEmpty()
        binding.imLoadingContainer.isVisible = showLoading

        if (showLoading) {
            binding.imStateContainer.isVisible = false
            binding.imConversationRecycler.isVisible = false
            return
        }

        if (rows.isEmpty()) {
            binding.imConversationRecycler.isVisible = false
            binding.imStateContainer.isVisible = true
            when {
                loadErrorMessage != null -> {
                    binding.imStateIllustration.stateKind = PmStateKind.ERROR
                    binding.imStateTitle.text = loadErrorMessage
                    binding.imStateDesc.text = ""
                }
                showDisabled -> {
                    binding.imStateIllustration.stateKind = PmStateKind.LIST_EMPTY
                    binding.imStateTitle.setText(R.string.im_disabled_title)
                    binding.imStateDesc.setText(R.string.im_disabled_desc)
                }
                searchKeyword.isNotEmpty() -> {
                    binding.imStateIllustration.stateKind = PmStateKind.SEARCH_EMPTY
                    binding.imStateTitle.setText(R.string.im_search_empty_title)
                    binding.imStateDesc.setText(R.string.im_search_empty_desc)
                }
                else -> {
                    binding.imStateIllustration.stateKind = PmStateKind.LIST_EMPTY
                    binding.imStateTitle.setText(R.string.im_empty_title)
                    binding.imStateDesc.setText(R.string.im_empty_desc)
                }
            }
            return
        }

        binding.imStateContainer.isVisible = false
        binding.imConversationRecycler.isVisible = true
        adapter.submitList(rows)
    }

    companion object {
        private const val PAGE_LIMIT = 30
        const val EXTRA_AUTO_OPEN_AUTHOR_CHAT = "extra_im_auto_open_author_chat"

        fun start(
            context: Context,
            preferDrawer: Boolean = false,
            autoOpenAuthorChat: Boolean = false,
        ) {
            if (preferDrawer && AppActivityTransitions.canOpenDrawer(context)) {
                val intent = Intent(context, SidebarConversationsActivity::class.java)
                    .putExtra(EXTRA_AUTO_OPEN_AUTHOR_CHAT, autoOpenAuthorChat)
                AppActivityTransitions.startDrawerPage(context, intent)
                return
            }
            val intent = Intent(context, ImConversationListActivity::class.java)
                .putExtra(EXTRA_AUTO_OPEN_AUTHOR_CHAT, autoOpenAuthorChat)
            context.startActivity(intent)
        }
    }
}
