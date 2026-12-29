package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.mine.fragment.PlaylistManagementFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class PlaylistManagementActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            PlaylistManagementFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(context: Context, initialSource: String? = null, initialId: String? = null) {
            val args = PlaylistManagementFragment.newArguments(initialSource, initialId)
            if (context.canUseMainSecondaryFragment()) {
                val page = PlaylistManagementFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, PlaylistManagementFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(context, Intent(context, PlaylistManagementActivity::class.java).putExtras(args))
        }
    }
}
