package cn.partialy.pm.conceptvip.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 酷狗概念版（3116/11440 lite）加密与签名工具。
 * 与 V3 设备注册共用概念版 RSA 公钥，与方案 A（1005/20489）隔离。
 */
internal object ConceptVipLiteCrypto {
    const val APPID = "3116"
    const val CLIENT_VERSION = "11440"
    const val ANDROID_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"

    const val LITE_TOKEN_KEY = "c24f74ca2820225badc01946dba4fdf7"
    const val LITE_TOKEN_IV = "adc01946dba4fdf7"
    const val LITE_T1_KEY = "5e4ef500e9597fe004bd09a46d8add98"
    const val LITE_T1_IV = "04bd09a46d8add98"
    const val LITE_T2_KEY = "fd14b35e3f81af3817a20ae7adae7020"
    const val LITE_T2_IV = "17a20ae7adae7020"

    private const val PUBLIC_LITE_RSA_KEY_B64 =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDECi0Np2UR87scwrvTr72L6oO01rBbbBPriSDFPxr3Z5syug0O24QyQO8bg27+0+4kBzTBTBOZ/WWU0WryL1JSXRTXLgFVxtzIY41Pe7lPOgsfTCn5kZcvKhYKJesKnnJDNr5/abvTGf+rHG3YRwsCHcQ08/q6ifSioBszvb3QiwIDAQAB"

    private const val KEY_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun md5Bytes(value: String): ByteArray =
        MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))

    fun md5Hex(value: String): String =
        md5Bytes(value).joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun randomTempKey(length: Int = 16): String {
        val sb = StringBuilder(length)
        repeat(length) {
            sb.append(KEY_CHARS[secureRandom.nextInt(KEY_CHARS.length)])
        }
        return sb.toString()
    }

    fun signParamsKey(dateTimeMs: Long): String =
        md5Hex(APPID + ANDROID_SALT + CLIENT_VERSION + dateTimeMs)

    fun aesEncryptWithRandomKey(plain: String, tempKey: String = randomTempKey()): Pair<String, String> {
        val encrypted = aesEncryptWithTempKey(plain, tempKey)
        return encrypted to tempKey
    }

    fun aesEncryptWithTempKey(plain: String, tempKey: String): String {
        val keyHex = md5Hex(tempKey)
        val ivHex = keyHex.substring(keyHex.length - 16)
        return aesEncryptFixed(plain, keyHex, ivHex)
    }

    fun aesEncryptFixed(plain: String, keyUtf8: String, ivUtf8: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(keyUtf8.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(ivUtf8.toByteArray(Charsets.UTF_8)),
        )
        val out = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return out.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun aesDecryptWithTempKey(hexCiphertext: String, tempKey: String): JsonElement? {
        val clean = hexCiphertext.trim()
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        val keyHex = md5Hex(tempKey)
        val ivHex = keyHex.substring(keyHex.length - 16)
        val data = ByteArray(clean.length / 2) { i ->
            clean.substring(i * 2, i * 2 + 2).toInt(16).toByte()
        }
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(keyHex.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(ivHex.toByteArray(Charsets.UTF_8)),
        )
        val plain = String(cipher.doFinal(data), Charsets.UTF_8).trim()
        return runCatching { json.parseToJsonElement(plain) }.getOrNull()
    }

    fun mergeSecuParams(data: JsonObject, tempKey: String): JsonObject {
        val secuHex = data["secu_params"]?.let {
            (it as? kotlinx.serialization.json.JsonPrimitive)?.takeIf { p -> p.isString }?.content
        }?.takeIf { it.isNotBlank() } ?: return data
        val decrypted = runCatching { aesDecryptWithTempKey(secuHex, tempKey) }.getOrNull() ?: return data
        val merged = LinkedHashMap<String, JsonElement>(data.size + 6)
        merged.putAll(data)
        if (decrypted is JsonObject) {
            merged.putAll(decrypted)
        } else if (decrypted is kotlinx.serialization.json.JsonPrimitive && decrypted.isString && decrypted.content.isNotBlank()) {
            merged["token"] = decrypted
        }
        return JsonObject(merged)
    }

    fun rsaEncryptNoPadding(plain: String): String {
        val keyBytes = Base64.getDecoder().decode(PUBLIC_LITE_RSA_KEY_B64)
        val publicKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val input = plain.toByteArray(Charsets.UTF_8)
        require(input.size <= 128) { "RSA 明文超长" }
        val padded = ByteArray(128)
        System.arraycopy(input, 0, padded, 0, input.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey)
        return cipher.doFinal(padded).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}
