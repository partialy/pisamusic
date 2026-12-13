package cn.partialy.pm.network.nativeapi.kg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * KG（1005/20489）与 KL（3116/11440）公共密码学原语。
 */
internal object KgProtocolCrypto {
    private const val KEY_CHARS = "0123456789abcdefghijklmnopqrstuvwxyz"
    private val secureRandom = SecureRandom()
    private val json = Json { ignoreUnknownKeys = true }

    fun md5Bytes(value: String): ByteArray =
        MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8))

    fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun md5Hex(value: String): String = md5Bytes(value).toHex()

    fun randomTempKey(length: Int = 16, alphabet: String = KEY_CHARS): String {
        val sb = StringBuilder(length)
        repeat(length) { sb.append(alphabet[secureRandom.nextInt(alphabet.length)]) }
        return sb.toString()
    }

    fun aesEncryptFixed(plain: String, keyUtf8: String, ivUtf8: String): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(
            Cipher.ENCRYPT_MODE,
            SecretKeySpec(keyUtf8.toByteArray(Charsets.UTF_8), "AES"),
            IvParameterSpec(ivUtf8.toByteArray(Charsets.UTF_8)),
        )
        return cipher.doFinal(plain.toByteArray(Charsets.UTF_8)).toHex()
    }

    fun aesEncryptWithTempKey(plain: String, tempKey: String): String {
        val keyHex = md5Hex(tempKey)
        val ivHex = keyHex.substring(keyHex.length - 16)
        return aesEncryptFixed(plain, keyHex, ivHex)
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
            IvParameterSpec(ivUtf8Bytes(ivHex)),
        )
        val plain = String(cipher.doFinal(data), Charsets.UTF_8).trim()
        return runCatching { json.parseToJsonElement(plain) }.getOrNull()
    }

    private fun ivUtf8Bytes(iv: String) = iv.toByteArray(Charsets.UTF_8)

    fun mergeSecuParams(data: JsonObject, tempKey: String): JsonObject {
        val secuHex = data["secu_params"]?.let {
            (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content
        }?.takeIf { it.isNotBlank() } ?: return data
        val decrypted = runCatching { aesDecryptWithTempKey(secuHex, tempKey) }.getOrNull() ?: return data
        val merged = LinkedHashMap<String, JsonElement>(data.size + 6)
        merged.putAll(data)
        if (decrypted is JsonObject) {
            merged.putAll(decrypted)
        } else if (decrypted is JsonPrimitive && decrypted.isString && decrypted.content.isNotBlank()) {
            merged["token"] = decrypted
        }
        return JsonObject(merged)
    }

    private fun publicKey(b64: String) = KeyFactory.getInstance("RSA")
        .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(b64)))

    /** 短信登录 / Token 续票 pk 字段使用：RSA/ECB/NoPadding（128 字节右补零）。 */
    fun rsaEncryptNoPadding(profile: KgProtocolProfile, plain: String): String {
        val input = plain.toByteArray(Charsets.UTF_8)
        require(input.size <= 128) { "RSA 明文超长" }
        val padded = ByteArray(128)
        System.arraycopy(input, 0, padded, 0, input.size)
        val cipher = Cipher.getInstance("RSA/ECB/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey(profile.rsaPublicKeyB64))
        return cipher.doFinal(padded).toHex()
    }

    /** V3 设备注册 p 字段与云盘使用：RSA/ECB/PKCS1Padding。 */
    fun rsaEncryptPkcs1(profile: KgProtocolProfile, plain: String): String {
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, publicKey(profile.rsaPublicKeyB64))
        return cipher.doFinal(plain.toByteArray(Charsets.UTF_8)).toHex()
    }

    private fun playlistAesCipher(mode: Int, key: String): Cipher {
        val hash = md5Hex(key)
        return Cipher.getInstance("AES/CBC/PKCS5Padding").apply {
            init(
                mode,
                SecretKeySpec(hash.take(16).toByteArray(Charsets.UTF_8), "AES"),
                IvParameterSpec(hash.takeLast(16).toByteArray(Charsets.UTF_8)),
            )
        }
    }

    fun playlistAesEncrypt(plain: String, key: String): String =
        Base64.getEncoder().encodeToString(
            playlistAesCipher(Cipher.ENCRYPT_MODE, key).doFinal(plain.toByteArray(Charsets.UTF_8)),
        )

    fun playlistAesDecrypt(payload: ByteArray, key: String): JsonObject =
        Json.parseToJsonElement(
            playlistAesCipher(Cipher.DECRYPT_MODE, key).doFinal(payload).toString(Charsets.UTF_8),
        ) as JsonObject
}
