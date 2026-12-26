package cn.partialy.pm.ui.home.fm

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter
import cn.partialy.pm.network.fm.FmSource

internal class FmPagerAdapter(
    fragment: Fragment,
) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 3

    override fun createFragment(position: Int): Fragment = when (position) {
        FmHostFragment.TAB_KG -> HomeFmFragment.newInstance(FmSource.K)
        FmHostFragment.TAB_WY -> HomeFmFragment.newInstance(FmSource.Y)
        FmHostFragment.TAB_QQ -> HomeFmFragment.newInstance(FmSource.Q)
        else -> throw IllegalStateException("FM tab 索引有误: $position")
    }
}
