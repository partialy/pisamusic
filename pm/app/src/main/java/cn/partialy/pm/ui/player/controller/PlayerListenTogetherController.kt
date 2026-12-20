package cn.partialy.pm.ui.player.controller

import android.app.Dialog
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.view.View
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.PortraitCaptureActivity
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.ListenTogetherMember
import cn.partialy.pm.listen.ListenTogetherMessageType
import cn.partialy.pm.listen.ListenTogetherRoom
import cn.partialy.pm.listen.ListenTogetherScanLink
import cn.partialy.pm.listen.ListenTogetherState
import cn.partialy.pm.listen.ListenTogetherUiEvent
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.share.ShareLink
import cn.partialy.pm.ui.dialog.ListenTogetherBottomSheet
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.PlayerPagesController
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.imageview.ShapeableImageView
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch

/**
 * 播放页一起听控制器：管理顶部房间胶囊、成员头像、房间创建/加入/管理 Sheet、扫码与切房确认。
 */
internal class PlayerListenTogetherController(
    private val activity: FragmentActivity,
    private val binding: ActivityPlayerBinding,
    private val pages: PlayerPagesController,
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
    private val onLaunchScanner: (ScanOptions) -> Unit,
    private val onQueueUpdated: () -> Unit,
    private val onSpacingChanged: () -> Unit,
    private val onTransitionLockChanged: (Boolean) -> Unit = {},
) {
    private val listenTogetherSheet = ListenTogetherBottomSheet(
        activity = activity,
        musicController = musicController,
        listenTogetherManager = listenTogetherManager,
        onOpenScanner = ::openScanner,
    )
    private var pendingListenTogetherRoomId: String? = null
    private var waitingForListenTogetherLogin = false
    private var switchListenTogetherDialog: Dialog? = null

    fun startObserving() {
        activity.lifecycleScope.launch {
            listenTogetherManager.state.collect { state ->
                renderChip(state)
                onQueueUpdated()
                applyTransitionLock(state.pendingTransition && state.enabled)
            }
        }
        activity.lifecycleScope.launch {
            listenTogetherManager.uiEvents.collect { event ->
                when (event) {
                    is ListenTogetherUiEvent.Message -> {
                        when (event.type) {
                            ListenTogetherMessageType.INFO -> PmMessage.info(activity, event.message)
                            ListenTogetherMessageType.SUCCESS -> PmMessage.success(activity, event.message)
                            ListenTogetherMessageType.WARNING -> PmMessage.warning(activity, event.message)
                            ListenTogetherMessageType.ERROR -> PmMessage.error(activity, event.message)
                        }
                    }
                    is ListenTogetherUiEvent.RequireLogin -> {
                        PmMessage.warning(activity, event.message)
                        LoginActivity.start(activity)
                    }
                    is ListenTogetherUiEvent.ConfirmReplaceRoom -> {
                        showReplaceRoomDialog(event.message)
                    }
                }
            }
        }
    }

    fun onResume() {
        if (waitingForListenTogetherLogin && AccountSessionStore.read(activity).loggedIn) {
            waitingForListenTogetherLogin = false
            attemptPendingJoin()
        }
    }

    fun consumePendingJoin(intent: Intent?, extraKey: String) {
        val roomId = intent?.getStringExtra(extraKey)?.trim().orEmpty()
        if (roomId.isEmpty()) return
        intent?.removeExtra(extraKey)
        queueJoin(roomId)
    }

    fun handleScanContent(raw: String) {
        when (val action = ListenTogetherScanLink.parse(raw)) {
            is ListenTogetherScanLink.Action.JoinRoom -> queueJoin(action.roomId)
            null -> {
                val share = ShareLink.parse(raw)
                if (share != null) {
                    ShareDetailActivity.start(activity, share.uuid)
                } else {
                    PmMessage.warning(activity, R.string.listen_together_scan_invalid)
                }
            }
        }
    }

    fun showSheet() {
        listenTogetherSheet.show()
    }

    fun dismissDialogs() {
        listenTogetherSheet.dismiss()
        switchListenTogetherDialog?.dismiss()
        switchListenTogetherDialog = null
    }

    fun release() {
        dismissDialogs()
    }

    private fun queueJoin(roomId: String) {
        pendingListenTogetherRoomId = roomId
        waitingForListenTogetherLogin = false
        attemptPendingJoin()
    }

    private fun attemptPendingJoin() {
        val targetRoomId = pendingListenTogetherRoomId ?: return
        if (!AccountSessionStore.read(activity).loggedIn) {
            waitingForListenTogetherLogin = true
            LoginActivity.start(activity)
            return
        }

        val currentRoomId = listenTogetherManager.state.value.room?.roomId
        if (currentRoomId == targetRoomId) {
            pendingListenTogetherRoomId = null
            showSheet()
            return
        }
        if (currentRoomId != null) {
            showSwitchRoomDialog(targetRoomId)
            return
        }

        pendingListenTogetherRoomId = null
        activity.lifecycleScope.launch { listenTogetherManager.joinRoom(targetRoomId) }
    }

    private fun showSwitchRoomDialog(targetRoomId: String) {
        if (switchListenTogetherDialog?.isShowing == true) return
        switchListenTogetherDialog = PmMinimalDialog.show(
            context = activity,
            title = activity.getString(R.string.listen_together_switch_room_title),
            message = activity.getString(R.string.listen_together_switch_room_confirm, targetRoomId),
            cancelText = activity.getString(R.string.listen_together_cancel),
            confirmText = activity.getString(R.string.listen_together_confirm),
            onCancel = { pendingListenTogetherRoomId = null },
            onConfirm = {
                pendingListenTogetherRoomId = null
                activity.lifecycleScope.launch { listenTogetherManager.switchRoom(targetRoomId) }
            },
        ).also { dialog ->
            dialog.setOnDismissListener {
                if (switchListenTogetherDialog === dialog) switchListenTogetherDialog = null
            }
        }
    }

    private fun showReplaceRoomDialog(message: String) {
        PmMinimalDialog.show(
            context = activity,
            title = activity.getString(R.string.listen_together_create_new_room),
            message = message,
            cancelText = activity.getString(R.string.cancel),
            confirmText = activity.getString(R.string.dialog_ok),
            onConfirm = {
                activity.lifecycleScope.launch {
                    listenTogetherManager.createRoom(
                        currentSong = musicController.currentSong.value,
                        replaceExisting = true,
                    )
                }
            },
        )
    }

    private fun openScanner() {
        val options = ScanOptions().apply {
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt(activity.getString(R.string.drawer_scan_prompt))
            setBeepEnabled(false)
            setOrientationLocked(true)
            setCaptureActivity(PortraitCaptureActivity::class.java)
        }
        onLaunchScanner(options)
        AppActivityTransitions.applyForward(activity)
    }

    private fun renderChip(state: ListenTogetherState) {
        val room = state.room
        pages.setTogetherActive(room != null)
        if (room == null) {
            binding.listenTogetherChip.visibility = View.GONE
            onSpacingChanged()
            return
        }
        binding.listenTogetherChip.visibility = View.VISIBLE
        onSpacingChanged()
        binding.listenTogetherChipPeopleText.text = activity.getString(
            R.string.listen_together_people_active,
            room.displayPeople(),
        )
        val latencyMs = state.latencyMs
        val latencyReady = state.socketConnected && latencyMs != null
        binding.listenTogetherChipLatencyText.text = if (latencyReady) {
            activity.getString(R.string.common_milliseconds_value, latencyMs)
        } else {
            activity.getString(R.string.common_milliseconds_pending)
        }
        applyChipStatus(latencyReady)
        bindChipAvatars(room, state.currentUserId)
        binding.listenTogetherChip.post { onSpacingChanged() }
    }

    private fun applyChipStatus(connected: Boolean) {
        val color = Color.parseColor(if (connected) "#34D399" else "#FBBF24")
        binding.listenTogetherChipStatusDot.backgroundTintList = ColorStateList.valueOf(color)
        binding.listenTogetherChipLatencyText.setTextColor(color)
    }

    /**
     * 一起听切歌防抖窗口期内灰显上一首/下一首按钮，避免用户快速连点造成 song 来回跳动。
     */
    private fun applyTransitionLock(locked: Boolean) {
        val alphaValue = if (locked) 0.4f else 1f
        binding.previousButton.isEnabled = !locked
        binding.previousButton.alpha = alphaValue
        binding.nextButton.isEnabled = !locked
        binding.nextButton.alpha = alphaValue
        onTransitionLockChanged(locked)
    }

    private fun bindChipAvatars(room: ListenTogetherRoom, currentUserId: String) {
        val displayMembers = room.members
            .filter { it.online }
            .ifEmpty { room.members }
            .sortedWith(
                compareBy<ListenTogetherMember> {
                    when (it.userId) {
                        room.hostUserId -> 0
                        currentUserId -> 1
                        else -> 2
                    }
                }.thenBy { it.joinedAt.takeIf { joinedAt -> joinedAt > 0L } ?: Long.MAX_VALUE }
                    .thenBy { it.displayName() },
            )
        val peopleCount = room.displayPeople()
        val firstMember = if (peopleCount == 1 && currentUserId.isNotBlank()) {
            room.members.firstOrNull { it.userId == currentUserId } ?: displayMembers.firstOrNull()
        } else {
            displayMembers.firstOrNull()
        }
        bindAvatar(binding.listenTogetherAvatarFirst, firstMember)

        val secondMember = displayMembers.getOrNull(1).takeIf { peopleCount >= 2 }
        binding.listenTogetherAvatarSecondContainer.visibility =
            if (secondMember != null) View.VISIBLE else View.GONE
        secondMember?.let { bindAvatar(binding.listenTogetherAvatarSecond, it) }
        binding.listenTogetherAvatarMoreBadge.visibility =
            if (peopleCount > 2 && displayMembers.size > 2) View.VISIBLE else View.GONE
    }

    private fun bindAvatar(imageView: ShapeableImageView, member: ListenTogetherMember?) {
        val avatarUrl = member?.avatarUrl.orEmpty()
        if (avatarUrl.isBlank()) {
            imageView.setImageResource(R.drawable.ic_pm_icon)
            return
        }
        imageView.load(avatarUrl) {
            crossfade(true)
            placeholder(R.drawable.ic_pm_icon)
            error(R.drawable.ic_pm_icon)
            transformations(CircleCropTransformation())
        }
    }
}
