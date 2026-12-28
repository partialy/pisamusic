package cn.partialy.pm.network.crypto

import com.google.gson.JsonParser
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64

class SystemEncryptionInterceptorTest {

    private class FakeEngine : SystemCryptoEngine {
        var nextRandomCounter = 0
        var lastSignArgs: List<Any>? = null
        var lastEncryptArgs: List<Any>? = null
        var lastDecryptArgs: Pair<String, String>? = null

        override fun randomHex(byteCount: Int): String {
            nextRandomCounter += 1
            val fill = (nextRandomCounter % 16).toString(16)
            return fill.repeat(byteCount * 2)
        }

        override fun sha256Hex(input: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(input)
            return digest.joinToString("") { "%02x".format(it) }
        }

        override fun signRequest(
            method: String,
            encodedPath: String,
            sortedEncodedQuery: String,
            bodyHashHex: String,
            ts: Long,
            nonce: String,
            randomHex: String,
        ): String {
            lastSignArgs = listOf(method, encodedPath, sortedEncodedQuery, bodyHashHex, ts, nonce, randomHex)
            return "a".repeat(64)
        }

        override fun encryptRequest(
            randomHex: String,
            method: String,
            encodedPath: String,
            ts: Long,
            nonce: String,
            plainUtf8: ByteArray,
        ): String {
            lastEncryptArgs = listOf(randomHex, method, encodedPath, ts, nonce, String(plainUtf8, StandardCharsets.UTF_8))
            return Base64.getUrlEncoder().withoutPadding().encodeToString(plainUtf8)
        }

        override fun decryptResponse(randomHex: String, encDataB64Url: String): ByteArray {
            lastDecryptArgs = randomHex to encDataB64Url
            return Base64.getUrlDecoder().decode(encDataB64Url)
        }

        override fun sha256Base64(input: ByteArray): String = error("unused")

        override fun signGateway(
            method: String,
            encodedPath: String,
            canonicalQuery: String,
            bodySha256B64: String,
            timestamp: String,
            nonce: String,
            asValue: String,
            secret: String,
        ): String = error("unused")
    }

    @Test
    fun getRequestAttachesV2HeadersAndCanonicalQuery() {
        val engine = FakeEngine()
        var now = 1_735_300_000_000L
        var captured: Request? = null
        val client = OkHttpClient.Builder()
            .addInterceptor(SystemEncryptionInterceptor(engine) { now })
            .addInterceptor { chain ->
                captured = chain.request()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("x-pm-server-time", (now + 45_000L).toString())
                    .body("{\"code\":0}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        client.newCall(
            Request.Builder()
                .url("https://api.example.test/api/search/v2?z=1&a=%E4%B8%AD&b=2")
                .get()
                .build(),
        ).execute().close()

        val req = requireNotNull(captured)
        assertEquals("2", req.header("x-pm-enc-ver"))
        assertEquals("android", req.header("x-pm-enc-platform"))
        assertEquals(128, req.header("x-pm-random")?.length)
        assertEquals(32, req.header("x-pm-nonce")?.length)
        assertEquals("1735300000000", req.header("x-pm-ts"))
        assertEquals("a".repeat(64), req.header("x-pm-sign"))
        val signArgs = requireNotNull(engine.lastSignArgs)
        assertEquals("GET", signArgs[0])
        assertEquals("/api/search/v2", signArgs[1])
        assertEquals("a=%E4%B8%AD&b=2&z=1", signArgs[2])
        assertEquals(EncryptionConstants.EMPTY_SHA256_HEX, signArgs[3])

        // Second request must automatically apply calibrated serverClockOffsetMs (+45s)
        client.newCall(
            Request.Builder()
                .url("https://api.example.test/api/test")
                .get()
                .build(),
        ).execute().close()
        assertEquals("1735300045000", captured?.header("x-pm-ts"))
    }

    @Test
    fun postRequestEncryptsEnvelopeAndDecryptsResponse() {
        val engine = FakeEngine()
        val respPlain = "{\"code\":0,\"msg\":\"ok\",\"data\":{\"x\":1}}"
        val respEnc = Base64.getUrlEncoder().withoutPadding().encodeToString(respPlain.toByteArray(StandardCharsets.UTF_8))
        var capturedBody = ""
        val client = OkHttpClient.Builder()
            .addInterceptor(SystemEncryptionInterceptor(engine) { 1_735_300_000_000L })
            .addInterceptor { chain ->
                val buf = okio.Buffer()
                chain.request().body!!.writeTo(buf)
                capturedBody = buf.readUtf8()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .header("x-pm-random", "f".repeat(128))
                    .body("{\"isEnc\":true,\"encData\":\"$respEnc\"}".toResponseBody("application/json".toMediaType()))
                    .build()
            }
            .build()

        val response = client.newCall(
            Request.Builder()
                .url("https://api.example.test/api/post/echo")
                .post("{\"hello\":\"🎵\"}".toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build(),
        ).execute()

        val envelope = JsonParser.parseString(capturedBody).asJsonObject
        assertTrue(envelope.get("isEnc").asBoolean)
        val encData = envelope.get("encData").asString
        val signArgs = requireNotNull(engine.lastSignArgs)
        assertEquals(engine.sha256Hex(encData.toByteArray(StandardCharsets.UTF_8)), signArgs[3])
        assertEquals(respPlain, response.body?.string())
        assertEquals("f".repeat(128) to respEnc, engine.lastDecryptArgs)
    }

    @Test
    fun canonicalizeEncodedQueryHandlesEmptyAndDuplicates() {
        assertEquals("", SystemEncryptionInterceptor.canonicalizeEncodedQuery(null))
        assertEquals("", SystemEncryptionInterceptor.canonicalizeEncodedQuery(""))
        assertEquals("a=1&a=2&b=3", SystemEncryptionInterceptor.canonicalizeEncodedQuery("b=3&a=2&&a=1"))
    }
}
