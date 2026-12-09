package cn.partialy.pm.network.nativeapi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class NativeMusicCryptoTest {
    private val json = """{"a":1,"keyword":"Pisa","z":{"x":"x"}}"""
    @Test fun crossLanguageVectors() {
        assertEquals("a0038ef29665541297d1ac032db58f64",
            NativeMusicCrypto.kgSign(mapOf("a" to "1","keyword" to "Pisa","z" to """{"x":"x"}""")))
        assertEquals("1AF0E93B0E3EA03CE4E7F1B6AD7BD32BF17699956A99C1B1A9C1433FF5EC273B8D2E0A00D87977239D5EF893704746A9DD026B75F38307D0339D4BC87C4B217B11D21F307ECE77963603DFAB40867B7FCC7634DF2085A46AEF0291C8BDC30FF691ACF5A904B49A8284E9517CE26347F4", NativeMusicCrypto.wyEapi("/api/search/get",json)["params"])
        val we = NativeMusicCrypto.wyWeapi(json,"1234567890abcdef")
        assertEquals("IB0ectLV+Tg4RZJxjfXOEiO77wPPQ8HB7BpbKXirGIv1W5qxKFbGNtgsKq4W0rlWKnIWioZXMTvJSOY2Jst6JYpu1/H8vuNNR/SBNlA/S7s=",we["params"])
        assertEquals("bc05a756cb87b1a2674efda9e90a27d641dcbbe2e6b7be3b61193e47315c298183d409578ac80502bd441d82bf1611d6d9238bcaf64794d096417b726373fdd8cf4a9e9d31d198d6d785ffa3d0a2e8c621b4d6c019fabe0ca6f3a815d9f2a4875a0bcab968f331f394566e1162603ed1dd002aa89b47fd8dcbc77d2c6976efed",we["encSecKey"])
        val encrypted=NativeMusicCrypto.kgCloudEncrypt(json,"abcdef")
        assertEquals("9b22c89f0fba0665ffbe484821a39d27929bf20e3ec98cf251a722a08289a91d4d99bfd9103c6eb09be3e4b718fe4074", encrypted.joinToString("") { "%02x".format(it.toInt() and 255) })
        assertEquals(json,NativeMusicCrypto.kgCloudDecrypt(encrypted,"abcdef"))
        assertEquals("[100,100]<0,100,0>test",NativeMusicCrypto.decodeKrc("a3JjMTjb6kFqAqR2ZQa5mM+BVG82YsiyezJM7lS8"))
    }
    @Test fun rejectsInvalidLyric() {
        assertThrows(IllegalArgumentException::class.java) { NativeMusicCrypto.decodeKrc("AAAA") }
    }
}
