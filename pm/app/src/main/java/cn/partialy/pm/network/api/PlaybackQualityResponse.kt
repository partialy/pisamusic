package cn.partialy.pm.network.api

import java.io.IOException
import retrofit2.HttpException
import retrofit2.Response

/** Never stream a server-normalized response into a different quality's cache. */
class PlaybackQualityChangedException(
    val effectiveKey: String,
    val resolvedUrl: String? = null,
    val songKey: String? = null,
    val accountGeneration: Long? = null,
    val shouldRefreshPolicy: Boolean = true,
) : IOException("播放音质已调整：$effectiveKey") {
    companion object {
        fun find(error: Throwable?): PlaybackQualityChangedException? = generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
            .take(16).filterIsInstance<PlaybackQualityChangedException>().firstOrNull()
    }
}

internal fun <T : Any> Response<T>.checkPlaybackHttp(): Response<T> {
    if (!isSuccessful) throw HttpException(this)
    return this
}

internal fun normalizePlaybackQualityKeyForCompare(key: String): String {
    if (!key.startsWith("wy-br:")) return key
    val br = key.removePrefix("wy-br:").toIntOrNull() ?: return key
    return when {
        br <= 128_000 -> "wy-level:standard"
        br <= 192_000 -> "wy-level:higher"
        br <= 320_000 -> "wy-level:exhigh"
        else -> "wy-level:lossless"
    }
}

internal fun <T : Any> requirePlaybackBody(response: Response<T>, expectedKey: String?, urlOf: (T) -> String? = { null }): T {
    response.checkPlaybackHttp()
    val body = response.body() ?: throw IOException("播放取链响应为空")
    if (expectedKey != null) {
        val effectiveKey = response.headers()["x-pm-playback-quality"]
            ?: throw IOException("服务端未返回播放音质标识")
        if (normalizePlaybackQualityKeyForCompare(effectiveKey) != normalizePlaybackQualityKeyForCompare(expectedKey)) {
            throw PlaybackQualityChangedException(effectiveKey, urlOf(body))
        }
    }
    return body
}
