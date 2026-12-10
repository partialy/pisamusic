package cn.partialy.pm.network.redemption

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RedemptionCodeTest {
    @Test fun protocolSupportsBothClients() {
        val action = cn.partialy.pm.action.PmActionProtocol.parse("pm://action/open_page?page=redemption")
        assertTrue(cn.partialy.pm.action.PmActionProtocol.supports(action, "android"))
        assertTrue(cn.partialy.pm.action.PmActionProtocol.supports(action, "desktop"))
    }

    @Test fun normalizeAndValidate() {
        assertEquals("AB-CD_1", RedemptionCode.normalize("  ab-cd_1 "))
        assertTrue(RedemptionCode.valid("AB-CD_1"))
        assertTrue(RedemptionCode.valid("A".repeat(32)))
        assertFalse(RedemptionCode.valid("A".repeat(33)))
        assertFalse(RedemptionCode.valid("ABC"))
        assertFalse(RedemptionCode.valid("AB C"))
        assertFalse(RedemptionCode.valid("测试ABCD"))
    }
}
