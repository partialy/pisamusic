package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmFragmentTransitionSpec
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.fragment.KgPlaylistDetailFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 酷狗歌单详情薄壳 Activity：
 * - 在 MainActivity 宿主内（含大屏横屏右侧 Fragment 抽屉）直接入栈 [KgPlaylistDetailFragment]（共享底栏与 Mini 播放器）；
 * - 非宿主入口或内嵌全屏播放器展开时继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class PlaylistDetailActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val container = FrameLayout(this).apply {
            id = R.id.secondaryActivityFragmentContainer
        }
        setDrawerContentView(container, savedInstanceState)
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = false, lightNavigationBarIcons = true)

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(enabled = true) {
                override fun handleOnBackPressed() {
                    val frag = supportFragmentManager.findFragmentById(R.id.secondaryActivityFragmentContainer)
                    if ((frag as? PmSecondaryPageFragment)?.onSecondaryBackPressed() == true) return
                    finish()
                }
            },
        )

        if (savedInstanceState == null) {
            val fragment = KgPlaylistDetailFragment.newInstance(
                playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty(),
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty(),
                playCountLabel = intent.getStringExtra(EXTRA_PLAY_COUNT_LABEL).orEmpty(),
                trackCount = intent.getIntExtra(EXTRA_TRACK_COUNT, 0),
                publicOnly = intent.getBooleanExtra(EXTRA_PUBLIC_ONLY, false),
                hostedInMain = false,
            )
            supportFragmentManager.beginTransaction()
                .replace(R.id.secondaryActivityFragmentContainer, fragment)
                .commitNow()
        }
    }

    companion object {
        private const val EXTRA_PLAYLIST_ID = "playlist_id"
        private const val EXTRA_TITLE = "title"
        private const val EXTRA_COVER_URL = "cover_url"
        private const val EXTRA_PLAY_COUNT_LABEL = "play_count_label"
        private const val EXTRA_TRACK_COUNT = "track_count"
        private const val EXTRA_PUBLIC_ONLY = "public_only"

        fun start(
            context: Context,
            playlistId: String,
            title: String,
            coverUrl: String,
            playCountLabel: String,
            trackCount: Int = 0,
            publicOnly: Boolean = false,
            transitionSpec: PmFragmentTransitionSpec? = null,
        ) {
            if (context.canUseMainSecondaryFragment(allowInTabletDrawer = true)) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = KgPlaylistDetailFragment.newInstance(
                            playlistId = playlistId,
                            title = title,
                            coverUrl = coverUrl,
                            playCountLabel = playCountLabel,
                            trackCount = trackCount,
                            publicOnly = publicOnly,
                            hostedInMain = true,
                        ),
                        routeTag = KgPlaylistDetailFragment.ROUTE_TAG,
                        transitionSpec = transitionSpec,
                    )
                ) {
                    return
                }
            }
            val i = Intent(context, PlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_COVER_URL, coverUrl)
                putExtra(EXTRA_PLAY_COUNT_LABEL, playCountLabel)
                putExtra(EXTRA_TRACK_COUNT, trackCount)
                putExtra(EXTRA_PUBLIC_ONLY, publicOnly)
            }
            AppActivityTransitions.startDrawerPage(context, i, useMiniPlayerTransition = true)
        }
    }
}

internal fun cn.partialy.pm.model.KgPlaylistTrackRow.toSongInfoOrNull(): SongInfo? {
    val id = hash.trim()
    if (id.isEmpty()) return null

    val coverUrl = cover
    val (artist, title) = run {
        val fromSinger = singerinfo.map { it.name.trim() }.filter { it.isNotEmpty() }
        if (fromSinger.isNotEmpty()) {
            val rawTitle = name.substringAfter(" - ", missingDelimiterValue = name).trim()
            fromSinger.joinToString("、") to rawTitle.ifBlank { name }
        } else {
            val parts = name.split(" - ", limit = 2)
            if (parts.size == 2) parts[0].trim() to parts[1].trim() else "" to name
        }
    }
    return SongInfo(
        id = id,
        type = SongType.KG,
        name = title.ifBlank { name },
        artist = artist,
        album = albuminfo?.name,
        coverUrl = coverUrl,
        duration = (timelen / 1000).coerceAtLeast(0),
        kgMixSongId = mixSongId.takeIf { it > 0 }?.toString(),
        lyric = null,
    )
}
