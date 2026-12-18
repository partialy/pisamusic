package cn.partialy.pm.network.login

import org.json.JSONObject

enum class ProxyLoginState {
    READY,
    WAIT_SCAN,
    WAIT_CONFIRM,
    SMS_SENT,
    ACTION_REQUIRED,
    AUTHORIZED,
    EXPIRED,
    REJECTED,
    FAILED,
}

data class ProxyAuthorizedResult(
    val source: ProxyLoginSource,
    val accountId: String,
    val cookie: String,
    val nickname: String? = null,
    val avatar: String? = null,
)

class ProxySourceSession(
    val source: ProxyLoginSource,
    val method: String,
    val endpoint: ProxyEndpointSnapshot,
    val jar: SessionCookieJar = SessionCookieJar(),
    var state: ProxyLoginState = ProxyLoginState.READY,
    var upstreamKey: String? = null,
    var qrImage: String? = null,
    var qrUrl: String? = null,
    var phone: String? = null,
    var cooldownUntil: Long? = null,
    var attempts: Int = 0,
    var expiresAt: Long = System.currentTimeMillis() + 180_000L,
    var reason: String? = null,
    var authorized: ProxyAuthorizedResult? = null,
) {
    fun clearSecrets() {
        jar.clear()
        upstreamKey = null
        qrImage = null
        qrUrl = null
        phone = null
        authorized = null
    }
}

object ProxySourceLoginProtocol {
    private const val MAX_QR_IMAGE_LEN = 350_000
    private val QR_IMAGE_RE = Regex("^data:image/(png|jpeg|gif);base64,[A-Za-z0-9+/=]+$")
    private val INVALID_COOKIE_VALUE_RE = Regex("[;\\x00-\\x20\\x7f-\\uffff]")
    private val WY_COOKIE_ALLOWLIST = Regex("^(MUSIC_[A-Za-z0-9_]+|__csrf|NMTID|WNMCID|WEVNSM|os|appver)$")
    private val QQ_UID_RE = Regex("^[1-9]\\d{0,29}$")

    private fun validateQrImage(raw: String?): String {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty() || value.length > MAX_QR_IMAGE_LEN || !QR_IMAGE_RE.matches(value)) {
            throw IllegalStateException("登录二维码图片格式无效")
        }
        return value
    }

    private fun normalizeHttps(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        return if (value.startsWith("http://")) "https://${value.removePrefix("http://")}" else value
    }

    private fun parseQqUid(raw: Any?): String? {
        if (raw == null || raw == JSONObject.NULL) return null
        val text = raw.toString().trim().removePrefix("o").removePrefix("O")
        return if (QQ_UID_RE.matches(text)) text else null
    }

    /**
     * 与 server/src/services/musicCredentials/qqCredential.ts::serializeQqCredential 保持同契约。
     * 返回 Pair(accountId, serializedCookie)。
     */
    fun serializeQqCredential(data: JSONObject): Pair<String, String> {
        val map = linkedMapOf<String, Any?>()
        val keys = data.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = data.opt(k)
            if (v != null && v != JSONObject.NULL) map[k] = v
        }
        return serializeQqCredentialMap(map)
    }

    fun serializeQqCredentialMap(data: Map<String, Any?>): Pair<String, String> {
        val strId = data["str_musicid"]?.let(::parseQqUid)
        val numId = data["musicid"]?.let(::parseQqUid)
        if (data.containsKey("str_musicid") && data["str_musicid"] != null && strId == null) throw IllegalStateException("QQ 账号标识无效")
        if (data.containsKey("musicid") && data["musicid"] != null && numId == null) throw IllegalStateException("QQ 账号标识无效")
        if (strId != null && numId != null && strId != numId) throw IllegalStateException("QQ 账号标识不一致")
        val id = strId ?: numId ?: throw IllegalStateException("QQ 账号标识缺失")
        val key = data["musickey"]?.toString()?.trim().orEmpty()
        if (key.isEmpty() || key == "undefined" || key == "null" || INVALID_COOKIE_VALUE_RE.containsMatchIn(key)) {
            throw IllegalStateException("QQ 凭据缺少有效密钥")
        }

        val wx = key.startsWith("W_X")
        val pairs = mutableListOf(
            "musicid" to id,
            "str_musicid" to id,
            "musickey" to key,
            "qm_keyst" to key,
            "qqmusic_key" to key,
            (if (wx) "wxuin" else "uin") to id,
            "login_type" to (if (wx) "2" else "1"),
        )

        val aliases = listOf(
            listOf("openid", "psrf_qqopenid"),
            listOf("refresh_token", "psrf_qqrefresh_token"),
            listOf("access_token", "psrf_qqaccess_token"),
            listOf("unionid", "psrf_qqunionid"),
            listOf("expired_at", "psrf_access_token_expiresAt"),
            listOf("refresh_key", "psrf_musickey_refresh"),
        )
        val metadata = listOf(
            listOf("musickey_create_time", "musickeyCreateTime"),
            listOf("key_expires_in", "keyExpiresIn"),
            listOf("first_login", "firstLogin"),
            listOf("bind_account_type", "bindAccountType"),
            listOf("need_refresh_key_in", "needRefreshKeyIn"),
            listOf("encrypt_uin", "encryptUin", "euin", "encuin"),
        )
        for (group in aliases + metadata) {
            val name = group.first()
            val found = group.firstNotNullOfOrNull { k ->
                data[k]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            }
            if (found != null && !INVALID_COOKIE_VALUE_RE.containsMatchIn(found)) {
                pairs.add(name to found)
            }
        }

        val rawSdkLoginType = listOf("login_type", "loginType")
            .firstNotNullOfOrNull { k ->
                data[k]?.toString()?.trim()?.takeIf { it.isNotEmpty() }
            } ?: if (wx) "1" else "2"
        if (!INVALID_COOKIE_VALUE_RE.containsMatchIn(rawSdkLoginType)) {
            pairs.add("loginType" to rawSdkLoginType)
        }

        val cookie = pairs.joinToString("; ") { "${it.first}=${it.second}" }
        if (cookie.toByteArray(Charsets.UTF_8).size > 16384) {
            throw IllegalStateException("QQ 凭据长度超限")
        }
        return id to cookie
    }

    private fun mergeWyTerminalCookies(jar: SessionCookieJar, body: JSONObject, setCookies: List<String>) {
        jar.applySetCookies(setCookies, keepEmpty = false)
        val rawCookie = body.optString("cookie", "")
        if (rawCookie.isNotEmpty()) {
            for (part in rawCookie.split(";")) {
                val at = part.indexOf('=')
                if (at < 1) continue
                val k = part.substring(0, at).trim()
                val v = part.substring(at + 1).trim()
                if (WY_COOKIE_ALLOWLIST.matches(k) && !jar.has(k) && v.isNotEmpty() && v != "undefined" && v != "null") {
                    jar.set(k, v)
                }
            }
        }
        val musicU = jar.get("MUSIC_U")
        if (musicU.isNullOrEmpty() || musicU == "undefined" || musicU == "null") {
            throw IllegalStateException("未获取到有效的网易云登录凭据")
        }
    }

    private suspend fun verifyWyIdentity(
        transport: PrivateProxyLoginTransport,
        session: ProxySourceSession,
    ): ProxyAuthorizedResult {
        val musicU = session.jar.get("MUSIC_U") ?: throw IllegalStateException("缺少 MUSIC_U 凭据")
        val verifyJar = SessionCookieJar().apply { set("MUSIC_U", musicU) }
        val res = transport.request(session.endpoint, verifyJar, "user/account", method = "GET")
        val body = res.body
        val account = body.optJSONObject("account") ?: JSONObject()
        val profile = body.optJSONObject("profile") ?: JSONObject()
        val accountId = account.opt("id")?.toString()?.trim().orEmpty()
        val profileId = profile.opt("userId")?.toString()?.trim().orEmpty()
        if (
            body.optInt("code", -1) != 200 ||
            accountId.isEmpty() ||
            account.optBoolean("anonimousUser", false) ||
            account.optBoolean("anonymousUser", false) ||
            (profileId.isNotEmpty() && profileId != accountId)
        ) {
            throw IllegalStateException("网易云账号身份校验失败")
        }
        return ProxyAuthorizedResult(
            source = ProxyLoginSource.WY,
            accountId = accountId,
            cookie = "MUSIC_U=$musicU",
            nickname = profile.optString("nickname", "").trim().takeIf { it.isNotEmpty() },
            avatar = normalizeHttps(profile.optString("avatarUrl", "")),
        )
    }

    private suspend fun verifyQqIdentity(
        transport: PrivateProxyLoginTransport,
        session: ProxySourceSession,
        accountId: String,
        cookie: String,
    ): ProxyAuthorizedResult {
        val verifyJar = SessionCookieJar()
        for (seg in cookie.split(";")) {
            val at = seg.indexOf('=')
            if (at > 0) verifyJar.set(seg.substring(0, at).trim(), seg.substring(at + 1).trim())
        }
        val res = transport.request(
            endpoint = session.endpoint,
            jar = verifyJar,
            path = "qq/login/check_expired",
            method = "GET",
            credentialHeader = "X-Music-Credential",
        )
        val body = res.body
        val code = body.optInt("code", -1)
        val expired = when {
            code != 0 -> true
            body.opt("data") is Boolean -> body.optBoolean("data", true)
            body.optJSONObject("data")?.has("expired") == true ->
                body.optJSONObject("data")!!.optBoolean("expired", true)
            else -> true
        }
        if (expired) {
            throw IllegalStateException("QQ 音乐登录态校验未通过")
        }
        return ProxyAuthorizedResult(
            source = ProxyLoginSource.QQ,
            accountId = accountId,
            cookie = cookie,
        )
    }

    suspend fun startQr(transport: PrivateProxyLoginTransport, session: ProxySourceSession) {
        if (session.source == ProxyLoginSource.WY) {
            val keyRes = transport.request(session.endpoint, session.jar, "login/qr/key", method = "GET")
            session.jar.applySetCookies(keyRes.setCookies, keepEmpty = false)
            val unikey = keyRes.body.optJSONObject("data")?.optString("unikey", "").orEmpty().trim()
            if (keyRes.body.optInt("code", -1) != 200 || unikey.isEmpty() || unikey.length > 512) {
                throw IllegalStateException("获取网易云二维码 key 失败")
            }
            val createRes = transport.request(
                session.endpoint,
                session.jar,
                "login/qr/create",
                method = "GET",
                params = mapOf("key" to unikey, "qrimg" to "true"),
            )
            session.jar.applySetCookies(createRes.setCookies, keepEmpty = false)
            if (createRes.body.optInt("code", -1) != 200) {
                throw IllegalStateException("创建网易云登录二维码失败")
            }
            val data = createRes.body.optJSONObject("data") ?: JSONObject()
            session.upstreamKey = unikey
            session.qrImage = validateQrImage(data.optString("qrimg", ""))
            session.qrUrl = data.optString("qrurl", "").trim().takeIf { it.startsWith("https://") }
            session.state = ProxyLoginState.WAIT_SCAN
            return
        }

        val res = transport.request(session.endpoint, session.jar, "qq/login/qrcode/qq", method = "GET")
        val data = res.body.optJSONObject("data") ?: JSONObject()
        val identifier = data.optString("identifier", "").trim()
        if (res.body.optInt("code", -1) != 0 || identifier.isEmpty() || identifier.length > 512) {
            throw IllegalStateException("获取 QQ 音乐二维码失败")
        }
        session.upstreamKey = identifier
        session.qrImage = validateQrImage(data.optString("img", ""))
        session.qrUrl = null
        session.state = ProxyLoginState.WAIT_SCAN
    }

    suspend fun pollQr(transport: PrivateProxyLoginTransport, session: ProxySourceSession) {
        val key = session.upstreamKey ?: throw IllegalStateException("二维码会话 key 缺失")
        if (session.source == ProxyLoginSource.WY) {
            val res = transport.request(
                session.endpoint,
                session.jar,
                "login/qr/check",
                method = "GET",
                params = mapOf("key" to key),
            )
            val code = res.body.optInt("code", -1)
            if (code == 803) {
                mergeWyTerminalCookies(session.jar, res.body, res.setCookies)
                session.authorized = verifyWyIdentity(transport, session)
                session.upstreamKey = null
                session.qrImage = null
                session.qrUrl = null
                session.state = ProxyLoginState.AUTHORIZED
                return
            }
            session.jar.applySetCookies(res.setCookies, keepEmpty = false)
            session.jar.delete("MUSIC_U")
            when (code) {
                800 -> {
                    session.state = ProxyLoginState.EXPIRED
                    session.reason = "二维码已过期，请重新获取"
                }
                801 -> session.state = ProxyLoginState.WAIT_SCAN
                802 -> session.state = ProxyLoginState.WAIT_CONFIRM
                else -> {
                    session.state = ProxyLoginState.FAILED
                    session.reason = "扫码状态异常，请重试"
                }
            }
            return
        }

        val res = transport.request(
            session.endpoint,
            session.jar,
            "qq/login/qrcode/qq/status",
            method = "GET",
            params = mapOf("identifier" to key),
        )
        if (res.body.optInt("code", -1) != 0) {
            throw ProxyLoginTransportException("qq/login/qrcode/qq/status", "查询扫码状态失败")
        }
        val data = res.body.optJSONObject("data") ?: JSONObject()
        val event = data.optInt("event", -1)
        if (event == 0 && data.optBoolean("done", false)) {
            val credential = data.optJSONObject("credential") ?: throw IllegalStateException("缺少 QQ 授权凭据")
            val (accountId, cookie) = serializeQqCredential(credential)
            session.authorized = verifyQqIdentity(transport, session, accountId, cookie)
            session.upstreamKey = null
            session.qrImage = null
            session.qrUrl = null
            session.state = ProxyLoginState.AUTHORIZED
            return
        }
        when (event) {
            1 -> session.state = ProxyLoginState.WAIT_SCAN
            2 -> session.state = ProxyLoginState.WAIT_CONFIRM
            3 -> {
                session.state = ProxyLoginState.EXPIRED
                session.reason = "二维码已过期，请重新获取"
            }
            4 -> {
                session.state = ProxyLoginState.REJECTED
                session.reason = "已在手机端取消授权"
            }
            else -> {
                session.state = ProxyLoginState.FAILED
                session.reason = "未知扫码状态，请重新获取二维码"
            }
        }
    }

    suspend fun sendSms(transport: PrivateProxyLoginTransport, session: ProxySourceSession, phone: String) {
        if (!Regex("^1\\d{10}$").matches(phone)) {
            throw IllegalArgumentException("请输入有效的 11 位中国大陆手机号")
        }
        if (session.source == ProxyLoginSource.WY) {
            val res = transport.request(
                session.endpoint,
                session.jar,
                "captcha/sent",
                method = "POST",
                params = mapOf("phone" to phone, "ctcode" to "86"),
            )
            session.jar.applySetCookies(res.setCookies, keepEmpty = false)
            if (res.body.optInt("code", -1) == 200) {
                session.phone = phone
                session.cooldownUntil = System.currentTimeMillis() + 60_000L
                session.state = ProxyLoginState.SMS_SENT
                session.reason = null
            } else {
                session.state = ProxyLoginState.ACTION_REQUIRED
                session.reason = "网易云短信触发风控或发送受限，请改用扫码或网页登录"
            }
            return
        }

        val res = transport.request(
            session.endpoint,
            session.jar,
            "qq/login/phone/authcode",
            method = "POST",
            params = mapOf("phone" to phone, "country_code" to "86"),
        )
        val data = res.body.optJSONObject("data") ?: JSONObject()
        val event = data.optInt("event", -1)
        if (res.body.optInt("code", -1) == 0 && event == 0) {
            session.phone = phone
            session.cooldownUntil = System.currentTimeMillis() + 60_000L
            session.state = ProxyLoginState.SMS_SENT
            session.reason = null
        } else if (event == 1) {
            session.state = ProxyLoginState.ACTION_REQUIRED
            session.reason = "当前手机号需要官方额外滑块验证，请改用 QQ 扫码或网页登录"
        } else {
            session.state = if (event == 2) ProxyLoginState.ACTION_REQUIRED else ProxyLoginState.FAILED
            session.reason = if (event == 2) "验证码发送过于频繁，请稍后重试或改用扫码" else "获取验证码失败，请重试"
        }
    }

    suspend fun verifySms(transport: PrivateProxyLoginTransport, session: ProxySourceSession, code: String) {
        val phone = session.phone ?: throw IllegalStateException("请先发送短信验证码")
        if (!Regex("^\\d{4,8}$").matches(code)) throw IllegalArgumentException("请输入有效验证码")
        if (session.attempts >= 5) {
            session.state = ProxyLoginState.FAILED
            session.reason = "验证码尝试次数过多，请重新开始"
            throw IllegalStateException(session.reason)
        }
        val snap = session.jar.snapshot()
        session.attempts += 1
        try {
            if (session.source == ProxyLoginSource.WY) {
                val res = transport.request(
                    session.endpoint,
                    session.jar,
                    "login/cellphone",
                    method = "POST",
                    params = mapOf("phone" to phone, "countrycode" to "86", "captcha" to code),
                )
                if (res.body.optInt("code", -1) != 200) {
                    throw IllegalStateException(res.body.optString("message", "验证码错误或已失效"))
                }
                mergeWyTerminalCookies(session.jar, res.body, res.setCookies)
                session.authorized = verifyWyIdentity(transport, session)
                session.phone = null
                session.state = ProxyLoginState.AUTHORIZED
                session.reason = null
                return
            }

            val res = transport.request(
                session.endpoint,
                session.jar,
                "qq/login/phone/authorize",
                method = "POST",
                params = mapOf("phone" to phone, "auth_code" to code),
            )
            if (res.body.optInt("code", -1) != 0) {
                throw IllegalStateException("QQ 短信验证码错误或已失效")
            }
            val data = res.body.optJSONObject("data") ?: throw IllegalStateException("缺少 QQ 授权凭据")
            val (accountId, cookie) = serializeQqCredential(data)
            session.authorized = verifyQqIdentity(transport, session, accountId, cookie)
            session.phone = null
            session.state = ProxyLoginState.AUTHORIZED
            session.reason = null
        } catch (e: Exception) {
            session.jar.restore(snap)
            if (session.attempts >= 5) {
                session.phone = null
                session.state = ProxyLoginState.FAILED
                session.reason = "验证码尝试次数过多，请重新开始"
            } else {
                session.state = ProxyLoginState.SMS_SENT
                session.reason = e.message ?: "验证码校验失败，请重试"
            }
            throw e
        }
    }
}
