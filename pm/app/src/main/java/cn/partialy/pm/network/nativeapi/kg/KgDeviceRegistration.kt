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
    ): String = withContext(Dispatchers.IO) {
        device.dfid?.takeIf { KgDeviceContext.validDfid(it) }?.let { return@withContext it }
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
            readDfid(decoded)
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
