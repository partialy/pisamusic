package cn.partialy.pm.conceptvip.api

import cn.partialy.pm.network.nativeapi.auth.NativeAuthTransport
import cn.partialy.pm.network.nativeapi.kg.KgAuthEndpoint
import cn.partialy.pm.network.nativeapi.kg.KgCredential
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import cn.partialy.pm.network.nativeapi.kg.KgNativeLoginClient
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import kotlinx.serialization.json.JsonObject
import okhttp3.Request

internal data class DirectDevice(val guid: String, val mid: String, val dfid: String? = null, val dev: String? = null) {
    fun toContext() = KgDeviceContext(guid = guid, mid = mid, dfid = dfid, dev = dev)
}

internal data class DirectCredential(val userid: String, val token: String) {
    override fun toString() = "DirectCredential(redacted)"
    fun toKg() = KgCredential(userid, token)
}

internal data class DirectPostResult(val body: JsonObject, val ssaCode: String? = null) {
    override fun toString() = "DirectPostResult(ssaCode=${ssaCode != null})"
}

internal enum class ConceptEndpoint(val origin: String, val path: String, val web: Boolean) {
    QR_KEY("https://login-user.kugou.com", "/v2/qrcode", true),
    QR_POLL("https://login-user.kugou.com", "/v2/get_userinfo_qrcode", true),
    UNION_VIP("https://kugouvip.kugou.com", "/v1/get_union_vip", false),
    HISTORY("https://gateway.kugou.com", "/youth/v1/activity/get_month_vip_record", false),
    SMS_SEND("https://gateway.kugou.com", "/v7/send_mobile_code", false),
    SMS_LOGIN("https://loginserviceretry.kugou.com", "/v7/login_by_verifycode", false),
    TOKEN_REFRESH("https://gateway.kugou.com", "/v5/login_by_token", false);

    fun toKg(): KgAuthEndpoint = when (this) {
        QR_KEY -> KgAuthEndpoint.QR_KEY
        QR_POLL -> KgAuthEndpoint.QR_POLL
        UNION_VIP -> KgAuthEndpoint.UNION_VIP
        HISTORY -> KgAuthEndpoint.HISTORY
        SMS_SEND -> KgAuthEndpoint.SMS_SEND
        SMS_LOGIN -> KgAuthEndpoint.SMS_LOGIN
        TOKEN_REFRESH -> KgAuthEndpoint.TOKEN_REFRESH
    }
}

internal object ConceptVipProtocol {
    fun deviceFromGuid(guid: String): DirectDevice {
        val ctx = KgDeviceContext.fromGuid(guid)
        return DirectDevice(ctx.guid, ctx.mid, ctx.dfid, ctx.dev)
    }

    fun request(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        now: Long,
        qrKey: String? = null,
        credential: DirectCredential? = null,
    ): Request = KgNativeLoginClient.buildGetRequest(
        profile = KgProtocolProfile.KL,
        endpoint = endpoint.toKg(),
        device = device.toContext(),
        now = now,
        qrKey = qrKey,
        credential = credential?.toKg(),
    )

    fun postRequest(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        now: Long,
        jsonBody: String,
        credential: DirectCredential? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): Request = KgNativeLoginClient.buildPostRequest(
        profile = KgProtocolProfile.KL,
        endpoint = endpoint.toKg(),
        device = device.toContext(),
        now = now,
        jsonBody = jsonBody,
        credential = credential?.toKg(),
        extraHeaders = extraHeaders,
    )
}

internal interface ConceptVipAccountApi {
    suspend fun get(endpoint: ConceptEndpoint, device: DirectDevice, qrKey: String? = null, credential: DirectCredential? = null): JsonObject
    suspend fun post(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        jsonBody: String,
        credential: DirectCredential? = null,
        extraHeaders: Map<String, String> = emptyMap(),
    ): DirectPostResult = error("POST 未实现")
}

internal class ConceptVipDirectClient(
    private val clock: () -> Long = System::currentTimeMillis,
    private val transport: NativeAuthTransport = NativeAuthTransport(),
) : ConceptVipAccountApi {
    private val delegate = KgNativeLoginClient(transport, clock)

    override suspend fun get(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        qrKey: String?,
        credential: DirectCredential?,
    ): JsonObject = delegate.get(
        profile = KgProtocolProfile.KL,
        endpoint = endpoint.toKg(),
        device = device.toContext(),
        qrKey = qrKey,
        credential = credential?.toKg(),
    )

    override suspend fun post(
        endpoint: ConceptEndpoint,
        device: DirectDevice,
        jsonBody: String,
        credential: DirectCredential?,
        extraHeaders: Map<String, String>,
    ): DirectPostResult {
        val reply = delegate.post(
            profile = KgProtocolProfile.KL,
            endpoint = endpoint.toKg(),
            device = device.toContext(),
            jsonBody = jsonBody,
            credential = credential?.toKg(),
            extraHeaders = extraHeaders,
        )
        return DirectPostResult(reply.body, reply.ssaCode)
    }
}
