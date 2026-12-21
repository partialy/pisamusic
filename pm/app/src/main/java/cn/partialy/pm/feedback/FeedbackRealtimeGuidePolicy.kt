package cn.partialy.pm.feedback

/**
 * 反馈表单页进入时的「优先使用实时反馈」引导弹窗触发规则。
 */
object FeedbackRealtimeGuidePolicy {
    fun shouldShow(
        loggedIn: Boolean,
        isLocalMode: Boolean,
        dismissedPermanently: Boolean,
        shownInSession: Boolean,
        imEnabled: Boolean,
        hasValidAuthor: Boolean,
        isAuthorRole: Boolean,
    ): Boolean {
        if (!loggedIn || isLocalMode) return false
        if (dismissedPermanently || shownInSession) return false
        if (!imEnabled || !hasValidAuthor) return false
        if (isAuthorRole) return false
        return true
    }
}
