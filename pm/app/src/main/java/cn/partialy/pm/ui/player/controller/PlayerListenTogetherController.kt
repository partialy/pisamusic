package cn.partialy.pm.ui.player.controller

import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.LoginActivity
import cn.partialy.pm.activity.PortraitCaptureActivity
import cn.partialy.pm.activity.ShareDetailActivity
import cn.partialy.pm.databinding.ActivityPlayerBinding
import cn.partialy.pm.databinding.LayoutListenTogetherBottomSheetBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.ListenTogetherMember
import cn.partialy.pm.listen.ListenTogetherMessageType
import cn.partialy.pm.listen.ListenTogetherRoom
import cn.partialy.pm.listen.ListenTogetherScanLink
import cn.partialy.pm.listen.ListenTogetherState
import cn.partialy.pm.listen.ListenTogetherUiEvent
import cn.partialy.pm.listen.targetPosition
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.share.ShareLink
import cn.partialy.pm.ui.dialog.ListenTogetherMemberActionMenu
import cn.partialy.pm.ui.dialog.ListenTogetherQrDialog
import cn.partialy.pm.ui.dialog.PmMinimalDialog
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.ui.player.PlayerPagesController
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.imageview.ShapeableImageView
import com.journeyapps.barcodescanner.ScanOptions
import kotlinx.coroutines.launch
import java.util.Locale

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
) {
    private var listenTogetherDialog: BottomSheetDialog? = null
    private var listenTogetherSheetBinding: LayoutListenTogetherBottomSheetBinding? = null
    private var pendingListenTogetherRoomId: String? = null
    private var waitingForListenTogetherLogin = false
    private var switchListenTogetherDialog: Dialog? = null

    fun startObserving() {
        activity.lifecycleScope.launch {
            listenTogetherManager.state.collect { state ->
                renderChip(state)
                listenTogetherSheetBinding?.let { renderSheet(it, state) }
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
        val dialog = cn.partialy.pm.ui.dialog.PmBottomSheet.createDialog(activity)
        val sheetBinding = LayoutListenTogetherBottomSheetBinding.inflate(activity.layoutInflater)
        cn.partialy.pm.ui.dialog.PmBottomSheet.applyNavigationBarInsetPadding(sheetBinding.listenTogetherRoot)
        listenTogetherDialog = dialog
        listenTogetherSheetBinding = sheetBinding

        val session = AccountSessionStore.read(activity)
        val username = session.user.displayName.ifBlank { activity.getString(R.string.listen_together_default_me) }
        sheetBinding.listenTogetherRoomNameLayout.placeholderText = activity.getString(
            R.string.listen_together_default_room_name,
            username,
        )
        sheetBinding.listenTogetherRoomIdInput.setText(generateRandomRoomId())
        sheetBinding.listenTogetherRoomIdInput.setSelection(
            sheetBinding.listenTogetherRoomIdInput.text?.length ?: 0,
        )

        val minPeople = 2
        val maxPeopleLimit = 8
        var currentMaxPeople = minPeople
        fun refreshMaxPeople() {
            sheetBinding.listenTogetherMaxPeopleValue.text =
                activity.getString(R.string.listen_together_max_people_value, currentMaxPeople)
            sheetBinding.listenTogetherMaxPeopleMinus.isEnabled = currentMaxPeople > minPeople
            sheetBinding.listenTogetherMaxPeopleMinus.alpha =
                if (sheetBinding.listenTogetherMaxPeopleMinus.isEnabled) 1f else 0.4f
            sheetBinding.listenTogetherMaxPeoplePlus.isEnabled = currentMaxPeople < maxPeopleLimit
            sheetBinding.listenTogetherMaxPeoplePlus.alpha =
                if (sheetBinding.listenTogetherMaxPeoplePlus.isEnabled) 1f else 0.4f
        }
        refreshMaxPeople()
        sheetBinding.listenTogetherMaxPeopleMinus.setOnClickListener {
            if (currentMaxPeople > minPeople) {
                currentMaxPeople--
                refreshMaxPeople()
            }
        }
        sheetBinding.listenTogetherMaxPeoplePlus.setOnClickListener {
            if (currentMaxPeople < maxPeopleLimit) {
                currentMaxPeople++
                refreshMaxPeople()
            }
        }

        sheetBinding.listenTogetherMemberOperationSwitchCreate.isChecked = true
        sheetBinding.listenTogetherMemberOperationStatus.text =
            activity.getString(R.string.listen_together_member_op_on)
        sheetBinding.listenTogetherMemberOperationSwitchCreate.setOnCheckedChangeListener { _, checked ->
            sheetBinding.listenTogetherMemberOperationStatus.text = activity.getString(
                if (checked) R.string.listen_together_member_op_on
                else R.string.listen_together_member_op_off,
            )
        }

        sheetBinding.listenTogetherCreateButton.setOnClickListener {
            val nameInput = sheetBinding.listenTogetherRoomNameInput.text?.toString()?.trim().orEmpty()
            val roomName = nameInput.ifBlank {
                sheetBinding.listenTogetherRoomNameLayout.placeholderText?.toString().orEmpty()
            }
            val roomId = sheetBinding.listenTogetherRoomIdInput.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
            val memberOperation = sheetBinding.listenTogetherMemberOperationSwitchCreate.isChecked
            val people = currentMaxPeople
            activity.lifecycleScope.launch {
                listenTogetherManager.createRoom(
                    currentSong = musicController.currentSong.value,
                    roomName = roomName,
                    roomId = roomId,
                    maxPeople = people,
                    memberOperation = memberOperation,
                )
            }
        }
        sheetBinding.listenTogetherJoinButton.setOnClickListener {
            val roomId = sheetBinding.listenTogetherRoomInput.text?.toString().orEmpty()
            activity.lifecycleScope.launch { listenTogetherManager.joinRoom(roomId) }
        }
        sheetBinding.listenTogetherScanJoinButton.setOnClickListener {
            dialog.dismiss()
            openScanner()
        }
        sheetBinding.listenTogetherCopyButton.setOnClickListener {
            val roomId = listenTogetherManager.state.value.room?.roomId ?: return@setOnClickListener
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(activity.getString(R.string.listen_together_clipboard_room_label), roomId),
            )
            if (Build.VERSION.SDK_INT < 33) {
                PmMessage.success(activity, R.string.listen_together_room_id_copied)
            }
        }
        sheetBinding.listenTogetherShareButton.setOnClickListener {
            val text = listenTogetherManager.shareText() ?: return@setOnClickListener
            activity.startActivity(
                Intent.createChooser(
                    Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_TEXT, text)
                    },
                    activity.getString(R.string.listen_together_share_room),
                ),
            )
        }
        sheetBinding.listenTogetherQrButton.setOnClickListener {
            val room = listenTogetherManager.state.value.room ?: return@setOnClickListener
            ListenTogetherQrDialog.show(
                context = activity,
                roomName = room.roomName,
                roomId = room.roomId,
            )
        }
        sheetBinding.listenTogetherLeaveButton.setOnClickListener {
            PmMinimalDialog.show(
                context = activity,
                title = activity.getString(R.string.listen_together_leave_confirm_title),
                message = activity.getString(R.string.listen_together_leave_confirm_message),
                confirmText = activity.getString(R.string.dialog_ok),
            ) {
                listenTogetherManager.leaveRoom()
                dialog.dismiss()
            }
        }

        renderSheet(sheetBinding, listenTogetherManager.state.value)
        dialog.setContentView(sheetBinding.root)
        dialog.setOnShowListener { applySheetBehavior(dialog) }
        dialog.setOnDismissListener {
            if (listenTogetherDialog === dialog) {
                listenTogetherDialog = null
                listenTogetherSheetBinding = null
            }
        }
        dialog.show()
        PmMessage.register(dialog)
    }

    fun dismissDialogs() {
        listenTogetherDialog?.dismiss()
        listenTogetherDialog = null
        listenTogetherSheetBinding = null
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

    private fun renderSheet(
        sheetBinding: LayoutListenTogetherBottomSheetBinding,
        state: ListenTogetherState,
    ) {
        val room = state.room
        val currentSong = musicController.currentSong.value
        sheetBinding.listenTogetherCreateButton.isEnabled = !state.joining
        sheetBinding.listenTogetherCreateButton.alpha = if (state.joining) 0.6f else 1f
        sheetBinding.listenTogetherJoinButton.isEnabled = !state.joining
        sheetBinding.listenTogetherJoinButton.alpha = if (state.joining) 0.6f else 1f

        if (currentSong != null) {
            sheetBinding.listenTogetherCurrentSongName.text = currentSong.name
            sheetBinding.listenTogetherCurrentSongArtist.text = currentSong.artist
            val cover = SongCoverUrl.getSongCover(currentSong, SongCoverUrl.SIZE_SMALL)
            if (cover.isNotBlank()) {
                sheetBinding.listenTogetherCurrentSongCover.load(cover)
            } else {
                sheetBinding.listenTogetherCurrentSongCover.setImageDrawable(null)
            }
        } else {
            sheetBinding.listenTogetherCurrentSongName.setText(R.string.listen_together_no_current_song)
            sheetBinding.listenTogetherCurrentSongArtist.text = ""
            sheetBinding.listenTogetherCurrentSongCover.setImageDrawable(null)
        }

        if (room == null) {
            sheetBinding.listenTogetherTitleView.text = activity.getString(R.string.listen_together_title)
            sheetBinding.listenTogetherIdleGroup.visibility = View.VISIBLE
            sheetBinding.listenTogetherRoomGroup.visibility = View.GONE
            return
        }

        sheetBinding.listenTogetherTitleView.text = room.roomName.trim().ifBlank {
            activity.getString(R.string.listen_together_active_title)
        }
        sheetBinding.listenTogetherIdleGroup.visibility = View.GONE
        sheetBinding.listenTogetherRoomGroup.visibility = View.VISIBLE
        sheetBinding.listenTogetherMembersLabel.text = activity.getString(
            R.string.listen_together_section_members_count,
            room.displayPeople(),
        )
        sheetBinding.listenTogetherInviteLabel.text = activity.getString(
            R.string.listen_together_section_invite_room,
            room.roomId,
        )
        val roomSong = room.song
        if (roomSong != null) {
            sheetBinding.listenTogetherRoomSongView.text = roomSong.name
            sheetBinding.listenTogetherRoomSongArtist.text = roomSong.singer
            sheetBinding.listenTogetherRoomSongArtist.visibility = View.VISIBLE
            val cover = SongCoverUrl.getRemoteCover(roomSong.source, roomSong.cover, SongCoverUrl.SIZE_SMALL)
            if (cover.isNotBlank()) {
                sheetBinding.listenTogetherRoomSongCover.load(cover) { crossfade(true) }
            } else {
                sheetBinding.listenTogetherRoomSongCover.setImageDrawable(null)
            }
        } else {
            sheetBinding.listenTogetherRoomSongView.text =
                activity.getString(R.string.listen_together_room_empty_song)
            sheetBinding.listenTogetherRoomSongArtist.text = ""
            sheetBinding.listenTogetherRoomSongArtist.visibility = View.GONE
            sheetBinding.listenTogetherRoomSongCover.setImageDrawable(null)
        }
        val durationMs = roomSong?.duration?.takeIf { it > 0L } ?: musicController.duration.value
        val positionMs = if (state.isHost) musicController.currentPosition.value else room.targetPosition()
        sheetBinding.listenTogetherRoomPositionView.text = activity.getString(
            R.string.listen_together_position_value,
            formatTime(positionMs),
            formatTime(durationMs),
        )
        val latencyMs = state.latencyMs
        if (state.socketConnected && latencyMs != null && latencyMs >= 0) {
            sheetBinding.listenTogetherLatencyBadge.visibility = View.VISIBLE
            sheetBinding.listenTogetherLatencyView.text = activity.getString(
                R.string.listen_together_latency_value,
                latencyMs,
            )
        } else {
            sheetBinding.listenTogetherLatencyBadge.visibility = View.GONE
        }

        populateMemberChips(sheetBinding.listenTogetherMembersView, room, state)

        sheetBinding.listenTogetherShareButton.isEnabled = true
        sheetBinding.listenTogetherQrButton.isEnabled = true
        sheetBinding.listenTogetherQrButton.alpha = 1f
        sheetBinding.listenTogetherMemberOperationSwitch.apply {
            setOnCheckedChangeListener(null)
            isChecked = room.memberOperation
            isEnabled = state.isHost && state.socketConnected
            alpha = if (state.isHost) 1f else 0.48f
            setOnCheckedChangeListener { _, checked ->
                val latest = listenTogetherManager.state.value.room?.memberOperation
                if (latest != checked) listenTogetherManager.updateMemberOperation(checked)
            }
        }
    }

    private fun populateMemberChips(
        container: LinearLayout,
        room: ListenTogetherRoom,
        state: ListenTogetherState,
    ) {
        container.removeAllViews()
        val members = room.members
        if (members.isEmpty()) return
        val density = activity.resources.displayMetrics.density
        fun dp(value: Float): Int = (value * density + 0.5f).toInt()
        val sorted = members.sortedWith(
            compareBy<ListenTogetherMember> {
                if (it.userId == room.hostUserId) 0 else 1
            }.thenBy {
                if (it.userId == state.currentUserId) 0 else 1
            }.thenBy { it.displayName() },
        )
        sorted.forEachIndexed { index, member ->
            val isHost = member.userId == room.hostUserId
            val isMe = member.userId == state.currentUserId
            val chip = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = ContextCompat.getDrawable(
                    activity,
                    if (isHost) R.drawable.bg_listen_together_member_chip_host
                    else R.drawable.bg_listen_together_member_chip,
                )
                setPadding(dp(10f), dp(5f), dp(12f), dp(5f))
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                if (index > 0) lp.marginStart = dp(8f)
                layoutParams = lp
            }
            val avatar = ImageView(activity).apply {
                val size = dp(20f)
                layoutParams = LinearLayout.LayoutParams(size, size)
                scaleType = ImageView.ScaleType.CENTER_CROP
                contentDescription = member.displayName()
                val url = member.avatarUrl
                if (url.isNotBlank()) {
                    load(url) {
                        transformations(CircleCropTransformation())
                        placeholder(R.drawable.ic_pm_icon)
                        error(R.drawable.ic_pm_icon)
                    }
                } else {
                    load(R.drawable.ic_pm_icon) {
                        transformations(CircleCropTransformation())
                    }
                }
            }
            chip.addView(avatar)
            val nameLabel = if (isMe) activity.getString(R.string.listen_together_role_me)
            else member.displayName()
            val nameView = TextView(activity).apply {
                text = if (isHost && !isMe) {
                    "$nameLabel ${activity.getString(R.string.listen_together_role_host)}"
                } else {
                    nameLabel
                }
                textSize = 12f
                setTypeface(typeface, Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        activity,
                        if (isHost) R.color.listen_together_member_chip_host_text
                        else R.color.listen_together_member_chip_text,
                    ),
                )
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                )
                lp.marginStart = dp(6f)
                layoutParams = lp
            }
            chip.addView(nameView)
            if (state.isHost && !isMe) {
                chip.isClickable = true
                chip.isFocusable = true
                chip.contentDescription = activity.getString(
                    R.string.listen_together_manage_member,
                    member.displayName(),
                )
                chip.setOnClickListener {
                    ListenTogetherMemberActionMenu.show(
                        activity = activity,
                        member = member,
                        onTransferHost = { listenTogetherManager.transferHost(member.userId) },
                        onKickMember = { listenTogetherManager.kickMember(member.userId) },
                    )
                }
            }
            container.addView(chip)
        }
    }

    private fun formatTime(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSec = safe / 1000L
        val mm = totalSec / 60L
        val ss = totalSec % 60L
        return String.format(Locale.US, "%02d:%02d", mm, ss)
    }

    private fun applySheetBehavior(dialog: BottomSheetDialog) {
        val bottomSheet = dialog.findViewById<View>(
            com.google.android.material.R.id.design_bottom_sheet,
        ) ?: return
        val capHeight = (activity.resources.displayMetrics.heightPixels * 0.8f).toInt()
        bottomSheet.layoutParams = bottomSheet.layoutParams.apply {
            height = ViewGroup.LayoutParams.WRAP_CONTENT
        }
        BottomSheetBehavior.from(bottomSheet as ViewGroup).apply {
            skipCollapsed = true
            isFitToContents = true
            isDraggable = true
            maxHeight = capHeight
            state = BottomSheetBehavior.STATE_EXPANDED
        }
        bottomSheet.requestLayout()
    }

    private fun generateRandomRoomId(): String = (100000..999999).random().toString()
}
