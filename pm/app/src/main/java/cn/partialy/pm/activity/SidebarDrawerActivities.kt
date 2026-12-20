package cn.partialy.pm.activity

// 独立的侧栏入口保留普通页面原有的启动主题和分栏规则。
internal class SidebarSettingsActivity : SettingsActivity() {
    override val openAsDrawer = true
}

internal class SidebarConversationsActivity : ImConversationListActivity() {
    override val openAsDrawer = true
}

internal class SidebarLoginActivity : LoginActivity() {
    override val openAsDrawer = true
}
