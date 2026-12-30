package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.search.SearchFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class SearchActivity : BaseDownloadActivity() {

    private var entered = false
    private val page get() = supportFragmentManager.findFragmentById(R.id.secondaryActivityFragmentContainer) as? SearchFragment

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState, onDrawerEntered = ::onPageEntered)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })
        if (page == null) {
            val fragment = SearchFragment().apply { arguments = intent.extras }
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

    @Suppress("DEPRECATION")
    override fun applyFinishTransition() {
        overridePendingTransition(R.anim.dim_and_scale_in, R.anim.slide_up_to_top)
    }

    companion object {
        fun start(context: Context, keyword: String? = null, source: String? = null, preferPlaylist: Boolean = false) {
            val host = context.findSecondaryPageHost()
            if (host is MainActivity && host.isTabletTopNavMode && !host.isEmbeddedPlayerOpen()) {
                host.openTopLevelSearch(keyword, source, preferPlaylist)
                return
            }
            val args = SearchFragment.newArguments(keyword, source, preferPlaylist)
            if (context.canUseMainSecondaryFragment() && (host as? BaseDownloadActivity)?.isEmbeddedPlayerOpen() != true) {
                val fragment = SearchFragment().apply { arguments = Bundle(args) }
                if (host?.pushSecondaryPage(fragment, SearchFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, SearchActivity::class.java).putExtras(args),
                enterAnimation = R.anim.slide_down_from_top,
                useMiniPlayerTransition = true,
            )
        }
    }
}
