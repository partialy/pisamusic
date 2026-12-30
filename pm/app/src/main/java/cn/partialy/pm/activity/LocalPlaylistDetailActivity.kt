package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.fragment.LocalPlaylistDetailFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 自建本地歌单详情薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [LocalPlaylistDetailFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或尚未迁移的旧二级页继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class LocalPlaylistDetailActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.secondaryActivityFragmentContainer
        }
        setDrawerContentView(container, savedInstanceState)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    val frag = supportFragmentManager.findFragmentById(R.id.secondaryActivityFragmentContainer)
                    if ((frag as? PmSecondaryPageFragment)?.onSecondaryBackPressed() == true) return
                    finish()
                }
            },
        )

        if (savedInstanceState == null) {
            val fragment = LocalPlaylistDetailFragment.newInstance(
                playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty(),
                hostedInMain = false,
            )
            supportFragmentManager.beginTransaction()
                .replace(R.id.secondaryActivityFragmentContainer, fragment)
                .commitNow()
        }
    }

    companion object {
        private const val EXTRA_PLAYLIST_ID = "local_playlist_id"

        fun start(context: Context, playlistId: String) {
            if (playlistId.isBlank()) return
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = LocalPlaylistDetailFragment.newInstance(
                            playlistId = playlistId,
                            hostedInMain = true,
                        ),
                        routeTag = LocalPlaylistDetailFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            val intent = Intent(context, LocalPlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
