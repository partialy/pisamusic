package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseDownloadActivity
import cn.partialy.pm.model.ranking.RankingSummaryItem
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.ranking.fragment.RankingDetailFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 榜单详情（含网易云新歌速递）薄壳宿主：
 * 手机主宿主内优先推入 [RankingDetailFragment]（统一 HyperOS 转场与共享迷你播放器）；
 * 大屏横屏 430dp 抽屉或非主宿主场景继续走独立 Activity 承载同一 Fragment。
 */
@AndroidEntryPoint
class RankingDetailActivity : BaseDownloadActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            RankingDetailFragment().apply { arguments = intent.extras }
        }
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
    }

    companion object {
        const val EXTRA_MODE = RankingDetailFragment.EXTRA_MODE
        const val MODE_WY_NEW_SONGS = RankingDetailFragment.MODE_WY_NEW_SONGS
        const val EXTRA_SOURCE = RankingDetailFragment.EXTRA_SOURCE
        const val EXTRA_CHART_ID = RankingDetailFragment.EXTRA_CHART_ID
        const val EXTRA_SECONDARY_ID = RankingDetailFragment.EXTRA_SECONDARY_ID
        const val EXTRA_TITLE = RankingDetailFragment.EXTRA_TITLE
        const val EXTRA_COVER_URL = RankingDetailFragment.EXTRA_COVER_URL
        const val EXTRA_UPDATE_TEXT = RankingDetailFragment.EXTRA_UPDATE_TEXT
        const val EXTRA_PLAY_COUNT_TEXT = RankingDetailFragment.EXTRA_PLAY_COUNT_TEXT
        const val EXTRA_INTRO = RankingDetailFragment.EXTRA_INTRO
        const val EXTRA_SUPPORTS_VOL = RankingDetailFragment.EXTRA_SUPPORTS_VOL
        const val EXTRA_UPDATE_CYCLE_SEC = RankingDetailFragment.EXTRA_UPDATE_CYCLE_SEC

        fun start(context: Context, item: RankingSummaryItem) {
            val args = RankingDetailFragment.newArguments(item)
            if (context.canUseMainSecondaryFragment()) {
                val page = RankingDetailFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(page, RankingDetailFragment.ROUTE_TAG) == true) {
                    return
                }
            }
            val intent = Intent(context, RankingDetailActivity::class.java).putExtras(args)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }

        fun startWyNewSongs(context: Context) {
            val args = RankingDetailFragment.newWyNewSongsArguments(context)
            if (context.canUseMainSecondaryFragment()) {
                val page = RankingDetailFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(
                        page,
                        RankingDetailFragment.ROUTE_TAG_WY_NEW_SONGS,
                    ) == true
                ) {
                    return
                }
            }
            val intent = Intent(context, RankingDetailActivity::class.java).putExtras(args)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
