package cn.partialy.pm.network.nativeapi

import java.math.BigInteger
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.InflaterInputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/** KG/WY wire protocol primitives. Account credentials are never constants. */
internal object NativeMusicCrypto {
    const val KG_APP_ID = 1005
    const val KG_VERSION = 20489
    private const val KG_SALT = "OIlwieks28dk2k092lksi2UIkp"
    private const val KG_RSA = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDIAG7QOELSYoIJvTFJhMpe1s/gbjDJX51HBNnEl5HXqTW6lQ7LC8jr9fWZTwusknp+sVGzwd40MwP6U5yDE27M/X1+UR4tvOGOqp94TJtQ1EPnWGWXngpeIW5GxoQGao1rmYWAu6oi1z9XkChrsUdC6DJE5E221wf/4WLFxwAtRQIDAQAB"
    private const val WY_RSA = "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDgtQn2JZ34ZC28NWYpAUd98iZ37BUrX/aKzmFbt7clFSs6sXqHauqKWqdtLkF2KexO40H1YTX8z2lSgBBOAxLsvaklV8k4cBFK9snQXE9/DDaFt6Rr7iVZMldczhC0JNgTz+SHXT6CBHuX3e9SdB1Ua44oncaTWz7OBGLbCiK45wIDAQAB"
    private val rng = SecureRandom()
    fun randomText(n: Int, alphabet: String = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789") =
        buildString { repeat(n) { append(alphabet[rng.nextInt(alphabet.length)]) } }
    fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
    fun md5(value: String) = MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)).hex()
    fun mid(guid: String) = BigInteger(md5(guid), 16).toString()
    fun kgSign(params: Map<String, String>, body: ByteArray = byteArrayOf()): String {
        val canonical = params.filterKeys { it != "signature" }.toSortedMap().entries.joinToString("") { it.key + "=" + it.value }
        return MessageDigest.getInstance("MD5").apply {
            update((KG_SALT + canonical).toByteArray(Charsets.UTF_8)); update(body); update(KG_SALT.toByteArray())
        }.digest().hex()
    }
    fun kgParamsKey(data: String) = md5("$KG_APP_ID$KG_SALT$KG_VERSION$data")
    fun kgCloudKey(hash: String) = md5("musicclound" + hash.lowercase(java.util.Locale.ROOT) + "20026ebd1ac3134c880bda6a2194537843caa0162e2e7")
    private fun aes(data: ByteArray, key: String, iv: String?, encrypt: Boolean): ByteArray {
        val cipher = Cipher.getInstance(if (iv == null) "AES/ECB/PKCS5Padding" else "AES/CBC/PKCS5Padding")
        val secret = SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES")
        val mode = if (encrypt) Cipher.ENCRYPT_MODE else Cipher.DECRYPT_MODE
        if (iv == null) cipher.init(mode, secret) else cipher.init(mode, secret, IvParameterSpec(iv.toByteArray(Charsets.UTF_8)))
        return cipher.doFinal(data)
    }
    private fun rsa(data: ByteArray, key: String, padding: String): ByteArray =
        Cipher.getInstance("RSA/ECB/$padding").run {
            init(Cipher.ENCRYPT_MODE, KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(key))))
            doFinal(data)
        }
    fun kgCloudEncrypt(json: String, key: String): ByteArray {
        val d = md5(key)
        return aes(json.toByteArray(Charsets.UTF_8), d.take(16), d.drop(16), true)
    }
    fun kgCloudDecrypt(bytes: ByteArray, key: String): String {
        val d = md5(key)
        return aes(bytes, d.take(16), d.drop(16), false).toString(Charsets.UTF_8)
    }
    fun kgCloudRsa(json: String) = rsa(json.toByteArray(Charsets.UTF_8), KG_RSA, "PKCS1Padding").hex().uppercase(java.util.Locale.ROOT)
    fun wyEapi(uri: String, json: String): Map<String, String> {
        val digest = md5("nobody" + uri + "use" + json + "md5forencrypt")
        val plain = "$uri-36cd479b6b5-$json-36cd479b6b5-$digest"
        return mapOf("params" to aes(plain.toByteArray(Charsets.UTF_8), "e82ckenh8dichen8", null, true).hex().uppercase(java.util.Locale.ROOT))
    }
    fun wyWeapi(json: String, key: String = randomText(16)): Map<String, String> {
        require(key.length == 16)
        val iv = "0102030405060708"
        val first = Base64.getEncoder().encodeToString(aes(json.toByteArray(Charsets.UTF_8), "0CoJUm6Qyw8W8jud", iv, true))
        val block = ByteArray(128)
        key.reversed().toByteArray(Charsets.UTF_8).copyInto(block, 112)
        return mapOf("params" to Base64.getEncoder().encodeToString(aes(first.toByteArray(), key, iv, true)),
            "encSecKey" to rsa(block, WY_RSA, "NoPadding").hex())
    }
    fun decodeKrc(content: String): String {
        val bytes = Base64.getDecoder().decode(content)
        require(bytes.size in 5..4*1024*1024 && bytes.copyOfRange(0, 4).toString(Charsets.US_ASCII) == "krc1")
        val key = intArrayOf(64,71,97,119,94,50,116,71,81,54,49,45,206,210,110,105)
        val data = bytes.copyOfRange(4, bytes.size)
        data.indices.forEach { i -> data[i] = (data[i].toInt() xor key[i % 16]).toByte() }
        return InflaterInputStream(data.inputStream()).use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(8192)
            while (true) {
                val n = input.read(buf); if (n < 0) break
                require(out.size() + n <= 4*1024*1024)
                out.write(buf, 0, n)
            }
            out.toString("UTF-8")
        }
    }
}
