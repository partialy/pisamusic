package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import cn.partialy.pm.R
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.network.musicservice.MusicServiceSource
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.PmSecondaryPageFragment
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.playlistdetail.fragment.MusicServicePlaylistDetailFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 聚合音源歌单详情薄壳 Activity：
 * - 在 MainActivity 手机端宿主内直接入栈 [MusicServicePlaylistDetailFragment]（共享底栏与 Mini 播放器）；
 * - 大屏抽屉或尚未迁移的旧二级页继续走本薄壳承载同一个 Fragment。
 */
@AndroidEntryPoint
class MusicServicePlaylistDetailActivity : BaseDownloadActivity() {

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
            val fragment = MusicServicePlaylistDetailFragment.newInstance(
                source = intent.getStringExtra("source").orEmpty(),
                id = intent.getStringExtra("id").orEmpty(),
                name = intent.getStringExtra("name").orEmpty(),
                cover = intent.getStringExtra("cover").orEmpty(),
                desc = intent.getStringExtra("desc").orEmpty(),
                count = intent.getIntExtra("count", 0),
                snapshotToken = intent.getStringExtra("snapshotToken"),
                qqSessionKey = intent.getStringExtra("qqSessionKey"),
                hostedInMain = false,
            )
            supportFragmentManager.beginTransaction()
                .replace(R.id.secondaryActivityFragmentContainer, fragment)
                .commitNow()
        }
    }

    companion object {
        fun start(
            context: Context,
            source: String,
            id: String,
            name: String,
            cover: String,
            desc: String,
            count: Int,
            snapshotToken: String? = null,
            qqSessionKey: String? = null,
        ) {
            if (MusicServiceSource.entries.none { it.platform == source } || id.isBlank()) return
            if (context.canUseMainSecondaryFragment()) {
                val host = context.findSecondaryPageHost()
                if (host != null && host.pushSecondaryPage(
                        fragment = MusicServicePlaylistDetailFragment.newInstance(
                            source = source,
                            id = id,
                            name = name,
                            cover = cover,
                            desc = desc,
                            count = count,
                            snapshotToken = snapshotToken,
                            qqSessionKey = qqSessionKey,
                            hostedInMain = true,
                        ),
                        routeTag = MusicServicePlaylistDetailFragment.ROUTE_TAG,
                    )
                ) {
                    return
                }
            }
            val intent = Intent(context, MusicServicePlaylistDetailActivity::class.java).apply {
                putExtra("source", source)
                putExtra("id", id)
                putExtra("name", name)
                putExtra("cover", cover)
                putExtra("desc", desc)
                putExtra("count", count)
                putExtra("snapshotToken", snapshotToken)
                putExtra("qqSessionKey", qqSessionKey)
            }
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
