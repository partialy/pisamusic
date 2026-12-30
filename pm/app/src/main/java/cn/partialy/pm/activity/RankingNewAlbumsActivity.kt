package cn.partialy.pm.activity

import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import cn.partialy.pm.activity.base.BaseActivity
import cn.partialy.pm.ui.insets.enableEdgeToEdgeSystemBars
import cn.partialy.pm.ui.navigation.canUseMainSecondaryFragment
import cn.partialy.pm.ui.navigation.findSecondaryPageHost
import cn.partialy.pm.ui.ranking.fragment.RankingNewAlbumsFragment
import dagger.hilt.android.AndroidEntryPoint

/**
 * WY 新碟上架「查看全部」薄壳宿主：
 * 手机主宿主内优先推入 [RankingNewAlbumsFragment]（统一 HyperOS 转场与共享迷你播放器）；
 * 大屏横屏 430dp 抽屉或非主宿主场景继续走独立 Activity 承载同一 Fragment。
 */
@AndroidEntryPoint
class RankingNewAlbumsActivity : BaseActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setSecondaryPageContentView(savedInstanceState) {
            RankingNewAlbumsFragment()
        }
        val night = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        enableEdgeToEdgeSystemBars(lightStatusBarIcons = !night, lightNavigationBarIcons = !night)
    }

    companion object {
        fun start(context: Context) {
            if (context.canUseMainSecondaryFragment()) {
                val page = RankingNewAlbumsFragment()
                if (context.findSecondaryPageHost()?.pushSecondaryPage(
                        page,
                        RankingNewAlbumsFragment.ROUTE_TAG,
                    ) == true
                ) {
                    return
                }
            }
            val intent = Intent(context, RankingNewAlbumsActivity::class.java)
            AppActivityTransitions.startDrawerPage(context, intent, useMiniPlayerTransition = true)
        }
    }
}
