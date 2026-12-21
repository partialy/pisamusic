package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.im.ImConversationDto
import cn.partialy.pm.ui.im.ImChatFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import dagger.hilt.android.AndroidEntryPoint

/**
 * 独立聊天详情壳 Activity：
 * - 手机端与平板竖屏：全屏托管 [ImChatFragment]；
 * - 平板横屏（如从顶部新消息横幅 / 系统通知直达）：以右侧 430dp 透明抽屉托管同一份 [ImChatFragment]；
 * - 在平板横屏「联系作者 / 消息」页内点选会话时，由 [ImConversationListActivity] 直接在右栏原地挂载 [ImChatFragment]，不再启动本 Activity。
 */
@AndroidEntryPoint
class ImChatActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.imChatPaneContainer
        }
        setDrawerContentView(container, savedInstanceState)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        if (savedInstanceState == null) {
            val conversationId = intent.getStringExtra(EXTRA_CONVERSATION_ID).orEmpty().trim()
            val fragment = ImChatFragment.newInstance(
                conversationId = conversationId,
                peerUserId = intent.getStringExtra(EXTRA_PEER_USER_ID).orEmpty(),
                peerName = intent.getStringExtra(EXTRA_PEER_NAME).orEmpty(),
                peerAvatar = intent.getStringExtra(EXTRA_PEER_AVATAR).orEmpty(),
                isOfficial = intent.getBooleanExtra(EXTRA_IS_OFFICIAL, false),
                archived = intent.getBooleanExtra(EXTRA_ARCHIVED, false),
                peerOnline = intent.getBooleanExtra(EXTRA_PEER_ONLINE, false),
                embedded = false,
            )
            supportFragmentManager.beginTransaction()
                .replace(R.id.imChatPaneContainer, fragment, TAG_CHAT_FRAGMENT)
                .commit()
        }
    }

    companion object {
        private const val TAG_CHAT_FRAGMENT = "im_chat_fragment"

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
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = false)
        }
    }
}
