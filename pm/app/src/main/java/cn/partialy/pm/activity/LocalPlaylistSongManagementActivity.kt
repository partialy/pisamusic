package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.ui.playlistdetail.fragment.LocalPlaylistSongManagementFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class LocalPlaylistSongManagementActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            LocalPlaylistSongManagementFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(context: Context, playlistId: String, title: String, initialSelectedKey: String? = null) {
            val args = LocalPlaylistSongManagementFragment.newArguments(playlistId, title, initialSelectedKey)
            if (context.canUseMainSecondaryFragment()) {
                val page = LocalPlaylistSongManagementFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, LocalPlaylistSongManagementFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(context, Intent(context, LocalPlaylistSongManagementActivity::class.java).putExtras(args))
        }
    }
}
