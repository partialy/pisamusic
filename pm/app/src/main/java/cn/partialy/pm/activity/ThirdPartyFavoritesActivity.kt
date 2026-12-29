package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.thirdpartyfav.ThirdPartyFavoriteSource
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.mine.fragment.ThirdPartyFavoritesFragment
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class ThirdPartyFavoritesActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? PmSecondaryPageFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })

        if (supportFragmentManager.findFragmentById(container.id) == null) {
            val page = ThirdPartyFavoritesFragment().apply { arguments = intent.extras }
            supportFragmentManager.beginTransaction().replace(container.id, page).commitNow()
        }
    }

    companion object {
        fun start(context: Context, source: ThirdPartyFavoriteSource) {
            val args = ThirdPartyFavoritesFragment.newArguments(source)
            if (context.canUseMainSecondaryFragment()) {
                val page = ThirdPartyFavoritesFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, ThirdPartyFavoritesFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, ThirdPartyFavoritesActivity::class.java).putExtras(args),
                useMiniPlayerTransition = true,
            )
        }
    }
}
