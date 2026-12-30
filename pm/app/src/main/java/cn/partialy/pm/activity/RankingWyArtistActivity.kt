package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.ranking.fragment.RankingWyArtistFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * 网易云音乐歌手榜薄壳宿主：
 * 手机主宿主内优先推入 [RankingWyArtistFragment]（统一 HyperOS 转场与共享迷你播放器）；
 * 大屏横屏 430dp 抽屉或非主宿主场景继续走独立 Activity 承载同一 Fragment。
 */
@AndroidEntryPoint
class RankingWyArtistActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            RankingWyArtistFragment().apply { arguments = intent.extras }
        }
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
    }

    companion object {
        const val EXTRA_UPDATE_TEXT = RankingWyArtistFragment.EXTRA_UPDATE_TEXT

        fun start(context: Context, updateText: String = "") {
            val args = RankingWyArtistFragment.newArguments(updateText)
            if (context.canUseMainSecondaryFragment()) {
                val page = RankingWyArtistFragment().apply { arguments = Bundle(args) }
                if (context.findSecondaryPageHost()?.pushSecondaryPage(
                        page,
                        RankingWyArtistFragment.ROUTE_TAG,
                    ) == true
                ) {
                    return
                }
            }
            val intent = Intent(context, RankingWyArtistActivity::class.java).putExtras(args)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
