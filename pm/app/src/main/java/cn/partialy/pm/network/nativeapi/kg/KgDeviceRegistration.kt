package cn.partialy.pm.network.nativeapi.kg

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 酷狗官方 V3 设备注册（支持 KG / KL），仅上报非敏感系统硬件信息，不伪造 IMEI/MAC/传感器。
 */
internal class KgDeviceRegistration(
    context: Context,
    private val api: KgNativeApi = KgNativeLoginClient(),
    private val keyProvider: () -> String = { KgProtocolCrypto.randomTempKey(6, "abcdefghijklmnopqrstuvwxyz0123456789") },
) {
    private val appContext = context.applicationContext
    private val bindings = KgAccountDeviceStore(appContext)

    private fun collectFacts(guid: String): JsonObject = buildJsonObject {
        put("uuid", guid)
        put("brand", Build.BRAND)
        put("manufacturer", Build.MANUFACTURER)
        put("device", Build.DEVICE)
        val memory = ActivityManager.MemoryInfo()
        (appContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
        if (memory.availMem > 0) put("availableRamSize", memory.availMem)
    }

    suspend fun register(
        profile: KgProtocolProfile,
        device: KgDeviceContext,
        credential: KgCredential,
    ): String = registerBinding(profile, device, credential).dfid!!

    suspend fun registerBinding(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential): KgDeviceContext =
        withContext(Dispatchers.IO) {
            // Seed both legacy KL stores before deciding whether another registration is needed.
            if (profile.isLite && bindings.find(profile, credential.userid) == null) {
                cn.partialy.pm.conceptvip.account.ConceptVipAccountStore(appContext, false).read()
                cn.partialy.pm.conceptvip.account.ConceptVipAccountStore(appContext, true).read()
            }
            if (!profile.isLite && bindings.find(profile, credential.userid) == null) {
                val old = cn.partialy.pm.network.cookie.MusicCookieManager(appContext)
                    .getCookie(cn.partialy.pm.network.cookie.MusicCookieManager.SOURCE_KG).cookie
                    .split(';').mapNotNull { part ->
                        val i = part.indexOf('='); if (i <= 0) null else part.substring(0,i).trim() to part.substring(i+1).trim()
                    }.toMap()
                val guid = old["KUGOU_API_GUID"] ?: old["uuid"]
                val mid = old["KUGOU_API_MID"] ?: old["mid"] ?: old["kg_mid"]
                val dfid = old["dfid"] ?: old["kg_dfid"]
                if (old["userid"] == credential.userid && old["KUGOU_API_PLATFORM"] != "lite" &&
                    !guid.isNullOrBlank() && !mid.isNullOrBlank() && KgDeviceContext.validDfid(dfid)) {
                    bindings.adopt(profile, credential.userid, KgDeviceContext(guid, mid, dfid))
                }
            }
            bindings.resolve(profile, credential.userid, device) { actual ->
                registerUnbound(profile, actual, credential)
            }
        }

    private fun cookieFields(profile: KgProtocolProfile, raw: String): MutableMap<String,String> {
        require(raw.none { it == '\r' || it == '\n' })
        val fields = raw.split(';').mapNotNull { part ->
            val i = part.indexOf('='); if (i <= 0) null else part.substring(0,i).trim() to part.substring(i+1).trim()
        }.toMap().toMutableMap()
        val uid = fields["userid"].orEmpty()
        val token = fields["token"].orEmpty()
        require(uid.matches(Regex("[1-9][0-9]{0,29}")) && KgDeviceContext.validToken(token))
        require((fields["KUGOU_API_PLATFORM"] == "lite") == profile.isLite) { "Music account source mismatch" }
        return fields
    }

    fun boundCookie(profile: KgProtocolProfile, raw: String): String? {
        val fields = cookieFields(profile, raw)
        val bound = bindings.find(profile, fields.getValue("userid")) ?: return null
        return formatCookie(fields, bound)
    }

    suspend fun bindCookie(profile: KgProtocolProfile, raw: String): String {
        val fields = cookieFields(profile, raw)
        val uid = fields.getValue("userid")
        val token = fields.getValue("token")
        val guid = fields["KUGOU_API_GUID"] ?: fields["uuid"]
        val mid = fields["KUGOU_API_MID"] ?: fields["mid"] ?: fields["kg_mid"]
        val device = if (!guid.isNullOrBlank() && !mid.isNullOrBlank())
            KgDeviceContext(guid, mid, fields["dfid"] ?: fields["kg_dfid"])
        else KgDeviceContext.fromGuid()
        val bound = registerBinding(profile, device, KgCredential(uid, token))
        return formatCookie(fields, bound)
    }

    private fun formatCookie(fields: MutableMap<String,String>, bound: KgDeviceContext): String {
        listOf("dfid", "mid", "uuid", "kg_dfid", "kg_mid", "KUGOU_API_GUID", "KUGOU_API_MID").forEach { fields.remove(it) }
        fields["dfid"] = bound.dfid!!
        fields["KUGOU_API_GUID"] = bound.guid
        fields["KUGOU_API_MID"] = bound.mid
        return fields.entries.joinToString("; ") { (k,v) -> "$k=$v" }
    }

    private suspend fun registerUnbound(profile: KgProtocolProfile, device: KgDeviceContext, credential: KgCredential): String {
        try {
            val key = keyProvider()
            require(key.matches(Regex("[a-z0-9]{6}")))
            val facts = collectFacts(device.guid)
            val encryptedBody = KgProtocolCrypto.playlistAesEncrypt(facts.toString(), key)
            val pPlain = buildJsonObject {
                put("aes", key)
                put("uid", credential.userid)
                put("token", credential.token)
            }.toString()
            val pHex = KgProtocolCrypto.rsaEncryptPkcs1(profile, pPlain)
            val responseBytes = api.registerDevice(profile, device, credential, encryptedBody, pHex)
            val decoded = KgProtocolCrypto.playlistAesDecrypt(responseBytes, key)
            return readDfid(decoded)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error("设备注册未确认，请稍后重试")
        }
    }

    companion object {
        fun readDfid(response: JsonObject): String {
            check(response["status"]?.jsonPrimitive?.contentOrNull == "1")
            check(
                response["error_code"] == null ||
                    response["error_code"] == JsonNull ||
                    response["error_code"]?.jsonPrimitive?.contentOrNull == "0",
            )
            return response["data"]?.jsonObject?.get("dfid")?.jsonPrimitive?.contentOrNull
                ?.takeIf { KgDeviceContext.validDfid(it) }
                ?: error("设备注册未确认")
        }
    }
}
