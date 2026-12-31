package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import cn.partialy.pm.ReleaseFeatures
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.localmain.LocalMainHost
import cn.partialy.pm.ui.localmedia.LocalMediaMatchFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LocalMediaMatchActivity : BaseActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) {
            finish()
            return
        }
        setSecondaryPageContentView(savedInstanceState) {
            LocalMediaMatchFragment.newInstance(intent.getStringExtra(EXTRA_JOB))
        }
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
    }

    companion object {
        private const val EXTRA_JOB = "job"

        fun open(context: Context, id: String? = null) {
            if (!ReleaseFeatures.LOCAL_MEDIA_BATCH_MATCH) return
            if ((context as? LocalMainHost)?.openLocalMediaMatchTasks(id) == true) return

            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host?.pushSecondaryPage(
                        LocalMediaMatchFragment.newInstance(id),
                        LocalMediaMatchFragment.ROUTE_TAG,
                    ) == true
                ) return
            }

            val intent = Intent(context, LocalMediaMatchActivity::class.java).putExtra(EXTRA_JOB, id)
            AppActivityTransitions.startDrawerPage(context, intent)
        }
    }
}
