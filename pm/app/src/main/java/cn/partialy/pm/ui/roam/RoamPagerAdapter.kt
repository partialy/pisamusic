package cn.partialy.pm.ui.roam

import androidx.fragment.app.Fragment
import androidx.viewpager2.adapter.FragmentStateAdapter

/**
 * 随听宿主适配器：当前锁定单页「随听」。
 */
class RoamPagerAdapter(
    fragment: Fragment,
) : FragmentStateAdapter(fragment) {

    override fun getItemCount(): Int = 1

    override fun createFragment(position: Int): Fragment = RoamTurntableSubFragment()

    companion object {
        const val TAB_ROAM = 0
        const val TAB_RADIO = 1
        const val TAB_RANK = 2
    }
}
