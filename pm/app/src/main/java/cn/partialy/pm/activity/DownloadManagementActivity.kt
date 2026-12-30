package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.download.DownloadManagementFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

/**
 * 下载管理薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [DownloadManagementFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或非宿主场景继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class DownloadManagementActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.secondaryActivityFragmentContainer
        }
        setDrawerContentView(container, savedInstanceState)

        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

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
            val showCompleted = intent.getBooleanExtra(EXTRA_SHOW_COMPLETED, false)
            supportFragmentManager.beginTransaction()
                .replace(
                    R.id.secondaryActivityFragmentContainer,
                    DownloadManagementFragment.newInstance(showCompleted = showCompleted, hostedInMain = false),
                )
                .commitNow()
        }
    }

    companion object {
        private const val EXTRA_SHOW_COMPLETED = "cn.partialy.pm.extra.SHOW_COMPLETED_DOWNLOADS"

        fun start(context: Context, showCompleted: Boolean = false) {
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = DownloadManagementFragment.newInstance(showCompleted = showCompleted, hostedInMain = true),
                        routeTag = DownloadManagementFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, DownloadManagementActivity::class.java).putExtra(EXTRA_SHOW_COMPLETED, showCompleted),
                useMiniPlayerTransition = true,
            )
        }
    }
}
