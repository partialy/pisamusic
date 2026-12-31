package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent

internal object PlayerLaunchRequest {
    private const val ACTION_OPEN_PLAYER = "cn.partialy.pm.action.OPEN_PLAYER"
    private const val EXTRA_ROOM_ID = "cn.partialy.pm.extra.LISTEN_TOGETHER_ROOM_ID"

    fun createIntent(context: Context, roomId: String? = null, localMode: Boolean = false): Intent {
        val host = if (localMode) LocalMainActivity::class.java else MainActivity::class.java
        return Intent(context, host).apply {
            action = ACTION_OPEN_PLAYER
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            roomId?.let { putExtra(EXTRA_ROOM_ID, it) }
        }
    }

    fun isPending(intent: Intent): Boolean = intent.action == ACTION_OPEN_PLAYER

    fun roomId(intent: Intent): String? = intent.getStringExtra(EXTRA_ROOM_ID)

    fun clear(intent: Intent) {
        if (!isPending(intent)) return
        intent.action = null
        intent.removeExtra(EXTRA_ROOM_ID)
    }
}
