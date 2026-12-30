package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.ArtistAlbum
import cn.partialy.pm.ui.artist.fragment.ArtistAlbumDetailFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
internal class ArtistAlbumDetailActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)

        val dark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !dark, lightNavigationBarIcons = !dark)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? PmSecondaryPageFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })

        if (supportFragmentManager.findFragmentById(container.id) == null) {
            val page = ArtistAlbumDetailFragment().apply { arguments = intent.extras }
            supportFragmentManager.beginTransaction().replace(container.id, page).commitNow()
        }
    }

    companion object {
        fun start(context: Context, album: ArtistAlbum) {
            val args = ArtistAlbumDetailFragment.newArguments(album)
            if (context.canUseMainSecondaryFragment()) {
                val page = ArtistAlbumDetailFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, ArtistAlbumDetailFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, ArtistAlbumDetailActivity::class.java).putExtras(args),
                useMiniPlayerTransition = true,
            )
        }
    }
}
