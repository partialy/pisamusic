package cn.partialy.pm.conceptvip.api

import cn.partialy.pm.network.nativeapi.kg.KgProtocolCrypto
import cn.partialy.pm.network.nativeapi.kg.KgProtocolProfile
import cn.partialy.pm.network.nativeapi.kg.KgProtocolSigner
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * 概念版（3116/11440 lite）加密与签名委托到公共 KgProtocolCrypto / KgProtocolSigner。
 */
internal object ConceptVipLiteCrypto {
    const val APPID = "3116"
    const val CLIENT_VERSION = "11440"
    const val ANDROID_SALT = "LnT6xpN3khm36zse0QzvmgTZ3waWdRSA"

    const val LITE_TOKEN_KEY = "c24f74ca2820225badc01946dba4fdf7"
    const val LITE_TOKEN_IV = "adc01946dba4fdf7"
    const val LITE_T1_KEY = KgProtocolProfile.LITE_T1_KEY
    const val LITE_T1_IV = KgProtocolProfile.LITE_T1_IV
    const val LITE_T2_KEY = KgProtocolProfile.LITE_T2_KEY
    const val LITE_T2_IV = KgProtocolProfile.LITE_T2_IV

    fun md5Bytes(value: String): ByteArray = KgProtocolCrypto.md5Bytes(value)
    fun md5Hex(value: String): String = KgProtocolCrypto.md5Hex(value)
    fun randomTempKey(length: Int = 16): String = KgProtocolCrypto.randomTempKey(length)
    fun signParamsKey(dateTimeMs: Long): String = KgProtocolSigner.signParamsKey(KgProtocolProfile.KL, dateTimeMs)
    fun aesEncryptWithRandomKey(plain: String, tempKey: String = randomTempKey()): Pair<String, String> =
        aesEncryptWithTempKey(plain, tempKey) to tempKey
    fun aesEncryptWithTempKey(plain: String, tempKey: String): String =
        KgProtocolCrypto.aesEncryptWithTempKey(plain, tempKey)
    fun aesEncryptFixed(plain: String, keyUtf8: String, ivUtf8: String): String =
        KgProtocolCrypto.aesEncryptFixed(plain, keyUtf8, ivUtf8)
    fun aesDecryptWithTempKey(hexCiphertext: String, tempKey: String): JsonElement? =
        KgProtocolCrypto.aesDecryptWithTempKey(hexCiphertext, tempKey)
    fun mergeSecuParams(data: JsonObject, tempKey: String): JsonObject =
        KgProtocolCrypto.mergeSecuParams(data, tempKey)
    fun rsaEncryptNoPadding(plain: String): String =
        KgProtocolCrypto.rsaEncryptNoPadding(KgProtocolProfile.KL, plain)
}
