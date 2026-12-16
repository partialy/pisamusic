package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.im.ImConversationDto
import cn.partialy.pm.im.ImSessionCoordinator
import cn.partialy.pm.ui.im.ImMessageBannerDispatcher
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.message.PmMessage
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * 联系作者 / 通用 IM 聊天详情页入口与 Intent 契约（完整聊天交互 UI 将在阶段 6 Part 2 落地）。
 */
@AndroidEntryPoint
class ImChatActivity : BaseActivity() {

    @Inject
    lateinit var imSessionCoordinator: ImSessionCoordinator

    private var conversationId: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)
        conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty().trim()
        if (conversationId.isEmpty()) {
            PmMessage.error(this, R.string.im_open_conversation_failed)
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        imSessionCoordinator.enterImModule()
    }

    override fun onResume() {
        super.onResume()
        ImMessageBannerDispatcher.setActiveChatConversation(conversationId)
    }

    override fun onPause() {
        ImMessageBannerDispatcher.setActiveChatConversation(null)
        super.onPause()
    }

    override fun onStop() {
        imSessionCoordinator.leaveImModule()
        super.onStop()
    }

    companion object {
        const val EXTRA_CONVERSATION_ID = "extra_im_conversation_id"
        const val EXTRA_PEER_USER_ID = "extra_im_peer_user_id"
        const val EXTRA_PEER_NAME = "extra_im_peer_name"
        const val EXTRA_PEER_AVATAR = "extra_im_peer_avatar"
        const val EXTRA_IS_OFFICIAL = "extra_im_is_official"
        const val EXTRA_ARCHIVED = "extra_im_archived"
        const val EXTRA_PEER_ONLINE = "extra_im_peer_online"

        fun start(context: Context, conv: ImConversationDto) {
            val id = conv.id?.trim().orEmpty()
            if (id.isEmpty()) return
            val peer = conv.safePeerProfile
            start(
                context = context,
                conversationId = id,
                peerUserId = peer.userId,
                peerName = peer.displayName,
                peerAvatar = peer.avatarUrl,
                isOfficial = peer.isOfficial,
                archived = conv.archived,
                peerOnline = conv.safePresence.online,
            )
        }

        fun start(
            context: Context,
            conversationId: String,
            peerUserId: String = "",
            peerName: String = "",
            peerAvatar: String = "",
            isOfficial: Boolean = false,
            archived: Boolean = false,
            peerOnline: Boolean = false,
        ) {
            val intent = Intent(context, ImChatActivity::class.java).apply {
                putExtra(EXTRA_CONVERSATION_ID, conversationId)
                putExtra(EXTRA_PEER_USER_ID, peerUserId)
                putExtra(EXTRA_PEER_NAME, peerName)
                putExtra(EXTRA_PEER_AVATAR, peerAvatar)
                putExtra(EXTRA_IS_OFFICIAL, isOfficial)
                putExtra(EXTRA_ARCHIVED, archived)
                putExtra(EXTRA_PEER_ONLINE, peerOnline)
            }
            context.startActivity(intent)
        }
    }
}
