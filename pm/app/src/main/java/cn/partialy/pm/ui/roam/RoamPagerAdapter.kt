package cn.partialy.pm.ui.roam

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter

/**
 * 随听顶层三 Tab 适配器：0=随听、1=电台占位、2=榜单占位。
 */
class RoamPagerAdapter(
    fragment: Fragment,
) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 3

    override fun createFragment(position: Int): Fragment = when (position) {
        TAB_ROAM -> RoamTurntableSubFragment()
        TAB_RADIO -> RoamPlaceholderSubFragment.newInstance(RoamPlaceholderSubFragment.Type.RADIO)
        else -> RoamPlaceholderSubFragment.newInstance(RoamPlaceholderSubFragment.Type.RANK)
    }

    companion object {
        const val TAB_ROAM = 0
        const val TAB_RADIO = 1
        const val TAB_RANK = 2
    }
}
