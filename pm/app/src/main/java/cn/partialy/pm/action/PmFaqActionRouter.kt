package cn.partialy.pm.action

import cn.partialy.pm.activity.MainActivity
import cn.partialy.pm.activity.MainNavigationRequest
import cn.partialy.pm.activity.MainTopLevelDestination
import cn.partialy.pm.ui.discover.nativeui.DiscoverNativeFragment

internal object PmFaqActionRouter {

    fun execute(ctx: PmActionDispatcher.Context, params: Map<String, String>) {
        val faqId = params.getValue("id").trim()
        if (faqId.isEmpty()) {
            throw PmActionException("INVALID_PARAMS", "请填写「问答编号」")
        }
        MainActivity.openNavigation(
            ctx.activity,
            MainNavigationRequest(
                destination = MainTopLevelDestination.DISCOVER,
                discoverTab = DiscoverNativeFragment.TAB_FAQ,
                faqId = faqId,
            ),
        )
    }
}
