package cn.partialy.pm.player.cache

import java.net.URI
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.security.MessageDigest
import java.util.Locale

/** 构造不受临时播放地址影响的规范化缓存身份。 */
object CacheIdentity {

    fun create(
        source: String,
        songId: String,
        qualityKey: String,
    ): PlaybackCacheIdentity {
        val normalizedSource = normalizeRequired(source, "source")
        val normalizedSongId = normalizeSongId(normalizedSource, songId)
        val normalizedQuality = qualityKey.trim()
            .lowercase(Locale.ROOT)
            .ifBlank { DEFAULT_QUALITY_KEY }
        val canonicalIdentity = listOf(
            normalizedSource,
            normalizedSongId,
            normalizedQuality,
        )
        val cacheKey = canonicalIdentity.sha256()

        return PlaybackCacheIdentity(
            source = normalizedSource,
            songId = normalizedSongId,
            qualityKey = normalizedQuality,
            cacheKey = cacheKey,
            logicalUri = URI.create("$LOGICAL_URI_PREFIX$cacheKey"),
        )
    }

    internal fun normalizeSongId(source: String, songId: String): String {
        val id = songId.trim()
        require(id.isNotEmpty()) { "songId must not be blank" }
        return if (source == "qq" || source == "migu" || source == "qianqian" || source == "joox") id else id.lowercase(Locale.ROOT)
    }

    private fun normalizeRequired(value: String, fieldName: String): String {
        val normalized = value.trim().lowercase(Locale.ROOT)
        require(normalized.isNotBlank()) { "$fieldName must not be blank" }
        return normalized
    }

    private fun List<String>.sha256(): String = MessageDigest
        .getInstance("SHA-256")
        .digest(toCanonicalBytes())
        .joinToString(separator = "") { byte -> "%02x".format(byte.toInt() and 0xff) }

    /** 用字段长度前缀编码，避免字段内容中的分隔符造成身份边界碰撞。 */
    private fun List<String>.toCanonicalBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            for (value in this) {
                val bytes = value.toByteArray(Charsets.UTF_8)
                data.writeInt(bytes.size)
                data.write(bytes)
            }
        }
        return output.toByteArray()
    }

    private const val DEFAULT_QUALITY_KEY = "default"
    const val LOGICAL_URI_PREFIX = "pmcache://media/"
}
