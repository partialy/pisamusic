package cn.partialy.pm.ui.im

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment

import android.Manifest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.MotionEvent
import android.view.animation.DecelerateInterpolator
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.isVisible
import androidx.core.view.updateLayoutParams
import androidx.core.view.updatePadding
import androidx.core.widget.doAfterTextChanged
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import cn.partialy.pm.R
import cn.partialy.pm.databinding.ActivityImChatBinding
import cn.partialy.pm.im.ImApiException
import cn.partialy.pm.im.ImAttachmentUploader
import cn.partialy.pm.im.ImConnectionState
import cn.partialy.pm.im.ImConversationDto
import cn.partialy.pm.im.ImMessageDto
import cn.partialy.pm.im.ImMessageModerationAction
import cn.partialy.pm.im.ImMessagePayloadDto
import cn.partialy.pm.im.ImMessageSendStatus
import cn.partialy.pm.im.ImMessageType
import cn.partialy.pm.im.ImMessageVisibility
import cn.partialy.pm.im.ImMuteInfo
import cn.partialy.pm.im.ImRealtimeUiEvent
import cn.partialy.pm.im.ImRepository
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.network.discovery.awaitResult
import cn.partialy.pm.ui.dialog.ActionMenuItem
import cn.partialy.pm.ui.dialog.ImagePreviewDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.dialog.PmSlotDialog
import cn.partialy.pm.ui.dialog.PreviewImageItem
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenu
import cn.partialy.pm.ui.widget.anchoredmenu.PmAnchoredMenuItem
import cn.partialy.pm.ui.imageeditor.PmImageEditorContract
import cn.partialy.pm.ui.imageeditor.PmImageEditorRequest
import cn.partialy.pm.ui.imageupload.PmImageExportHelper
import cn.partialy.pm.ui.insets.PmImeActions
import cn.partialy.pm.ui.insets.PmImeAnimationStrategy
import cn.partialy.pm.ui.insets.PmImeBindingHandle
import cn.partialy.pm.ui.insets.PmImePaddingMode
import cn.partialy.pm.ui.insets.PmImeState
import cn.partialy.pm.ui.insets.PmImeWindowMode
import cn.partialy.pm.ui.insets.bindImeInsets
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import coil.load
import coil.transform.CircleCropTransformation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Named
import kotlin.math.ceil
import kotlin.math.roundToInt

/**
 * 联系作者 / 通用 IM 聊天详情页（对齐 UI_DESIGN_SPEC.md 联系作者 IM 规范）：
 * - 范式一（顶部淡蓝白氛围渐变 + 滚动清透磨砂与底部 16dp 羽化、无 MiniPlayer）；
 * - 顶栏：左返回 + 38dp 圆形头像（无右下角绿点）+ 昵称/官方标 + 单向在线状态行，右侧极简不放 ⋯；
 * - 己方消息 Telegram 四态（发送中转圈 / 灰单勾 ✓ / 品牌蓝双勾 ✓✓ / 红叉 ✕ 发送失败 + 左侧 ↻ 原 clientMessageId 幂等重发）；
 * - 无语音键输入栏：非空文字平滑弹性挤压将 + 扩张为蓝底「发送」键；+ 旋 45° 展开 4 列左对齐等高面板；
 *   表情按钮展开等高占位面板；键盘与面板等高无缝覆盖；5.5 行自适应封顶 + 超 2 行淡入 ^ 弹出 PmBottomSheet 长文编辑。
 */
@AndroidEntryPoint
class ImChatFragment : Fragment() {

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    @Inject
    lateinit var imRepository: ImRepository

    @Inject
    lateinit var imAttachmentUploader: ImAttachmentUploader

    @Inject
    @Named("cloud_asset_okhttp")
    lateinit var downloadClient: OkHttpClient

    interface Host {
        fun isLeftSearchFocused(): Boolean = false
        fun onChatInputActivated() = Unit
    }

    private var _binding: ActivityImChatBinding? = null
    private val binding get() = _binding!!
    private lateinit var adapter: ImMessageAdapter
    private lateinit var layoutManager: LinearLayoutManager
    private lateinit var trayPolicy: ImChatTrayPolicy
    private var backCallback: OnBackPressedCallback? = null
    private var embeddedInSplit: Boolean = false

    private var sendOriginalImages: Boolean = false
    private var pendingCameraUri: Uri? = null

    private val imageEditorLauncher = registerForActivityResult(PmImageEditorContract()) { result ->
        if (result == null || result.items.isEmpty()) return@registerForActivityResult
        sendOriginalImages = result.sendOriginal
        result.items.forEach { item ->
            sendAttachmentFromUri(item.outputUri, ImMessageType.IMAGE, result.sendOriginal)
        }
    }

    private val pickImagesLauncher = registerForActivityResult(ActivityResultContracts.GetMultipleContents()) { uris ->
        if (uris.isNullOrEmpty()) return@registerForActivityResult
        closePanel(animate = true)
        launchImageEditor(uris.take(9))
    }

    private val pickFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@registerForActivityResult
        closePanel(animate = true)
        sendAttachmentFromUri(uri, ImMessageType.FILE, false)
    }

    private val takePictureLauncher = registerForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (!success || uri == null) return@registerForActivityResult
        closePanel(animate = true)
        launchImageEditor(listOf(uri))
    }

    private val cameraPermissionLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            launchCameraCapture()
        } else {
            PmMessage.warning(requireActivity(), R.string.im_chat_camera_unavailable)
        }
    }

    private var imeHandle: PmImeBindingHandle? = null
    private var expandedSheet: ImExpandedComposerBottomSheet? = null

    private var selfUserId: String = ""
    private var conversationId: String = ""
    private var peerUserId: String = ""
    private var peerName: String = ""
    private var peerAvatar: String = ""
    private var isOfficialPeer: Boolean = false
    private var isArchived: Boolean = false
    private var peerOnline: Boolean = false
    private var peerMuteInfo: ImMuteInfo? = null
    private var peerMuteFetched: Boolean = false
    private var muteActionLoading: Boolean = false

    private var statusBarTopPx = 0
    private var navBottomPx = 0

    private var panelHeightAnimator: ValueAnimator? = null
    private var plusRotatedOpen: Boolean = false
    private var actionSlotSendMode: Boolean = false
    private var actionSlotAnimator: ValueAnimator? = null
    private var expandBtnShown: Boolean = false

    private var messages: List<ImMessageDto> = emptyList()
    private var snapshotSeq: Long? = null
    private var peerLastReadSeq: Long = 0L
    private var lastMarkedReadSeq: Long = 0L
    private var hasMoreHistory: Boolean = false
    private var historyOffset: Int = 0
    private var loadingInitial: Boolean = true
    private var loadingOlder: Boolean = false
    private var incomingNewCount: Int = 0
    private var nearBottom: Boolean = true

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density + 0.5f).toInt()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        _binding = ActivityImChatBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val args = arguments
        embeddedInSplit = args?.getBoolean(ARG_EMBEDDED, false) ?: false

        val session = AccountSessionStore.read(requireContext())
        if (!session.loggedIn) {
            PmMessage.warning(requireActivity(), R.string.im_login_required)
            if (!embeddedInSplit) requireActivity().finish()
            return
        }
        selfUserId = session.user.id
        conversationId = args?.getString(ARG_CONVERSATION_ID).orEmpty().trim()
        if (conversationId.isEmpty()) {
            PmMessage.error(requireActivity(), R.string.im_open_conversation_failed)
            if (!embeddedInSplit) requireActivity().finish()
            return
        }

        peerUserId = args?.getString(ARG_PEER_USER_ID).orEmpty()
        peerName = args?.getString(ARG_PEER_NAME).orEmpty()
        peerAvatar = args?.getString(ARG_PEER_AVATAR).orEmpty()
        isOfficialPeer = args?.getBoolean(ARG_IS_OFFICIAL, false) ?: false
        isArchived = args?.getBoolean(ARG_ARCHIVED, false) ?: false
        peerOnline = args?.getBoolean(ARG_PEER_ONLINE, isOfficialPeer) ?: isOfficialPeer
        syncPeerFromCoordinatorCache()

        trayPolicy = ImChatTrayPolicy(
            defaultPanelExtraHeightPx = dp(DEFAULT_PANEL_EXTRA_HEIGHT_DP),
            minValidImeExtraHeightPx = dp(MIN_VALID_IME_EXTRA_HEIGHT_DP),
            initialSavedImeHeightPx = readSavedImeHeightPx(),
        )

        if (!embeddedInSplit) {
            val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            requireActivity().enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)
        }

        binding.headerGlassView.applyAppearanceFromPrefs()
        binding.headerGlassView.bindBackdropSource(binding.backdropContainer)

        setupBackHandler()
        setupHeader()
        setupRecycler()
        setupComposer()
        setupImeAndInsets()
        observeState()

        updateInputAvailability()
        loadInitialHistory()
        refreshPeerMuteStateIfNeeded()
    }

    override fun onStart() {
        super.onStart()
        if (!embeddedInSplit) {
            imSessionCoordinator.enterImModule()
        }
    }

    override fun onResume() {
        super.onResume()
        if (conversationId.isNotEmpty()) {
            ImMessageBannerDispatcher.setActiveChatConversation(conversationId)
        }
        if (_binding != null) {
            binding.headerGlassView.applyAppearanceFromPrefs()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = true)
            updateStatusLine()
        }
    }

    override fun onPause() {
        ImMessageBannerDispatcher.setActiveChatConversation(null)
        super.onPause()
    }

    override fun onStop() {
        if (!embeddedInSplit) {
            imSessionCoordinator.leaveImModule()
        }
        super.onStop()
    }

    override fun onDestroyView() {
        backCallback?.remove()
        backCallback = null
        panelHeightAnimator?.cancel()
        panelHeightAnimator = null
        actionSlotAnimator?.cancel()
        actionSlotAnimator = null
        expandedSheet?.dismiss()
        expandedSheet = null
        imeHandle?.dispose()
        imeHandle = null
        _binding?.headerGlassView?.bindBackdropSource(null)
        _binding = null
        super.onDestroyView()
    }

    fun closePanelIfOpen() {
        if (_binding == null || !::trayPolicy.isInitialized) return
        if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
            closePanel(animate = false)
        }
    }

    fun currentConversationId(): String = conversationId

    private fun setupBackHandler() {
        val cb = object : OnBackPressedCallback(!embeddedInSplit) {
            override fun handleOnBackPressed() {
                if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
                    closePanel(animate = true)
                    return
                }
                if (!embeddedInSplit) {
                    requireActivity().finish()
                }
            }
        }
        backCallback = cb
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, cb)
    }

    private fun setupHeader() {
        if (embeddedInSplit) {
            binding.backButton.isVisible = false
            binding.chatPeerAvatar.updateLayoutParams<ViewGroup.MarginLayoutParams> {
                marginStart = dp(16)
            }
        } else {
            binding.backButton.isVisible = true
            binding.backButton.setOnClickListener {
                if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
                    closePanel(animate = true)
                } else {
                    requireActivity().finish()
                }
            }
        }
        binding.chatMoreBtn.setOnClickListener {
            showPeerMoreMenu()
        }
        renderPeerHeader()
        updateHeaderMoreVisibility()
        updateStatusLine()
    }

    private fun syncPeerFromCoordinatorCache() {
        val conv = imSessionCoordinator.conversations.value.firstOrNull { it.id == conversationId } ?: return
        val peer = conv.safePeerProfile
        if (peerUserId.isBlank() && peer.userId.isNotBlank()) peerUserId = peer.userId
        if (peerName.isBlank() && peer.displayName.isNotBlank()) peerName = peer.displayName
        if (peerAvatar.isBlank() && peer.avatarUrl.isNotBlank()) peerAvatar = peer.avatarUrl
        if (!isOfficialPeer && peer.isOfficial) isOfficialPeer = true
        if (conv.muted != null) peerMuteInfo = conv.muted
    }

    private fun canAuthorViewPeerDetail(): Boolean {
        val snap = imSessionCoordinator.unreadState.value
        return snap.isAuthorRole &&
            peerUserId.isNotBlank() &&
            peerUserId != selfUserId
    }

    private fun canAuthorMutePeer(): Boolean {
        return canAuthorViewPeerDetail() && !isArchived
    }

    private fun updateHeaderMoreVisibility() {
        if (!(_binding != null)) return
        binding.chatMoreBtn.isVisible = canAuthorViewPeerDetail()
    }

    private fun refreshPeerMuteStateIfNeeded(force: Boolean = false) {
        if (!canAuthorMutePeer()) return
        if (peerMuteFetched && !force) return
        peerMuteFetched = true
        val targetUid = peerUserId
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching { imSessionCoordinator.getUserMute(targetUid) }
                .onSuccess { info ->
                    if (peerUserId == targetUid) {
                        peerMuteInfo = info
                        updateStatusLine()
                    }
                }
        }
    }

    private fun showPeerMoreMenu() {
        if (!canAuthorViewPeerDetail()) return
        if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
            closePanel(animate = false)
        }
        PmImeActions.hide(binding.chatInputEdit)
        val items = mutableListOf(
            PmAnchoredMenuItem(
                title = getString(R.string.im_chat_action_user_detail),
                iconRes = R.drawable.ic_detail_24,
                onClick = { showPeerUserDetailSheet() },
            ),
        )
        if (canAuthorMutePeer() && !muteActionLoading) {
            val muted = peerMuteInfo?.isEffectivelyMuted() == true
            if (muted) {
                items += PmAnchoredMenuItem(
                    title = getString(R.string.im_chat_action_edit_mute),
                    iconRes = R.drawable.ic_im_mute_24,
                    onClick = { showMuteUserDialog() },
                )
                items += PmAnchoredMenuItem(
                    title = getString(R.string.im_chat_action_unmute_user),
                    iconRes = R.drawable.ic_msg_success_24,
                    onClick = { performUnmutePeer() },
                )
            } else {
                items += PmAnchoredMenuItem(
                    title = getString(R.string.im_chat_action_mute_user),
                    iconRes = R.drawable.ic_im_mute_24,
                    danger = true,
                    onClick = { showMuteUserDialog() },
                )
            }
        }
        PmAnchoredMenu.show(
            anchor = binding.chatMoreBtn,
            items = items,
        )
    }

    private fun showPeerUserDetailSheet() {
        if (!canAuthorViewPeerDetail()) return
        val targetUid = peerUserId
        ImUserDetailBottomSheet.show(
            activity = requireActivity(),
            fallbackUserId = targetUid,
            fallbackDisplayName = peerName,
            loadDetail = { imSessionCoordinator.getUserDetail(targetUid) },
        )
    }

    private fun showMuteUserDialog() {
        if (!canAuthorMutePeer()) return
        val durationOptions = listOf(
            60L * 60L * 1000L,
            24L * 60L * 60L * 1000L,
            7L * 24L * 60L * 60L * 1000L,
            null,
        )
        var selectedIndex = if (peerMuteInfo?.isEffectivelyMuted() == true && peerMuteInfo?.forever == true) 3 else 1
        var reasonInputRef: EditText? = null

        PmSlotDialog.Builder(requireActivity())
            .setContentLayout(R.layout.dialog_im_mute_user) { view, _ ->
                val titleView = view.findViewById<TextView>(R.id.muteDialogTitle)
                val statusView = view.findViewById<TextView>(R.id.muteDialogStatus)
                val reasonInput = view.findViewById<EditText>(R.id.muteReasonInput)
                reasonInputRef = reasonInput

                val displayName = peerName.trim()
                titleView.text = if (displayName.isNotEmpty()) {
                    getString(R.string.im_chat_mute_title_with_name, displayName)
                } else {
                    getString(R.string.im_chat_mute_title)
                }

                val currentMute = peerMuteInfo
                if (currentMute != null && currentMute.isEffectivelyMuted()) {
                    statusView.isVisible = true
                    statusView.text = if (currentMute.forever || currentMute.mutedUntil == null) {
                        getString(R.string.im_chat_peer_muted_forever_hint)
                    } else {
                        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                        getString(R.string.im_chat_peer_muted_until_hint, fmt.format(Date(currentMute.mutedUntil)))
                    }
                    if (currentMute.reason.isNotBlank()) {
                        reasonInput.setText(currentMute.reason)
                        reasonInput.setSelection(currentMute.reason.length)
                    }
                } else {
                    statusView.isVisible = false
                }

                val pills = listOf(
                    view.findViewById<TextView>(R.id.muteOption1h),
                    view.findViewById<TextView>(R.id.muteOption24h),
                    view.findViewById<TextView>(R.id.muteOption7d),
                    view.findViewById<TextView>(R.id.muteOptionForever),
                )
                val activeBg = ContextCompat.getColor(requireContext(), R.color.im_retry_bg)
                val activeStroke = ContextCompat.getColor(requireContext(), R.color.im_status_failed)
                val inactiveBg = ContextCompat.getColor(requireContext(), R.color.im_input_field_bg)
                val inactiveText = ContextCompat.getColor(requireContext(), R.color.im_text_secondary)
                val cornerPx = dp(10).toFloat()
                val strokePx = dp(1)

                fun refreshPills() {
                    pills.forEachIndexed { idx, pill ->
                        val active = idx == selectedIndex
                        pill.background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = cornerPx
                            setColor(if (active) activeBg else inactiveBg)
                            if (active) setStroke(strokePx, activeStroke)
                        }
                        pill.setTextColor(if (active) activeStroke else inactiveText)
                    }
                }

                pills.forEachIndexed { idx, pill ->
                    pill.setOnClickListener {
                        selectedIndex = idx
                        refreshPills()
                    }
                }
                refreshPills()
            }
            .setCancelButton(getString(R.string.cancel))
            .setConfirmButton(
                text = getString(R.string.im_chat_mute_confirm_btn),
                textColor = ContextCompat.getColor(requireContext(), R.color.im_status_failed),
                dismissOnConfirm = false,
            ) { dialog ->
                if (muteActionLoading) return@setConfirmButton
                val targetUid = peerUserId
                if (targetUid.isBlank()) {
                    dialog.dismiss()
                    return@setConfirmButton
                }
                val durationMs = durationOptions.getOrNull(selectedIndex)
                val mutedUntil = durationMs?.let { System.currentTimeMillis() + it }
                val reason = reasonInputRef?.text?.toString()?.trim().orEmpty()
                muteActionLoading = true
                viewLifecycleOwner.lifecycleScope.launch {
                    try {
                        val updated = imSessionCoordinator.muteUser(
                            userId = targetUid,
                            mutedUntil = mutedUntil,
                            reason = reason,
                        )
                        peerMuteInfo = updated
                        updateStatusLine()
                        dialog.dismiss()
                        PmMessage.success(
                            requireActivity(),
                            if (updated.forever) R.string.im_chat_mute_forever_success else R.string.im_chat_mute_success,
                        )
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (ex: Exception) {
                        PmMessage.error(requireActivity(), ex.message ?: getString(R.string.im_load_failed))
                    } finally {
                        muteActionLoading = false
                    }
                }
            }
            .show()
    }

    private fun performUnmutePeer() {
        if (!canAuthorMutePeer() || muteActionLoading) return
        val targetUid = peerUserId
        muteActionLoading = true
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                peerMuteInfo = imSessionCoordinator.unmuteUser(targetUid)
                updateStatusLine()
                PmMessage.success(requireActivity(), R.string.im_chat_unmute_success)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                PmMessage.error(requireActivity(), ex.message ?: getString(R.string.im_load_failed))
            } finally {
                muteActionLoading = false
            }
        }
    }

    private fun renderPeerHeader() {
        binding.chatPeerName.text = peerName.ifBlank {
            if (isOfficialPeer) getString(R.string.im_official_badge) else "用户"
        }
        binding.chatOfficialTag.isVisible = isOfficialPeer && !isArchived
        if (peerAvatar.isNotBlank()) {
            binding.chatPeerAvatar.load(peerAvatar) {
                transformations(CircleCropTransformation())
                placeholder(R.drawable.ic_pm_icon)
                error(R.drawable.ic_pm_icon)
            }
        } else {
            binding.chatPeerAvatar.setImageResource(R.drawable.ic_pm_icon)
        }
        if (::adapter.isInitialized) {
            adapter.updatePeerAvatar(peerAvatar)
        }
    }

    /**
     * 单向在线态展示规则：
     * - 归档历史会话：显示「历史只读会话」；
     * - 普通用户看官方作者：永远显示「● 在线」（连接中/重连中可提示连接状态）；
     * - 作者端看普通用户：按真实 peerOnline 显示「● 在线」/「离线」。
     */
    private fun updateStatusLine() {
        if (!(_binding != null)) return
        val snap = imSessionCoordinator.unreadState.value
        val conn = imSessionCoordinator.connectionState.value
        when {
            isArchived -> {
                binding.chatStatusDot.isVisible = false
                binding.chatStatusText.setText(R.string.im_status_archived_readonly)
            }
            conn == ImConnectionState.CONNECTING -> {
                binding.chatStatusDot.isVisible = true
                binding.chatStatusDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.im_offline_dot))
                binding.chatStatusText.setText(R.string.im_status_connecting)
            }
            conn == ImConnectionState.RECONNECTING -> {
                binding.chatStatusDot.isVisible = true
                binding.chatStatusDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.im_offline_dot))
                binding.chatStatusText.setText(R.string.im_status_reconnecting)
            }
            !snap.isAuthorRole -> {
                // 普通用户端看官方作者恒为在线
                binding.chatStatusDot.isVisible = true
                binding.chatStatusDot.backgroundTintList =
                    ColorStateList.valueOf(ContextCompat.getColor(requireContext(), R.color.im_online_dot))
                binding.chatStatusText.setText(R.string.im_status_online)
            }
            else -> {
                binding.chatStatusDot.isVisible = true
                binding.chatStatusDot.backgroundTintList = ColorStateList.valueOf(
                    ContextCompat.getColor(
                        requireContext(),
                        if (peerOnline) R.color.im_online_dot else R.color.im_offline_dot,
                    ),
                )
                val baseStatus = getString(if (peerOnline) R.string.im_status_online else R.string.im_status_offline)
                binding.chatStatusText.text = if (peerMuteInfo?.isEffectivelyMuted() == true) {
                    "$baseStatus · ${getString(R.string.im_chat_peer_muted_tag)}"
                } else {
                    baseStatus
                }
            }
        }
    }

    private fun resolveSelfAvatarUrl(): String {
        val snap = imSessionCoordinator.unreadState.value
        if (snap.isAuthorRole) {
            val officialAvatar = snap.author?.avatarUrl?.trim().orEmpty()
            if (officialAvatar.isNotEmpty()) return imRepository.resolveAssetUrl(officialAvatar)
        }
        val session = AccountSessionStore.read(requireContext())
        val raw = session.user.avatarUrl.ifBlank { session.user.avatar }
        return imRepository.resolveAssetUrl(raw)
    }

    private fun setupRecycler() {
        adapter = ImMessageAdapter(
            onRetryClick = ::retryFailedMessage,
            onImageClick = ::openImagePreview,
            onFileClick = ::openOrDownloadFile,
            onBubbleLongClick = ::showMessageActions,
        ).apply {
            updatePeerAvatar(peerAvatar)
            updateSelfAvatar(resolveSelfAvatarUrl())
        }
        layoutManager = LinearLayoutManager(requireContext()).apply {
            stackFromEnd = true
        }
        binding.chatRecycler.apply {
            layoutManager = this@ImChatFragment.layoutManager
            adapter = this@ImChatFragment.adapter
            itemAnimator = null
            setOnTouchListener { _, ev ->
                if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
                    if (trayPolicy.activePanel != ImChatPanelMode.NONE) closePanel(animate = true)
                    PmImeActions.hide(binding.chatInputEdit)
                }
                false
            }
            addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, oldBottom ->
                if (oldBottom > 0 && bottom > 0 && bottom < oldBottom) {
                    val delta = oldBottom - bottom
                    if (!isComputingLayout) {
                        scrollBy(0, delta)
                    } else {
                        post { scrollBy(0, delta) }
                    }
                }
                syncHeaderGlass(notifyBackdrop = true)
            }
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                    syncHeaderGlass(notifyBackdrop = true)
                    nearBottom = !recyclerView.canScrollVertically(1)
                    if (nearBottom && incomingNewCount > 0) {
                        incomingNewCount = 0
                        binding.chatNewMsgPill.isVisible = false
                        maybeMarkReadLatest()
                    }
                    // 滚动接近顶部时加载更早历史消息
                    if (dy < 0 && hasMoreHistory && !loadingOlder && !loadingInitial) {
                        val firstPos = this@ImChatFragment.layoutManager.findFirstVisibleItemPosition()
                        if (firstPos in 0..2) {
                            loadOlderHistory()
                        }
                    }
                }
            })
        }
        binding.chatNewMsgPill.setOnClickListener {
            incomingNewCount = 0
            binding.chatNewMsgPill.isVisible = false
            scrollToBottom(smooth = true)
            maybeMarkReadLatest()
        }
    }

    private fun setupComposer() {
        // 5.5 行封顶：根据真实行高与上下内边距动态限定 maxHeight，超出内部滚动
        binding.chatInputEdit.post {
            val lineH = binding.chatInputEdit.lineHeight.coerceAtLeast(dp(20))
            val verticalPad = binding.chatInputEdit.paddingTop + binding.chatInputEdit.paddingBottom
            binding.chatInputEdit.maxHeight = ceil(lineH * 5.5f).toInt() + verticalPad
        }

        binding.chatInputEdit.doAfterTextChanged { editable ->
            val text = editable?.toString().orEmpty()
            val hasContent = text.trim().isNotEmpty()
            animateActionSlot(showSend = hasContent)
            binding.chatInputEdit.post { updateExpandButtonVisibility() }
        }

        binding.chatInputEdit.setOnTouchListener { _, event ->
            if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                (activity as? Host)?.onChatInputActivated()
                if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
                    // 面板展开态点击输入框：停止任何面板动画并锁定托盘高度，由系统键盘平滑覆盖
                    panelHeightAnimator?.cancel()
                    trayPolicy.onInputTouchedWhilePanelOpen()
                }
            }
            false
        }

        binding.chatSendBtn.setOnClickListener {
            val raw = binding.chatInputEdit.text?.toString().orEmpty()
            if (raw.trim().isEmpty()) return@setOnClickListener
            sendNewTextMessage(raw, clearInput = true)
        }

        binding.chatPlusBtn.setOnClickListener {
            (activity as? Host)?.onChatInputActivated()
            togglePanel(ImChatPanelMode.MORE)
        }

        binding.chatEmojiBtn.setOnClickListener {
            (activity as? Host)?.onChatInputActivated()
            togglePanel(ImChatPanelMode.EMOJI)
        }

        binding.panelActionImage.setOnClickListener {
            if (!canSendMessages()) return@setOnClickListener
            pickImagesLauncher.launch("image/*")
        }
        binding.panelActionCamera.setOnClickListener {
            if (!canSendMessages()) return@setOnClickListener
            requestCameraAndCapture()
        }
        binding.panelActionFile.setOnClickListener {
            if (!canSendMessages()) return@setOnClickListener
            pickFileLauncher.launch(arrayOf("*/*"))
        }

        binding.chatExpandComposerBtn.setOnClickListener {
            openExpandedComposer()
        }
    }

    private fun setupImeAndInsets() {
        // 由统一底部托盘 chatPanelContainer 承载 IME 与等高面板（height = max(nav, ime, panel)），
        // 控制器仅逐帧提供实时 IME 高度，不直接改写根 padding 或施加 translationY，
        // 彻底避免消息列表延迟跳变、收起向上闪烁以及面板+键盘双重挤压。
        imeHandle = binding.imChatRoot.bindImeInsets(
            windowMode = PmImeWindowMode.ROOT_IME_PADDING,
            paddingMode = PmImePaddingMode.NONE,
            strategy = PmImeAnimationStrategy.ANIMATED_PADDING,
            targets = emptyList(),
            onSystemBarsChanged = { bars ->
                statusBarTopPx = bars.top
                navBottomPx = bars.bottom
                binding.statusBarSpacer.updateLayoutParams { height = statusBarTopPx }
                if (binding.chatPanelContainer.paddingBottom != navBottomPx) {
                    binding.chatPanelContainer.updatePadding(bottom = navBottomPx)
                }
                applyTrayHeight(trayPolicy.onSystemBars(navBottomPx))
                syncRecyclerTopPadding()
                updateGlassBounds()
                syncHeaderGlass(notifyBackdrop = true)
            },
            onInsetsApplied = { _, state -> handleImeStateChanged(state) },
            onFrameUpdate = { state -> handleImeStateChanged(state) },
        )

        binding.topChrome.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            syncRecyclerTopPadding()
            updateGlassBounds()
            syncHeaderGlass(notifyBackdrop = false)
        }
    }

    private fun handleImeStateChanged(state: PmImeState) {
        if (_binding == null) return
        if (embeddedInSplit && (activity as? Host)?.isLeftSearchFocused() == true) {
            if (trayPolicy.activePanel != ImChatPanelMode.NONE) {
                closePanel(animate = false)
            } else {
                applyTrayHeight(navBottomPx)
            }
            return
        }
        val effect = trayPolicy.onImeState(state)
        effect.persistedImeHeightPx?.let(::saveImeHeightPx)
        if (effect.shouldResetPlusRotation) {
            animatePlusRotation(rotated = false)
        }
        if (effect.shouldHidePanelVisuals) {
            syncPanelVisuals(ImChatPanelMode.NONE)
        }
        applyTrayHeight(effect.trayHeightPx)
    }

    private fun togglePanel(target: ImChatPanelMode) {
        when (trayPolicy.onTogglePanel(target)) {
            ImChatPanelToggleAction.OPEN_ANIMATED -> {
                panelHeightAnimator?.cancel()
                syncPanelVisuals(target)
                animatePlusRotation(rotated = target == ImChatPanelMode.MORE)
                val fromHeight = binding.chatPanelContainer.layoutParams.height
                    .takeIf { it > 0 }
                    ?: trayPolicy.currentTrayHeightPx()
                val toHeight = trayPolicy.resolvedPanelHeightPx()
                animatePanelHeight(fromPx = fromHeight, toPx = toHeight, durationMs = PANEL_OPEN_DURATION_MS)
            }
            ImChatPanelToggleAction.OPEN_UNDER_IME_HIDE -> {
                panelHeightAnimator?.cancel()
                syncPanelVisuals(target)
                animatePlusRotation(rotated = target == ImChatPanelMode.MORE)
                applyTrayHeight(trayPolicy.currentTrayHeightPx())
                PmImeActions.hide(binding.chatInputEdit)
            }
            ImChatPanelToggleAction.SWITCH_CONTENT -> {
                panelHeightAnimator?.cancel()
                syncPanelVisuals(target)
                animatePlusRotation(rotated = target == ImChatPanelMode.MORE)
                applyTrayHeight(trayPolicy.currentTrayHeightPx())
            }
            ImChatPanelToggleAction.CLOSE_ANIMATED -> {
                closePanel(animate = true)
            }
        }
    }

    private fun closePanel(animate: Boolean) {
        panelHeightAnimator?.cancel()
        animatePlusRotation(rotated = false)
        if (trayPolicy.activePanel == ImChatPanelMode.NONE && trayPolicy.animatedPanelHeightPx == 0) {
            syncPanelVisuals(ImChatPanelMode.NONE)
            applyTrayHeight(trayPolicy.currentTrayHeightPx())
            return
        }
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            val settled = trayPolicy.onPanelClosed()
            syncPanelVisuals(ImChatPanelMode.NONE)
            applyTrayHeight(settled)
            return
        }
        val fromHeight = binding.chatPanelContainer.layoutParams.height
            .takeIf { it > 0 }
            ?: trayPolicy.currentTrayHeightPx()
        val toHeight = maxOf(trayPolicy.navBottomPx, trayPolicy.visualImePx)
        animatePanelHeight(fromPx = fromHeight, toPx = toHeight, durationMs = PANEL_CLOSE_DURATION_MS) {
            val settled = trayPolicy.onPanelClosed()
            syncPanelVisuals(ImChatPanelMode.NONE)
            applyTrayHeight(settled)
        }
    }

    private fun animatePanelHeight(
        fromPx: Int,
        toPx: Int,
        durationMs: Long,
        onComplete: (() -> Unit)? = null,
    ) {
        panelHeightAnimator?.cancel()
        if (!ValueAnimator.areAnimatorsEnabled() || fromPx == toPx) {
            applyTrayHeight(trayPolicy.onPanelAnimationFrame(toPx))
            onComplete?.invoke()
            return
        }
        panelHeightAnimator = ValueAnimator.ofInt(fromPx, toPx).apply {
            duration = durationMs
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { anim ->
                val h = anim.animatedValue as Int
                applyTrayHeight(trayPolicy.onPanelAnimationFrame(h))
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (!cancelled) {
                        applyTrayHeight(trayPolicy.onPanelAnimationFrame(toPx))
                        onComplete?.invoke()
                    }
                }
            })
            start()
        }
    }

    private fun applyTrayHeight(heightPx: Int) {
        val target = heightPx.coerceAtLeast(0)
        if (binding.chatPanelContainer.layoutParams.height != target) {
            binding.chatPanelContainer.updateLayoutParams { height = target }
        }
    }

    private fun syncPanelVisuals(mode: ImChatPanelMode) {
        val b = _binding ?: return
        val visible = mode != ImChatPanelMode.NONE
        if (embeddedInSplit) {
            backCallback?.isEnabled = visible
        }
        b.chatMorePanel.isVisible = mode == ImChatPanelMode.MORE
        b.chatEmojiPanel.isVisible = mode == ImChatPanelMode.EMOJI
        b.chatPanelContainer.setBackgroundColor(
            ContextCompat.getColor(
                requireContext(),
                if (visible) R.color.im_panel_bg else R.color.im_input_bar_bg,
            ),
        )
    }

    private fun animatePlusRotation(rotated: Boolean) {
        if (plusRotatedOpen == rotated) return
        plusRotatedOpen = rotated
        val targetDeg = if (rotated) 45f else 0f
        if (!ValueAnimator.areAnimatorsEnabled()) {
            binding.chatPlusBtn.rotation = targetDeg
            return
        }
        binding.chatPlusBtn.animate()
            .rotation(targetDeg)
            .setDuration(200L)
            .setInterpolator(DecelerateInterpolator())
            .start()
    }

    private fun savedImePrefKey(): String = "saved_ime_height_px_${resources.configuration.orientation}"

    private fun readSavedImeHeightPx(): Int {
        return requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(savedImePrefKey(), 0)
            .coerceAtLeast(0)
    }

    private fun saveImeHeightPx(heightPx: Int) {
        if (heightPx <= 0) return
        requireContext().getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt(savedImePrefKey(), heightPx)
            .apply()
    }

    /**
     * 平滑弹性挤压动画：输入非空文字时将右侧 `+` 扩张为蓝底「发送」按钮，
     * 顺滑推挤表情图标与输入框向左收缩，严禁闪现跳变。
     */
    private fun animateActionSlot(showSend: Boolean) {
        if (actionSlotSendMode == showSend) return
        actionSlotSendMode = showSend
        if (showSend && trayPolicy.activePanel == ImChatPanelMode.MORE) {
            closePanel(animate = true)
        }

        val targetW = dp(if (showSend) 64 else 38)
        val startW = binding.chatActionSlot.layoutParams.width.takeIf { it > 0 } ?: dp(38)
        actionSlotAnimator?.cancel()

        if (!ValueAnimator.areAnimatorsEnabled()) {
            binding.chatActionSlot.updateLayoutParams { width = targetW }
            binding.chatSendBtn.isVisible = showSend
            binding.chatSendBtn.alpha = if (showSend) 1f else 0f
            binding.chatPlusBtn.isVisible = !showSend
            binding.chatPlusBtn.alpha = if (showSend) 0f else 1f
            return
        }

        binding.chatSendBtn.isVisible = true
        binding.chatPlusBtn.isVisible = true

        actionSlotAnimator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 220L
            interpolator = FastOutSlowInInterpolator()
            addUpdateListener { anim ->
                val t = anim.animatedValue as Float
                val width = (startW + (targetW - startW) * t).roundToInt()
                binding.chatActionSlot.updateLayoutParams { this.width = width }
                if (showSend) {
                    binding.chatSendBtn.alpha = t
                    binding.chatSendBtn.scaleX = 0.85f + 0.15f * t
                    binding.chatSendBtn.scaleY = 0.85f + 0.15f * t
                    binding.chatPlusBtn.alpha = 1f - t
                    binding.chatPlusBtn.scaleX = 1f - 0.25f * t
                    binding.chatPlusBtn.scaleY = 1f - 0.25f * t
                } else {
                    binding.chatSendBtn.alpha = 1f - t
                    binding.chatSendBtn.scaleX = 1f - 0.15f * t
                    binding.chatSendBtn.scaleY = 1f - 0.15f * t
                    binding.chatPlusBtn.alpha = t
                    binding.chatPlusBtn.scaleX = 0.75f + 0.25f * t
                    binding.chatPlusBtn.scaleY = 0.75f + 0.25f * t
                }
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    binding.chatActionSlot.updateLayoutParams { width = targetW }
                    binding.chatSendBtn.isVisible = showSend
                    binding.chatSendBtn.alpha = if (showSend) 1f else 0f
                    binding.chatSendBtn.scaleX = 1f
                    binding.chatSendBtn.scaleY = 1f
                    binding.chatPlusBtn.isVisible = !showSend
                    binding.chatPlusBtn.alpha = if (showSend) 0f else 1f
                    binding.chatPlusBtn.scaleX = 1f
                    binding.chatPlusBtn.scaleY = 1f
                }
            })
            start()
        }
    }

    private fun updateExpandButtonVisibility() {
        if (!(_binding != null)) return
        val lines = binding.chatInputEdit.lineCount
        val shouldShow = lines > 2
        if (expandBtnShown == shouldShow) return
        expandBtnShown = shouldShow
        if (shouldShow) {
            binding.chatExpandComposerBtn.isVisible = true
            binding.chatExpandComposerBtn.animate().alpha(1f).setDuration(160L).start()
        } else {
            binding.chatExpandComposerBtn.animate().alpha(0f).setDuration(140L).withEndAction {
                if (!expandBtnShown) binding.chatExpandComposerBtn.isVisible = false
            }.start()
        }
    }

    private fun openExpandedComposer() {
        closePanel(animate = false)
        val maxLen = imSessionCoordinator.unreadState.value.maxTextLength.coerceIn(1, 10_000)
        val sheet = ImExpandedComposerBottomSheet(
            activity = requireActivity(),
            maxTextLength = maxLen,
            onDraftChanged = { updatedDraft ->
                if (binding.chatInputEdit.text?.toString().orEmpty() != updatedDraft) {
                    binding.chatInputEdit.setText(updatedDraft)
                    binding.chatInputEdit.setSelection(updatedDraft.length)
                }
            },
            onSend = { textToSend ->
                binding.chatInputEdit.setText("")
                sendNewTextMessage(textToSend, clearInput = false)
            },
        )
        expandedSheet = sheet
        val currentText = binding.chatInputEdit.text?.toString().orEmpty()
        val sel = binding.chatInputEdit.selectionStart.takeIf { it >= 0 } ?: currentText.length
        sheet.show(currentText, sel)
    }

    private fun syncRecyclerTopPadding() {
        val topPad = binding.topChrome.height.takeIf { it > 0 } ?: (statusBarTopPx + dp(56))
        if (binding.chatRecycler.paddingTop != topPad + dp(8)) {
            binding.chatRecycler.updatePadding(top = topPad + dp(8), bottom = dp(10))
            binding.chatHistoryLoading.updateLayoutParams<android.widget.FrameLayout.LayoutParams> {
                topMargin = topPad
            }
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
        val canScrollUp = binding.chatRecycler.canScrollVertically(-1)
        binding.headerGlassView.glassProgress = if (canScrollUp) 1f else 0f
        if (notifyBackdrop) {
            binding.headerGlassView.notifyBackdropChanged()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    imSessionCoordinator.connectionState.collect {
                        updateStatusLine()
                    }
                }
                launch {
                    imSessionCoordinator.unreadState.collect { snap ->
                        if (!snap.isAuthorRole && !isArchived && snap.author != null) {
                            peerName = snap.author.displayName
                            peerAvatar = snap.author.avatarUrl
                            isOfficialPeer = snap.author.isOfficial
                            renderPeerHeader()
                        }
                        if (::adapter.isInitialized) {
                            adapter.updateSelfAvatar(resolveSelfAvatarUrl())
                        }
                        updateHeaderMoreVisibility()
                        refreshPeerMuteStateIfNeeded()
                        updateStatusLine()
                        updateInputAvailability()
                    }
                }
                launch {
                    imSessionCoordinator.conversations.collect { list ->
                        val conv = list.firstOrNull { it.id == conversationId } ?: return@collect
                        val peer = conv.safePeerProfile
                        var headerChanged = false
                        if (peerUserId.isBlank() && peer.userId.isNotBlank()) {
                            peerUserId = peer.userId
                            headerChanged = true
                        }
                        if (peerName.isBlank() && peer.displayName.isNotBlank()) {
                            peerName = peer.displayName
                            headerChanged = true
                        }
                        if (peerAvatar.isBlank() && peer.avatarUrl.isNotBlank()) {
                            peerAvatar = peer.avatarUrl
                            headerChanged = true
                        }
                        if (conv.muted != null && conv.muted != peerMuteInfo) {
                            peerMuteInfo = conv.muted
                            updateStatusLine()
                        }
                        if (headerChanged) {
                            renderPeerHeader()
                            updateHeaderMoreVisibility()
                            refreshPeerMuteStateIfNeeded()
                        }
                    }
                }
                launch {
                    imSessionCoordinator.events.collect { event ->
                        when (event) {
                            is ImRealtimeUiEvent.MessageReceived -> {
                                if (event.conversationId != conversationId) return@collect
                                val wasNearBottom = nearBottom
                                messages = ImChatTimeline.mergeMessages(messages, listOf(event.message))
                                renderMessages()
                                if (event.isFromSelf || wasNearBottom) {
                                    scrollToBottom(smooth = true)
                                    if (!event.isFromSelf) maybeMarkReadLatest()
                                } else {
                                    incomingNewCount++
                                    binding.chatNewMsgText.text = getString(R.string.im_chat_new_messages_pill, incomingNewCount)
                                    binding.chatNewMsgPill.isVisible = true
                                }
                            }
                            is ImRealtimeUiEvent.MessageUpdated -> {
                                if (event.event.conversationId != conversationId) return@collect
                                messages = ImChatTimeline.applyMessageUpdated(messages, event.event)
                                renderMessages()
                            }
                            is ImRealtimeUiEvent.ReadUpdated -> {
                                if (event.event.conversationId != conversationId) return@collect
                                if (event.event.userId != selfUserId) {
                                    peerLastReadSeq = maxOf(peerLastReadSeq, event.event.readSeq)
                                    renderMessages()
                                }
                            }
                            is ImRealtimeUiEvent.PresenceUpdated -> {
                                if (imSessionCoordinator.unreadState.value.isAuthorRole &&
                                    !isArchived &&
                                    event.event.userId == peerUserId
                                ) {
                                    peerOnline = event.event.online
                                    updateStatusLine()
                                }
                            }
                            is ImRealtimeUiEvent.ProfileUpdated -> {
                                if (!imSessionCoordinator.unreadState.value.isAuthorRole && !isArchived) {
                                    event.event.author?.let { author ->
                                        peerName = author.displayName
                                        peerAvatar = author.avatarUrl
                                        renderPeerHeader()
                                    }
                                } else if (::adapter.isInitialized) {
                                    adapter.updateSelfAvatar(resolveSelfAvatarUrl())
                                }
                            }
                            is ImRealtimeUiEvent.ConfigChanged -> {
                                if (event.epochChanged && !isArchived) {
                                    isArchived = true
                                    closePanel(animate = false)
                                    PmImeActions.hide(binding.chatInputEdit)
                                }
                                updateHeaderMoreVisibility()
                                updateStatusLine()
                                updateInputAvailability()
                            }
                            is ImRealtimeUiEvent.MuteUpdated -> {
                                if (event.event.userId == peerUserId && event.event.mute != null) {
                                    peerMuteInfo = event.event.mute
                                    updateStatusLine()
                                }
                                updateInputAvailability()
                            }
                            is ImRealtimeUiEvent.Synced -> {
                                if (event.isReconnect) {
                                    compensateAfterReconnect()
                                }
                            }
                            is ImRealtimeUiEvent.ConnectionError -> {
                                if (event.fatal) updateInputAvailability()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateInputAvailability() {
        if (!(_binding != null)) return
        val snap = imSessionCoordinator.unreadState.value
        val mute: ImMuteInfo = snap.mute
        val userMuted = !snap.isAuthorRole && mute.isEffectivelyMuted()

        when {
            isArchived -> {
                closePanel(animate = false)
                binding.chatInputBar.isVisible = false
                binding.chatNoticeBar.isVisible = true
                binding.chatNoticeBar.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.im_archive_bar_bg))
                binding.chatNoticeBar.setTextColor(ContextCompat.getColor(requireContext(), R.color.im_archive_bar_fg))
                binding.chatNoticeBar.setText(R.string.im_chat_archived_banner)
            }
            snap.available && !snap.enabled -> {
                closePanel(animate = false)
                binding.chatInputBar.isVisible = false
                binding.chatNoticeBar.isVisible = true
                binding.chatNoticeBar.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.im_archive_bar_bg))
                binding.chatNoticeBar.setTextColor(ContextCompat.getColor(requireContext(), R.color.im_archive_bar_fg))
                binding.chatNoticeBar.setText(R.string.im_chat_disabled_banner)
            }
            userMuted -> {
                closePanel(animate = false)
                binding.chatInputBar.isVisible = false
                binding.chatNoticeBar.isVisible = true
                binding.chatNoticeBar.setBackgroundColor(ContextCompat.getColor(requireContext(), R.color.im_muted_bar_bg))
                binding.chatNoticeBar.setTextColor(ContextCompat.getColor(requireContext(), R.color.im_muted_bar_fg))
                val baseMsg = if (mute.forever || mute.mutedUntil == null) {
                    getString(R.string.im_chat_muted_forever)
                } else {
                    val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
                    getString(R.string.im_chat_muted_until, fmt.format(Date(mute.mutedUntil)))
                }
                binding.chatNoticeBar.text = if (mute.reason.isNotBlank()) {
                    "$baseMsg（原因：${mute.reason}）"
                } else {
                    baseMsg
                }
            }
            else -> {
                binding.chatNoticeBar.isVisible = false
                binding.chatInputBar.isVisible = true
            }
        }
    }

    private fun loadInitialHistory() {
        loadingInitial = true
        binding.chatInitialLoading.isVisible = true
        binding.chatEmptyHint.isVisible = false
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.fetchMessagesHistory(
                    conversationId = conversationId,
                    offset = 0,
                    limit = PAGE_LIMIT,
                    snapshotSeq = null,
                )
                snapshotSeq = page.snapshotSeq
                peerLastReadSeq = maxOf(peerLastReadSeq, page.peerLastReadSeq)
                lastMarkedReadSeq = maxOf(lastMarkedReadSeq, page.selfLastReadSeq)
                hasMoreHistory = page.hasMore
                historyOffset = page.list.size
                messages = ImChatTimeline.mergeMessages(messages, page.list)
                renderMessages()
                scrollToBottom(smooth = false)
                maybeMarkReadLatest()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                PmMessage.error(requireActivity(), ex.message ?: getString(R.string.im_load_failed))
            } finally {
                loadingInitial = false
                binding.chatInitialLoading.isVisible = false
                binding.chatEmptyHint.isVisible = messages.isEmpty()
                syncHeaderGlass(notifyBackdrop = true)
            }
        }
    }

    private fun loadOlderHistory() {
        if (loadingOlder || !hasMoreHistory) return
        val snapSeq = snapshotSeq ?: return
        loadingOlder = true
        binding.chatHistoryLoading.isVisible = true

        // 记录锚点位置，拉取更早消息后还原滚动位置避免跳顶
        val firstVisiblePos = layoutManager.findFirstVisibleItemPosition()
        val firstViewTop = layoutManager.findViewByPosition(firstVisiblePos)?.top ?: 0
        val anchorStableId = if (firstVisiblePos in 0 until adapter.itemCount) {
            adapter.currentList.getOrNull(firstVisiblePos)?.stableId
        } else {
            null
        }

        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val page = imSessionCoordinator.fetchMessagesHistory(
                    conversationId = conversationId,
                    offset = historyOffset,
                    limit = PAGE_LIMIT,
                    snapshotSeq = snapSeq,
                )
                hasMoreHistory = page.hasMore
                historyOffset += page.list.size
                peerLastReadSeq = maxOf(peerLastReadSeq, page.peerLastReadSeq)
                messages = ImChatTimeline.mergeMessages(page.list, messages)
                val rows = ImChatTimeline.buildRows(messages, selfUserId, peerLastReadSeq)
                adapter.submitList(rows) {
                    if (anchorStableId != null) {
                        val newIdx = rows.indexOfFirst { it.stableId == anchorStableId }
                        if (newIdx >= 0) {
                            layoutManager.scrollToPositionWithOffset(newIdx, firstViewTop)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                /* ignore */
            } finally {
                loadingOlder = false
                binding.chatHistoryLoading.isVisible = false
            }
        }
    }

    /** 断线重连后基于当前最大服务端 seq 拉取 afterSeq 增量补偿，绝不丢消息。 */
    private fun compensateAfterReconnect() {
        val maxServerSeq = messages.maxOfOrNull { it.seq } ?: 0L
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                val page = imSessionCoordinator.fetchMessagesAfterSeq(
                    conversationId = conversationId,
                    afterSeq = maxServerSeq,
                    limit = 100,
                )
                peerLastReadSeq = maxOf(peerLastReadSeq, page.peerLastReadSeq)
                if (page.list.isNotEmpty()) {
                    messages = ImChatTimeline.mergeMessages(messages, page.list)
                    renderMessages()
                    if (nearBottom) {
                        scrollToBottom(smooth = false)
                        maybeMarkReadLatest()
                    }
                } else {
                    renderMessages()
                }
            }
        }
    }

    private fun sendNewTextMessage(rawText: String, clearInput: Boolean) {
        val trimmed = rawText.trim()
        if (trimmed.isEmpty()) return
        val maxLen = imSessionCoordinator.unreadState.value.maxTextLength.coerceIn(1, 10_000)
        if (ImChatTimeline.unicodeLength(trimmed) > maxLen) {
            PmMessage.warning(requireActivity(), getString(R.string.im_chat_too_long, maxLen))
            return
        }
        if (clearInput) {
            binding.chatInputEdit.setText("")
        }
        val cid = UUID.randomUUID().toString()
        val pending = ImMessageDto(
            id = "",
            conversationId = conversationId,
            seq = 0L,
            senderUserId = selfUserId,
            clientMessageId = cid,
            messageType = "text",
            content = trimmed,
            createdAt = System.currentTimeMillis(),
            localStatus = ImMessageSendStatus.SENDING,
        )
        messages = ImChatTimeline.mergeMessages(messages, listOf(pending))
        renderMessages()
        scrollToBottom(smooth = true)
        dispatchSend(pending)
    }

    /** 点击失败气泡左侧重发按钮：严格沿用原 clientMessageId 幂等重发。 */
    private fun retryFailedMessage(failed: ImMessageDto) {
        if (failed.messageType == ImMessageType.TEXT) {
            val cid = failed.clientMessageId.ifBlank { UUID.randomUUID().toString() }
            val retrying = failed.copy(
                clientMessageId = cid,
                localStatus = ImMessageSendStatus.SENDING,
                failureReason = null,
            )
            messages = ImChatTimeline.mergeMessages(messages, listOf(retrying))
            renderMessages()
            dispatchSend(retrying)
            return
        }

        val uploadedFileId = failed.localFileId?.takeIf { it.isNotBlank() }
        if (uploadedFileId != null) {
            val cid = failed.clientMessageId.ifBlank { UUID.randomUUID().toString() }
            val retrying = failed.copy(
                clientMessageId = cid,
                localStatus = ImMessageSendStatus.SENDING,
                localUploadPercent = 100,
                failureReason = null,
            )
            messages = ImChatTimeline.mergeMessages(messages, listOf(retrying))
            renderMessages()
            dispatchAttachmentMessageSend(retrying, uploadedFileId)
            return
        }

        val localUri = failed.localPreviewUri?.takeIf { it.isNotBlank() }?.let(Uri::parse)
        if (localUri != null) {
            messages = messages.filterNot { it.clientMessageId == failed.clientMessageId && it.seq <= 0L }
            renderMessages()
            sendAttachmentFromUri(
                uri = localUri,
                kind = failed.messageType,
                sendOriginal = failed.localIsOriginal == true,
            )
            return
        }
        PmMessage.warning(requireActivity(), R.string.im_chat_retry_pick_again)
    }

    private fun canSendMessages(): Boolean {
        val snap = imSessionCoordinator.unreadState.value
        val userMuted = !snap.isAuthorRole && snap.mute.isEffectivelyMuted()
        if (isArchived || (snap.available && !snap.enabled) || userMuted) {
            updateInputAvailability()
            return false
        }
        return true
    }

    private fun requestCameraAndCapture() {
        val granted = ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            launchCameraCapture()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun launchImageEditor(uris: List<Uri>) {
        if (uris.isEmpty()) return
        imageEditorLauncher.launch(
            PmImageEditorRequest(
                uris = uris,
                initialIndex = 0,
                allowOriginalToggle = true,
                initialSendOriginal = sendOriginalImages,
                confirmButtonText = getString(R.string.im_chat_send),
                enableCrop = true,
                enableDoodle = true,
                enableMosaic = true,
            ),
        )
    }

    private fun launchCameraCapture() {
        try {
            val dir = File(requireContext().cacheDir, "im_camera").apply { mkdirs() }
            val outFile = File(dir, "im_${System.currentTimeMillis()}.jpg")
            val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", outFile)
            pendingCameraUri = uri
            takePictureLauncher.launch(uri)
        } catch (_: Exception) {
            pendingCameraUri = null
            PmMessage.warning(requireActivity(), R.string.im_chat_camera_unavailable)
        }
    }

    private fun sendAttachmentFromUri(uri: Uri, kind: String, sendOriginal: Boolean) {
        if (!canSendMessages()) return
        val policy = imSessionCoordinator.unreadState.value.effectiveAttachmentPolicy
        val cid = UUID.randomUUID().toString()

        viewLifecycleOwner.lifecycleScope.launch {
            var localPlaceholder: ImMessageDto? = null
            var uploadedFileId: String? = null
            try {
                val prepared = imAttachmentUploader.inspectAndPrepare(
                    uri = uri,
                    kind = kind,
                    sendOriginal = sendOriginal,
                    policy = policy,
                )
                val optimisticPayload = ImMessagePayloadDto(
                    kind = kind,
                    fileId = "",
                    url = "",
                    fileName = prepared.displayName,
                    ext = prepared.ext,
                    mimeType = prepared.mimeType,
                    fileSize = prepared.fileSize,
                    width = prepared.width,
                    height = prepared.height,
                    isOriginal = prepared.isOriginal,
                )
                val pending = ImMessageDto(
                    id = "",
                    conversationId = conversationId,
                    seq = 0L,
                    senderUserId = selfUserId,
                    clientMessageId = cid,
                    messageType = kind,
                    content = if (kind == ImMessageType.IMAGE) "[图片]" else "[文件] ${prepared.displayName}",
                    payload = optimisticPayload,
                    createdAt = System.currentTimeMillis(),
                    localStatus = ImMessageSendStatus.SENDING,
                    localUploadPercent = 0,
                    localIsOriginal = prepared.isOriginal,
                    localPreviewUri = uri.toString(),
                )
                localPlaceholder = pending
                messages = ImChatTimeline.mergeMessages(messages, listOf(pending))
                renderMessages()
                scrollToBottom(smooth = true)

                var lastReportedPct = -1
                val completed = imAttachmentUploader.upload(
                    conversationId = conversationId,
                    prepared = prepared,
                ) { pct ->
                    if (pct != lastReportedPct && (pct == 0 || pct == 100 || pct - lastReportedPct >= 3)) {
                        lastReportedPct = pct
                        activity?.runOnUiThread { if (_binding == null) return@runOnUiThread;
                            updateLocalUploadProgress(cid, pct)
                        }
                    }
                }
                uploadedFileId = completed.fileId

                val res = imSessionCoordinator.sendAttachmentMessage(
                    conversationId = conversationId,
                    messageType = kind,
                    fileId = completed.fileId,
                    isOriginal = prepared.isOriginal,
                    clientMessageId = cid,
                )
                messages = ImChatTimeline.mergeMessages(messages, listOf(res.message))
                lastMarkedReadSeq = maxOf(lastMarkedReadSeq, res.message.seq)
                renderMessages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                localPlaceholder?.let {
                    markLocalFailed(it.copy(localFileId = uploadedFileId), ex.message)
                }
                PmMessage.error(requireActivity(), ex.message)
                handleSendApiSideEffects(ex)
            } catch (ex: Exception) {
                val errMsg = ex.message?.takeIf { it.isNotBlank() } ?: getString(R.string.im_chat_send_failed)
                localPlaceholder?.let {
                    markLocalFailed(it.copy(localFileId = uploadedFileId), errMsg)
                }
                PmMessage.error(requireActivity(), errMsg)
            }
        }
    }

    private fun dispatchAttachmentMessageSend(localMsg: ImMessageDto, fileId: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val res = imSessionCoordinator.sendAttachmentMessage(
                    conversationId = conversationId,
                    messageType = localMsg.messageType,
                    fileId = fileId,
                    isOriginal = localMsg.localIsOriginal,
                    clientMessageId = localMsg.clientMessageId,
                )
                messages = ImChatTimeline.mergeMessages(messages, listOf(res.message))
                lastMarkedReadSeq = maxOf(lastMarkedReadSeq, res.message.seq)
                renderMessages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                markLocalFailed(localMsg, ex.message)
                PmMessage.error(requireActivity(), ex.message)
                handleSendApiSideEffects(ex)
            } catch (ex: Exception) {
                markLocalFailed(localMsg, ex.message ?: getString(R.string.im_chat_send_failed))
            }
        }
    }

    private fun updateLocalUploadProgress(clientMessageId: String, percent: Int) {
        var changed = false
        val updated = messages.map { msg ->
            if (msg.clientMessageId == clientMessageId && msg.seq <= 0L && msg.localUploadPercent != percent) {
                changed = true
                msg.copy(localUploadPercent = percent)
            } else {
                msg
            }
        }
        if (changed) {
            messages = updated
            renderMessages()
        }
    }

    private fun dispatchSend(localMsg: ImMessageDto) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val res = imSessionCoordinator.sendTextMessage(
                    conversationId = conversationId,
                    content = localMsg.content,
                    clientMessageId = localMsg.clientMessageId,
                )
                messages = ImChatTimeline.mergeMessages(messages, listOf(res.message))
                lastMarkedReadSeq = maxOf(lastMarkedReadSeq, res.message.seq)
                renderMessages()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: ImApiException) {
                markLocalFailed(localMsg, ex.message)
                PmMessage.error(requireActivity(), ex.message)
                handleSendApiSideEffects(ex)
            } catch (ex: Exception) {
                markLocalFailed(localMsg, ex.message ?: getString(R.string.im_chat_send_failed))
            }
        }
    }

    private fun handleSendApiSideEffects(ex: ImApiException) {
        if (ex.isMuted) {
            imSessionCoordinator.unreadStore.applyMuteUpdated(
                selfUserId,
                ImMuteInfo(
                    muted = true,
                    mutedUntil = ex.mutedUntil,
                    forever = ex.muteForever,
                    reason = ex.muteReason,
                ),
            )
            updateInputAvailability()
        } else if (ex.isArchived) {
            isArchived = true
            updateStatusLine()
            updateInputAvailability()
        }
    }

    private fun markLocalFailed(localMsg: ImMessageDto, reason: String) {
        val failed = localMsg.copy(
            localStatus = ImMessageSendStatus.FAILED,
            failureReason = reason,
        )
        messages = ImChatTimeline.mergeMessages(messages, listOf(failed))
        renderMessages()
    }

    private fun maybeMarkReadLatest() {
        val maxServerSeq = messages.maxOfOrNull { it.seq } ?: 0L
        if (maxServerSeq <= 0L || maxServerSeq <= lastMarkedReadSeq) return
        lastMarkedReadSeq = maxServerSeq
        viewLifecycleOwner.lifecycleScope.launch {
            runCatching {
                imSessionCoordinator.markConversationRead(conversationId, maxServerSeq)
            }
        }
    }

    private fun openImagePreview(targetMsg: ImMessageDto) {
        val imageMsgs = messages.filter { it.isImage && (!it.payload?.url.isNullOrBlank() || !it.localPreviewUri.isNullOrBlank()) }
        if (imageMsgs.isEmpty()) return
        val items = imageMsgs.map { msg ->
            val data: Any = msg.payload?.url?.takeIf { it.isNotBlank() }
                ?: Uri.parse(msg.localPreviewUri.orEmpty())
            PreviewImageItem(data = data, width = msg.payload?.width, height = msg.payload?.height)
        }
        val index = imageMsgs.indexOfFirst { ImChatTimeline.identityKey(it) == ImChatTimeline.identityKey(targetMsg) }
            .coerceAtLeast(0)
        ImagePreviewDialog.show(
            context = requireActivity(),
            items = items,
            initialIndex = index,
            title = peerName.ifBlank { getString(R.string.im_chat_panel_image) },
            disableDiskCache = true,
        )
    }

    private fun saveImageToGallery(msg: ImMessageDto) {
        val url = msg.payload?.url?.trim().orEmpty()
        if (url.isEmpty()) return
        val appContext = requireContext().applicationContext
        val limit = imSessionCoordinator.unreadState.value.effectiveAttachmentPolicy.imageMaxSizeBytes
        viewLifecycleOwner.lifecycleScope.launch {
            val saved = try {
                val req = Request.Builder().url(url).get().build()
                val call = downloadClient.newCall(req)
                call.awaitResult { response ->
                    if (!response.isSuccessful) return@awaitResult false
                    val body = response.body ?: return@awaitResult false
                    if (body.contentLength() > limit) return@awaitResult false
                    val safeExt = msg.payload?.ext?.takeIf { it.isNotBlank() } ?: "webp"
                    val fileName = msg.payload?.fileName?.takeIf { it.isNotBlank() }
                        ?: "pisa_im_${System.currentTimeMillis()}.$safeExt"
                    val mime = response.header("Content-Type") ?: msg.payload?.mimeType ?: "image/webp"
                    PmImageExportHelper.saveToGallery(appContext, fileName, mime) { output ->
                        body.byteStream().use { input ->
                            val buffer = ByteArray(32 * 1024)
                            var total = 0L
                            while (!call.isCanceled()) {
                                val count = input.read(buffer)
                                if (count < 0) break
                                if (count > limit - total) return@saveToGallery false
                                output.write(buffer, 0, count)
                                total += count
                            }
                            !call.isCanceled() && total > 0 && (body.contentLength() < 0 || total == body.contentLength())
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                false
            }
            if (saved) {
                PmMessage.success(requireActivity(), R.string.im_chat_image_saved)
            } else {
                PmMessage.error(requireActivity(), R.string.im_chat_image_save_failed)
            }
        }
    }

    private fun openOrDownloadFile(msg: ImMessageDto) {
        val payload = msg.payload ?: return
        val url = payload.url.trim()
        if (url.isEmpty()) return
        val safeName = payload.fileName
            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            .trim()
            .ifBlank { "im_file_${payload.fileId.ifBlank { msg.id }}" }
        val targetDir = File(requireContext().cacheDir, "im_files").apply { mkdirs() }
        val keyPrefix = payload.fileId.take(8).ifBlank { msg.id.take(8) }
        val targetFile = File(targetDir, "${keyPrefix}_$safeName")

        viewLifecycleOwner.lifecycleScope.launch {
            val localFile = if (targetFile.isFile && targetFile.length() > 0L && (payload.fileSize <= 0L || targetFile.length() == payload.fileSize)) {
                targetFile
            } else {
                PmMessage.info(requireActivity(), R.string.im_chat_file_downloading)
                withContext(Dispatchers.IO) {
                    runCatching {
                        val tmp = File(targetDir, "${targetFile.name}.part")
                        val req = Request.Builder().url(url).get().build()
                        downloadClient.newCall(req).execute().use { resp ->
                            if (!resp.isSuccessful) error("HTTP ${resp.code}")
                            val input = resp.body?.byteStream() ?: error("empty")
                            tmp.outputStream().use { out -> input.copyTo(out, 32 * 1024) }
                        }
                        if (targetFile.exists()) targetFile.delete()
                        if (!tmp.renameTo(targetFile)) tmp.copyTo(targetFile, overwrite = true).also { tmp.delete() }
                        targetFile
                    }.getOrNull()
                }
            }

            if (localFile == null || !localFile.isFile) {
                PmMessage.error(requireActivity(), R.string.im_chat_file_download_failed)
                return@launch
            }

            try {
                val uri = FileProvider.getUriForFile(requireContext(), "${requireContext().packageName}.fileprovider", localFile)
                val mime = payload.mimeType.takeIf { it.isNotBlank() } ?: "*/*"
                val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, mime)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                startActivity(Intent.createChooser(viewIntent, safeName))
            } catch (_: ActivityNotFoundException) {
                PmMessage.warning(requireActivity(), R.string.im_chat_file_no_app)
            } catch (_: Exception) {
                runCatching {
                    startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                }.onFailure {
                    PmMessage.warning(requireActivity(), R.string.im_chat_file_no_app)
                }
            }
        }
    }

    private fun showMessageActions(msg: ImMessageDto) {
        val items = mutableListOf<ActionMenuItem>()

        when (msg.messageType) {
            ImMessageType.IMAGE -> {
                if (!msg.payload?.url.isNullOrBlank() || !msg.localPreviewUri.isNullOrBlank()) {
                    items += ActionMenuItem(
                        iconRes = R.drawable.ic_image_24,
                        text = getString(R.string.im_chat_action_preview_image),
                        onClick = { openImagePreview(msg) },
                    )
                }
                if (!msg.payload?.url.isNullOrBlank()) {
                    items += ActionMenuItem(
                        iconRes = R.drawable.ic_download_24,
                        text = getString(R.string.im_chat_action_save_image),
                        onClick = { saveImageToGallery(msg) },
                    )
                }
            }
            ImMessageType.FILE -> {
                if (!msg.payload?.url.isNullOrBlank()) {
                    items += ActionMenuItem(
                        iconRes = R.drawable.ic_download_24,
                        text = getString(R.string.im_chat_action_open_file),
                        onClick = { openOrDownloadFile(msg) },
                    )
                }
            }
            else -> {
                items += ActionMenuItem(
                    iconRes = R.drawable.ic_copy_24,
                    text = getString(R.string.im_chat_action_copy),
                    onClick = { copyMessageContent(msg) },
                )
            }
        }

        val isAuthor = imSessionCoordinator.unreadState.value.isAuthorRole
        if (isAuthor && !isArchived && msg.id.isNotBlank() && msg.seq > 0L) {
            if (msg.isHidden) {
                items += ActionMenuItem(
                    iconRes = R.drawable.ic_im_eye_24,
                    text = getString(R.string.im_chat_action_unhide),
                    onClick = { performModeration(msg, ImMessageModerationAction.UNHIDE) },
                )
            } else {
                items += ActionMenuItem(
                    iconRes = R.drawable.ic_im_eye_off_24,
                    text = getString(R.string.im_chat_action_hide),
                    onClick = { performModeration(msg, ImMessageModerationAction.HIDE) },
                )
            }
            items += ActionMenuItem(
                iconRes = R.drawable.ic_delete_24,
                text = getString(R.string.im_chat_action_delete),
                colorRes = R.color.im_status_failed,
                onClick = { confirmDeleteMessage(msg) },
            )
        }

        if (items.isEmpty()) return
        ImMessageActionSheet.show(requireActivity(), msg.displayPreview(), items)
    }

    private fun confirmDeleteMessage(msg: ImMessageDto) {
        PmMinimalDialog.show(
            context = requireActivity(),
            title = getString(R.string.im_chat_delete_title),
            message = getString(R.string.im_chat_delete_confirm_msg),
            confirmText = getString(R.string.im_chat_delete_confirm_btn),
            confirmColor = ContextCompat.getColor(requireContext(), R.color.im_status_failed),
            onConfirm = { performModeration(msg, ImMessageModerationAction.DELETE) },
        )
    }

    private fun performModeration(msg: ImMessageDto, action: String) {
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                val res = imSessionCoordinator.moderateMessage(
                    conversationId = conversationId,
                    messageId = msg.id,
                    action = action,
                )
                messages = if (action == ImMessageModerationAction.DELETE) {
                    messages.filterNot { it.id == msg.id }
                } else {
                    messages.map { item ->
                        if (item.id == msg.id) item.copy(visibility = res.visibility) else item
                    }
                }
                renderMessages()
                when (action) {
                    ImMessageModerationAction.HIDE -> PmMessage.success(requireActivity(), R.string.im_chat_hide_success)
                    ImMessageModerationAction.UNHIDE -> PmMessage.success(requireActivity(), R.string.im_chat_unhide_success)
                    ImMessageModerationAction.DELETE -> PmMessage.success(requireActivity(), R.string.im_chat_delete_success)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (ex: Exception) {
                PmMessage.error(requireActivity(), ex.message ?: getString(R.string.im_load_failed))
            }
        }
    }

    private fun copyMessageContent(msg: ImMessageDto) {
        val cm = requireContext().getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        cm.setPrimaryClip(ClipData.newPlainText("im_message", msg.content))
        PmMessage.info(requireActivity(), R.string.im_chat_copied)
    }

    private fun renderMessages() {
        if (!::adapter.isInitialized) return
        val rows = ImChatTimeline.buildRows(messages, selfUserId, peerLastReadSeq)
        binding.chatEmptyHint.isVisible = !loadingInitial && rows.isEmpty()
        adapter.submitList(rows)
    }

    private fun scrollToBottom(smooth: Boolean) {
        val count = adapter.itemCount
        if (count <= 0) return
        if (smooth) {
            binding.chatRecycler.smoothScrollToPosition(count - 1)
        } else {
            layoutManager.scrollToPositionWithOffset(count - 1, 0)
        }
    }

    companion object {
        private const val PAGE_LIMIT = 30
        private const val PREFS_NAME = "pm_im_chat_prefs"
        private const val DEFAULT_PANEL_EXTRA_HEIGHT_DP = 300
        private const val MIN_VALID_IME_EXTRA_HEIGHT_DP = 150
        private const val PANEL_OPEN_DURATION_MS = 240L
        private const val PANEL_CLOSE_DURATION_MS = 210L

        const val ARG_CONVERSATION_ID = "arg_im_conversation_id"
        const val ARG_PEER_USER_ID = "arg_im_peer_user_id"
        const val ARG_PEER_NAME = "arg_im_peer_name"
        const val ARG_PEER_AVATAR = "arg_im_peer_avatar"
        const val ARG_IS_OFFICIAL = "arg_im_is_official"
        const val ARG_ARCHIVED = "arg_im_archived"
        const val ARG_PEER_ONLINE = "arg_im_peer_online"
        const val ARG_EMBEDDED = "arg_im_embedded"

        fun newInstance(conv: ImConversationDto, embedded: Boolean): ImChatFragment {
            val peer = conv.safePeerProfile
            return newInstance(
                conversationId = conv.id?.trim().orEmpty(),
                peerUserId = peer.userId,
                peerName = peer.displayName,
                peerAvatar = peer.avatarUrl,
                isOfficial = peer.isOfficial,
                archived = conv.archived,
                peerOnline = conv.safePresence.online,
                embedded = embedded,
            )
        }

        fun newInstance(
            conversationId: String,
            peerUserId: String = "",
            peerName: String = "",
            peerAvatar: String = "",
            isOfficial: Boolean = false,
            archived: Boolean = false,
            peerOnline: Boolean = false,
            embedded: Boolean = false,
        ): ImChatFragment = ImChatFragment().apply {
            arguments = Bundle().apply {
                putString(ARG_CONVERSATION_ID, conversationId)
                putString(ARG_PEER_USER_ID, peerUserId)
                putString(ARG_PEER_NAME, peerName)
                putString(ARG_PEER_AVATAR, peerAvatar)
                putBoolean(ARG_IS_OFFICIAL, isOfficial)
                putBoolean(ARG_ARCHIVED, archived)
                putBoolean(ARG_PEER_ONLINE, peerOnline)
                putBoolean(ARG_EMBEDDED, embedded)
            }
        }
    }
}
