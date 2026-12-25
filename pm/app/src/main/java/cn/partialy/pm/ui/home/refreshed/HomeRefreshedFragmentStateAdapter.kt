package cn.partialy.pm.ui.home.refreshed

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import cn.partialy.pm.ui.cloudmusic.CloudMusicFragment
import cn.partialy.pm.ui.home.fm.HomeFmFragment
import cn.partialy.pm.ui.home.fragments.HomePlaylistSquareFragment

internal class HomeRefreshedFragmentStateAdapter(
    fragment: Fragment,
) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 4

    override fun createFragment(position: Int): Fragment = when (position) {
        HomeRefreshedFragment.TAB_RECOMMEND -> RecommendedSongsRefreshedFragment()
        HomeRefreshedFragment.TAB_FM -> HomeFmFragment()
        HomeRefreshedFragment.TAB_CLOUD -> CloudMusicFragment()
        HomeRefreshedFragment.TAB_SQUARE -> HomePlaylistSquareFragment()
        else -> throw IllegalStateException("fragment索引有误: $position")
    }
}
