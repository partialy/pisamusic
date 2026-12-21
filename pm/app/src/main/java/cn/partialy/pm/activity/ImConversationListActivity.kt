package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.os.Bundle
import android.util.TypedValue
import android.view.inputmethod.EditorInfo
import androidx.activity.OnBackPressedCallback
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
import cn.partialy.pm.ui.im.ImChatFragment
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
 * 联系作者 / 通用 IM 消息页：
 * - 手机端与平板竖屏：单栏会话列表，点击会话进入 [ImChatActivity]；
 * - 平板横屏（w >= 720dp & h >= 500dp）：微信式单 Activity 一体左右双栏（左 36% 会话列表 + 右 64% 内嵌 [ImChatFragment]），
 *   零多窗口切换、零闪屏，左栏支持选中态高亮与内联历史归档切换，普通用户首屏自动展开右侧官方聊天。
 */
@AndroidEntryPoint
open class ImConversationListActivity : BaseActivity(), ImChatFragment.Host {

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    private lateinit var binding: ActivityImConversationsBinding
    private lateinit var adapter: ImConversationAdapter
    private lateinit var searchExpand: PmSearchExpandController

    private val isTabletSplit: Boolean
        get() = ::binding.isInitialized && binding.imChatPaneContainer != null

    private var statusBarTopPx = 0
    private var navBottomPx = 0
    private var scrolledPx = 0

    private var searchOpen = false
    private var searchKeyword = ""
    private var searchJob: Job? = null

    private var activeConversations: List<ImConversationDto> = emptyList()
    private var archivedConversations: List<ImConversationDto> = emptyList()
    private var searchResults: List<ImConversationDto>? = null
    private var viewingArchived = false
    private var hasMoreActive = false
    private var hasMoreArchived = false
    private var isLoadingMore = false
    private var isInitialLoading = true
    private var isLoadingArchived = false
    private var loadErrorMessage: String? = null
    private var hasArchivedConversations = false
    private var openingVirtualConversation = false
    private var pendingAutoOpenAuthorChat = false
    private var selectedConversationId: String? = null
    private var autoOpenedOfficialInSplit = false

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun isLeftSearchFocused(): Boolean =
        ::binding.isInitialized && binding.inlineSearchInput.hasFocus()

    override fun onChatInputActivated() {
        if (::binding.isInitialized && binding.inlineSearchInput.hasFocus()) {
            binding.inlineSearchInput.clearFocus()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!AccountSessionStore.read(this).loggedIn) {
            PmMessage.warning(this, R.string.im_login_required)
            finish()
            return
        }
        pendingAutoOpenAuthorChat =
            savedInstanceState == null && intent.getBooleanExtra(EXTRA_AUTO_OPEN_AUTHOR_CHAT, false)
        autoOpenedOfficialInSplit = savedInstanceState?.getBoolean(STATE_AUTO_OPENED_SPLIT, false) ?: false
        selectedConversationId = savedInstanceState?.getString(STATE_SELECTED_CONV_ID)
        viewingArchived = savedInstanceState?.getBoolean(STATE_VIEWING_ARCHIVED, false) ?: false

        binding = ActivityImConversationsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        restoreRightPaneVisibility()
        setupBackNavigation()
        setupInsetsAndHeaderGlass()
        setupRecycler()
        setupSearchAndClicks()
        observeState()

        // 成功打开消息列表：立即消除本次侧栏入口气泡（保留列表内真实未读数）
        imSessionCoordinator.markEntryBadgeDismissed()
        loadInitialData()
        if (viewingArchived && isTabletSplit) {
            loadArchivedFirstPage()
        }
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

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_AUTO_OPENED_SPLIT, autoOpenedOfficialInSplit)
        outState.putString(STATE_SELECTED_CONV_ID, selectedConversationId)
        outState.putBoolean(STATE_VIEWING_ARCHIVED, viewingArchived && isTabletSplit)
        super.onSaveInstanceState(outState)
    }

    override fun onDestroy() {
        searchJob?.cancel()
        if (::searchExpand.isInitialized) searchExpand.dispose()
        if (::binding.isInitialized) {
            binding.headerGlassView.bindBackdropSource(null)
        }
        super.onDestroy()
    }

    private fun currentEmbeddedChat(): ImChatFragment? =
        supportFragmentManager.findFragmentByTag(TAG_EMBEDDED_CHAT) as? ImChatFragment

    private fun restoreRightPaneVisibility() {
        if (!isTabletSplit) {
            // 旋转回竖屏时移除内嵌聊天 Fragment，避免隐藏容器残留后台观察
            currentEmbeddedChat()?.let { frag ->
                supportFragmentManager.beginTransaction().remove(frag).commitNowAllowingStateLoss()
            }
            viewingArchived = false
            return
        }
        val existing = currentEmbeddedChat()
        if (existing != null) {
            selectedConversationId = existing.currentConversationId().takeIf { it.isNotBlank() } ?: selectedConversationId
            binding.imChatPaneContainer?.isVisible = true
            binding.imChatPlaceholder?.isVisible = false
        } else {
            binding.imChatPaneContainer?.isVisible = false
            binding.imChatPlaceholder?.isVisible = true
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleNavigateBack()
            }
        })
    }

    private fun handleNavigateBack() {
        when {
            searchOpen -> closeSearch()
            viewingArchived && isTabletSplit -> exitArchivedMode()
            else -> finish()
        }
    }

    private fun setupInsetsAndHeaderGlass() {
        val rootGroup = binding.root as android.view.ViewGroup
        rootGroup.applySystemBarsInsets { insets ->
            statusBarTopPx = insets.top
            navBottomPx = insets.bottom
            binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
            rootGroup.updatePadding(left = insets.left, right = insets.right)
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
        val topPad = binding.topChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(56))
        val bottomPad = navBottomPx + dp(20)
        if (binding.imConversationRecycler.paddingTop != topPad ||
            binding.imConversationRecycler.paddingBottom != bottomPad
        ) {
            binding.imConversationRecycler.updatePadding(top = topPad, bottom = bottomPad)
            binding.imSwipeRefresh.setProgressViewOffset(false, topPad, topPad + dp(48))
        }
    }

    private fun updateGlassBounds() {
        val solidHeight = binding.topChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(56))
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
            onArchiveEntryClick = ::handleArchiveEntryClick,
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

                    if (dy > 0 && !isLoadingMore) {
                        val lastVisible = lm.findLastVisibleItemPosition()
                        if (lastVisible >= this@ImConversationListActivity.adapter.itemCount - 4) {
                            if (viewingArchived && isTabletSplit && hasMoreArchived) {
                                loadMoreArchivedConversations()
                            } else if (!viewingArchived && hasMoreActive && searchKeyword.isEmpty()) {
                                loadMoreConversations()
                            }
                        }
                    }
                }
            })
        }

        binding.imSwipeRefresh.setOnRefreshListener {
            if (viewingArchived && isTabletSplit) {
                loadArchivedFirstPage(fromSwipe = true)
            } else {
                refreshManually()
            }
        }
    }

    private fun setupSearchAndClicks() {
        binding.backButton.setOnClickListener { handleNavigateBack() }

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
        currentEmbeddedChat()?.closePanelIfOpen()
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
        binding.inlineSearchInput.clearFocus()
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

    private fun syncHeaderMeta() {
        val snap = imSessionCoordinator.unreadState.value
        val isAuthor = snap.isAuthorRole
        if (viewingArchived && isTabletSplit) {
            binding.headerTitle.setText(R.string.im_archived_title)
            binding.btnInlineSearch.isVisible = false
            if (searchOpen) closeSearch()
        } else {
            binding.headerTitle.setText(
                if (isAuthor) R.string.im_conversations_author_title
                else R.string.im_conversations_title,
            )
            binding.btnInlineSearch.isVisible = isAuthor && snap.enabled
            if (!isAuthor && searchOpen) {
                closeSearch()
            }
        }
    }

    private fun observeState() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    imSessionCoordinator.unreadState.collect { snap ->
                        syncHeaderMeta()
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
                if (maybeAutoOpenAuthorChat()) {
                    autoOpenedOfficialInSplit = true
                } else {
                    maybeAutoOpenOfficialConversationInSplit()
                }
            }
        }
    }

    private fun maybeAutoOpenAuthorChat(): Boolean {
        if (!pendingAutoOpenAuthorChat) return false
        pendingAutoOpenAuthorChat = false
        if (isFinishing || isDestroyed) return false
        val snap = imSessionCoordinator.unreadState.value
        if (snap.isAuthorRole || !snap.enabled || !snap.hasValidAuthor) return false
        val target = activeConversations.firstOrNull { !it.archived }
        if (target != null) {
            handleConversationClick(target)
            return true
        }
        if (openingVirtualConversation) return false
        openingVirtualConversation = true
        lifecycleScope.launch {
            try {
                val ensured = imSessionCoordinator.ensureAuthorConversation()
                if (!isFinishing && !isDestroyed) {
                    openResolvedConversation(ensured.conversation)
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
        return true
    }

    private fun maybeAutoOpenOfficialConversationInSplit() {
        if (!isTabletSplit || autoOpenedOfficialInSplit || isFinishing || isDestroyed) return
        if (selectedConversationId != null && currentEmbeddedChat() != null) return
        val snap = imSessionCoordinator.unreadState.value
        if (snap.isAuthorRole || (snap.available && (!snap.enabled || !snap.hasValidAuthor))) return
        val target = activeConversations.firstOrNull { it.safePeerProfile.isOfficial }
            ?: activeConversations.firstOrNull()
            ?: return
        autoOpenedOfficialInSplit = true
        handleConversationClick(target)
    }

    private fun handleArchiveEntryClick() {
        if (!isTabletSplit) {
            ImArchivedConversationsActivity.start(this)
            return
        }
        if (searchOpen) closeSearch()
        viewingArchived = true
        scrolledPx = 0
        binding.imConversationRecycler.scrollToPosition(0)
        syncHeaderMeta()
        syncHeaderGlass(notifyBackdrop = true)
        loadArchivedFirstPage()
    }

    private fun exitArchivedMode() {
        viewingArchived = false
        scrolledPx = 0
        binding.imConversationRecycler.scrollToPosition(0)
        syncHeaderMeta()
        syncHeaderGlass(notifyBackdrop = true)
        renderList()
    }

    private fun loadArchivedFirstPage(fromSwipe: Boolean = false) {
        if (isLoadingArchived) return
        isLoadingArchived = true
        if (!fromSwipe) renderList()
        lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.refreshConversations(offset = 0, limit = PAGE_LIMIT, archived = true)
                archivedConversations = page.list.map { it.copy(archived = true) }
                hasMoreArchived = page.hasMore
                loadErrorMessage = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                val msg = ex.message.takeIf { it.isNotBlank() } ?: getString(R.string.im_load_failed)
                if (archivedConversations.isEmpty()) loadErrorMessage = msg
                else PmMessage.error(this@ImConversationListActivity, msg)
            } catch (_: Exception) {
                val msg = getString(R.string.im_load_failed)
                if (archivedConversations.isEmpty()) loadErrorMessage = msg
                else PmMessage.error(this@ImConversationListActivity, msg)
            } finally {
                isLoadingArchived = false
                binding.imSwipeRefresh.isRefreshing = false
                renderList()
            }
        }
    }

    private fun loadMoreArchivedConversations() {
        if (isLoadingMore || !hasMoreArchived) return
        isLoadingMore = true
        val offset = archivedConversations.size
        lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.refreshConversations(offset = offset, limit = PAGE_LIMIT, archived = true)
                val next = page.list.map { it.copy(archived = true) }
                archivedConversations = (archivedConversations + next).distinctBy { it.stableKey }
                hasMoreArchived = page.hasMore
                renderList()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* ignore */
            } finally {
                isLoadingMore = false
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
        val normalized = if (viewingArchived && isTabletSplit) conv.copy(archived = true) else conv
        val realId = normalized.id?.trim().orEmpty()
        if (realId.isNotEmpty() && !normalized.isVirtual) {
            openResolvedConversation(normalized)
            return
        }
        // 普通用户首次点击虚拟官方会话：调用 ensureAuthorConversation 落库后再进入聊天详情
        if (openingVirtualConversation) return
        openingVirtualConversation = true
        lifecycleScope.launch {
            try {
                val ensured = imSessionCoordinator.ensureAuthorConversation()
                openResolvedConversation(ensured.conversation)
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

    private fun openResolvedConversation(conv: ImConversationDto) {
        val convId = conv.id?.trim().orEmpty()
        if (convId.isEmpty()) return
        if (!isTabletSplit) {
            ImChatActivity.start(this, conv)
            return
        }
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        if (binding.inlineSearchInput.hasFocus()) {
            PmImeActions.hide(binding.inlineSearchInput, clearFocus = true)
        }
        selectedConversationId = convId
        binding.imChatPlaceholder?.isVisible = false
        binding.imChatPaneContainer?.isVisible = true
        val existing = currentEmbeddedChat()
        if (existing == null || existing.currentConversationId() != convId) {
            supportFragmentManager.beginTransaction()
                .replace(R.id.imChatPaneContainer, ImChatFragment.newInstance(conv, embedded = true), TAG_EMBEDDED_CHAT)
                .commit()
        }
        renderList()
    }

    private fun renderList() {
        if (!::binding.isInitialized) return
        val snap = imSessionCoordinator.unreadState.value
        val isAuthor = snap.isAuthorRole

        if (viewingArchived && isTabletSplit) {
            val rows = archivedConversations.map { conv ->
                ImConversationListItem.Conversation(
                    dto = conv,
                    isAuthorViewer = isAuthor,
                    selected = conv.id != null && conv.id == selectedConversationId,
                )
            }
            val showLoading = isLoadingArchived && rows.isEmpty()
            binding.imLoadingContainer.isVisible = showLoading
            if (showLoading) {
                binding.imStateContainer.isVisible = false
                binding.imConversationRecycler.isVisible = false
                return
            }
            if (rows.isEmpty()) {
                binding.imConversationRecycler.isVisible = false
                binding.imStateContainer.isVisible = true
                if (loadErrorMessage != null) {
                    binding.imStateIllustration.stateKind = PmStateKind.ERROR
                    binding.imStateTitle.text = loadErrorMessage
                    binding.imStateDesc.text = ""
                } else {
                    binding.imStateIllustration.stateKind = PmStateKind.LIST_EMPTY
                    binding.imStateTitle.setText(R.string.im_archived_empty_title)
                    binding.imStateDesc.setText(R.string.im_archived_empty_desc)
                }
                return
            }
            binding.imStateContainer.isVisible = false
            binding.imConversationRecycler.isVisible = true
            adapter.submitList(rows)
            return
        }

        val showDisabled = snap.available && (!snap.enabled || !snap.hasValidAuthor)
        val sourceList = if (searchKeyword.isNotEmpty()) searchResults.orEmpty() else activeConversations
        val showArchiveFooter = searchKeyword.isEmpty() && (hasArchivedConversations || snap.archivedUnreadCount > 0)

        val rows = buildList {
            if (!showDisabled) {
                sourceList.forEach { conv ->
                    val isSelected = isTabletSplit && !conv.id.isNullOrBlank() && conv.id == selectedConversationId
                    add(
                        ImConversationListItem.Conversation(
                            dto = conv,
                            isAuthorViewer = isAuthor,
                            selected = isSelected,
                        ),
                    )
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
        private const val TAG_EMBEDDED_CHAT = "im_embedded_chat_fragment"
        private const val STATE_AUTO_OPENED_SPLIT = "im_auto_opened_official_split"
        private const val STATE_SELECTED_CONV_ID = "im_selected_conv_id"
        private const val STATE_VIEWING_ARCHIVED = "im_viewing_archived"

        fun start(
            context: Context,
            @Suppress("UNUSED_PARAMETER") preferDrawer: Boolean = false,
            autoOpenAuthorChat: Boolean = false,
        ) {
            val intent = Intent(context, ImConversationListActivity::class.java)
                .putExtra(EXTRA_AUTO_OPEN_AUTHOR_CHAT, autoOpenAuthorChat)
            context.startActivity(intent)
            AppActivityTransitions.applyForward(context)
        }
    }
}
