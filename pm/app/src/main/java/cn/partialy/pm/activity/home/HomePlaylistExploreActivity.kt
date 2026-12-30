package cn.partialy.pm.activity.home

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.home.fragments.HomePlaylistExploreFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class HomePlaylistExploreActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? PmSecondaryPageFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })

        if (supportFragmentManager.findFragmentById(container.id) == null) {
            val page = HomePlaylistExploreFragment()
            supportFragmentManager.beginTransaction().replace(container.id, page).commitNow()
        }
    }

    companion object {
        fun start(context: Context) {
            if (context.canUseMainSecondaryFragment()) {
                val page = HomePlaylistExploreFragment()
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, HomePlaylistExploreFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, HomePlaylistExploreActivity::class.java),
            )
        }
    }
}
