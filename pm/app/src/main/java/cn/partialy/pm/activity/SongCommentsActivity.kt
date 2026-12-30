package cn.partialy.pm.activity

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.media3.common.util.UnstableApi
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.comment.SongCommentsFragment
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@UnstableApi
@AndroidEntryPoint
class SongCommentsActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply { id = R.id.secondaryActivityFragmentContainer }
        setDrawerContentView(container, savedInstanceState)
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val page = supportFragmentManager.findFragmentById(container.id) as? SongCommentsFragment
                if (page?.onSecondaryBackPressed() != true) finish()
            }
        })
        if (supportFragmentManager.findFragmentById(container.id) == null) {
            val page = SongCommentsFragment().apply { arguments = intent.extras }
            supportFragmentManager.beginTransaction().replace(container.id, page).commitNow()
        }
    }

    companion object {
        fun supports(song: SongInfo?) = SongCommentsFragment.supports(song)

        fun start(activity: BaseActivity, song: SongInfo) {
            if (!supports(song)) return
            val args = SongCommentsFragment.newArguments(song)
            if (activity.canUseMainSecondaryFragment() && !activity.isEmbeddedPlayerOpen()) {
                val page = SongCommentsFragment().apply { arguments = Bundle(args) }
                if (activity.findSecondaryPageHost()?.pushSecondaryPage(page, SongCommentsFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(activity, Intent(activity, SongCommentsActivity::class.java).putExtras(args))
        }
    }
}
