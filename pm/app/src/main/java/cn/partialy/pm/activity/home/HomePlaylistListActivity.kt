package cn.partialy.pm.activity.home

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.AppActivityTransitions
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.home.fragments.HomePlaylistListFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class HomePlaylistListActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = true, lightNavigationBarIcons = true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? PmSecondaryPageFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })

        if (supportFragmentManager.findFragmentById(container.id) == null) {
            val page = HomePlaylistListFragment().apply { arguments = intent.extras }
            supportFragmentManager.beginTransaction().replace(container.id, page).commitNow()
        }
    }

    companion object {
        fun start(context: Context, categoryId: Int, categoryName: String) {
            val args = HomePlaylistListFragment.newArguments(categoryId, categoryName)
            if (context.canUseMainSecondaryFragment()) {
                val page = HomePlaylistListFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, HomePlaylistListFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, HomePlaylistListActivity::class.java).putExtras(args),
            )
        }
    }
}
