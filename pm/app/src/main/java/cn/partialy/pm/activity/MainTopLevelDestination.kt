package cn.partialy.pm.activity

import android.content.Intent
import java.util.UUID

/** MainActivity 内互斥显示的顶层内容页，也是窗口系统栏样式归属的唯一依据。 */
internal enum class MainTopLevelDestination(val savedValue: String) {
    HOME("home"),
    FM("fm"),
    ROAM("roam"),
    DISCOVER("discover"),
    MINE("mine"),
    SEARCH("search"),
    ;

    val isRoam: Boolean get() = this == ROAM

    companion object {
        fun restore(savedValue: String?): MainTopLevelDestination =
            values().firstOrNull { it.savedValue == savedValue } ?: HOME

        /** 恢复进入随听前的来源页，确保返回落点只能是 HOME / DISCOVER / MINE。 */
        fun restoreNonRoam(savedValue: String?): MainTopLevelDestination =
            restore(savedValue).takeUnless { it == ROAM } ?: HOME

        fun nextLastNonRoam(
            current: MainTopLevelDestination,
            previousLastNonRoam: MainTopLevelDestination,
        ): MainTopLevelDestination = if (current == ROAM) previousLastNonRoam else current
    }
}

enum class MainFaqSheetTarget {
    MY_QUESTIONS,
    ASK_QUESTION,
}

internal data class MainNavigationRequest(
    val requestId: String = UUID.randomUUID().toString(),
    val destination: MainTopLevelDestination,
    val homeTab: Int? = null,
    val fmTab: Int? = null,
    val roamTab: Int? = null,
    val discoverTab: Int? = null,
    val mineTabKey: String? = null,
    val faqId: String? = null,
    val faqSheet: MainFaqSheetTarget? = null,
) {
    fun writeToIntent(intent: Intent): Intent = intent.apply {
        putExtra(EXTRA_NAV_REQUEST_ID, requestId)
        putExtra(EXTRA_NAV_DESTINATION, destination.savedValue)
        if (homeTab != null) putExtra(EXTRA_NAV_HOME_TAB, homeTab)
        if (fmTab != null) putExtra(EXTRA_NAV_FM_TAB, fmTab)
        if (roamTab != null) putExtra(EXTRA_NAV_ROAM_TAB, roamTab)
        if (discoverTab != null) putExtra(EXTRA_NAV_DISCOVER_TAB, discoverTab)
        if (mineTabKey != null) putExtra(EXTRA_NAV_MINE_TAB, mineTabKey)
        if (faqId != null) putExtra(EXTRA_NAV_FAQ_ID, faqId)
        if (faqSheet != null) putExtra(EXTRA_NAV_FAQ_SHEET, faqSheet.name)
    }

    companion object {
        private const val EXTRA_NAV_REQUEST_ID = "cn.partialy.pm.extra.NAV_REQUEST_ID"
        private const val EXTRA_NAV_DESTINATION = "cn.partialy.pm.extra.NAV_DESTINATION"
        private const val EXTRA_NAV_HOME_TAB = "cn.partialy.pm.extra.NAV_HOME_TAB"
        private const val EXTRA_NAV_FM_TAB = "cn.partialy.pm.extra.NAV_FM_TAB"
        private const val EXTRA_NAV_ROAM_TAB = "cn.partialy.pm.extra.NAV_ROAM_TAB"
        private const val EXTRA_NAV_DISCOVER_TAB = "cn.partialy.pm.extra.NAV_DISCOVER_TAB"
        private const val EXTRA_NAV_MINE_TAB = "cn.partialy.pm.extra.NAV_MINE_TAB"
        private const val EXTRA_NAV_FAQ_ID = "cn.partialy.pm.extra.NAV_FAQ_ID"
        private const val EXTRA_NAV_FAQ_SHEET = "cn.partialy.pm.extra.NAV_FAQ_SHEET"

        fun hasPending(intent: Intent?): Boolean =
            !intent?.getStringExtra(EXTRA_NAV_DESTINATION).isNullOrBlank()

        fun fromIntent(intent: Intent?): MainNavigationRequest? {
            if (intent == null) return null
            val destRaw = intent.getStringExtra(EXTRA_NAV_DESTINATION) ?: return null
            val destination = MainTopLevelDestination.restore(destRaw)
            val requestId = intent.getStringExtra(EXTRA_NAV_REQUEST_ID)
                ?.takeIf { it.isNotBlank() }
                ?: UUID.randomUUID().toString()
            val homeTab = if (intent.hasExtra(EXTRA_NAV_HOME_TAB)) {
                intent.getIntExtra(EXTRA_NAV_HOME_TAB, 0)
            } else {
                null
            }
            val fmTab = if (intent.hasExtra(EXTRA_NAV_FM_TAB)) {
                intent.getIntExtra(EXTRA_NAV_FM_TAB, 0)
            } else {
                null
            }
            val roamTab = if (intent.hasExtra(EXTRA_NAV_ROAM_TAB)) {
                intent.getIntExtra(EXTRA_NAV_ROAM_TAB, 0)
            } else {
                null
            }
            val discoverTab = if (intent.hasExtra(EXTRA_NAV_DISCOVER_TAB)) {
                intent.getIntExtra(EXTRA_NAV_DISCOVER_TAB, 0)
            } else {
                null
            }
            val mineTabKey = intent.getStringExtra(EXTRA_NAV_MINE_TAB)?.takeIf { it.isNotBlank() }
            val faqId = intent.getStringExtra(EXTRA_NAV_FAQ_ID)?.takeIf { it.isNotBlank() }
            val faqSheet = intent.getStringExtra(EXTRA_NAV_FAQ_SHEET)
                ?.let { raw -> MainFaqSheetTarget.values().firstOrNull { it.name == raw } }
            return MainNavigationRequest(
                requestId = requestId,
                destination = destination,
                homeTab = homeTab,
                fmTab = fmTab,
                roamTab = roamTab,
                discoverTab = discoverTab,
                mineTabKey = mineTabKey,
                faqId = faqId,
                faqSheet = faqSheet,
            )
        }

        fun clearFromIntent(intent: Intent?) {
            intent ?: return
            intent.removeExtra(EXTRA_NAV_REQUEST_ID)
            intent.removeExtra(EXTRA_NAV_DESTINATION)
            intent.removeExtra(EXTRA_NAV_HOME_TAB)
            intent.removeExtra(EXTRA_NAV_FM_TAB)
            intent.removeExtra(EXTRA_NAV_ROAM_TAB)
            intent.removeExtra(EXTRA_NAV_DISCOVER_TAB)
            intent.removeExtra(EXTRA_NAV_MINE_TAB)
            intent.removeExtra(EXTRA_NAV_FAQ_ID)
            intent.removeExtra(EXTRA_NAV_FAQ_SHEET)
        }
    }
}
