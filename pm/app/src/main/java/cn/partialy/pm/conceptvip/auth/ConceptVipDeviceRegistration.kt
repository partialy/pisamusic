package cn.partialy.pm.conceptvip.auth

import android.content.Context
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import cn.partialy.pm.network.nativeapi.kg.KgCredential
import cn.partialy.pm.network.nativeapi.kg.KgDeviceContext
import cn.partialy.pm.network.nativeapi.kg.KgDeviceRegistration
import cn.partialy.pm.network.nativeapi.kg.KgNativeLoginClient
import cn.partialy.pm.network.nativeapi.kg.KgProtocolCrypto
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/** V3 registration delegating to shared KgDeviceRegistration & KgProtocolCrypto. */
internal object DeviceRegistrationProtocol {
    fun validDfid(value: String?) = KgDeviceContext.validDfid(value)
    fun encrypt(plain: String, key: String): String = KgProtocolCrypto.playlistAesEncrypt(plain, key)
    fun decrypt(payload: ByteArray, key: String): JsonObject = KgProtocolCrypto.playlistAesDecrypt(payload, key)
    fun request(account: ConceptVipAccount, facts: JsonObject, now: Long, key: String): Request {
        check(account.dfid.isNullOrBlank()) { "设备已绑定" }
        val guid = account.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
        val mid = account.extraCookieFields["KUGOU_API_MID"] ?: account.mid ?: error("设备信息缺失")
        check(facts["uuid"]?.jsonPrimitive?.contentOrNull == guid)
        require(key.matches(Regex("[a-z0-9]{6}")))
        val body = encrypt(facts.toString(), key)
        val plain = buildJsonObject {
            put("aes", JsonPrimitive(key))
            put("uid", JsonPrimitive(account.userid))
            put("token", JsonPrimitive(account.token))
        }
        val p = KgProtocolCrypto.rsaEncryptPkcs1(KgProtocolProfile.KL, plain.toString())
        return KgNativeLoginClient.buildRegisterDeviceRequest(
            profile = KgProtocolProfile.KL,
            device = KgDeviceContext(guid = guid, mid = mid, dfid = account.dfid),
            now = now,
            credential = KgCredential(account.userid, account.token),
            encryptedFactsBase64 = body,
            pHex = p,
        )
    }
    fun readDfid(response: JsonObject): String = KgDeviceRegistration.readDfid(response)
}

internal class ConceptVipDeviceRegistration(context: Context) {
    private val registration = KgDeviceRegistration(context)
    suspend fun register(account: ConceptVipAccount): String = withContext(Dispatchers.IO) {
        account.dfid?.takeIf(DeviceRegistrationProtocol::validDfid)?.let { return@withContext it }
        try {
            val guid = account.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
            val mid = account.extraCookieFields["KUGOU_API_MID"] ?: account.mid ?: error("设备信息缺失")
            registration.register(
                profile = KgProtocolProfile.KL,
                device = KgDeviceContext(guid = guid, mid = mid, dfid = account.dfid),
                credential = KgCredential(account.userid, account.token),
            )
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error("设备注册未确认，请稍后手动重试") }
    }
}
