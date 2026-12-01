package cn.partialy.pm.network.cookie
import org.junit.Assert.*
import org.junit.Test
class QqWebLoginPolicyTest {
 @Test fun navigationIsLimitedToOfficialHttps() {
   listOf("https://y.qq.com/", "https://xui.ptlogin2.qq.com/", "https://open.weixin.qq.com/connect/qrconnect").forEach { assertTrue(QqWebLoginPolicy.isAllowedNavigation(it)) }
   listOf("http://y.qq.com/", "https://y.qq.com.evil.test/", "https://fake@y.qq.com/", "https://y.qq.com:8443/", "file:///tmp/a").forEach { assertFalse(QqWebLoginPolicy.isAllowedNavigation(it)) }
 }
 @Test fun onlyMusicSpecificCredentialsCanBeSaved() {
   val candidate = QqWebLoginPolicy.pick("uin=o000123; qm_keyst=synthetic-key; p_skey=other-val; extra=1")!!
   assertEquals("123", candidate.userId)
   assertEquals("uin=o000123; qm_keyst=synthetic-key; p_skey=other-val; extra=1", candidate.cookie)
   assertNull(QqWebLoginPolicy.pick("uin=123; p_skey=x"))
   assertNull(QqWebLoginPolicy.pick("qm_keyst=x"))
   assertNull(QqWebLoginPolicy.pick("uin=123; qm_keyst=bad value"))
 }
}
