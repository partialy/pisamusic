package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.ui.artist.fragment.ArtistSongBatchFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.OnlinePlaylistBatchSessionStore
import dagger.hilt.android.AndroidEntryPoint

/** 歌手主页 / 专辑详情歌曲批量操作薄壳 Activity，手机端优先复用主宿主二级 Fragment 栈。 */
@AndroidEntryPoint
internal class ArtistSongBatchActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            ArtistSongBatchFragment().apply { arguments = intent.extras }
        }
    }

    companion object {
        fun start(
            context: Context,
            title: String,
            songs: List<SongInfo>,
            initialSelectedKey: String? = null,
        ) {
            if (songs.isEmpty()) return
            val token = OnlinePlaylistBatchSessionStore.put(songs)
            val args = ArtistSongBatchFragment.newArguments(title, token, initialSelectedKey)
            if (context.canUseMainSecondaryFragment()) {
                val page = ArtistSongBatchFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, ArtistSongBatchFragment.ROUTE_TAG) == true) return
            }
            AppActivityTransitions.startDrawerPage(
                context,
                Intent(context, ArtistSongBatchActivity::class.java).putExtras(args),
            )
        }
    }
}
