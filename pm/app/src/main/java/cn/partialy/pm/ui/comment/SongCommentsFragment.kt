package cn.partialy.pm.ui.comment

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
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.ConcatAdapter
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.activity.ThirdPartyAccountsFragment
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.databinding.ActivitySongCommentsBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.network.comment.CommentIdentityUnavailable
import cn.partialy.pm.network.comment.CommentSong
import cn.partialy.pm.network.comment.CommentSort
import cn.partialy.pm.network.comment.SongComment
import cn.partialy.pm.network.comment.SongCommentRepository
import cn.partialy.pm.network.nativeapi.CommentWriteAction
import cn.partialy.pm.network.qq.qqPlaybackExtra
import cn.partialy.pm.player.CommentVoicePlayer
import cn.partialy.pm.player.CommentVoiceSnapshot
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.SettingsOption
import cn.partialy.pm.ui.dialog.showSettingsOptionPicker
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeTarget
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.navigation.ARG_HOSTED_IN_MAIN_SECONDARY
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.SecondaryEnterTransitionDeferrer
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.navigation.shouldApplySecondarySystemBarAppearance
import cn.partialy.pm.ui.widget.PmSegmentItem
import cn.partialy.pm.ui.widget.PmSegmentStyle
import cn.partialy.pm.ui.widget.PmStateKind
import cn.partialy.pm.ui.widget.pmPageFailureKind
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import retrofit2.HttpException

@UnstableApi
@AndroidEntryPoint
class SongCommentsFragment : Fragment(), PmSecondaryPageFragment {
    @Inject lateinit var repository: SongCommentRepository
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    private var voice: CommentVoicePlayer? = null

    private class Feed {
        val comments = linkedMapOf<String, SongComment>()
        var page = 1
        var cursor: String? = null
        var hasMore = true
        var loading = false
        var error: Int? = null
        var failure: Throwable? = null
        var job: Job? = null
    }

    private var _binding: ActivitySongCommentsBinding? = null
    private val binding get() = checkNotNull(_binding)
    private val hostActivity get() = requireActivity() as BaseActivity
    private var imeBinding: PmImeBindingHandle? = null
    override val suppressSecondaryMiniPlayerOnEntry: Boolean get() = true

    private var isSecondaryForeground = false
    private val secondaryHost
        get() = if (arguments?.getBoolean(ARG_HOSTED_IN_MAIN_SECONDARY) == true) {
            context?.findSecondaryPageHost()
        } else {
            null
        }

    private lateinit var song: CommentSong
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var headerAdapter: SongCommentHeaderAdapter
    private lateinit var adapter: SongCommentAdapter
    private lateinit var concatAdapter: ConcatAdapter

    private var main = Feed()
    private val replies = mutableMapOf<String, Feed>()
    private val expanded = mutableSetOf<String>()
    private var songId: String? = null
    private var total: Long? = null
    private var sort = CommentSort.RECOMMEND
    private var pendingScrollToTop = false
    private var pendingAnchorCommentId: String? = null
    private var accountRevision: String? = null
    private var canSendComment = false
    private var replyTarget: Pair<SongComment, SongComment>? = null
    private var writeBusy = false
    private var writeUnknown = false
    private var returningFromLogin = false

    private var statusBarTopPx: Int = 0
    private var navBarBottomPx: Int = 0
    private var composerBasePaddingBottomPx: Int = 0
    private var topChromeHeightPx: Int = 0
    private var stickyBarHeightPx: Int = 0
    private var songCardHeightPx: Int = 0
    private val enterTransitionDeferrer = SecondaryEnterTransitionDeferrer()

    override val enterTransitionPostponeTimeoutMs: Long
        get() = enterTransitionDeferrer.postponeTimeoutMs(secondaryHost != null)

    override val isSecondaryEnterContentReady: Boolean
        get() = enterTransitionDeferrer.isContentReady

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivitySongCommentsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        song = readSong(arguments) ?: run {
            view.post { if (_binding?.root === view) closePage() }
            return
        }
        val defaultSort = if (song.source == SongType.QQ) CommentSort.HOT else CommentSort.RECOMMEND
        sort = savedInstanceState?.getInt("sort", defaultSort.ordinal)?.let { CommentSort.entries.getOrNull(it) }
            ?.takeUnless { song.source == SongType.QQ && it == CommentSort.RECOMMEND } ?: defaultSort

        val density = resources.displayMetrics.density
        topChromeHeightPx = (TOP_BAR_HEIGHT_DP * density).roundToInt()
        stickyBarHeightPx = (STICKY_BAR_HEIGHT_DP * density).roundToInt()
        songCardHeightPx = (DEFAULT_SONG_CARD_HEIGHT_DP * density).roundToInt()

        headerAdapter = SongCommentHeaderAdapter(song) { measuredHeight ->
            songCardHeightPx = measuredHeight
            syncHeaderChrome(notifyBackdrop = true)
        }
        adapter = SongCommentAdapter(
            showReplyTotal = song.source == SongType.QQ,
            onVoice = { voice?.toggle(it) },
            onReply = { root, target -> beginReply(root, target) },
            onDelete = { root, target -> confirmDelete(root, target) },
            onToggleReplies = { toggleReplies(it) },
            onLoadMoreReplies = { parent ->
                val feed = replies.getOrPut(parent.id, ::Feed)
                if (!feed.loading && (feed.error != null || feed.hasMore)) {
                    load(feed, parent)
                }
            },
        )
        concatAdapter = ConcatAdapter(headerAdapter, adapter)

        voice = CommentVoicePlayer(
            context = requireActivity(),
            scope = viewLifecycleOwner.lifecycleScope,
            music = hostActivity.musicController,
            inRoom = { listenTogetherManager.state.value.let { it.enabled || it.joining } },
            onState = ::render,
            onBlocked = { PmMessage.info(this, it) },
        )
        viewLifecycleOwner.lifecycleScope.launch {
            listenTogetherManager.state.collect { if (it.enabled || it.joining) voice?.stop(false) }
        }
        bindPage()
        bindComposer()
        load(main)
    }

    override fun onResume() {
        super.onResume()
        if (_binding == null || !::song.isInitialized) return
        applyHeaderAppearanceSettings()
        if (isSecondaryForeground) applySystemBarAppearance()
        if (returningFromLogin) {
            returningFromLogin = false
            refreshComments(clearDraft = true)
        }
    }

    override fun onStop() {
        if (activity?.isChangingConfigurations != true) voice?.stop()
        super.onStop()
    }

    override fun onSecondaryBackPressed(): Boolean {
        val field = _binding?.commentDraft ?: return false
        if (!field.hasFocus() || imeBinding?.currentState?.imeVisible != true) return false
        PmImeActions.hide(field, clearFocus = true)
        return true
    }

    override fun onSecondaryPageForegroundChanged(isForeground: Boolean) {
        isSecondaryForeground = isForeground
        if (isForeground) {
            applySystemBarAppearance()
        } else {
            _binding?.commentDraft?.takeIf { it.hasFocus() }?.let { PmImeActions.hide(it, clearFocus = true) }
            voice?.stop()
        }
    }

    override fun onSecondaryEnterTransitionStateChanged(isAnimating: Boolean) {
        enterTransitionDeferrer.onTransitionStateChanged(isAnimating) { _binding != null }
    }

    private fun applySystemBarAppearance() {
        if (!shouldApplySecondarySystemBarAppearance(secondaryHost)) return
        val root = _binding?.root ?: return
        val host = activity as? BaseActivity ?: return
        if (host.isEmbeddedPlayerOpen()) return
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        WindowInsetsControllerCompat(host.window, root).apply {
            isAppearanceLightStatusBars = !night
            isAppearanceLightNavigationBars = !night
        }
    }

    private fun closePage() {
        PmImeActions.hide(_binding?.commentDraft, clearFocus = true)
        voice?.stop()
        val host = secondaryHost
        if (host != null) {
            host.closeSecondaryPage(this)
        } else {
            activity?.finish()
        }
    }

    override fun onDestroyView() {
        enterTransitionDeferrer.reset()
        imeBinding?.dispose()
        imeBinding = null
        binding.headerGlassView.bindBackdropSource(null)
        binding.commentList.clearOnScrollListeners()
        binding.commentList.adapter = null
        _binding = null
        voice?.release()
        voice = null
        super.onDestroyView()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putInt("sort", sort.ordinal)
        super.onSaveInstanceState(outState)
    }

    private fun bindPage() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        composerBasePaddingBottomPx = binding.commentComposer.paddingBottom
        imeBinding = binding.root.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.EXTRA_OVER_NAV,
            strategy = PmImeAnimationStrategy.TRANSLATE_DEFERRED,
            targets = listOf(PmImeTarget(binding.commentComposer)),
            onSystemBarsChanged = { bars ->
                statusBarTopPx = bars.top
                navBarBottomPx = bars.bottom
                val desiredComposerBottom = composerBasePaddingBottomPx + navBarBottomPx
                if (binding.commentComposer.paddingBottom != desiredComposerBottom) {
                    binding.commentComposer.updatePadding(bottom = desiredComposerBottom)
                }
                if (binding.statusSpacer.layoutParams.height != bars.top) {
                    binding.statusSpacer.updateLayoutParams { height = bars.top }
                }
                val topBarH = binding.commentTopBar.height.takeIf { it > 0 }
                    ?: (TOP_BAR_HEIGHT_DP * resources.displayMetrics.density).roundToInt()
                updateChromeMetrics(topBarH + bars.top, stickyBarHeightPx)
            },
        )

        binding.commentTopChrome.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != topChromeHeightPx) {
                updateChromeMetrics(h, stickyBarHeightPx)
            }
        }
        binding.stickySortBar.addOnLayoutChangeListener { _, _, top, _, bottom, _, _, _, _ ->
            val h = bottom - top
            if (h > 0 && h != stickyBarHeightPx) {
                updateChromeMetrics(topChromeHeightPx, h)
            }
        }
        updateChromeMetrics(topChromeHeightPx, stickyBarHeightPx)

        binding.backButton.setOnClickListener { closePage() }

        val coverData = SongCoverUrl.getSongCover(song.source, song.cover).ifBlank { null }
        binding.miniSongCover.load(coverData) {
            placeholder(R.drawable.default_music_cover)
            fallback(R.drawable.default_music_cover)
            error(R.drawable.default_music_cover)
        }
        binding.miniSongTitle.text = listOf(song.title, song.artist).filter(String::isNotBlank).joinToString(" · ")

        layoutManager = LinearLayoutManager(requireContext())
        binding.commentList.layoutManager = layoutManager
        binding.commentList.adapter = concatAdapter
        binding.commentList.itemAnimator = null
        adapter.stateRestorationPolicy = RecyclerView.Adapter.StateRestorationPolicy.PREVENT_WHEN_EMPTY
        binding.commentList.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                syncHeaderChrome(notifyBackdrop = true)
                val totalItems = concatAdapter.itemCount
                if (dy > 0 && main.error == null && main.hasMore && !main.loading &&
                    adapter.itemCount > 0 && layoutManager.findLastVisibleItemPosition() >= totalItems - 3) {
                    load(main)
                }
            }
        })

        val isKgLike = song.source == SongType.KG || song.source == SongType.KGL
        binding.sortTabsContainer.isVisible = !isKgLike
        if (!isKgLike) {
            bindSortTabs()
        }
        syncHeaderChrome(notifyBackdrop = false)
    }

    private fun applyHeaderAppearanceSettings() {
        binding.headerGlassView.applyAppearanceFromPrefs()
        updateChromeMetrics(topChromeHeightPx, stickyBarHeightPx)
    }

    private fun updateChromeMetrics(newTopChromeH: Int, newStickyBarH: Int) {
        topChromeHeightPx = newTopChromeH.coerceAtLeast(0)
        stickyBarHeightPx = newStickyBarH.coerceAtLeast(0)

        val desiredBottom = listBottomPaddingPx()
        if (binding.commentList.paddingTop != topChromeHeightPx ||
            binding.commentList.paddingBottom != desiredBottom
        ) {
            binding.commentList.updatePadding(top = topChromeHeightPx, bottom = desiredBottom)
        }

        binding.stickySortBar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
            if (topMargin != topChromeHeightPx) {
                topMargin = topChromeHeightPx
            }
        }

        val maxGlassHeight = topChromeHeightPx + stickyBarHeightPx +
            ceil(binding.headerGlassView.effectiveFeatherHeightPx).toInt()
        if (binding.headerGlassView.layoutParams.height != maxGlassHeight) {
            binding.headerGlassView.updateLayoutParams { height = maxGlassHeight }
        }

        syncHeaderChrome(notifyBackdrop = true)
    }

    private fun resolveCurrentScrollY(): Float {
        if (!::layoutManager.isInitialized) return 0f
        val headerView = layoutManager.findViewByPosition(0)
        if (headerView != null) {
            return (binding.commentList.paddingTop - headerView.top).coerceAtLeast(0).toFloat()
        }
        val firstVisible = layoutManager.findFirstVisibleItemPosition()
        return if (firstVisible > 0) {
            (songCardHeightPx + stickyBarHeightPx).toFloat()
        } else {
            0f
        }
    }

    private fun syncHeaderChrome(notifyBackdrop: Boolean) {
        val density = resources.displayMetrics.density
        val state = CommentHeaderScrollPolicy.resolve(
            scrollYPx = resolveCurrentScrollY(),
            topChromeHeightPx = topChromeHeightPx.toFloat(),
            songCardHeightPx = songCardHeightPx.toFloat(),
            stickyBarHeightPx = stickyBarHeightPx.toFloat(),
            density = density,
        )

        binding.stickySortBar.translationY = state.stickyBarTranslationYPx

        val t = state.titleTransitionProgress
        binding.headerTitleText.alpha = 1f - t
        binding.headerTitleText.translationY = -6f * density * t
        binding.headerMiniSongContainer.alpha = t
        binding.headerMiniSongContainer.translationY = 6f * density * (1f - t)

        binding.headerGlassView.activeSolidHeightPx = state.glassSolidHeightPx
        binding.headerGlassView.glassProgress = state.glassProgress
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun listBottomPaddingPx(): Int =
        if (binding.commentComposer.isVisible) {
            binding.commentComposer.height.takeIf { it > 0 } ?: navBarBottomPx
        } else {
            navBarBottomPx
        }

    private fun updateListBottomPadding() {
        val desiredBottom = listBottomPaddingPx()
        if (binding.commentList.paddingBottom != desiredBottom) {
            binding.commentList.updatePadding(bottom = desiredBottom)
        }
    }

    private fun bindComposer() {
        binding.commentComposer.isVisible = true
        binding.commentComposer.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateListBottomPadding()
        }
        binding.commentDraft.doAfterTextChanged { syncComposer() }
        binding.commentDraft.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                handleSendClick()
                true
            } else {
                false
            }
        }
        binding.commentInputGuard.setOnClickListener { handleComposerBlockedClick() }
        val cancelReply = {
            if (!writeBusy && replyTarget != null) {
                replyTarget = null
                syncComposer()
            }
        }
        binding.commentReplyBanner.setOnClickListener { cancelReply() }
        binding.commentReplyCancel.setOnClickListener { cancelReply() }
        binding.commentSend.setOnClickListener { handleSendClick() }
        syncComposer()
    }

    private fun syncComposer() {
        if (_binding == null) return
        val loggedIn = accountRevision != null
        val canType = loggedIn && !writeBusy && !writeUnknown && (canSendComment || replyTarget != null)
        binding.commentDraft.isFocusable = canType
        binding.commentDraft.isFocusableInTouchMode = canType
        binding.commentDraft.isCursorVisible = canType
        binding.commentInputGuard.isVisible = !canType
        binding.commentDraft.hint = replyTarget?.second?.let {
            getString(R.string.song_comment_reply_target, it.author)
        } ?: getString(R.string.song_comment_write_hint)

        binding.commentReplyBanner.isVisible = replyTarget != null
        binding.commentReplyTarget.text = replyTarget?.second?.let {
            getString(R.string.song_comment_reply_target, it.author)
        }.orEmpty()

        val draft = binding.commentDraft.text?.toString()?.trim().orEmpty()
        val canSubmit = canType && draft.isNotBlank() && draft.codePointCount(0, draft.length) <= 500
        when {
            writeBusy -> {
                binding.commentSend.text = ""
                binding.commentSend.setBackgroundResource(R.drawable.bg_pm_sheet_primary_button)
                binding.commentSend.alpha = 0.78f
                binding.commentSend.isEnabled = false
                binding.commentSendLoading.isVisible = true
            }
            canSubmit -> {
                binding.commentSend.setText(R.string.song_comment_send)
                binding.commentSend.setTextColor(Color.WHITE)
                binding.commentSend.setBackgroundResource(R.drawable.bg_pm_sheet_primary_button)
                binding.commentSend.alpha = 1f
                binding.commentSend.isEnabled = true
                binding.commentSendLoading.isVisible = false
            }
            else -> {
                binding.commentSend.setText(R.string.song_comment_send)
                binding.commentSend.setTextColor(ContextCompat.getColor(requireContext(), R.color.comment_composer_send_disabled_text))
                binding.commentSend.setBackgroundResource(R.drawable.bg_comment_send_disabled)
                binding.commentSend.alpha = 1f
                binding.commentSend.isEnabled = !loggedIn || writeUnknown
                binding.commentSendLoading.isVisible = false
            }
        }
    }

    private fun handleComposerBlockedClick() {
        if (writeBusy) return
        if (writeUnknown) {
            showUnlockUnknownDialog()
            return
        }
        if (accountRevision == null) {
            handleUnauthenticatedCommentClick()
            return
        }
        if (!canSendComment && replyTarget == null) {
            PmMessage.info(this, R.string.song_comment_unavailable)
        }
    }

    private fun handleSendClick() {
        if (writeBusy) return
        if (writeUnknown) {
            showUnlockUnknownDialog()
            return
        }
        if (accountRevision == null) {
            handleUnauthenticatedCommentClick()
            return
        }
        val target = replyTarget
        if (target == null) submitWrite(CommentWriteAction.SEND, null, null)
        else submitWrite(CommentWriteAction.REPLY, target.first, target.second)
    }

    private fun handleUnauthenticatedCommentClick() {
        if (main.loading && repository.hasCommentAccount(song.source)) return
        showLoginRequiredDialog()
    }

    private fun showLoginRequiredDialog() {
        PmMinimalDialog.show(
            context = requireActivity(),
            message = getString(R.string.song_comment_login_required_message),
            cancelText = getString(R.string.cancel),
            confirmText = getString(R.string.song_comment_login),
            onConfirm = {
                returningFromLogin = true
                ThirdPartyAccountsFragment.start(requireActivity())
            },
        )
    }

    private fun showUnlockUnknownDialog() {
        PmMinimalDialog.show(
            context = requireActivity(),
            title = "确认评论状态",
            message = "上一次操作结果未确认，请先核对列表，确认不会重复发送后再继续。",
            confirmText = "已核对",
            onConfirm = {
                writeUnknown = false
                refreshComments()
            },
        )
    }

    private fun refreshComments(clearDraft: Boolean = false, reopenRoot: String? = null) {
        main.job?.cancel()
        replies.values.forEach { it.job?.cancel() }
        voice?.stop()
        main = Feed()
        replies.clear()
        expanded.clear()
        accountRevision = null
        canSendComment = false
        replyTarget = null
        if (clearDraft) { binding.commentDraft.text?.clear(); writeUnknown = false }
        pendingScrollToTop = false
        load(main)
        if (reopenRoot != null) {
            val feed = main
            viewLifecycleOwner.lifecycleScope.launch {
                feed.job?.join()
                if (feed === main) feed.comments[reopenRoot]?.let { if (it.replyCount > 0) toggleReplies(it) }
            }
        }
    }

    private fun beginReply(root: SongComment, target: SongComment) {
        if (writeBusy) return
        if (writeUnknown) {
            showUnlockUnknownDialog()
            return
        }
        if (accountRevision == null) {
            handleUnauthenticatedCommentClick()
            return
        }
        replyTarget = root to target
        syncComposer()
        binding.commentDraft.requestFocus()
        PmImeActions.showPost(binding.commentDraft)
    }

    private fun confirmDelete(root: SongComment, target: SongComment) {
        if (target.ownedByMe != true || writeBusy || writeUnknown) return
        val expected = accountRevision ?: return
        PmMinimalDialog.show(requireActivity(), title = "删除评论", message = "确定删除这条本人评论？",
            confirmText = "删除", confirmColor = ContextCompat.getColor(requireContext(), R.color.pm_dialog_danger),
            onConfirm = { if (accountRevision == expected) submitWrite(CommentWriteAction.DELETE, root, target) })
    }

    private fun submitWrite(action: CommentWriteAction, root: SongComment?, target: SongComment?) {
        if (writeBusy || writeUnknown) return
        val id = songId ?: return
        val expected = accountRevision ?: return
        val posting = action == CommentWriteAction.SEND || action == CommentWriteAction.REPLY
        val draft = if (posting) binding.commentDraft.text?.toString()?.trim() else null
        if (posting && (draft.isNullOrBlank() || draft.codePointCount(0, draft.length) > 500)) return
        writeBusy = true
        render()
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val result = repository.write(song.source, id, expected, action, root?.id, target?.id, draft)
                when (result.status) {
                    "SUCCESS" -> {
                        if (posting) {
                            binding.commentDraft.text?.clear()
                            PmImeActions.hide(binding.commentDraft, clearFocus = true)
                        }
                        PmMessage.success(this@SongCommentsFragment, "操作成功")
                        refreshComments(reopenRoot = root?.id)
                    }
                    "UNKNOWN_OUTCOME" -> {
                        writeUnknown = true
                        PmMessage.info(this@SongCommentsFragment, "结果未确认，请核对评论后再操作")
                        refreshComments(reopenRoot = root?.id)
                    }
                    "ACCOUNT_CHANGED", "AUTH_REQUIRED" -> {
                        PmMessage.info(this@SongCommentsFragment, "评论账号已变化或登录失效，请重新登录")
                        refreshComments(clearDraft = true)
                    }
                    "VERIFICATION_REQUIRED" -> PmMessage.info(this@SongCommentsFragment, "平台要求验证，请通过官方客户端完成")
                    "RATE_LIMITED" -> PmMessage.info(this@SongCommentsFragment, "操作过于频繁，请稍后再试")
                    "PERMISSION_DENIED" -> PmMessage.info(this@SongCommentsFragment, "无法确认本人评论，请刷新")
                    else -> PmMessage.info(this@SongCommentsFragment, "操作未成功，请检查账号或刷新评论")
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { writeUnknown = true; PmMessage.info(this@SongCommentsFragment, "操作结果未确认，请核对") }
            finally { writeBusy = false; render() }
        }
    }

    private fun bindSortTabs() {
        binding.sortTabsContainer.setStyle(PmSegmentStyle.Compact.copy(heightDp = 32f, selectedTextColorRes = R.color.comment_accent))
        binding.sortTabsContainer.submitItems(buildList {
            if (song.source == SongType.WY) add(PmSegmentItem(CommentSort.RECOMMEND.name, getString(R.string.song_comment_recommend)))
            add(PmSegmentItem(CommentSort.HOT.name, getString(R.string.song_comment_hot)))
            add(PmSegmentItem(CommentSort.LATEST.name, getString(R.string.song_comment_latest)))
        }, sort.name)
        binding.sortTabsContainer.autoSelect = false
        binding.sortTabsContainer.onItemSelected = { item ->
            val tabSort = CommentSort.valueOf(item.id)
            if (writeBusy) binding.sortTabsContainer.setSelectedId(sort.name)
            else if (tabSort != sort) {
                voice?.stop()
                sort = tabSort
                binding.sortTabsContainer.setSelectedId(sort.name)
                main.job?.cancel()
                replies.values.forEach { it.job?.cancel() }
                accountRevision = null; canSendComment = false; replyTarget = null
                main = Feed()
                replies.clear()
                expanded.clear()
                pendingScrollToTop = true
                binding.commentList.scrollToPosition(0)
                binding.commentList.post { if (_binding != null) syncHeaderChrome(notifyBackdrop = true) }
                load(main)
            }
        }
    }

    private fun load(feed: Feed, parent: SongComment? = null) {
        if (feed.loading || (!feed.hasMore && feed.error == null)) return
        feed.loading = true
        feed.error = null
        feed.failure = null
        render()
        val requestedSort = sort
        feed.job = viewLifecycleOwner.lifecycleScope.launch {
            try {
                val id = songId ?: repository.resolveId(song).also { songId = it }
                val result = repository.read(song.source, id, requestedSort, feed.page, feed.cursor, parent)
                if (feed !== main && (parent == null || replies[parent.id] !== feed)) return@launch
                if ((parent != null || feed.page > 1) && result.accountRevision != accountRevision) {
                    PmMessage.info(this@SongCommentsFragment, "评论账号已变化，请刷新")
                    accountRevision = null; canSendComment = false
                    feed.hasMore = false
                    return@launch
                }
                if (parent == null) {
                    total = result.total
                    accountRevision = result.accountRevision
                    canSendComment = result.canSend
                }
                result.items.forEach { feed.comments[it.id] = it }
                feed.page++
                feed.cursor = result.cursor
                feed.hasMore = result.hasMore
            } catch (error: CancellationException) {
                throw error
            } catch (_: CommentIdentityUnavailable) {
                feed.error = R.string.song_comment_unavailable
                feed.hasMore = false
            } catch (error: Exception) {
                feed.failure = error
                val httpStatus = (error as? HttpException)?.code()
                feed.error = if (parent != null && song.source == SongType.QQ && httpStatus == 404) {
                    R.string.song_comment_qq_replies_unavailable
                } else R.string.song_comment_failed
            } finally {
                feed.loading = false
                if (parent == null && feed === main && feed.page == 2) pendingScrollToTop = true
                if (feed === main || parent?.let { replies[it.id] === feed } == true) {
                    if (parent == null && feed === main) {
                        enterTransitionDeferrer.runOrDeferLatest(
                            key = "comments",
                            fragment = this@SongCommentsFragment,
                            host = secondaryHost,
                            markReady = true,
                        ) {
                            if (_binding != null) render()
                        }
                    } else {
                        render()
                    }
                }
            }
        }
    }

    private fun toggleReplies(parent: SongComment) {
        if (!expanded.add(parent.id)) {
            expanded.remove(parent.id)
            // 若该主评已滚入顶栏/吸顶排序栏背后，收起后将其精准锚定回吸顶排序栏正下方
            val pos = adapter.currentList.indexOfFirst { it is CommentRow.Thread && it.comment.id == parent.id }
            if (pos >= 0) {
                val adapterPos = HEADER_ITEM_COUNT + pos
                val itemView = layoutManager.findViewByPosition(adapterPos)
                val visibleTopBoundary = binding.commentList.paddingTop + stickyBarHeightPx
                if (itemView == null || itemView.top < visibleTopBoundary) {
                    pendingAnchorCommentId = parent.id
                }
            }
            render()
            return
        }
        val feed = replies.getOrPut(parent.id, ::Feed)
        if (feed.page == 1 && !feed.loading && feed.error == null) load(feed, parent) else render()
    }

    private fun render() {
        val renderedBinding = _binding ?: return
        syncComposer()
        binding.commentCountNum.text = total?.let { CommentTextFormatter.formatTotalCount(it) }.orEmpty()
        val rows = buildList<CommentRow> {
            val entries = main.comments.values.toList()
            entries.forEachIndexed { index, comment ->
                val showRepliesEntry = comment.replyCount > 0 && !((song.source == SongType.KG || song.source == SongType.KGL) && comment.specialId.isEmpty())
                val isExpanded = comment.id in expanded
                val replyFeed = if (isExpanded) replies[comment.id] else null
                add(
                    CommentRow.Thread(
                        comment = comment,
                        isFirst = index == 0,
                        voice = voice?.snapshotFor(comment) ?: CommentVoiceSnapshot(durationMs = comment.durationMs ?: 0L),
                        showRepliesEntry = showRepliesEntry,
                        repliesExpanded = isExpanded,
                        replies = replyFeed?.comments?.values?.toList().orEmpty(),
                        repliesLoading = replyFeed?.loading == true,
                        repliesHasMore = replyFeed?.hasMore == true,
                        repliesError = replyFeed?.error?.let(::getString),
                        interactive = !writeBusy,
                    ),
                )
            }
            paginationRow(main)?.let(::add)
        }

        val scrollToTop = pendingScrollToTop
        pendingScrollToTop = false
        val anchorId = pendingAnchorCommentId
        pendingAnchorCommentId = null

        adapter.submitList(rows) {
            if (_binding !== renderedBinding) return@submitList
            if (scrollToTop) {
                binding.commentList.scrollToPosition(0)
            } else if (anchorId != null) {
                val anchorPos = adapter.currentList.indexOfFirst { it is CommentRow.Thread && it.comment.id == anchorId }
                if (anchorPos >= 0) {
                    layoutManager.scrollToPositionWithOffset(HEADER_ITEM_COUNT + anchorPos, stickyBarHeightPx)
                }
            }
            binding.commentList.post { if (_binding != null) syncHeaderChrome(notifyBackdrop = true) }
        }
    }

    private fun paginationRow(feed: Feed): CommentRow? {
        if (feed.loading) return CommentRow.Status("status:main", getString(R.string.song_comment_loading))
        if (feed.comments.isEmpty() && (feed.error != null || !feed.hasMore)) {
            val error = feed.error
            return CommentRow.Status(
                key = "status:main",
                label = getString(error ?: R.string.song_comment_empty),
                illustration = if (error == null) PmStateKind.LIST_EMPTY else pmPageFailureKind(requireContext(), feed.failure),
                onRetry = if (error != null && error != R.string.song_comment_unavailable) ({ load(feed) }) else null,
            )
        }
        val label = when {
            feed.error != null -> checkNotNull(feed.error)
            feed.hasMore -> R.string.song_comment_load_more
            else -> return null
        }
        val action: (() -> Unit)? = if (feed.hasMore || feed.error != null) ({ load(feed) }) else null
        return CommentRow.FooterAction("page:main", getString(label), onClick = action)
    }

    companion object {
        private const val HEADER_ITEM_COUNT = 1
        private const val TOP_BAR_HEIGHT_DP = 52f
        private const val STICKY_BAR_HEIGHT_DP = 46f
        private const val DEFAULT_SONG_CARD_HEIGHT_DP = 80f
        private val COMMENT_SOURCES = setOf(SongType.KG, SongType.KGL, SongType.WY, SongType.QQ)

        fun supports(song: SongInfo?) = !cn.partialy.pm.network.config.MusicSourceRuntime.isLocalMode() && song?.type in COMMENT_SOURCES

        const val ROUTE_TAG = "song_comments"

        fun newArguments(song: SongInfo): Bundle {
            val qqExtra = song.qqPlaybackExtra()
            val mixId = song.kgMixSongId ?: song.musicServiceExtra?.get("album_audio_id")
            return Bundle().apply {
                putString("source", song.type.name)
                putString("id", song.id)
                putString("mixId", mixId)
                putString("qqSongId", qqExtra?.get("song_id"))
                putString("qqSongMid", qqExtra?.get("songmid"))
                putString("qqSongType", qqExtra?.get("song_type"))
                putString("title", song.name)
                putString("artist", song.artist)
                putString("cover", song.coverUrl)
            }
        }

        private fun readSong(args: Bundle?): CommentSong? {
            val sourceName = args?.getString("source") ?: return null
            val source = COMMENT_SOURCES.firstOrNull { it.name == sourceName } ?: return null
            val id = args.getString("id")?.takeIf { it.isNotBlank() } ?: return null
            return CommentSong(
                source,
                id,
                args.getString("mixId"),
                args.getString("title").orEmpty(),
                args.getString("artist").orEmpty(),
                args.getString("cover").orEmpty(),
                qqSongId = args.getString("qqSongId"),
                qqSongMid = args.getString("qqSongMid"),
                qqSongType = args.getString("qqSongType")?.toIntOrNull(),
            )
        }
    }
}
