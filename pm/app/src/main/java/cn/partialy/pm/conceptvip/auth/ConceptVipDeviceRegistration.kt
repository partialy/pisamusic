package cn.partialy.pm.conceptvip.auth

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import cn.partialy.pm.conceptvip.account.ConceptVipAccount
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** V3 registration using only observed, non-sensitive device data. No IMEI/MAC/sensor fabrication. */
internal object DeviceRegistrationProtocol {
    private const val PUBLIC_KEY = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"
    private fun hex(value: ByteArray) = value.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun md5(value: String) = hex(MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)))
    fun validDfid(value: String?) = value != null && value.matches(Regex("[a-zA-Z0-9_-]{8,64}")) && value !in setOf("undefined", "null")
    private fun aes(mode: Int, key: String): Cipher {
        val hash = md5(key)
        return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(mode, SecretKeySpec(hash.take(16).toByteArray(Charsets.UTF_8), "AES"), IvParameterSpec(hash.takeLast(16).toByteArray(Charsets.UTF_8)))
        }
    }
    fun encrypt(plain: String, key: String): String = Base64.getEncoder().encodeToString(aes(Cipher.ENCRYPT_MODE, key).doFinal(plain.toByteArray(Charsets.UTF_8)))
    fun decrypt(payload: ByteArray, key: String): JsonObject =
        Json.parseToJsonElement(aes(Cipher.DECRYPT_MODE, key).doFinal(payload).toString(Charsets.UTF_8)).jsonObject
    fun request(account: ConceptVipAccount, facts: JsonObject, now: Long, key: String): Request {
        check(account.dfid.isNullOrBlank()) { "设备已绑定" }
        val guid = account.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
        val mid = account.extraCookieFields["KUGOU_API_MID"] ?: account.mid ?: error("设备信息缺失")
        check(facts["uuid"]?.jsonPrimitive?.contentOrNull == guid)
        require(key.matches(Regex("[a-z0-9]{6}")))
        val body = encrypt(facts.toString(), key)
        val rsa = Cipher.getInstance("RSA/ECB/PKCS1Padding").apply {
            init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(PUBLIC_KEY))))
        }
        val plain = buildJsonObject { put("aes", key); put("uid", account.userid); put("token", account.token) }
        val p = hex(rsa.doFinal(plain.toString().toByteArray(Charsets.UTF_8)))
        val time = (now / 1000).toString()
        val params = linkedMapOf("dfid" to "-", "mid" to mid, "uuid" to "-", "appid" to "3116", "clientver" to "11440",
            "clienttime" to time, "userid" to account.userid, "token" to account.token, "part" to "1", "platid" to "1", "p" to p)
        val salt = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"
        val canonical = params.toSortedMap().entries.joinToString("") { (k,v) -> "$k=$v" }
        params["signature"] = md5(salt + canonical + body + salt)
        val url = "https://userservice.kugou.com/risk/v3/r_register_dev".toHttpUrl().newBuilder().apply {
            params.forEach { (k,v) -> addQueryParameter(k,v) }
        }.build()
        return Request.Builder().url(url).post(body.toRequestBody("application/octet-stream".toMediaType()))
            .header("dfid","-").header("mid",mid).header("clienttime",time).header("Cache-Control","no-store").build()
    }
    fun readDfid(response: JsonObject): String {
        check(response["status"]?.jsonPrimitive?.contentOrNull == "1")
        check(response["error_code"] == null || response["error_code"] == JsonNull || response["error_code"]?.jsonPrimitive?.contentOrNull == "0")
        return response["data"]?.jsonObject?.get("dfid")?.jsonPrimitive?.contentOrNull?.takeIf(::validDfid)
            ?: error("设备注册未确认")
    }
}
internal class ConceptVipDeviceRegistration(context: Context) {
    private val app = context.applicationContext
    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false)
        .retryOnConnectionFailure(false).callTimeout(15, TimeUnit.SECONDS).build()
    private fun facts(guid: String): JsonObject = buildJsonObject {
        put("uuid",guid)
        put("brand",Build.BRAND)
        put("manufacturer",Build.MANUFACTURER)
        put("device",Build.DEVICE)
        val memory = ActivityManager.MemoryInfo()
        (app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager)?.getMemoryInfo(memory)
        if (memory.availMem > 0) put("availableRamSize",memory.availMem)
    }
    suspend fun register(account: ConceptVipAccount): String = withContext(Dispatchers.IO) {
        account.dfid?.takeIf(DeviceRegistrationProtocol::validDfid)?.let { return@withContext it }
        try {
            val guid = account.extraCookieFields["KUGOU_API_GUID"] ?: error("设备信息缺失")
            val rng = SecureRandom()
            val alphabet = "abcdefghijklmnopqrstuvwxyz0123456789"
            val key = (1..6).map { alphabet[rng.nextInt(alphabet.length)] }.joinToString("")
            val request = DeviceRegistrationProtocol.request(account, facts(guid), System.currentTimeMillis(), key)
            suspendCancellableCoroutine { continuation ->
                val call = client.newCall(request)
                continuation.invokeOnCancellation { call.cancel() }
                call.enqueue(object : Callback {
                    override fun onFailure(call: Call, e: IOException) {
                        if (continuation.isActive) continuation.resumeWithException(IllegalStateException("设备注册未确认"))
                    }
                    override fun onResponse(call: Call, response: Response) {
                        try {
                            val dfid = response.use {
                                check(it.isSuccessful)
                                val source = requireNotNull(it.body).source()
                                check(!source.request(512L * 1024L + 1))
                                DeviceRegistrationProtocol.readDfid(DeviceRegistrationProtocol.decrypt(source.readByteArray(),key))
                            }
                            if (continuation.isActive) continuation.resume(dfid)
                        } catch (_: Exception) {
                            if (continuation.isActive) continuation.resumeWithException(IllegalStateException("设备注册未确认"))
                        }
                    }
                })
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error("设备注册未确认，请稍后手动重试") }
    }
}
