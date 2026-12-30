package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.playlistdetail.fragment.LovedSongsManagementFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LovedSongsManagementActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            LovedSongsManagementFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(context: Context, initialSelectedKey: String? = null) {
            val args = LovedSongsManagementFragment.newArguments(initialSelectedKey)
            if (context.canUseMainSecondaryFragment()) {
                val page = LovedSongsManagementFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, LovedSongsManagementFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(context, Intent(context, LovedSongsManagementActivity::class.java).putExtras(args))
        }
    }
}
