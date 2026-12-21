package cn.partialy.pm.feedback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedbackRealtimeGuidePolicyTest {

    @Test
    fun showsForNormalLoggedInOnlineUserWhenImEnabled() {
        assertTrue(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
    }

    @Test
    fun skipsWhenDismissedOrAlreadyShownInSession() {
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = true,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = true,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
    }

    @Test
    fun skipsWhenImDisabledOfflineAuthorOrLoggedOut() {
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = false,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = true,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = false,
                hasValidAuthor = true,
                isAuthorRole = false,
            ),
        )
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = false,
                isAuthorRole = false,
            ),
        )
        assertFalse(
            FeedbackRealtimeGuidePolicy.shouldShow(
                loggedIn = true,
                isLocalMode = false,
                dismissedPermanently = false,
                shownInSession = false,
                imEnabled = true,
                hasValidAuthor = true,
                isAuthorRole = true,
            ),
        )
    }
}
