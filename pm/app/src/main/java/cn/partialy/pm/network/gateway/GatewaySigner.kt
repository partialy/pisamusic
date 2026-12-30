package cn.partialy.pm.network.gateway

import cn.partialy.pm.network.crypto.NativeCryptoBridge
import cn.partialy.pm.network.crypto.SystemCryptoEngine
import java.nio.charset.StandardCharsets
import okhttp3.HttpUrl
import okhttp3.RequestBody
import okio.Buffer

/**
 * 第三方网关签名参数规范化与原生桥接：
 * 所有 SHA-256 与 HMAC-SHA256 计算及默认兜底密钥均已下沉至 libpm_crypto.so。
 */
internal object GatewaySigner {
    private val reservedQueryKeys = setOf("s", "t", "n", "enc")

    internal var cryptoEngineProvider: () -> SystemCryptoEngine = { NativeCryptoBridge }

    fun buildSignature(
        method: String,
        url: HttpUrl,
        bodyBytes: ByteArray,
        timestamp: String,
        nonce: String,
        asValue: String,
        secret: String,
    ): String = buildSignatureWithBodyHash(
        method = method,
        url = url,
        bodySha256Base64 = sha256Base64(bodyBytes),
        timestamp = timestamp,
        nonce = nonce,
        asValue = asValue,
        secret = secret,
    )

    fun buildSignatureWithBodyHash(
        method: String,
        url: HttpUrl,
        bodySha256Base64: String,
        timestamp: String,
        nonce: String,
        asValue: String,
        secret: String,
    ): String = cryptoEngineProvider().signGateway(
        method = method.uppercase(),
        encodedPath = url.encodedPath,
        canonicalQuery = canonicalQuery(url),
        bodySha256B64 = bodySha256Base64,
        timestamp = timestamp,
        nonce = nonce,
        asValue = asValue,
        secret = secret,
    )

    fun buildCanonicalString(
        method: String,
        url: HttpUrl,
        bodyBytes: ByteArray,
        timestamp: String,
        nonce: String,
        asValue: String,
    ): String = listOf(
        "v2",
        method.uppercase(),
        url.encodedPath,
        canonicalQuery(url),
        sha256Base64(bodyBytes),
        timestamp,
        nonce,
        asValue,
    ).joinToString("\n")

    fun sha256Base64(body: RequestBody): String {
        val length = body.contentLength()
        if (length == 0L) return ""
        val buffer = Buffer()
        body.writeTo(buffer)
        return sha256Base64(buffer.readByteArray())
    }

    fun canonicalQuery(url: HttpUrl): String {
        if (url.querySize == 0) return ""
        val groups = sortedMapOf<String, MutableList<String>>()
        for (i in 0 until url.querySize) {
            val name = url.queryParameterName(i)
            if (reservedQueryKeys.contains(name)) continue
            val value = url.queryParameterValue(i).orEmpty()
            groups.getOrPut(name) { mutableListOf() }.add(value)
        }
        if (groups.isEmpty()) return ""
        return groups.entries.flatMap { (name, values) ->
            values.sorted().map { value ->
                "${javaUrlEncode(name)}=${javaUrlEncode(value)}"
            }
        }.joinToString("&")
    }

    fun sha256Base64(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        return cryptoEngineProvider().sha256Base64(bytes)
    }

    private fun javaUrlEncode(value: String): String {
        val bytes = value.toByteArray(StandardCharsets.UTF_8)
        val sb = StringBuilder(bytes.size)
        for (byte in bytes) {
            val c = byte.toInt() and 0xFF
            if (c == ' '.code) {
                sb.append('+')
            } else if (isJavaUrlEncodeSafe(c)) {
                sb.append(c.toChar())
            } else {
                sb.append('%')
                sb.append(HEX[c ushr 4])
                sb.append(HEX[c and 0x0F])
            }
        }
        return sb.toString()
    }

    private fun isJavaUrlEncodeSafe(c: Int): Boolean =
        c in 'A'.code..'Z'.code ||
            c in 'a'.code..'z'.code ||
            c in '0'.code..'9'.code ||
            c == '-'.code ||
            c == '_'.code ||
            c == '.'.code ||
            c == '*'.code

    private val HEX = "0123456789ABCDEF".toCharArray()
}
