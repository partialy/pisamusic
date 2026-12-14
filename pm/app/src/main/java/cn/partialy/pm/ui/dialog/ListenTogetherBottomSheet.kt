package cn.partialy.pm.ui.dialog

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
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
import cn.partialy.pm.databinding.LayoutListenTogetherBottomSheetBinding
import cn.partialy.pm.listen.ListenTogetherManager
import cn.partialy.pm.listen.ListenTogetherMember
import cn.partialy.pm.listen.ListenTogetherRoom
import cn.partialy.pm.listen.ListenTogetherState
import cn.partialy.pm.listen.targetPosition
import cn.partialy.pm.network.auth.AccountSessionStore
import cn.partialy.pm.player.MusicController
import cn.partialy.pm.ui.message.PmMessage
import cn.partialy.pm.utils.SongCoverUrl
import coil.load
import coil.transform.CircleCropTransformation
import com.google.android.material.bottomsheet.BottomSheetBehavior
import com.google.android.material.bottomsheet.BottomSheetDialog
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * 播放页与发现页共用的「一起听」创建/加入/管理 BottomSheet。
 */
class ListenTogetherBottomSheet(
    private val activity: FragmentActivity,
    private val musicController: MusicController,
    private val listenTogetherManager: ListenTogetherManager,
    private val onOpenScanner: () -> Unit,
    private val onDismiss: (() -> Unit)? = null,
) {
    private var dialog: BottomSheetDialog? = null
    private var sheetBinding: LayoutListenTogetherBottomSheetBinding? = null
    private var observeJob: Job? = null

    fun show() {
        if (dialog?.isShowing == true) return
        val bsDialog = PmBottomSheet.createDialog(activity)
        val binding = LayoutListenTogetherBottomSheetBinding.inflate(activity.layoutInflater)
        PmBottomSheet.applyNavigationBarInsetPadding(binding.listenTogetherRoot)
        dialog = bsDialog
        sheetBinding = binding

        val session = AccountSessionStore.read(activity)
        val username = session.user.displayName.ifBlank {
            activity.getString(R.string.listen_together_default_me)
        }
        binding.listenTogetherRoomNameLayout.placeholderText = activity.getString(
            R.string.listen_together_default_room_name,
            username,
        )
        binding.listenTogetherRoomIdInput.setText(generateRandomRoomId())
        binding.listenTogetherRoomIdInput.setSelection(
            binding.listenTogetherRoomIdInput.text?.length ?: 0,
        )

        val minPeople = 2
        val maxPeopleLimit = 8
        var currentMaxPeople = minPeople
        fun refreshMaxPeople() {
            binding.listenTogetherMaxPeopleValue.text =
                activity.getString(R.string.listen_together_max_people_value, currentMaxPeople)
            binding.listenTogetherMaxPeopleMinus.isEnabled = currentMaxPeople > minPeople
            binding.listenTogetherMaxPeopleMinus.alpha =
                if (binding.listenTogetherMaxPeopleMinus.isEnabled) 1f else 0.4f
            binding.listenTogetherMaxPeoplePlus.isEnabled = currentMaxPeople < maxPeopleLimit
            binding.listenTogetherMaxPeoplePlus.alpha =
                if (binding.listenTogetherMaxPeoplePlus.isEnabled) 1f else 0.4f
        }
        refreshMaxPeople()
        binding.listenTogetherMaxPeopleMinus.setOnClickListener {
            if (currentMaxPeople > minPeople) {
                currentMaxPeople--
                refreshMaxPeople()
            }
        }
        binding.listenTogetherMaxPeoplePlus.setOnClickListener {
            if (currentMaxPeople < maxPeopleLimit) {
                currentMaxPeople++
                refreshMaxPeople()
            }
        }

        binding.listenTogetherMemberOperationSwitchCreate.isChecked = true
        binding.listenTogetherMemberOperationStatus.text =
            activity.getString(R.string.listen_together_member_op_on)
        binding.listenTogetherMemberOperationSwitchCreate.setOnCheckedChangeListener { _, checked ->
            binding.listenTogetherMemberOperationStatus.text = activity.getString(
                if (checked) R.string.listen_together_member_op_on
                else R.string.listen_together_member_op_off,
            )
        }

        binding.listenTogetherCreateButton.setOnClickListener {
            val nameInput = binding.listenTogetherRoomNameInput.text?.toString()?.trim().orEmpty()
            val roomName = nameInput.ifBlank {
                binding.listenTogetherRoomNameLayout.placeholderText?.toString().orEmpty()
            }
            val roomId = binding.listenTogetherRoomIdInput.text?.toString()?.trim()
                ?.takeIf { it.isNotBlank() }
            val memberOperation = binding.listenTogetherMemberOperationSwitchCreate.isChecked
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
        binding.listenTogetherJoinButton.setOnClickListener {
            val roomId = binding.listenTogetherRoomInput.text?.toString().orEmpty()
            activity.lifecycleScope.launch { listenTogetherManager.joinRoom(roomId) }
        }
        binding.listenTogetherScanJoinButton.setOnClickListener {
            bsDialog.dismiss()
            onOpenScanner()
        }
        binding.listenTogetherCopyButton.setOnClickListener {
            val roomId = listenTogetherManager.state.value.room?.roomId ?: return@setOnClickListener
            val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText(activity.getString(R.string.listen_together_clipboard_room_label), roomId),
            )
            if (Build.VERSION.SDK_INT < 33) {
                PmMessage.success(activity, R.string.listen_together_room_id_copied)
            }
        }
        binding.listenTogetherShareButton.setOnClickListener {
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
        binding.listenTogetherQrButton.setOnClickListener {
            val room = listenTogetherManager.state.value.room ?: return@setOnClickListener
            ListenTogetherQrDialog.show(
                context = activity,
                roomName = room.roomName,
                roomId = room.roomId,
            )
        }
        binding.listenTogetherLeaveButton.setOnClickListener {
            PmMinimalDialog.show(
                context = activity,
                title = activity.getString(R.string.listen_together_leave_confirm_title),
                message = activity.getString(R.string.listen_together_leave_confirm_message),
                confirmText = activity.getString(R.string.dialog_ok),
            ) {
                listenTogetherManager.leaveRoom()
                bsDialog.dismiss()
            }
        }

        renderSheet(binding, listenTogetherManager.state.value)
        bsDialog.setContentView(binding.root)
        bsDialog.setOnShowListener { applySheetBehavior(bsDialog) }
        observeJob?.cancel()
        observeJob = activity.lifecycleScope.launch {
            listenTogetherManager.state.collect { state ->
                sheetBinding?.let { renderSheet(it, state) }
            }
        }
        bsDialog.setOnDismissListener {
            observeJob?.cancel()
            observeJob = null
            if (dialog === bsDialog) {
                dialog = null
                sheetBinding = null
            }
            onDismiss?.invoke()
        }
        bsDialog.show()
        PmMessage.register(bsDialog)
    }

    fun dismiss() {
        observeJob?.cancel()
        observeJob = null
        dialog?.dismiss()
        dialog = null
        sheetBinding = null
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
            sheetBinding.listenTogetherFooter.visibility = View.GONE
            return
        }

        sheetBinding.listenTogetherTitleView.text = room.roomName.trim().ifBlank {
            activity.getString(R.string.listen_together_active_title)
        }
        sheetBinding.listenTogetherIdleGroup.visibility = View.GONE
        sheetBinding.listenTogetherRoomGroup.visibility = View.VISIBLE
        sheetBinding.listenTogetherFooter.visibility = View.VISIBLE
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

    private fun applySheetBehavior(bsDialog: BottomSheetDialog) {
        val bottomSheet = bsDialog.findViewById<View>(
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
