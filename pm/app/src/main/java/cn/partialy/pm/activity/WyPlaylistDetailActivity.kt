package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.CollectedPlaylistType
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmFragmentTransitionSpec
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.fragment.WyPlaylistDetailFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 网易云歌单详情薄壳 Activity：
 * - 在 MainActivity 宿主内（含大屏横屏右侧 Fragment 抽屉）直接入栈 [WyPlaylistDetailFragment]（共享底栏与 Mini 播放器）；
 * - 非宿主入口或内嵌全屏播放器展开时继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class WyPlaylistDetailActivity : BaseDownloadActivity() {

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
            val storageType = runCatching {
                CollectedPlaylistType.valueOf(intent.getStringExtra(EXTRA_STORAGE_TYPE).orEmpty())
            }.getOrNull()?.takeIf {
                it == CollectedPlaylistType.WY || it == CollectedPlaylistType.IMPORT_WY
            } ?: CollectedPlaylistType.WY
            val fragment = WyPlaylistDetailFragment.newInstance(
                playlistId = intent.getStringExtra(EXTRA_PLAYLIST_ID).orEmpty(),
                title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
                coverUrl = intent.getStringExtra(EXTRA_COVER_URL).orEmpty(),
                playCountLabel = intent.getStringExtra(EXTRA_PLAY_COUNT_LABEL).orEmpty(),
                trackCount = intent.getIntExtra(EXTRA_TRACK_COUNT, 0),
                storageType = storageType,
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
        private const val EXTRA_STORAGE_TYPE = "storage_type"
        private const val EXTRA_PUBLIC_ONLY = "public_only"

        fun start(
            context: Context,
            playlistId: String,
            title: String,
            coverUrl: String,
            playCountLabel: String,
            trackCount: Int,
            storageType: CollectedPlaylistType,
            publicOnly: Boolean = false,
            transitionSpec: PmFragmentTransitionSpec? = null,
        ) {
            if (context.canUseMainSecondaryFragment(allowInTabletDrawer = true)) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = WyPlaylistDetailFragment.newInstance(
                            playlistId = playlistId,
                            title = title,
                            coverUrl = coverUrl,
                            playCountLabel = playCountLabel,
                            trackCount = trackCount,
                            storageType = storageType,
                            publicOnly = publicOnly,
                            hostedInMain = true,
                        ),
                        routeTag = WyPlaylistDetailFragment.ROUTE_TAG,
                        transitionSpec = transitionSpec,
                    )
                ) {
                    return
                }
            }
            val i = Intent(context, WyPlaylistDetailActivity::class.java).apply {
                putExtra(EXTRA_PLAYLIST_ID, playlistId)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_COVER_URL, coverUrl)
                putExtra(EXTRA_PLAY_COUNT_LABEL, playCountLabel)
                putExtra(EXTRA_TRACK_COUNT, trackCount)
                putExtra(EXTRA_STORAGE_TYPE, storageType.name)
                putExtra(EXTRA_PUBLIC_ONLY, publicOnly)
            }
            AppActivityTransitions.startDrawerPage(context, i, useMiniPlayerTransition = true)
        }
    }
}
