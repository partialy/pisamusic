package cn.partialy.pm.lanlink

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class LanLinkScanLinkTest {
    @Test
    fun parsesValidLanLinkUriWithPin() {
        val uri = "pisamusic://lan-link?v=1&ip=192.168.1.105&port=41235&hostId=host-01&pin=4821"
        val target = LanLinkScanLink.parse(uri)
        assertNotNull(target)
        assertEquals("192.168.1.105", target!!.hostIp)
        assertEquals(41235, target.wsPort)
        assertEquals("host-01", target.hostId)
        assertEquals("4821", target.pin)
    }

    @Test
    fun parsesUriWithoutPinAndDefaultsPort() {
        val target = LanLinkScanLink.parse("pisamusic://lan-link?v=1&ip=10.0.0.8")
        assertNotNull(target)
        assertEquals("10.0.0.8", target!!.hostIp)
        assertEquals(41235, target.wsPort)
        assertNull(target.pin)
    }

    @Test
    fun rejectsMalformedOrNonLanLinkUri() {
        assertNull(LanLinkScanLink.parse("pisamusic://other?ip=192.168.1.1"))
        assertNull(LanLinkScanLink.parse("pisamusic://lan-link?v=1&ip=999.1.1.1"))
        assertNull(LanLinkScanLink.parse(""))
    }
}
