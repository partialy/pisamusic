package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.mine.fragment.FavoritePlaylistsFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

/**
 * 歌单收藏薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [FavoritePlaylistsFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或非宿主场景继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class FavoritePlaylistsActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.secondaryActivityFragmentContainer
        }
        setDrawerContentView(container, savedInstanceState)

        val dark =
            (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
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
                    FavoritePlaylistsFragment.newInstance(hostedInMain = false),
                )
                .commitNow()
        }
    }

    companion object {
        fun start(context: Context) {
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = FavoritePlaylistsFragment.newInstance(hostedInMain = true),
                        routeTag = FavoritePlaylistsFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            val intent = Intent(context, FavoritePlaylistsActivity::class.java)
            AppActivityTransitions.startDrawerPage(
                context,
                intent,
                useMiniPlayerTransition = true,
            )
        }
    }
}
