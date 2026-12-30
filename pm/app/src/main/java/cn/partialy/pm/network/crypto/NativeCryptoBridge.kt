package cn.partialy.pm.network.crypto

/**
 * 系统接口 V2 与网关签名引擎抽象，便于纯 JVM 单元测试注入替身。
 */
internal interface SystemCryptoEngine {
    fun randomHex(byteCount: Int): String
    fun sha256Hex(input: ByteArray): String
    fun signRequest(
        method: String,
        encodedPath: String,
        sortedEncodedQuery: String,
        bodyHashHex: String,
        ts: Long,
        nonce: String,
        randomHex: String,
    ): String

    fun encryptRequest(
        randomHex: String,
        method: String,
        encodedPath: String,
        ts: Long,
        nonce: String,
        plainUtf8: ByteArray,
    ): String

    fun decryptResponse(
        randomHex: String,
        encDataB64Url: String,
    ): ByteArray

    fun sha256Base64(input: ByteArray): String

    fun signGateway(
        method: String,
        encodedPath: String,
        canonicalQuery: String,
        bodySha256B64: String,
        timestamp: String,
        nonce: String,
        asValue: String,
        secret: String,
    ): String
}

/**
 * Kotlin → Native(.so) 极简桥接层，不含任何密钥或加密算法实现。
 * 所有 native 方法由 libpm_crypto.so 的 JNI_OnLoad 动态注册。
 */
internal object NativeCryptoBridge : SystemCryptoEngine {
    init {
        System.loadLibrary("pm_crypto")
    }

    private external fun nativeRandomHex(byteCount: Int): String
    private external fun nativeSha256Hex(input: ByteArray): String
    private external fun nativeSignRequest(
        method: String,
        encodedPath: String,
        sortedEncodedQuery: String,
        bodyHashHex: String,
        ts: Long,
        nonce: String,
        randomHex: String,
    ): String

    private external fun nativeEncryptRequest(
        randomHex: String,
        method: String,
        encodedPath: String,
        ts: Long,
        nonce: String,
        plainUtf8: ByteArray,
    ): String

    private external fun nativeDecryptResponse(
        randomHex: String,
        encDataB64Url: String,
    ): ByteArray

    private external fun nativeSha256Base64(input: ByteArray): String

    private external fun nativeSignGateway(
        method: String,
        encodedPath: String,
        canonicalQuery: String,
        bodySha256B64: String,
        timestamp: String,
        nonce: String,
        asValue: String,
        secret: String,
    ): String

    override fun randomHex(byteCount: Int): String = nativeRandomHex(byteCount)

    override fun sha256Hex(input: ByteArray): String = nativeSha256Hex(input)

    override fun signRequest(
        method: String,
        encodedPath: String,
        sortedEncodedQuery: String,
        bodyHashHex: String,
        ts: Long,
        nonce: String,
        randomHex: String,
    ): String = nativeSignRequest(
        method,
        encodedPath,
        sortedEncodedQuery,
        bodyHashHex,
        ts,
        nonce,
        randomHex,
    )

    override fun encryptRequest(
        randomHex: String,
        method: String,
        encodedPath: String,
        ts: Long,
        nonce: String,
        plainUtf8: ByteArray,
    ): String = nativeEncryptRequest(
        randomHex,
        method,
        encodedPath,
        ts,
        nonce,
        plainUtf8,
    )

    override fun decryptResponse(
        randomHex: String,
        encDataB64Url: String,
    ): ByteArray = nativeDecryptResponse(randomHex, encDataB64Url)

    override fun sha256Base64(input: ByteArray): String = nativeSha256Base64(input)

    override fun signGateway(
        method: String,
        encodedPath: String,
        canonicalQuery: String,
        bodySha256B64: String,
        timestamp: String,
        nonce: String,
        asValue: String,
        secret: String,
    ): String = nativeSignGateway(
        method,
        encodedPath,
        canonicalQuery,
        bodySha256B64,
        timestamp,
        nonce,
        asValue,
        secret,
    )
}
