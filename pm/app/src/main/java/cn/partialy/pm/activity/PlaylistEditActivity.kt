package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistedit.PlaylistEditFragment
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class PlaylistEditActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            PlaylistEditFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(context: Context, playlistId: String) {
            val args = PlaylistEditFragment.newArguments(playlistId)
            if (context.canUseMainSecondaryFragment()) {
                val page = PlaylistEditFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, PlaylistEditFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(context, Intent(context, PlaylistEditActivity::class.java).putExtras(args))
        }
    }
}
