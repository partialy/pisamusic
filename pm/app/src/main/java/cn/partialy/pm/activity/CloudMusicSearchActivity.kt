package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.cloudmusic.CloudMusicSearchFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class CloudMusicSearchActivity : BaseDownloadActivity() {

    private var entered = false
    private val page get() = supportFragmentManager.findFragmentById(R.id.secondaryActivityFragmentContainer) as? CloudMusicSearchFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState, onDrawerEntered = ::onPageEntered)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })
        if (page == null) {
            val fragment = CloudMusicSearchFragment()
            supportFragmentManager.beginTransaction().replace(container.id, fragment).commitNow()
        }
        if (entered) page?.requestInitialSearchFocus()
    }

    override fun onEnterAnimationComplete() {
        super.onEnterAnimationComplete()
        if (!isInActivityDrawer) onPageEntered()
    }

    private fun onPageEntered() {
        entered = true
        page?.requestInitialSearchFocus()
    }

    companion object {
        fun start(context: Context) {
            val host = context.findSecondaryPageHost()
            if (context.canUseMainSecondaryFragment() && (host as? BaseDownloadActivity)?.isEmbeddedPlayerOpen() != true) {
                val fragment = CloudMusicSearchFragment()
                if (host?.pushSecondaryPage(fragment, CloudMusicSearchFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, CloudMusicSearchActivity::class.java),
                useMiniPlayerTransition = true,
            )
        }
    }
}
