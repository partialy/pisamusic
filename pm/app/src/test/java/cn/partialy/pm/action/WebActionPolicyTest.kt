package cn.partialy.pm.action

import org.junit.Assert.*
import org.junit.Test

class WebActionPolicyTest {
    @Test fun exactHttpsOrigins() {
        assertEquals("https://example.com",TrustedActionOrigins.normalizeOrigin("https://EXAMPLE.com:443/"))
        assertEquals("https://example.com:8443",TrustedActionOrigins.normalizeOrigin("https://example.com:8443"))
        for (raw in listOf("http://example.com","https://*.example.com","https://example.com/path","https://user@example.com","https://example.com?x=1","https://example.com#x","https://127.0.0.1","https://foo..example.com","https://-a.example.com"," https://example.com","https://example.com:65536","https://example.com:0")) {
            assertNull(raw,TrustedActionOrigins.normalizeOrigin(raw))
        }
    }
    @Test fun dynamicOriginRemovalAndHostSpoofing() {
        val dynamic=TrustedActionOrigins.normalizeList(listOf("https://h5.example.com:8443"))
        assertTrue(TrustedActionOrigins.allows("https://h5.example.com:8443/h5",dynamic))
        assertFalse(TrustedActionOrigins.allows("https://h5.example.com:8443/h5",emptySet()))
        assertFalse(TrustedActionOrigins.allows("https://h5.example.com/h5",dynamic))
        assertFalse(TrustedActionOrigins.allows("https://pisamusic.partialy.cn.evil.example/h5",emptySet()))
        assertFalse(TrustedActionOrigins.allows("https://user@pisamusic.partialy.cn/h5",emptySet()))
        assertTrue(TrustedActionOrigins.allows("https://pisamusic.partialy.cn/h5",emptySet()))
    }
    @Test fun gestureIsSingleUseAndExpires() {
        val gate=ActionGestureGate()
        assertFalse(gate.consume(100))
        gate.mark(100)
        assertTrue(gate.consume(101))
        assertFalse(gate.consume(102))
        gate.mark(100)
        assertFalse(gate.consume(1901))
        gate.mark(100)
        gate.clear()
        assertFalse(gate.consume(101))
    }
}
