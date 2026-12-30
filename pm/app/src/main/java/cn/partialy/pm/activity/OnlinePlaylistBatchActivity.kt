package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.playlistdetail.fragment.OnlinePlaylistBatchFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class OnlinePlaylistBatchActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            OnlinePlaylistBatchFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(
            context: Context,
            source: SongType,
            playlistId: String,
            title: String,
            songs: List<SongInfo>,
            total: Int,
            initialSelectedKey: String? = null,
            snapshotComplete: Boolean = false,
            publicOnly: Boolean = false,
        ) {
            val args = OnlinePlaylistBatchFragment.newArguments(source, playlistId, title, songs, total, initialSelectedKey, snapshotComplete, publicOnly)
            if (context.canUseMainSecondaryFragment()) {
                val page = OnlinePlaylistBatchFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, OnlinePlaylistBatchFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(context, Intent(context, OnlinePlaylistBatchActivity::class.java).putExtras(args))
        }
    }
}
