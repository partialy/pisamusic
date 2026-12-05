package cn.partialy.pm.ui.mine

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter

internal class MineRefreshedTabPagerAdapter(fragment: Fragment) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 2

    override fun createFragment(position: Int): Fragment =
        MineRefreshedPlaylistPageFragment.newInstance(isLocal = position == 0)
}
