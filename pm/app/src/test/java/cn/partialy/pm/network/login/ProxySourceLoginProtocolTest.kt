package cn.partialy.pm.network.login

import cn.partialy.pm.network.config.ConfigManager
import cn.partialy.pm.network.gateway.GatewaySignInterceptor
import cn.partialy.pm.network.gateway.GatewaySigner
import cn.partialy.pm.network.gateway.JvmGatewayCryptoRule
import cn.partialy.pm.network.musicservice.MusicServiceApi
import cn.partialy.pm.network.qq.QqApiService
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory

class ProxySourceLoginProtocolTest {
    @get:Rule
    val gatewayCrypto = JvmGatewayCryptoRule()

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

    @Test
    fun qqLoginAndAccountRequests_useBypassHeaderWithoutCacheBustingQuery_andKeepWyBehavior() = runBlocking {
        data class CapturedRequest(
            val method: String,
            val path: String,
            val rawQuery: String?,
            val params: Map<String, String>,
            val headers: Map<String, String>,
        )

        val secret = "fixture-qq-secret"
        val asValue = "yixivip"
        val png = "data:image/png;base64,AA=="
        val captured = CopyOnWriteArrayList<CapturedRequest>()
        val pollCount = AtomicInteger(0)

        val strictAllowed = mapOf(
            "/music-service/qq/login/qrcode/qq" to emptySet(),
            "/music-service/qq/login/qrcode/qq/status" to setOf("identifier"),
            "/music-service/qq/login/phone/authcode" to setOf("phone", "country_code"),
            "/music-service/qq/login/phone/authorize" to setOf("phone", "auth_code"),
            "/music-service/qq/login/check_expired" to emptySet(),
            "/music-service/qq/login/refresh_credential" to emptySet(),
            "/music-service/qq/search/search_by_type" to setOf("keyword", "search_type", "page", "num", "highlight"),
        )

        val serverSocket = ServerSocket(0, 50, InetAddress.getLoopbackAddress())
        val port = serverSocket.localPort
        val baseUrl = "http://localhost:$port/music-service/"
        val running = AtomicBoolean(true)
        val executor = Executors.newCachedThreadPool()

        fun readLineCrlf(input: BufferedInputStream): String? {
            val buf = ByteArrayOutputStream()
            var prev = -1
            while (true) {
                val b = input.read()
                if (b == -1) return if (buf.size() == 0) null else buf.toString(StandardCharsets.UTF_8.name())
                if (b == '\n'.code) {
                    val bytes = buf.toByteArray()
                    val len = if (prev == '\r'.code && bytes.isNotEmpty()) bytes.size - 1 else bytes.size
                    return String(bytes, 0, len, StandardCharsets.UTF_8)
                }
                buf.write(b)
                prev = b
            }
        }

        executor.submit {
            while (running.get()) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                executor.submit {
                    socket.use { s ->
                        val input = BufferedInputStream(s.getInputStream())
                        val requestLine = readLineCrlf(input) ?: return@use
                        val parts = requestLine.split(" ")
                        if (parts.size < 2) return@use
                        val method = parts[0]
                        val target = parts[1]
                        val qIdx = target.indexOf('?')
                        val path = if (qIdx >= 0) target.substring(0, qIdx) else target
                        val rawQuery = if (qIdx >= 0) target.substring(qIdx + 1) else null

                        val headers = linkedMapOf<String, String>()
                        while (true) {
                            val line = readLineCrlf(input) ?: break
                            if (line.isEmpty()) break
                            val colon = line.indexOf(':')
                            if (colon > 0) {
                                headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                            }
                        }
                        val contentLength = headers["content-length"]?.toIntOrNull() ?: 0
                        val bodyBytes = ByteArray(contentLength)
                        var offset = 0
                        while (offset < contentLength) {
                            val r = input.read(bodyBytes, offset, contentLength - offset)
                            if (r <= 0) break
                            offset += r
                        }

                        val parsedParams = linkedMapOf<String, String>()
                        if (!rawQuery.isNullOrEmpty()) {
                            for (pair in rawQuery.split("&")) {
                                if (pair.isEmpty()) continue
                                val eq = pair.indexOf('=')
                                val k = URLDecoder.decode(if (eq >= 0) pair.substring(0, eq) else pair, StandardCharsets.UTF_8.name())
                                val v = URLDecoder.decode(if (eq >= 0) pair.substring(eq + 1) else "", StandardCharsets.UTF_8.name())
                                parsedParams[k] = v
                            }
                        }
                        captured.add(CapturedRequest(method, path, rawQuery, parsedParams, headers))

                        fun sendJson(status: Int, statusText: String, json: String) {
                            val bytes = json.toByteArray(StandardCharsets.UTF_8)
                            val resp = "HTTP/1.1 $status $statusText\r\nContent-Type: application/json\r\nContent-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                            val out = s.getOutputStream()
                            out.write(resp.toByteArray(StandardCharsets.UTF_8))
                            out.write(bytes)
                            out.flush()
                        }

                        val allowed = strictAllowed[path]
                        if (allowed != null && parsedParams.keys.any { it !in allowed }) {
                            sendJson(422, "Unprocessable Entity", """{"detail":"unexpected query parameter"}""")
                            return@use
                        }

                        val fullUrl = "http://localhost:$port$path${if (rawQuery.isNullOrEmpty()) "" else "?$rawQuery"}".toHttpUrl()
                        val expectedSig = GatewaySigner.buildSignature(
                            method = method,
                            url = fullUrl,
                            bodyBytes = bodyBytes,
                            timestamp = headers["t"].orEmpty(),
                            nonce = headers["n"].orEmpty(),
                            asValue = asValue,
                            secret = secret,
                        )
                        if (headers["s"] != expectedSig) {
                            sendJson(401, "Unauthorized", """{"error":"bad signature"}""")
                            return@use
                        }

                        val payload = when (path) {
                            "/music-service/qq/login/qrcode/qq" ->
                                """{"code":0,"data":{"identifier":"id+a/b=1","img":"$png"}}"""
                            "/music-service/qq/login/qrcode/qq/status" -> {
                                if (pollCount.incrementAndGet() == 1) {
                                    """{"code":0,"data":{"event":1,"done":false}}"""
                                } else {
                                    """{"code":0,"data":{"event":0,"done":true,"credential":{"musicid":"10086","musickey":"Q_H_L_qr","loginType":2}}}"""
                                }
                            }
                            "/music-service/qq/login/phone/authcode" ->
                                """{"code":0,"data":{"event":0}}"""
                            "/music-service/qq/login/phone/authorize" ->
                                """{"code":0,"data":{"musicid":"20088","musickey":"Q_H_L_sms","loginType":2}}"""
                            "/music-service/qq/login/check_expired" ->
                                """{"code":0,"data":{"expired":false}}"""
                            "/music-service/qq/login/refresh_credential" ->
                                """{"code":0,"data":{"musicid":"10086","str_musicid":"10086","musickey":"Q_H_L_next","loginType":2}}"""
                            "/music-service/qq/search/search_by_type" ->
                                """{"code":0,"data":{"song":[],"total_num":0}}"""
                            "/music-service/login/qr/key" ->
                                """{"code":200,"data":{"unikey":"wy-key-1"}}"""
                            else -> """{"code":404}"""
                        }
                        sendJson(200, "OK", payload)
                    }
                }
            }
        }

        try {
            val transport = PrivateProxyLoginTransport()
            val qqEndpoint = ProxyEndpointSnapshot(ProxyLoginSource.QQ, baseUrl, asValue, secret)

            // 账号 A：QQ 扫码创建 + 连续两次轮询 + check_expired（直连 PrivateProxyLoginTransport 验证真实发出的 HTTP 请求）
            val qrJar = SessionCookieJar()
            assertEquals(200, transport.request(qqEndpoint, qrJar, "qq/login/qrcode/qq", method = "GET").status)
            assertEquals(
                200,
                transport.request(qqEndpoint, qrJar, "qq/login/qrcode/qq/status", method = "GET", params = mapOf("identifier" to "id+a/b=1")).status,
            )
            assertEquals(
                200,
                transport.request(qqEndpoint, qrJar, "qq/login/qrcode/qq/status", method = "GET", params = mapOf("identifier" to "id+a/b=1")).status,
            )
            val checkJarA = SessionCookieJar().apply {
                set("musicid", "10086")
                set("musickey", "Q_H_L_qr")
            }
            assertEquals(
                200,
                transport.request(qqEndpoint, checkJarA, "qq/login/check_expired", method = "GET", credentialHeader = "X-Music-Credential").status,
            )

            // 账号 B：QQ 短信发送（模拟上游）+ 前导零验证码授权 + check_expired（会话独立不串用）
            val smsJar = SessionCookieJar()
            assertEquals(
                200,
                transport.request(
                    qqEndpoint,
                    smsJar,
                    "qq/login/phone/authcode",
                    method = "POST",
                    params = mapOf("phone" to "13800000000", "country_code" to "86"),
                ).status,
            )
            assertEquals(
                200,
                transport.request(
                    qqEndpoint,
                    smsJar,
                    "qq/login/phone/authorize",
                    method = "POST",
                    params = mapOf("phone" to "13800000000", "auth_code" to "001234"),
                ).status,
            )
            val checkJarB = SessionCookieJar().apply {
                set("musicid", "20088")
                set("musickey", "Q_H_L_sms")
            }
            assertEquals(
                200,
                transport.request(qqEndpoint, checkJarB, "qq/login/check_expired", method = "GET", credentialHeader = "X-Music-Credential").status,
            )

            // Retrofit MusicServiceApi (check_expired & refresh_credential) + QqApiService (普通搜索可缓存)
            val runtime = ConfigManager.RuntimeBootstrapState(
                endpoints = ConfigManager.createUnavailableEndpoints().copy(msBaseUrl = baseUrl),
                gatewaySign = ConfigManager.RuntimeGatewaySign(secret = secret, asValue = asValue),
                gatewayEndpointPrefixes = setOf(baseUrl),
            )
            val okHttp = OkHttpClient.Builder()
                .addInterceptor(GatewaySignInterceptor())
                .build()
            val retrofit = Retrofit.Builder()
                .baseUrl(baseUrl)
                .client(okHttp)
                .addConverterFactory(GsonConverterFactory.create())
                .build()
            val msApi = retrofit.create(MusicServiceApi::class.java)
            val qqApi = retrofit.create(QqApiService::class.java)

            msApi.checkQqSession(runtime, "musicid=10086; musickey=Q_H_L_qr")
            msApi.refreshQqSession(runtime, "musicid=10086; musickey=Q_H_L_qr")
            qqApi.searchSongs(runtime, keyword = "稻香", page = 1, num = 10)

            // 非 QQ 音源（WY）仍保留 timestamp 与 pisa_login_nonce
            val wyEndpoint = ProxyEndpointSnapshot(ProxyLoginSource.WY, baseUrl, asValue, secret)
            transport.request(wyEndpoint, SessionCookieJar(), "login/qr/key", method = "GET")

            val qqBypassCalls = captured.filter {
                it.path.startsWith("/music-service/qq/login/")
            }
            assertEquals(9, qqBypassCalls.size)
            for (req in qqBypassCalls) {
                assertEquals("1", req.headers["x-apicache-bypass"])
                assertTrue(req.headers["cache-control"].orEmpty().contains("no-store"))
                assertFalse(req.params.containsKey("timestamp"))
                assertFalse(req.params.containsKey("pisa_login_nonce"))
                assertFalse(req.params.containsKey("T"))
                assertFalse(req.params.containsKey("t"))
            }

            val statusCalls = qqBypassCalls.filter { it.path.endsWith("/login/qrcode/qq/status") }
            assertEquals(2, statusCalls.size)
            assertEquals("id+a/b=1", statusCalls[0].params["identifier"])
            assertEquals("id+a/b=1", statusCalls[1].params["identifier"])

            val smsSend = qqBypassCalls.first { it.path.endsWith("/login/phone/authcode") }
            assertEquals("13800000000", smsSend.params["phone"])
            assertEquals("86", smsSend.params["country_code"])

            val smsAuth = qqBypassCalls.first { it.path.endsWith("/login/phone/authorize") }
            assertEquals("13800000000", smsAuth.params["phone"])
            assertEquals("001234", smsAuth.params["auth_code"])

            val checks = qqBypassCalls.filter { it.path.endsWith("/login/check_expired") }
            assertEquals(3, checks.size)
            assertTrue(checks[0].headers["x-music-credential"].orEmpty().contains("musicid=10086"))
            assertTrue(checks[1].headers["x-music-credential"].orEmpty().contains("musicid=20088"))

            val searchCall = captured.first { it.path.endsWith("/qq/search/search_by_type") }
            assertNull(searchCall.headers["x-apicache-bypass"])
            assertFalse(searchCall.params.containsKey("timestamp"))
            assertFalse(searchCall.params.containsKey("pisa_login_nonce"))

            val wyCall = captured.first { it.path.endsWith("/login/qr/key") }
            assertEquals("1", wyCall.headers["x-apicache-bypass"])
            assertTrue(wyCall.params.containsKey("timestamp"))
            assertTrue(wyCall.params.containsKey("pisa_login_nonce"))
        } finally {
            running.set(false)
            runCatching { serverSocket.close() }
            executor.shutdownNow()
        }
    }
}
