package cn.partialy.pm.network.nativeapi.qq

import java.io.ByteArrayOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.zip.Inflater
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * QQ 音乐官方直连加密与签名原语（QIMEI、zzcSign、hash33、非标准 QRC 3DES 解密）。
 */
internal object QqNativeCrypto {
    private val random = SecureRandom()
    private const val HEX_CHARS = "0123456789abcdef"

    private const val QIMEI_RSA_PUBLIC_KEY =
        "MIGfMA0GCSqGSIb3DQEBAQUAA4GNADCBiQKBgQDEIxgwoutfwoJxcGQeedgP7FG9" +
            "qaIuS0qzfR8gWkrkTZKM2iWHn2ajQpBRZjMSoSf6+KJGvar2ORhBfpDXyVtZ" +
            "CKpqLQ+FLkpncClKVIrBwv6PHyUvuCb0rIarmgDnzkfQAqVufEtR64iazGDK" +
            "atvJ9y6B9NMbHddGSAUmRTCrHQIDAQAB"
    private val DEVICE_TOKEN_KEY = "lvcwmSYVr2Axv1gn".toByteArray(Charsets.UTF_8)
    private val DEVICE_TOKEN_IV = "Zs0ntDqG2jyhKN0c".toByteArray(Charsets.UTF_8)
    const val QIMEI_APP_KEY = "0AND0HD6FE4HY80F"
    const val QIMEI_SECRET = "ZdJqM15EeO2zWc08"
    const val QIMEI_EXTRA = """{"appKey":"0AND0HD6FE4HY80F"}"""
    const val QIMEI_SIGN_KEY = "qimei_qq_androidpzAuCmaFAaFaHrdakPjLIEqKrGnSOOvH"

    private val PART1_INDEXES = intArrayOf(23, 14, 6, 36, 16, 7, 19)
    private val PART2_INDEXES = intArrayOf(16, 1, 32, 12, 19, 27, 8, 5)
    private val SCRAMBLE_VALUES = intArrayOf(
        89, 39, 179, 150, 218, 82, 58, 252, 177, 52,
        186, 123, 120, 64, 242, 133, 143, 161, 121, 179,
    )

    private val QRC_3DES_KEY = "!@#)(*$%123ZXC!@!@#)(NHL".toByteArray(Charsets.US_ASCII)

    fun randomHex(len: Int): String = buildString(len) {
        repeat(len) { append(HEX_CHARS[random.nextInt(HEX_CHARS.length)]) }
    }

    fun md5Hex(input: String): String = MessageDigest.getInstance("MD5")
        .digest(input.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 0xFF) }

    fun zzcSign(payload: String): String {
        val hashHex = MessageDigest.getInstance("SHA-1")
            .digest(payload.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02X".format(it.toInt() and 0xFF) }
        val p1 = buildString(PART1_INDEXES.size) { for (idx in PART1_INDEXES) append(hashHex[idx]) }
        val p2 = buildString(PART2_INDEXES.size) { for (idx in PART2_INDEXES) append(hashHex[idx]) }
        val p3 = ByteArray(20)
        for (i in 0 until 20) {
            p3[i] = (SCRAMBLE_VALUES[i] xor hashHex.substring(i * 2, i * 2 + 2).toInt(16)).toByte()
        }
        val b64 = Base64.getEncoder().encodeToString(p3).replace(Regex("[\\\\/+=]"), "")
        return ("zzc$p1$b64$p2").lowercase()
    }

    fun hash33(s: String, init: Int = 5381): Int {
        var h = init
        for (ch in s) {
            h = (h shl 5) + h + ch.code
        }
        return h and 0x7FFFFFFF
    }

    fun getSearchId(): String {
        val e = (random.nextInt(20) + 1).toLong()
        val t = e shl 54
        val n = random.nextInt(4194305).toLong() shl 32
        val r = System.currentTimeMillis() % 86_400_000L
        return (t + n + r).toString()
    }

    fun rsaEncryptQimei(plain: ByteArray): String {
        val keyBytes = Base64.getDecoder().decode(QIMEI_RSA_PUBLIC_KEY)
        val pubKey = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(keyBytes))
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, pubKey)
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain))
    }

    fun aesCbcBase64(plain: ByteArray, key: ByteArray, iv: ByteArray = key): String {
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return Base64.getEncoder().encodeToString(cipher.doFinal(plain))
    }

    fun calcDeviceToken(value: String): String =
        aesCbcBase64(value.toByteArray(Charsets.UTF_8), DEVICE_TOKEN_KEY, DEVICE_TOKEN_IV)

    // --- QQ QRC 自定义非标准 3DES + Zlib 解密（与标准 DES 存在 S-box/PC-2/小端打包 4 处差异）---

    private val sbox = arrayOf(
        intArrayOf(14,4,13,1,2,15,11,8,3,10,6,12,5,9,0,7,0,15,7,4,14,2,13,1,10,6,12,11,9,5,3,8,4,1,14,8,13,6,2,11,15,12,9,7,3,10,5,0,15,12,8,2,4,9,1,7,5,11,3,14,10,0,6,13),
        intArrayOf(15,1,8,14,6,11,3,4,9,7,2,13,12,0,5,10,3,13,4,7,15,2,8,15,12,0,1,10,6,9,11,5,0,14,7,11,10,4,13,1,5,8,12,6,9,3,2,15,13,8,10,1,3,15,4,2,11,6,7,12,0,5,14,9),
        intArrayOf(10,0,9,14,6,3,15,5,1,13,12,7,11,4,2,8,13,7,0,9,3,4,6,10,2,8,5,14,12,11,15,1,13,6,4,9,8,15,3,0,11,1,2,12,5,10,14,7,1,10,13,0,6,9,8,7,4,15,14,3,11,5,2,12),
        intArrayOf(7,13,14,3,0,6,9,10,1,2,8,5,11,12,4,15,13,8,11,5,6,15,0,3,4,7,2,12,1,10,14,9,10,6,9,0,12,11,7,13,15,1,3,14,5,2,8,4,3,15,0,6,10,10,13,8,9,4,5,11,12,7,2,14),
        intArrayOf(2,12,4,1,7,10,11,6,8,5,3,15,13,0,14,9,14,11,2,12,4,7,13,1,5,0,15,10,3,9,8,6,4,2,1,11,10,13,7,8,15,9,12,5,6,3,0,14,11,8,12,7,1,14,2,13,6,15,0,9,10,4,5,3),
        intArrayOf(12,1,10,15,9,2,6,8,0,13,3,4,14,7,5,11,10,15,4,2,7,12,9,5,6,1,13,14,0,11,3,8,9,14,15,5,2,8,12,3,7,0,4,10,1,13,11,6,4,3,2,12,9,5,15,10,11,14,1,7,6,0,8,13),
        intArrayOf(4,11,2,14,15,0,8,13,3,12,9,7,5,10,6,1,13,0,11,7,4,9,1,10,14,3,5,12,2,15,8,6,1,4,11,13,12,3,7,14,10,15,6,8,0,5,9,2,6,11,13,8,1,4,10,7,9,5,0,15,14,2,3,12),
        intArrayOf(13,2,8,4,6,15,11,1,10,9,3,14,5,0,12,7,1,15,13,8,10,3,7,4,12,5,6,11,0,14,9,2,7,11,4,1,9,12,14,2,0,6,10,13,15,3,5,8,2,1,14,7,4,10,8,13,15,12,9,0,3,5,6,11),
    )
    private val keyRndShift = intArrayOf(1,1,2,2,2,2,2,2,1,2,2,2,2,2,2,1)
    private val keyPermC = intArrayOf(56,48,40,32,24,16,8,0,57,49,41,33,25,17,9,1,58,50,42,34,26,18,10,2,59,51,43,35)
    private val keyPermD = intArrayOf(62,54,46,38,30,22,14,6,61,53,45,37,29,21,13,5,60,52,44,36,28,20,12,4,27,19,11,3)
    private val keyComp = intArrayOf(13,16,10,23,0,4,2,27,14,5,20,9,22,18,11,3,25,7,15,6,26,19,12,1,40,51,30,36,46,54,29,39,50,44,32,47,43,48,38,55,33,52,45,41,49,35,28,31)

    private fun sboxBit(a: Int): Int = (a and 32) or ((a and 31) ushr 1) or ((a and 1) shl 4)

    private fun keySchedule(key: ByteArray, offset: Int, encrypt: Boolean): Array<IntArray> {
        val schedule = Array(16) { IntArray(6) }
        val v0 = (key[offset].toInt() and 0xFF) or
            ((key[offset + 1].toInt() and 0xFF) shl 8) or
            ((key[offset + 2].toInt() and 0xFF) shl 16) or
            ((key[offset + 3].toInt() and 0xFF) shl 24)
        val v1 = (key[offset + 4].toInt() and 0xFF) or
            ((key[offset + 5].toInt() and 0xFF) shl 8) or
            ((key[offset + 6].toInt() and 0xFF) shl 16) or
            ((key[offset + 7].toInt() and 0xFF) shl 24)
        var c = 0
        for (i in keyPermC.indices) {
            val b = keyPermC[i]
            val bit = if (b < 32) (v0 ushr (31 - b)) and 1 else (v1 ushr (63 - b)) and 1
            c = c or (bit shl (31 - i))
        }
        var d = 0
        for (i in keyPermD.indices) {
            val b = keyPermD[i]
            val bit = if (b < 32) (v0 ushr (31 - b)) and 1 else (v1 ushr (63 - b)) and 1
            d = d or (bit shl (31 - i))
        }
        for (i in 0 until 16) {
            val sh = keyRndShift[i]
            c = ((c shl sh) or (c ushr (28 - sh))) and 0xFFFFFFF0.toInt()
            d = ((d shl sh) or (d ushr (28 - sh))) and 0xFFFFFFF0.toInt()
            val togen = if (encrypt) i else 15 - i
            for (j in 0 until 24) {
                val bit = (c ushr (31 - keyComp[j])) and 1
                schedule[togen][j / 8] = schedule[togen][j / 8] or (bit shl (7 - (j % 8)))
            }
            for (j in 24 until 48) {
                val bit = (d ushr (31 - (keyComp[j] - 27))) and 1
                schedule[togen][j / 8] = schedule[togen][j / 8] or (bit shl (7 - (j % 8)))
            }
        }
        return schedule
    }

    private fun desF(state: Int, rk: IntArray): Int {
        val t1 = ((state and 1) shl 31) or ((state and 0xF8000000.toInt()) ushr 1) or
            ((state and 0x1F800000) ushr 3) or ((state and 0x01F80000) ushr 5) or ((state and 0x001F8000) ushr 7)
        val t2 = ((state and 0x0001F800) shl 15) or ((state and 0x00001F80) shl 13) or
            ((state and 0x000001F8) shl 11) or ((state and 0x0000001F) shl 9) or ((state and 0x80000000.toInt()) ushr 23)
        val k0 = ((t1 ushr 24) and 0xFF) xor rk[0]
        val k1 = ((t1 ushr 16) and 0xFF) xor rk[1]
        val k2 = ((t1 ushr 8) and 0xFF) xor rk[2]
        val k3 = ((t2 ushr 24) and 0xFF) xor rk[3]
        val k4 = ((t2 ushr 16) and 0xFF) xor rk[4]
        val k5 = ((t2 ushr 8) and 0xFF) xor rk[5]
        val out = (sbox[0][sboxBit(k0 ushr 2)] shl 28) or
            (sbox[1][sboxBit(((k0 and 3) shl 4) or (k1 ushr 4))] shl 24) or
            (sbox[2][sboxBit(((k1 and 15) shl 2) or (k2 ushr 6))] shl 20) or
            (sbox[3][sboxBit(k2 and 63)] shl 16) or
            (sbox[4][sboxBit(k3 ushr 2)] shl 12) or
            (sbox[5][sboxBit(((k3 and 3) shl 4) or (k4 ushr 4))] shl 8) or
            (sbox[6][sboxBit(((k4 and 15) shl 2) or (k5 ushr 6))] shl 4) or
            sbox[7][sboxBit(k5 and 63)]
        return (((out ushr 16) and 1) shl 31) or (((out ushr 25) and 1) shl 30) or
            (((out ushr 12) and 1) shl 29) or (((out ushr 11) and 1) shl 28) or
            (((out ushr 3) and 1) shl 27) or (((out ushr 20) and 1) shl 26) or
            (((out ushr 4) and 1) shl 25) or (((out ushr 15) and 1) shl 24) or
            (((out ushr 31) and 1) shl 23) or (((out ushr 17) and 1) shl 22) or
            (((out ushr 9) and 1) shl 21) or (((out ushr 6) and 1) shl 20) or
            (((out ushr 27) and 1) shl 19) or (((out ushr 14) and 1) shl 18) or
            (((out ushr 1) and 1) shl 17) or (((out ushr 22) and 1) shl 16) or
            (((out ushr 30) and 1) shl 15) or (((out ushr 24) and 1) shl 14) or
            (((out ushr 8) and 1) shl 13) or (((out ushr 18) and 1) shl 12) or
            (((out ushr 0) and 1) shl 11) or (((out ushr 5) and 1) shl 10) or
            (((out ushr 29) and 1) shl 9) or (((out ushr 23) and 1) shl 8) or
            (((out ushr 13) and 1) shl 7) or (((out ushr 19) and 1) shl 6) or
            (((out ushr 2) and 1) shl 5) or (((out ushr 26) and 1) shl 4) or
            (((out ushr 10) and 1) shl 3) or (((out ushr 21) and 1) shl 2) or
            (((out ushr 28) and 1) shl 1) or ((out ushr 7) and 1)
    }

    private fun desCryptBlock(block: ByteArray, rk: Array<IntArray>) {
        val v0 = (block[0].toInt() and 0xFF) or ((block[1].toInt() and 0xFF) shl 8) or
            ((block[2].toInt() and 0xFF) shl 16) or ((block[3].toInt() and 0xFF) shl 24)
        val v1 = (block[4].toInt() and 0xFF) or ((block[5].toInt() and 0xFF) shl 8) or
            ((block[6].toInt() and 0xFF) shl 16) or ((block[7].toInt() and 0xFF) shl 24)
        var s0 = (((v1 ushr 6) and 1) shl 31) or (((v1 ushr 14) and 1) shl 30) or (((v1 ushr 22) and 1) shl 29) or (((v1 ushr 30) and 1) shl 28) or
            (((v0 ushr 6) and 1) shl 27) or (((v0 ushr 14) and 1) shl 26) or (((v0 ushr 22) and 1) shl 25) or (((v0 ushr 30) and 1) shl 24) or
            (((v1 ushr 4) and 1) shl 23) or (((v1 ushr 12) and 1) shl 22) or (((v1 ushr 20) and 1) shl 21) or (((v1 ushr 28) and 1) shl 20) or
            (((v0 ushr 4) and 1) shl 19) or (((v0 ushr 12) and 1) shl 18) or (((v0 ushr 20) and 1) shl 17) or (((v0 ushr 28) and 1) shl 16) or
            (((v1 ushr 2) and 1) shl 15) or (((v1 ushr 10) and 1) shl 14) or (((v1 ushr 18) and 1) shl 13) or (((v1 ushr 26) and 1) shl 12) or
            (((v0 ushr 2) and 1) shl 11) or (((v0 ushr 10) and 1) shl 10) or (((v0 ushr 18) and 1) shl 9) or (((v0 ushr 26) and 1) shl 8) or
            (((v1 ushr 0) and 1) shl 7) or (((v1 ushr 8) and 1) shl 6) or (((v1 ushr 16) and 1) shl 5) or (((v1 ushr 24) and 1) shl 4) or
            (((v0 ushr 0) and 1) shl 3) or (((v0 ushr 8) and 1) shl 2) or (((v0 ushr 16) and 1) shl 1) or ((v0 ushr 24) and 1)
        var s1 = (((v1 ushr 7) and 1) shl 31) or (((v1 ushr 15) and 1) shl 30) or (((v1 ushr 23) and 1) shl 29) or (((v1 ushr 31) and 1) shl 28) or
            (((v0 ushr 7) and 1) shl 27) or (((v0 ushr 15) and 1) shl 26) or (((v0 ushr 23) and 1) shl 25) or (((v0 ushr 31) and 1) shl 24) or
            (((v1 ushr 5) and 1) shl 23) or (((v1 ushr 13) and 1) shl 22) or (((v1 ushr 21) and 1) shl 21) or (((v1 ushr 29) and 1) shl 20) or
            (((v0 ushr 5) and 1) shl 19) or (((v0 ushr 13) and 1) shl 18) or (((v0 ushr 21) and 1) shl 17) or (((v0 ushr 29) and 1) shl 16) or
            (((v1 ushr 3) and 1) shl 15) or (((v1 ushr 11) and 1) shl 14) or (((v1 ushr 19) and 1) shl 13) or (((v1 ushr 27) and 1) shl 12) or
            (((v0 ushr 3) and 1) shl 11) or (((v0 ushr 11) and 1) shl 10) or (((v0 ushr 19) and 1) shl 9) or (((v0 ushr 27) and 1) shl 8) or
            (((v1 ushr 1) and 1) shl 7) or (((v1 ushr 9) and 1) shl 6) or (((v1 ushr 17) and 1) shl 5) or (((v1 ushr 25) and 1) shl 4) or
            (((v0 ushr 1) and 1) shl 3) or (((v0 ushr 9) and 1) shl 2) or (((v0 ushr 17) and 1) shl 1) or ((v0 ushr 25) and 1)
        for (i in 0 until 15) {
            val prev = s1
            s1 = desF(s1, rk[i]) xor s0
            s0 = prev
        }
        s0 = desF(s1, rk[15]) xor s0
        block[3] = ((((s1 ushr 24) and 1) shl 7) or (((s0 ushr 24) and 1) shl 6) or (((s1 ushr 16) and 1) shl 5) or (((s0 ushr 16) and 1) shl 4) or (((s1 ushr 8) and 1) shl 3) or (((s0 ushr 8) and 1) shl 2) or (((s1 ushr 0) and 1) shl 1) or ((s0 ushr 0) and 1)).toByte()
        block[2] = ((((s1 ushr 25) and 1) shl 7) or (((s0 ushr 25) and 1) shl 6) or (((s1 ushr 17) and 1) shl 5) or (((s0 ushr 17) and 1) shl 4) or (((s1 ushr 9) and 1) shl 3) or (((s0 ushr 9) and 1) shl 2) or (((s1 ushr 1) and 1) shl 1) or ((s0 ushr 1) and 1)).toByte()
        block[1] = ((((s1 ushr 26) and 1) shl 7) or (((s0 ushr 26) and 1) shl 6) or (((s1 ushr 18) and 1) shl 5) or (((s0 ushr 18) and 1) shl 4) or (((s1 ushr 10) and 1) shl 3) or (((s0 ushr 10) and 1) shl 2) or (((s1 ushr 2) and 1) shl 1) or ((s0 ushr 2) and 1)).toByte()
        block[0] = ((((s1 ushr 27) and 1) shl 7) or (((s0 ushr 27) and 1) shl 6) or (((s1 ushr 19) and 1) shl 5) or (((s0 ushr 19) and 1) shl 4) or (((s1 ushr 11) and 1) shl 3) or (((s0 ushr 11) and 1) shl 2) or (((s1 ushr 3) and 1) shl 1) or ((s0 ushr 3) and 1)).toByte()
        block[7] = ((((s1 ushr 28) and 1) shl 7) or (((s0 ushr 28) and 1) shl 6) or (((s1 ushr 20) and 1) shl 5) or (((s0 ushr 20) and 1) shl 4) or (((s1 ushr 12) and 1) shl 3) or (((s0 ushr 12) and 1) shl 2) or (((s1 ushr 4) and 1) shl 1) or ((s0 ushr 4) and 1)).toByte()
        block[6] = ((((s1 ushr 29) and 1) shl 7) or (((s0 ushr 29) and 1) shl 6) or (((s1 ushr 21) and 1) shl 5) or (((s0 ushr 21) and 1) shl 4) or (((s1 ushr 13) and 1) shl 3) or (((s0 ushr 13) and 1) shl 2) or (((s1 ushr 5) and 1) shl 1) or ((s0 ushr 5) and 1)).toByte()
        block[5] = ((((s1 ushr 30) and 1) shl 7) or (((s0 ushr 30) and 1) shl 6) or (((s1 ushr 22) and 1) shl 5) or (((s0 ushr 22) and 1) shl 4) or (((s1 ushr 14) and 1) shl 3) or (((s0 ushr 14) and 1) shl 2) or (((s1 ushr 6) and 1) shl 1) or ((s0 ushr 6) and 1)).toByte()
        block[4] = ((((s1 ushr 31) and 1) shl 7) or (((s0 ushr 31) and 1) shl 6) or (((s1 ushr 23) and 1) shl 5) or (((s0 ushr 23) and 1) shl 4) or (((s1 ushr 15) and 1) shl 3) or (((s0 ushr 15) and 1) shl 2) or (((s1 ushr 7) and 1) shl 1) or ((s0 ushr 7) and 1)).toByte()
    }

    fun decryptQrcHex(hex: String): String {
        val clean = hex.trim()
        if (clean.isEmpty()) return ""
        require(clean.length % 16 == 0) { "无效 QRC 密文长度" }
        val bytes = ByteArray(clean.length / 2) { idx ->
            clean.substring(idx * 2, idx * 2 + 2).toInt(16).toByte()
        }
        val k3 = keySchedule(QRC_3DES_KEY, 16, encrypt = false)
        val k2 = keySchedule(QRC_3DES_KEY, 8, encrypt = true)
        val k1 = keySchedule(QRC_3DES_KEY, 0, encrypt = false)
        val block = ByteArray(8)
        for (off in bytes.indices step 8) {
            System.arraycopy(bytes, off, block, 0, 8)
            desCryptBlock(block, k3)
            desCryptBlock(block, k2)
            desCryptBlock(block, k1)
            System.arraycopy(block, 0, bytes, off, 8)
        }
        val inflater = Inflater()
        return try {
            inflater.setInput(bytes)
            val out = ByteArrayOutputStream(bytes.size * 2)
            val buf = ByteArray(4096)
            var total = 0
            while (!inflater.finished()) {
                val n = inflater.inflate(buf)
                if (n == 0) {
                    if (inflater.needsInput() || inflater.needsDictionary()) break
                } else {
                    total += n
                    require(total <= 4 * 1024 * 1024) { "QRC 解压数据过大" }
                    out.write(buf, 0, n)
                }
            }
            out.toString(Charsets.UTF_8.name())
        } finally {
            inflater.end()
        }
    }
}
