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

 @Test fun usesTheLoginTypesIdentityAndDecodesTheHomepageIdOnce() {
   val cookie = "uin=o000123; wxuin=o000456; qm_keyst=example; euin=Ab%2BC%2F9%3D"
   assertEquals("123", QqWebLoginPolicy.pick(cookie)?.userId)
   val wechat = QqWebLoginPolicy.pick("$cookie; login_type=2")
   assertEquals("456", wechat?.userId)
   assertEquals("Ab+C/9=", wechat?.encryptedUserId)
   assertNull(QqWebLoginPolicy.pick("$cookie; login_type=2; musicid=123"))
   assertEquals("456", QqWebLoginPolicy.pick("musicid=456; musickey=example")?.userId)
   assertEquals("Ab+C/9=", QqWebLoginPolicy.pick("musicid=456; musickey=example; euin=%; encuin=Ab+C%2F9%3D")?.encryptedUserId)
 }
}
