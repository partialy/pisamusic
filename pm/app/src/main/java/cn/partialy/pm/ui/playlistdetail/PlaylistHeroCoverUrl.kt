package cn.partialy.pm.ui.playlistdetail

import cn.partialy.pm.model.SongType
import java.net.URI

/** 仅为详情大封面生成请求候选；不改写用于收藏和分享的原始地址。 */
fun toHeroCoverCandidates(source: SongType?, originalUrl: String): List<String> =
    toSizedCoverCandidates(source, originalUrl, defaultSizes = listOf(1024, 720, 480, 240))

/** 按指定尺寸降序生成合法的远程封面候选链，供详情大图与更换封面多清晰度回退共用。 */
internal fun toSizedCoverCandidates(
    source: SongType?,
    originalUrl: String,
    defaultSizes: List<Int>,
    qqSizes: List<Int> = listOf(800, 500, 300),
): List<String> {
    if (originalUrl.isBlank()) return emptyList()
    val trimmed = originalUrl.trim()
    val original = if (trimmed.startsWith("//")) "https:$trimmed" else trimmed
    val probeSize = defaultSizes.firstOrNull() ?: 1024
    val uri = runCatching { URI(original.replace("{size}", probeSize.toString())) }.getOrNull()
        ?: return listOf(original)
    if (uri.scheme !in listOf("http", "https") || uri.host == null) return listOf(original)
    val host = uri.host.lowercase()
    val kgHost = host == "kgimg.com" || host.endsWith(".kgimg.com") ||
        host == "kugou.com" || host.endsWith(".kugou.com")
    val wyHost = host == "music.126.net" || host.endsWith(".music.126.net")
    val kwHost = host == "kuwo.cn" || host.endsWith(".kuwo.cn")
    val qqHost = host == "gtimg.cn" || host.endsWith(".gtimg.cn") ||
        host == "y.qq.com" || host.endsWith(".y.qq.com")
    val candidates = when {
        (source == SongType.KG || source == SongType.KGL || kgHost) && "{size}" in original -> {
            val secure = if (kgHost && uri.scheme == "http") original.replaceFirst("http:", "https:") else original
            defaultSizes.map { secure.replace("{size}", it.toString()) }
        }
        kgHost -> {
            val secure = if (uri.scheme == "http") original.replaceFirst("http:", "https:") else original
            defaultSizes.map { kgDetailCover(secure, it) }
        }
        source == SongType.WY || wyHost -> {
            val secure = if (uri.scheme == "http") original.replaceFirst("http:", "https:") else original
            val secureUri = runCatching { URI(secure) }.getOrNull() ?: uri
            defaultSizes.map { wyDetailCover(secure, secureUri, it) }
        }
        kwHost -> defaultSizes.map { kwDetailCover(original, it) }
        source == SongType.QQ || qqHost -> qqSizes.map { qqDetailCover(original, it) }
        else -> listOf(original)
    }
    return (candidates + original.takeUnless { "{size}" in it }.orEmpty()).filter(String::isNotBlank).distinct()
}

private val kgStdMusicSizeRegex = Regex("^(https?://[^/?#]+/stdmusic/)\\d+(/)", RegexOption.IGNORE_CASE)
private val kwCoverSizeRegex = Regex("^(https?://[^/?#]+/(?:wmvpic|star/albumcover)/)\\d+(/)", RegexOption.IGNORE_CASE)
private val qqCoverSizeRegex = Regex("(/music/photo_new/T002R)\\d+x\\d+(M000[A-Za-z0-9]+\\.(?:jpg|png|webp))", RegexOption.IGNORE_CASE)

private fun kgDetailCover(original: String, size: Int): String {
    val replaced = original.replace("{size}", size.toString())
    return kgStdMusicSizeRegex.replace(replaced) { "${it.groupValues[1]}$size${it.groupValues[2]}" }
}

private fun kwDetailCover(original: String, size: Int): String =
    kwCoverSizeRegex.replace(original) { "${it.groupValues[1]}$size${it.groupValues[2]}" }

private fun qqDetailCover(original: String, size: Int): String =
    qqCoverSizeRegex.replace(original) { "${it.groupValues[1]}${size}x$size${it.groupValues[2]}" }

/** 持久化保留原始封面，模板仅在展示时展开；仍要求能够生成合法远程请求地址。 */
fun rawRemotePlaylistCoverOrNull(source: SongType?, originalUrl: String): String? =
    originalUrl.trim().takeIf { requestablePlaylistCoverCandidates(source, it).isNotEmpty() }

/** 远程请求仅接受可解析的 HTTP(S) 地址；保留 Hero 原有兼容返回值。 */
fun requestablePlaylistCoverCandidates(source: SongType?, originalUrl: String): List<String> =
    toHeroCoverCandidates(source, originalUrl).filter { value ->
        runCatching {
            val uri = URI(value)
            uri.scheme in listOf("http", "https") && !uri.host.isNullOrBlank() &&
                uri.rawUserInfo == null && "{size}" !in value
        }.getOrDefault(false)
    }

/** 只改实际 query 的尺寸值，原样保留编码 token、其他参数与 fragment。 */
private fun wyDetailCover(original: String, uri: URI, size: Int): String {
    val query = uri.rawQuery.orEmpty()
    val param = Regex("(^|&)param=\\d+y\\d+(?=&|$)")
    val thumbnail = Regex("(^|&)thumbnail=\\d+y\\d+(?=&|$)")
    val next = when {
        param.containsMatchIn(query) -> query.replace(param) { "${it.groupValues[1]}param=${size}y$size" }
        thumbnail.containsMatchIn(query) -> query.replace(thumbnail) { "${it.groupValues[1]}thumbnail=${size}y$size" }
        "param=" in query || "thumbnail=" in query -> return original
        query.isEmpty() -> "param=${size}y$size"
        else -> "$query&param=${size}y$size"
    }
    return original.substringBefore('?').substringBefore('#') + "?" + next +
        (uri.rawFragment?.let { "#$it" } ?: "")
}
