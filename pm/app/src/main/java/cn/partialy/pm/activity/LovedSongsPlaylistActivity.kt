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
import cn.partialy.pm.ui.playlistdetail.fragment.LovedSongsPlaylistFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * “我的收藏”歌单详情薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [LovedSongsPlaylistFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或尚未迁移的旧二级页继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class LovedSongsPlaylistActivity : BaseDownloadActivity() {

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
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.secondaryActivityFragmentContainer,
                    LovedSongsPlaylistFragment.newInstance(hostedInMain = false),
                )
                .commitNow()
        }
    }

    companion object {
        fun start(context: Context) {
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = LovedSongsPlaylistFragment.newInstance(hostedInMain = true),
                        routeTag = LovedSongsPlaylistFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, LovedSongsPlaylistActivity::class.java),
                useMiniPlayerTransition = true,
            )
        }
    }
}
