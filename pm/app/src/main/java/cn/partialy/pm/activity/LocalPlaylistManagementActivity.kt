package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.mine.fragment.LocalPlaylistManagementFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LocalPlaylistManagementActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            LocalPlaylistManagementFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(context: Context, initialSelectedId: String? = null) {
            val args = LocalPlaylistManagementFragment.newArguments(initialSelectedId)
            if (context.canUseMainSecondaryFragment()) {
                val page = LocalPlaylistManagementFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, LocalPlaylistManagementFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, LocalPlaylistManagementActivity::class.java).putExtras(args),
            )
        }
    }
}
