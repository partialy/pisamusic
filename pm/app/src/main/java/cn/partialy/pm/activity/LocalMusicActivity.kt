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
import cn.partialy.pm.ui.local.fragment.LocalMusicFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

/**
 * 我的音乐薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [LocalMusicFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或非宿主场景（如纯本地模式）继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class LocalMusicActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.secondaryActivityFragmentContainer
        }
        setDrawerContentView(container, savedInstanceState)

        val isNight = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !isNight, lightNavigationBarIcons = !isNight)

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
            val initialTab = intent.getIntExtra(EXTRA_INITIAL_TAB, TAB_LOCAL)
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.secondaryActivityFragmentContainer,
                    LocalMusicFragment.newInstance(initialTab = initialTab, hostedInMain = false),
                )
                .commitNow()
        }
    }

    companion object {
        const val EXTRA_INITIAL_TAB = "cn.partialy.pm.extra.LOCAL_MUSIC_TAB"
        const val TAB_LOCAL = 0
        const val TAB_CLOUD = 2

        fun start(context: Context, initialTab: Int = TAB_LOCAL) {
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = LocalMusicFragment.newInstance(initialTab = initialTab, hostedInMain = true),
                        routeTag = LocalMusicFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            val intent = Intent(context, LocalMusicActivity::class.java).putExtra(EXTRA_INITIAL_TAB, initialTab)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
