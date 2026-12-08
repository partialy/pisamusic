package cn.partialy.pm.ui.player.theme

import cn.partialy.pm.ui.player.theme.pkg.ThemeCatalogCodec
import org.junit.Assert.*
import org.junit.Test

class ThemeCatalogCodecTest {
    private val endpoint = "https://example.test/api/client/player-themes/catalog?catalogProtocol=2"
    private val payload = """{"schemaVersion":1,"categories":[],"items":[{"id":"sample","name":"Sample","packageUrl":"/api/client/player-themes/sample/versions/1/download","minAppVersionCode":10}]}"""

    @Test fun decodesEnvelopeAndLegacyAndResolvesRelativeUrls() {
        val old = ThemeCatalogCodec.decode(payload, endpoint)
        val wrapped = ThemeCatalogCodec.decode("""{"code":0,"success":true,"data":$payload}""", endpoint)
        assertEquals(old, wrapped)
        assertEquals("https://example.test/api/client/player-themes/sample/versions/1/download", old.items.first().packageUrl)
        assertFalse(old.items.first().isCompatible(9))
        assertTrue(old.items.first().isCompatible(10))
    }

    @Test fun rejectsErrorAndMalformedPayloadInsteadOfClearingCache() {
        listOf("{}", """{"code":-1,"success":false,"data":$payload}""", """{"code":0,"success":true,"data":{}}""").forEach {
            assertTrue(runCatching { ThemeCatalogCodec.decode(it, endpoint) }.isFailure)
        }
    }
}
