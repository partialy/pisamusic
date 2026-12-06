package cn.partialy.pm.ui.home.refreshed

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import cn.partialy.pm.ui.cloudmusic.CloudMusicFragment
import cn.partialy.pm.ui.home.fragments.HomePlaylistSquareFragment

internal class HomeRefreshedFragmentStateAdapter(
    fragment: Fragment,
) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 3

    override fun createFragment(position: Int): Fragment = when (position) {
        0 -> RecommendedSongsRefreshedFragment()
        1 -> CloudMusicFragment()
        2 -> HomePlaylistSquareFragment()
        else -> throw IllegalStateException("fragment索引有误: $position")
    }
}
