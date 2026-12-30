package cn.partialy.pm.network.gateway

import cn.partialy.pm.network.crypto.SystemCryptoEngine
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import org.junit.rules.ExternalResource

/** 给 JVM 测试提供网关签名参考实现，正式客户端仍通过 JNI 加签。 */
class JvmGatewayCryptoRule : ExternalResource() {
    private lateinit var previousProvider: () -> SystemCryptoEngine

    override fun before() {
        previousProvider = GatewaySigner.cryptoEngineProvider
        GatewaySigner.cryptoEngineProvider = { JvmTestCryptoEngine() }
    }

    override fun after() {
        GatewaySigner.cryptoEngineProvider = previousProvider
    }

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
}
