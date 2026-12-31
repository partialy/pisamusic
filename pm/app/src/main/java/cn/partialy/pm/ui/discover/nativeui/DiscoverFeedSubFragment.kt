package cn.partialy.pm.ui.discover.nativeui

import android.graphics.Rect
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.action.MusicActionHandlers
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.activity.CredentialContributionLoginActivity
import cn.partialy.pm.activity.ListeningFootprintActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlayerLaunchRequest
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.announcement.AnnouncementActionExecutor
import cn.partialy.pm.announcement.AnnouncementDetailBottomSheet
import cn.partialy.pm.databinding.DialogListenTogetherJoinCodeBinding
import cn.partialy.pm.databinding.FragmentDiscoverFeedBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.ListenTogetherMessageType
import cn.partialy.pm.listen.ListenTogetherUiEvent
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.player.history.QueueOriginMetadata
import cn.partialy.pm.ui.adaptive.PmAdaptiveMetrics
import cn.partialy.pm.ui.dialog.ListenTogetherBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.discover.DiscoverNativeRepository
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.roundToInt

/**
 * 发现页 Tab 0：Admin 下发积木流（含公告、轮播、萤火 Top 3、听歌足迹、一起听、常用入口、热搜、新歌、FAQ）。
 */
@AndroidEntryPoint
class DiscoverFeedSubFragment : Fragment(), DiscoverBlockCallbacks {

    private var _binding: FragmentDiscoverFeedBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DiscoverNativeViewModel by viewModels(
        ownerProducer = { requireParentFragment() },
    )

    @Inject lateinit var musicController: MusicController
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var discoverRepository: DiscoverNativeRepository
    @Inject lateinit var systemRepository: SystemRepository

    private var adapter: DiscoverNativeAdapter? = null
    private var gridLayoutManager: GridLayoutManager? = null
    private var tabletWideMode: Boolean = false
    private var listenTogetherSheet: ListenTogetherBottomSheet? = null
    private var topInsetPx: Int = 0
    private var bottomInsetPx: Int = 0
    private var horizontalSafeInsets: Pair<Int, Int> = 0 to 0

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverFeedBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecycler()
        observeHostInsets()
        observeState()
        observeLoveStates()
        observeListenTogetherEvents()
    }

    override fun onResume() {
        super.onResume()
        adapter?.refreshNewSongsLoveStates()
    }

    override fun onDestroyView() {
        listenTogetherSheet?.dismiss()
        listenTogetherSheet = null
        _binding?.discoverRecycler?.adapter = null
        adapter = null
        _binding = null
        super.onDestroyView()
    }

    private fun setupRecycler() {
        val blockAdapter = DiscoverNativeAdapter(this)
        adapter = blockAdapter
        val lm = GridLayoutManager(requireContext(), 2).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    if (tabletWideMode) blockAdapter.placementAt(position).spanSize else 2
            }
        }
        gridLayoutManager = lm
        binding.discoverRecycler.layoutManager = lm
        binding.discoverRecycler.adapter = blockAdapter
        binding.discoverRecycler.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(
                outRect: Rect,
                view: View,
                parent: RecyclerView,
                state: RecyclerView.State,
            ) {
                if (!tabletWideMode) {
                    outRect.set(0, 0, 0, 0)
                    return
                }
                val pos = parent.getChildAdapterPosition(view)
                if (pos == RecyclerView.NO_POSITION || pos >= blockAdapter.itemCount) {
                    outRect.set(0, 0, 0, 0)
                    return
                }
                val density = view.resources.displayMetrics.density
                val halfGap = (7 * density).roundToInt()
                val placement = blockAdapter.placementAt(pos)
                val left = if (placement.isPaired && placement.columnIndex == 1) halfGap else 0
                val right = if (placement.isPaired && placement.columnIndex == 0) halfGap else 0
                val item = blockAdapter.currentList.getOrNull(pos)
                val bottom = when (item) {
                    is DiscoverBlockItem.HotKeywords,
                    is DiscoverBlockItem.FaqQuick,
                    -> (14 * density).roundToInt()
                    else -> 0
                }
                outRect.set(left, 0, right, bottom)
            }
        })
        binding.discoverRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                val offset = recyclerView.computeVerticalScrollOffset().coerceAtLeast(0)
                (parentFragment as? DiscoverTabHost)?.onTabScrolled(DiscoverNativeFragment.TAB_FEED, offset)
            }
        })
        binding.discoverSwipeRefresh.setOnRefreshListener {
            viewModel.refreshAll(initial = false)
        }
        viewLifecycleOwner.observeSongListPlaybackState(
            musicController = musicController,
            target = blockAdapter,
        )
    }

    private fun observeHostInsets() {
        val host = parentFragment as? DiscoverTabHost ?: return
        binding.root.addOnLayoutChangeListener { _, l, t, r, b, oldL, oldT, oldR, oldB ->
            if (_binding != null && (r - l != oldR - oldL || b - t != oldB - oldT)) {
                applyRecyclerPadding()
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    host.topChromeInsetFlow.collectLatest { top ->
                        topInsetPx = top
                        applyRecyclerPadding()
                    }
                }
                launch {
                    host.bottomChromeInsetFlow.collectLatest { bottom ->
                        bottomInsetPx = bottom
                        applyRecyclerPadding()
                    }
                }
                launch {
                    host.horizontalSafeInsetFlow.collectLatest { safeInsets ->
                        horizontalSafeInsets = safeInsets
                        applyRecyclerPadding()
                    }
                }
            }
        }
    }

    private fun applyRecyclerPadding() {
        val b = _binding ?: return
        val ctx = context ?: return
        val dm = resources.displayMetrics
        val density = dm.density
        val rootW = b.root.width.takeIf { it > 0 } ?: dm.widthPixels
        val rootH = b.root.height.takeIf { it > 0 } ?: dm.heightPixels
        val useTabletWidePad = PmAdaptiveMetrics.shouldUseTabletWideHorizontalPadding(
            containerWidthPx = rootW,
            windowHeightPx = rootH,
            isLandscape = PmAdaptiveMetrics.isLandscape(ctx),
            density = density,
        )
        if (tabletWideMode != useTabletWidePad) {
            tabletWideMode = useTabletWidePad
            adapter?.setTabletWideMode(useTabletWidePad)
            b.discoverRecycler.invalidateItemDecorations()
            gridLayoutManager?.requestLayout()
        }
        // 平板横屏各积木已去掉内部 16dp 边距，此处直接应用 36dp 基线；手机端保持积木内部 16dp。
        val extraSidePad = if (useTabletWidePad) {
            (PmAdaptiveMetrics.TABLET_WIDE_HORIZONTAL_PADDING_DP * density).roundToInt()
        } else {
            0
        }
        val topPad = topInsetPx + (8 * density).toInt()
        val bottomPad = bottomInsetPx + (12 * density).toInt()
        b.discoverRecycler.setPadding(
            horizontalSafeInsets.first + extraSidePad,
            topPad,
            horizontalSafeInsets.second + extraSidePad,
            bottomPad,
        )
        b.discoverSwipeRefresh.setProgressViewOffset(false, topPad, topPad + (48 * density).toInt())
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    binding.discoverSwipeRefresh.isRefreshing = state.refreshing
                    val blocks = DiscoverBlockItem.buildBlocks(state)
                    adapter?.submitBlocks(blocks)
                    binding.discoverRecycler.invalidateItemDecorations()
                }
            }
        }
    }

    private fun observeLoveStates() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                loveManager.loveListFlow.collectLatest {
                    adapter?.refreshNewSongsLoveStates()
                }
            }
        }
    }

    private fun observeListenTogetherEvents() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                listenTogetherManager.uiEvents.collect { event ->
                    val act = activity ?: return@collect
                    when (event) {
                        is ListenTogetherUiEvent.Message -> {
                            when (event.type) {
                                ListenTogetherMessageType.INFO -> PmMessage.info(this@DiscoverFeedSubFragment, event.message)
                                ListenTogetherMessageType.SUCCESS -> PmMessage.success(this@DiscoverFeedSubFragment, event.message)
                                ListenTogetherMessageType.WARNING -> PmMessage.warning(this@DiscoverFeedSubFragment, event.message)
                                ListenTogetherMessageType.ERROR -> PmMessage.error(this@DiscoverFeedSubFragment, event.message)
                            }
                        }
                        is ListenTogetherUiEvent.RequireLogin -> {
                            PmMessage.warning(this@DiscoverFeedSubFragment, event.message)
                            LoginActivity.start(act)
                        }
                        is ListenTogetherUiEvent.ConfirmReplaceRoom -> {
                            PmMinimalDialog.show(
                                context = act,
                                title = act.getString(R.string.listen_together_create_new_room),
                                message = event.message,
                                cancelText = act.getString(R.string.cancel),
                                confirmText = act.getString(R.string.dialog_ok),
                                onConfirm = {
                                    viewLifecycleOwner.lifecycleScope.launch {
                                        listenTogetherManager.createRoom(
                                            currentSong = musicController.currentSong.value,
                                            replaceExisting = true,
                                        )
                                    }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    // ==================== DiscoverBlockCallbacks ====================

    override fun onLoginClick() {
        LoginActivity.start(requireContext())
    }

    override fun onFireflyBoardClick() {
        val ctx = requireContext()
        if (!AccountSessionStore.read(ctx).loggedIn) {
            LoginActivity.start(ctx)
            return
        }
        CredentialContributionLoginActivity.start(ctx, CredentialContributionLoginActivity.TAB_LEADERBOARD)
    }

    override fun onFireflyActionClick() {
        val ctx = requireContext()
        if (!AccountSessionStore.read(ctx).loggedIn) {
            LoginActivity.start(ctx)
            return
        }
        CredentialContributionLoginActivity.start(ctx, CredentialContributionLoginActivity.TAB_MINE)
    }

    override fun onNoticeClick(notice: DiscoverNoticeDto) {
        val act = activity ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val item = viewModel.resolveAnnouncementItem(notice)
            if (_binding == null || act.isFinishing || act.isDestroyed) return@launch
            AnnouncementDetailBottomSheet.show(
                activity = act,
                item = item,
                automatic = false,
                onConfirmed = {
                    if (!notice.sourceAnnouncementId.isNullOrBlank()) {
                        systemRepository.confirmAnnouncement(item, rememberLocally = false)
                    }
                },
            )
        }
    }

    override fun onActionClick(action: PmActionBinding?) {
        val act = activity ?: return
        if (action == null) return
        AnnouncementActionExecutor.execute(act, action)
    }

    override fun onListeningDetailClick() {
        ListeningFootprintActivity.start(requireContext())
    }

    override fun onCreateListenTogetherRoom() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            PmMessage.info(this, "请先登录后再开启一起听")
            LoginActivity.start(act)
            return
        }
        val sheet = listenTogetherSheet ?: ListenTogetherBottomSheet(
            activity = act,
            musicController = musicController,
            listenTogetherManager = listenTogetherManager,
            onOpenScanner = { (activity as? MainActivity)?.startDrawerQrScan() },
        ).also { listenTogetherSheet = it }
        sheet.show()
    }

    override fun onJoinListenTogetherByCode() {
        val act = activity ?: return
        val dialogBinding = DialogListenTogetherJoinCodeBinding.inflate(layoutInflater)
        PmSlotDialog.Builder(act)
            .setContentView(dialogBinding.root)
            .setCancelButton(act.getString(R.string.cancel))
            .setConfirmButton(act.getString(R.string.listen_together_confirm), dismissOnConfirm = false) { dialog ->
                val roomId = dialogBinding.roomIdEdit.text?.toString()?.trim().orEmpty()
                if (!roomId.matches(Regex("\\d{4,8}"))) {
                    PmMessage.warning(act, act.getString(R.string.listen_together_room_id_input_invalid))
                    return@setConfirmButton
                }
                dialog.dismiss()
                val baseAct = act as? cn.partialy.pm.activity.base.BaseActivity
                if (baseAct == null || !baseAct.openEmbeddedPlayer(listenTogetherRoomId = roomId)) {
                    act.startActivity(PlayerLaunchRequest.createIntent(act, roomId))
                }
            }
            .show()
        dialogBinding.roomIdEdit.requestFocus()
    }

    override fun onScanListenTogetherRoom() {
        (activity as? MainActivity)?.startDrawerQrScan()
    }

    override fun isServiceBadgeVisible(entry: DiscoverServiceEntryDto): Boolean =
        discoverRepository.isServiceBadgeVisible(entry)

    override fun onServiceEntryClick(entry: DiscoverServiceEntryDto) {
        discoverRepository.markServiceBadgeClicked(entry)
        viewModel.recomputeBadges()
        val act = activity ?: return
        entry.action?.let { AnnouncementActionExecutor.execute(act, it) }
    }

    override fun onHotKeywordClick(keyword: String) {
        val act = activity ?: return
        MusicActionHandlers.search(act, keyword, null)
    }

    override fun onSearchClick() {
        val main = activity as? MainActivity
        if (main != null) main.openSearchFromHome() else SearchActivity.start(requireContext())
    }

    override fun onNewSongSourceFilterClick(source: String) {
        viewModel.selectNewSongSource(source)
    }

    override fun onPlayAllNewSongs(songs: List<SongInfo>) {
        if (songs.isEmpty()) return
        musicController.setPlayListLazy(songs, 0, origin = QueueOriginMetadata("discover_new_songs", "发现新歌"))
        musicController.play(songs.first(), autoPlay = true)
        PmMessage.success(this, "已将 ${songs.size} 首新歌加入播放队列")
    }

    override fun onPlayNewSong(song: SongInfo, queue: List<SongInfo>) {
        val idx = queue.indexOfFirst { it.id == song.id && it.type == song.type }.coerceAtLeast(0)
        if (queue.isNotEmpty()) {
            musicController.setPlayListLazy(queue, idx, origin = QueueOriginMetadata("discover_new_songs", "发现新歌"))
        }
        musicController.play(song, autoPlay = true)
    }

    override fun isNewSongLiked(song: SongInfo): Boolean = loveManager.isSongInLoveList(song)

    override fun onToggleNewSongLove(song: SongInfo) {
        loveManager.toggleLikeStatus(song)
    }

    private fun onDownloadNewSong(song: SongInfo) {
        if (song.album == null) {
            song.album = song.name
        }
        val act = activity
        if (act is MainActivity) {
            act.downloadSong(song)
        } else {
            PmMessage.error(this, R.string.download_failed_retry)
        }
    }

    override fun onNewSongMoreClick(song: SongInfo) {
        val act = activity ?: return
        SongMoreMenu.show(
            act,
            song,
            SongMoreMenuDependencies(
                musicController = musicController,
                loveManager = loveManager,
                playlistCollectionManager = playlistCollectionManager,
                onDownloadClick = { onDownloadNewSong(song) },
            ),
        )
    }

    override fun onToggleFaq(faqId: String) {
        viewModel.toggleFaq(faqId)
    }

    override fun onViewAllFaqClick() {
        (parentFragment as? DiscoverTabHost)?.selectTab(DiscoverNativeFragment.TAB_FAQ, true)
    }

    override fun onOpenFaqDetailClick(sourceFaqId: String) {
        (parentFragment as? DiscoverTabHost)?.openFaqDetail(sourceFaqId)
    }
}
