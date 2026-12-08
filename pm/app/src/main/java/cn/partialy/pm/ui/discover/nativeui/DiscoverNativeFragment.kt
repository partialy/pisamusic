package cn.partialy.pm.ui.discover.nativeui

import cn.partialy.pm.player.history.QueueOriginMetadata
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.action.MusicActionHandlers
import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.activity.AccountProfileActivity
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.PlayerActivity
import cn.partialy.pm.activity.SearchActivity
import cn.partialy.pm.announcement.AnnouncementActionExecutor
import cn.partialy.pm.announcement.AnnouncementDetailBottomSheet
import cn.partialy.pm.databinding.DialogListenTogetherJoinCodeBinding
import cn.partialy.pm.databinding.FragmentDiscoverNativeBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.ListenTogetherMessageType
import cn.partialy.pm.listen.ListenTogetherUiEvent
import cn.partialy.pm.model.DiscoverNoticeDto
import cn.partialy.pm.model.DiscoverServiceEntryDto
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.checkin.CheckinRepository
import cn.partialy.pm.network.repository.SystemRepository
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.dialog.CheckinHistorySheet
import cn.partialy.pm.ui.dialog.ListenTogetherBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.SongMoreMenu
import cn.partialy.pm.ui.dialog.SongMoreMenuDependencies
import cn.partialy.pm.ui.discover.DiscoverNativeRepository
import cn.partialy.pm.ui.drawer.SidebarMenuRepository
import cn.partialy.pm.ui.home.MainBottomChromeHost
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.search.SearchHeaderScrollPolicy
import cn.partialy.pm.ui.widget.observeSongListPlaybackState
import cn.partialy.pm.utils.loveUtil.LoveManager
import cn.partialy.pm.utils.playlistUtil.PlaylistCollectionManager
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.math.ceil

@AndroidEntryPoint
class DiscoverNativeFragment : Fragment(), DiscoverBlockCallbacks {

    private var _binding: FragmentDiscoverNativeBinding? = null
    private val binding get() = _binding!!

    private val viewModel: DiscoverNativeViewModel by viewModels()

    @Inject lateinit var musicController: MusicController
    @Inject lateinit var loveManager: LoveManager
    @Inject lateinit var playlistCollectionManager: PlaylistCollectionManager
    @Inject lateinit var listenTogetherManager: ListenTogetherManager
    @Inject lateinit var sidebarMenuRepository: SidebarMenuRepository
    @Inject lateinit var discoverRepository: DiscoverNativeRepository
    @Inject lateinit var checkinRepository: CheckinRepository
    @Inject lateinit var systemRepository: SystemRepository

    private var adapter: DiscoverNativeAdapter? = null
    private var listenTogetherSheet: ListenTogetherBottomSheet? = null
    private var topChromeHeightPx: Int = 0
    private var bottomContentInsetPx: Int = 0
    private var lastScrollOffset: Int = 0

    private val accountChangedListener: () -> Unit = {
        viewLifecycleOwner.lifecycleScope.launch {
            viewModel.onAccountChanged()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = FragmentDiscoverNativeBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupInsets(view)
        setupHeaderActions()
        setupRecycler()
        observeState()
        observeLoveStates()
        observeBottomInset()
        observeSidebarRedDot()
        observeListenTogetherEvents()

        AccountSessionStore.onLibraryAccountChanged(accountChangedListener)
    }

    override fun onResume() {
        super.onResume()
        applyAppearanceSettings()
        adapter?.refreshNewSongsLoveStates()
        viewModel.recomputeBadges()
        viewModel.refreshAll(initial = true)
    }

    override fun onDestroyView() {
        AccountSessionStore.removeLibraryAccountChangedListener(accountChangedListener)
        listenTogetherSheet?.dismiss()
        listenTogetherSheet = null
        _binding?.headerGlassView?.bindBackdropSource(null)
        _binding?.let { ViewCompat.setOnApplyWindowInsetsListener(it.root, null) }
        _binding?.discoverRecycler?.adapter = null
        adapter = null
        _binding = null
        super.onDestroyView()
    }

    fun applyAppearanceSettings() {
        val b = _binding ?: return
        b.headerGlassView.applyAppearanceFromPrefs()
        updateGlassBounds()
        syncHeaderGlass(notifyBackdrop = true)
    }

    fun transitionHeaderViews(): List<View> =
        _binding?.let { listOf(it.topChrome, it.headerGlassView) }.orEmpty()

    private fun setupInsets(root: View) {
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val topInset = insets.getInsets(WindowInsetsCompat.Type.statusBars()).top
            _binding?.let { b ->
                if (b.statusBarSpacer.layoutParams.height != topInset) {
                    b.statusBarSpacer.updateLayoutParams { height = topInset }
                }
                b.topChrome.post {
                    if (_binding != null) {
                        topChromeHeightPx = b.topChrome.height
                        applyRecyclerPadding()
                        updateGlassBounds()
                        syncHeaderGlass(notifyBackdrop = true)
                    }
                }
            }
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    private fun setupHeaderActions() {
        binding.searchButton.setOnClickListener {
            val main = activity as? MainActivity
            if (main != null) main.openSearchFromHome() else SearchActivity.start(requireContext())
        }
        binding.menuButton.setOnClickListener {
            (activity as? MainActivity)?.openMainDrawer()
        }
        binding.discoverSwipeRefresh.setOnRefreshListener {
            viewModel.refreshAll(initial = false)
        }
    }

    private fun setupRecycler() {
        val blockAdapter = DiscoverNativeAdapter(this)
        adapter = blockAdapter
        binding.discoverRecycler.layoutManager = LinearLayoutManager(requireContext())
        binding.discoverRecycler.adapter = blockAdapter
        binding.discoverRecycler.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                lastScrollOffset = recyclerView.computeVerticalScrollOffset().coerceAtLeast(0)
                syncHeaderGlass(notifyBackdrop = false)
            }
        })
        viewLifecycleOwner.observeSongListPlaybackState(
            musicController = musicController,
            target = blockAdapter,
        )
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collectLatest { state ->
                    binding.discoverSwipeRefresh.isRefreshing = state.refreshing
                    val blocks = DiscoverBlockItem.buildBlocks(state)
                    adapter?.submitList(blocks)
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

    private fun observeBottomInset() {
        val host = activity as? MainBottomChromeHost ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                host.bottomContentInsetFlow.collectLatest { inset ->
                    bottomContentInsetPx = inset
                    applyRecyclerPadding()
                }
            }
        }
    }

    private fun observeSidebarRedDot() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                sidebarMenuRepository.state.collectLatest { state ->
                    _binding?.menuRedDot?.isVisible = state.hasUnreadOnceRedDot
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
                                ListenTogetherMessageType.INFO -> PmMessage.info(this@DiscoverNativeFragment, event.message)
                                ListenTogetherMessageType.SUCCESS -> PmMessage.success(this@DiscoverNativeFragment, event.message)
                                ListenTogetherMessageType.WARNING -> PmMessage.warning(this@DiscoverNativeFragment, event.message)
                                ListenTogetherMessageType.ERROR -> PmMessage.error(this@DiscoverNativeFragment, event.message)
                            }
                        }
                        is ListenTogetherUiEvent.RequireLogin -> {
                            PmMessage.warning(this@DiscoverNativeFragment, event.message)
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

    private fun applyRecyclerPadding() {
        val b = _binding ?: return
        val topPad = topChromeHeightPx + (8 * resources.displayMetrics.density).toInt()
        val bottomPad = bottomContentInsetPx + (12 * resources.displayMetrics.density).toInt()
        b.discoverRecycler.setPadding(0, topPad, 0, bottomPad)
    }

    private fun updateGlassBounds() {
        val b = _binding ?: return
        if (topChromeHeightPx <= 0) return
        val featherPx = ceil(b.headerGlassView.effectiveFeatherHeightPx).toInt()
        val totalHeight = (topChromeHeightPx + featherPx).coerceAtLeast(1)
        if (b.headerGlassView.layoutParams.height != totalHeight) {
            b.headerGlassView.updateLayoutParams { height = totalHeight }
        }
    }

    private fun syncHeaderGlass(notifyBackdrop: Boolean) {
        val b = _binding ?: return
        if (topChromeHeightPx <= 0) {
            b.headerGlassView.glassProgress = 0f
            return
        }
        val state = SearchHeaderScrollPolicy.resolveParadigmOne(
            scrollYPx = lastScrollOffset.toFloat(),
            density = resources.displayMetrics.density,
        )
        b.headerGlassView.activeSolidHeightPx = topChromeHeightPx.toFloat()
        b.headerGlassView.glassProgress = state.glassProgress
        if (notifyBackdrop && state.glassProgress > 0.001f) {
            b.headerGlassView.notifyBackdropChanged()
        }
    }

    // ==================== DiscoverBlockCallbacks ====================

    override fun onLoginClick() {
        LoginActivity.start(requireContext())
    }

    override fun onCheckinClick() {
        viewModel.performCheckin(
            onSuccess = { msg -> PmMessage.success(this, msg) },
            onError = { msg -> PmMessage.error(this, msg) },
        )
    }

    override fun onCheckinHistoryClick() {
        val act = activity ?: return
        if (!AccountSessionStore.read(act).loggedIn) {
            LoginActivity.start(act)
            return
        }
        val state = viewModel.uiState.value
        val streak = state.checkinStatus?.currentStreak ?: 0
        val totalDays = state.checkinStatus?.totalDays ?: 0
        val extraRemaining = state.quota?.extraRemaining ?: state.checkinStatus?.extraRemaining ?: 0L
        CheckinHistorySheet.show(
            activity = act,
            scope = viewLifecycleOwner.lifecycleScope,
            checkinRepository = checkinRepository,
            streak = streak,
            totalDays = totalDays,
            extraRemaining = extraRemaining,
        )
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
        if (!AccountSessionStore.read(requireContext()).loggedIn) {
            LoginActivity.start(requireContext())
            return
        }
        AccountProfileActivity.start(requireContext())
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
                PlayerActivity.startForListenTogetherJoin(act, roomId)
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

    override fun onDownloadNewSong(song: SongInfo) {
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
}
