package cn.partialy.pm.network.login

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxySourceLoginProtocolTest {

    @Test
    fun serializeQqCredential_handlesLongUidAndLoginTypeSemantics() {
        val qqData = mapOf(
            "musicid" to "9007199254740993123",
            "musickey" to "Q_H_L_abc123",
            "refresh_token" to "rt_1",
            "loginType" to 2,
        )
        val (qqId, qqCookie) = ProxySourceLoginProtocol.serializeQqCredentialMap(qqData)
        assertEquals("9007199254740993123", qqId)
        assertTrue(qqCookie.contains("login_type=1"))
        assertTrue(qqCookie.contains("loginType=2"))
        assertTrue(qqCookie.contains("uin=9007199254740993123"))

        val wxData = mapOf(
            "musicid" to 123456,
            "musickey" to "W_X_xyz789",
        )
        val (wxId, wxCookie) = ProxySourceLoginProtocol.serializeQqCredentialMap(wxData)
        assertEquals("123456", wxId)
        assertTrue(wxCookie.contains("login_type=2"))
        assertTrue(wxCookie.contains("loginType=1"))
        assertTrue(wxCookie.contains("wxuin=123456"))
    }

    @Test
    fun sessionCookieJar_isolatesAndExpiresCookies() {
        val jarA = SessionCookieJar()
        val jarB = SessionCookieJar()
        jarA.applySetCookies(listOf("MUSIC_U=token_a; Path=/", "csrf=1; Path=/"))
        assertEquals("token_a", jarA.get("MUSIC_U"))
        assertFalse(jarB.has("MUSIC_U"))

        jarA.applySetCookies(listOf("MUSIC_U=; Max-Age=0; Path=/"))
        assertFalse(jarA.has("MUSIC_U"))
        assertEquals("1", jarA.get("csrf"))
    }
}
