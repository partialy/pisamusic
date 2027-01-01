package cn.partialy.pm.network.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionRequestAccountTest {
    private val original = PermissionRequestAccount(1, "account-a", "token-a")

    @Test
    fun guestAndExpiredStartupCannotPurgeExistingAccounts() {
        assertFalse(original.shouldPurgeKlAuto(original, null, false))
        val guest = PermissionRequestAccount(1, null, null)
        assertFalse(guest.shouldPurgeKlAuto(guest, null, false))
        assertFalse(original.shouldPurgeKlAuto(original, "account-a", null))
    }

    @Test
    fun staleDenialCannotPurgeAfterSwitchOrRelogin() {
        val switched = PermissionRequestAccount(2, "account-b", "token-b")
        assertFalse(original.shouldPurgeKlAuto(switched, "account-a", false))
        assertFalse(original.shouldPurgeKlAuto(original.copy(generation = 3), "account-a", false))
        assertTrue(original.shouldPurgeKlAuto(original, "account-a", false))
    }
}
