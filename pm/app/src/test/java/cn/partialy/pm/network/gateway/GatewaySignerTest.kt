package cn.partialy.pm.network.gateway

import cn.partialy.pm.network.crypto.NativeCryptoBridge
import cn.partialy.pm.network.crypto.SystemCryptoEngine
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class GatewaySignerTest {

    private class JvmTestCryptoEngine : SystemCryptoEngine {
        override fun randomHex(byteCount: Int): String = error("unused")
        override fun sha256Hex(input: ByteArray): String = error("unused")
        override fun signRequest(
            method: String,
            encodedPath: String,
            sortedEncodedQuery: String,
            bodyHashHex: String,
            ts: Long,
            nonce: String,
            randomHex: String,
        ): String = error("unused")

        override fun encryptRequest(
            randomHex: String,
            method: String,
            encodedPath: String,
            ts: Long,
            nonce: String,
            plainUtf8: ByteArray,
        ): String = error("unused")

        override fun decryptResponse(randomHex: String, encDataB64Url: String): ByteArray = error("unused")

        override fun sha256Base64(input: ByteArray): String {
            if (input.isEmpty()) return ""
            return Base64.getEncoder().encodeToString(MessageDigest.getInstance("SHA-256").digest(input))
        }

        override fun signGateway(
            method: String,
            encodedPath: String,
            canonicalQuery: String,
            bodySha256B64: String,
            timestamp: String,
            nonce: String,
            asValue: String,
            secret: String,
        ): String {
            val canonical = listOf(
                "v2",
                method.uppercase(),
                encodedPath,
                canonicalQuery,
                bodySha256B64,
                timestamp,
                nonce,
                asValue,
            ).joinToString("\n")
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(secret.toByteArray(StandardCharsets.UTF_8), "HmacSHA256"))
            return Base64.getEncoder().encodeToString(
                mac.doFinal(canonical.toByteArray(StandardCharsets.UTF_8)),
            )
        }
    }

    @Before
    fun setUp() {
        GatewaySigner.cryptoEngineProvider = { JvmTestCryptoEngine() }
    }

    @After
    fun tearDown() {
        GatewaySigner.cryptoEngineProvider = { NativeCryptoBridge }
    }

    @Test
    fun canonicalQuerySortsAndKeepsResponseDecryptFlag() {
        val url = "https://gateway.partialy.cn/kg-service/search" +
            "?type=special&enc=1&keywords=a%20b&n=old&s=old&t=old&res-dec=1"

        assertEquals(
            "keywords=a+b&res-dec=1&type=special",
            GatewaySigner.canonicalQuery(url.toHttpUrl()),
        )
    }

    @Test
    fun canonicalQueryUsesJavaUrlEncodeRules() {
        val url = "https://gateway.partialy.cn/kg-service/search" +
            "?keywords=%E7%BD%97%E7%94%9F%E9%97%A8%20test%2Bplus&mark=~!*'()"

        assertEquals(
            "keywords=%E7%BD%97%E7%94%9F%E9%97%A8+test%2Bplus&mark=%7E%21*%27%28%29",
            GatewaySigner.canonicalQuery(url.toHttpUrl()),
        )
    }

    @Test
    fun canonicalQuerySortsDuplicateValues() {
        val url = "https://gateway.partialy.cn/wy-service/foo?b=2&a=z&a=a"

        assertEquals(
            "a=a&a=z&b=2",
            GatewaySigner.canonicalQuery(url.toHttpUrl()),
        )
    }

    @Test
    fun emptyBodyHashIsEmptyString() {
        assertEquals("", GatewaySigner.sha256Base64(ByteArray(0)))
    }

    @Test
    fun postBodyHashUsesActualBytes() {
        val body = "{\"amount\":100}".toByteArray(StandardCharsets.UTF_8)

        assertEquals(
            "TUu+Wcaq0iRCzeGZpqil8DRAX814+1qBwk7ySd4cRfE=",
            GatewaySigner.sha256Base64(body),
        )
    }

    @Test
    fun buildsExpectedSignature() {
        val url = "https://gateway.partialy.cn/kg-service/search" +
            "?type=special&keywords=a%20b&res-dec=1"

        val signature = GatewaySigner.buildSignature(
            method = "GET",
            url = url.toHttpUrl(),
            bodyBytes = ByteArray(0),
            timestamp = "1700000000000",
            nonce = "abcdef",
            asValue = "yixivip",
            secret = "test-secret",
        )

        assertEquals("1JlpR/+p8WwArz+i+sMlXuYDWQ8U/N7py1keCyX4XzM=", signature)
    }
}
