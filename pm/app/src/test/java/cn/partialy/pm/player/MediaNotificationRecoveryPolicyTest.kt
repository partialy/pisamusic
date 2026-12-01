package cn.partialy.pm.player

import cn.partialy.pm.service.MediaNotificationRecoveryPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaNotificationRecoveryPolicyTest {
    @Test
    fun missingNotificationRetriesWithBoundedBackoff() {
        val policy = MediaNotificationRecoveryPolicy()
        assertNull(policy.onMissing(0, periodic = false))
        assertEquals("notification_missing_repair", policy.onMissing(0, periodic = true))
        assertNull(policy.onMissing(29_999, periodic = true))
        assertEquals("notification_missing_repair", policy.onMissing(30_000, periodic = true))
        assertNull(policy.onMissing(89_999, periodic = true))
        assertEquals("notification_missing_repair", policy.onMissing(90_000, periodic = true))
        assertNull(policy.onMissing(209_999, periodic = true))
        assertEquals("notification_missing_repair", policy.onMissing(210_000, periodic = true))
        assertEquals("notification_missing_repair", policy.onMissing(330_000, periodic = true))
    }

    @Test
    fun disappearanceAfterSuccessfulPostCanBeRepaired() {
        val policy = MediaNotificationRecoveryPolicy()
        policy.onMissing(0, periodic = true)
        policy.onMissing(30_000, periodic = true)
        policy.onPosted()
        assertEquals("notification_disappeared_repair", policy.onMissing(31_000, periodic = true))
        assertNull(policy.onMissing(60_999, periodic = true))
        assertEquals("notification_disappeared_repair", policy.onMissing(61_000, periodic = true))
    }

    @Test
    fun freshAttachmentWaitsAndNewPlaybackResetsBackoff() {
        val policy = MediaNotificationRecoveryPolicy()
        policy.deferAfterAttach(1_000)
        assertNull(policy.onMissing(30_999, periodic = true))
        assertEquals("notification_missing_repair", policy.onMissing(31_000, periodic = true))
        policy.onPosted()
        policy.reset()
        assertEquals("notification_missing_repair", policy.onMissing(32_000, periodic = true))
    }
}
