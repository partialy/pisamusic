package cn.partialy.pm.network.nativeapi.kg

import java.security.MessageDigest

/** KG/KL 官方协议请求签名器。 */
internal object KgProtocolSigner {
    fun signAndroid(profile: KgProtocolProfile, params: Map<String, String>, body: ByteArray = byteArrayOf()): String {
        val canonical = params.filterKeys { it != "signature" }.toSortedMap().entries
            .joinToString("") { (k, v) -> "$k=$v" }
        val salt = profile.androidSalt.toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("MD5").apply {
            update(salt)
            update(canonical.toByteArray(Charsets.UTF_8))
            update(body)
            update(salt)
        }.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun signWeb(params: Map<String, String>, body: ByteArray = byteArrayOf()): String {
        val canonical = params.filterKeys { it != "signature" }.toSortedMap().entries
            .joinToString("") { (k, v) -> "$k=$v" }
        val salt = KgProtocolProfile.WEB_SALT.toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("MD5").apply {
            update(salt)
            update(canonical.toByteArray(Charsets.UTF_8))
            update(body)
            update(salt)
        }.digest().joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }

    fun signParamsKey(profile: KgProtocolProfile, dateTimeMs: Long): String =
        KgProtocolCrypto.md5Hex("${profile.appid}${profile.androidSalt}${profile.clientver}$dateTimeMs")
}
