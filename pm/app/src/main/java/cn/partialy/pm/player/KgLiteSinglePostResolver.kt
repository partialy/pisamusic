package cn.partialy.pm.player

import cn.partialy.pm.model.DownloadQualityChoice
import cn.partialy.pm.model.SongInfo
import cn.partialy.pm.model.SongType
import cn.partialy.pm.model.kglPlaybackFields
import cn.partialy.pm.model.playbackQualityChoiceFromKey
import cn.partialy.pm.model.toPlaybackQualityKey
import cn.partialy.pm.network.api.KgLitePlayLinkRequest
import cn.partialy.pm.network.api.PlaybackQualityChangedException
import cn.partialy.pm.network.api.checkPlaybackHttp
import cn.partialy.pm.network.api.normalizePlaybackQualityKeyForCompare
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.io.IOException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import retrofit2.Response

internal data class KgLiteSinglePostResult(
    val url: String,
    val effectiveQualityKey: String,
)

/**
 * 酷狗概念版单次 POST 取链核心规则（纯逻辑，供 PlayUrlGetter 与 JVM 单元测试共用）：
 * - 始终单次 POST，不做任何本地多档循环；
 * - 自动播放省略 quality 且 allowFallback=true；
 * - 强制要求响应头 `x-pm-playback-quality`，并以此作为实际生效档位。
 */
internal object KgLiteSinglePostResolver {
    fun buildRequest(
        songInfo: SongInfo,
        requestedChoice: DownloadQualityChoice.KugouLite?,
        allowFallback: Boolean,
    ): KgLitePlayLinkRequest {
        val requestQuality = requestedChoice?.quality
        val requestAllowFallback = if (requestQuality == null) true else allowFallback
        val durationMs = songInfo.durationMs?.takeIf { it > 0L }
            ?: songInfo.duration?.takeIf { it > 0 }?.toLong()?.times(1000L)
        val extra = songInfo.musicServiceExtra?.kglPlaybackFields()
        return KgLitePlayLinkRequest(
            id = songInfo.id.trim(),
            quality = requestQuality,
            allowFallback = requestAllowFallback,
            durationMs = durationMs,
            extra = extra,
        )
    }

    suspend fun execute(
        songInfo: SongInfo,
        requestedChoice: DownloadQualityChoice.KugouLite?,
        allowFallback: Boolean,
        accountGeneration: Long,
        isChoiceAllowed: (DownloadQualityChoice?) -> Boolean,
        callApi: suspend (KgLitePlayLinkRequest) -> Response<JsonObject>,
    ): KgLiteSinglePostResult {
        val request = buildRequest(songInfo, requestedChoice, allowFallback)
        val expectedKey = requestedChoice?.toPlaybackQualityKey()
        val response = callApi(request).checkPlaybackHttp()
        val body = response.body() ?: throw IOException("播放取链响应为空")
        val effectiveKey = response.headers()["x-pm-playback-quality"]?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IOException("服务端未返回播放音质标识")
        val parsedUrl = extractMediaUrl(body)
        if (expectedKey != null &&
            normalizePlaybackQualityKeyForCompare(effectiveKey) != normalizePlaybackQualityKeyForCompare(expectedKey)
        ) {
            val effectiveChoice = playbackQualityChoiceFromKey(effectiveKey)
            val shouldRefresh = effectiveChoice == null || !isChoiceAllowed(effectiveChoice)
            throw PlaybackQualityChangedException(
                effectiveKey = effectiveKey,
                resolvedUrl = parsedUrl?.takeIf(::isValidHttpUrl),
                songKey = "${songInfo.type}_${songInfo.id}",
                accountGeneration = accountGeneration,
                shouldRefreshPolicy = shouldRefresh,
            )
        }
        return KgLiteSinglePostResult(
            url = parsedUrl.orEmpty(),
            effectiveQualityKey = effectiveKey,
        )
    }

    fun extractMediaUrl(body: JsonObject): String? {
        if (containsBuyFailProcess(body.get("fail_process"))) return null
        val dataElement = body.get("data")
        if (dataElement != null && dataElement.isJsonObject) {
            val nested = dataElement.asJsonObject
            if (containsBuyFailProcess(nested.get("fail_process"))) return null
            firstHttpUrl(nested.get("url"))?.let { return it }
            firstHttpUrl(nested.get("backupUrl"))?.let { return it }
        } else if (dataElement != null && dataElement.isJsonPrimitive) {
            firstHttpUrl(dataElement)?.let { return it }
        }
        firstHttpUrl(body.get("url"))?.let { return it }
        firstHttpUrl(body.get("backupUrl"))?.let { return it }
        return null
    }

    private fun containsBuyFailProcess(element: JsonElement?): Boolean {
        if (element == null || element.isJsonNull) return false
        return when {
            element.isJsonPrimitive -> element.asString.equals("buy", ignoreCase = true)
            element.isJsonArray -> element.asJsonArray.any {
                it.isJsonPrimitive && it.asString.equals("buy", ignoreCase = true)
            }
            else -> false
        }
    }

    private fun firstHttpUrl(element: JsonElement?): String? {
        if (element == null || element.isJsonNull) return null
        return when {
            element.isJsonPrimitive && element.asJsonPrimitive.isString ->
                element.asString.trim().takeIf(::isValidHttpUrl)
            element.isJsonArray -> element.asJsonArray.firstNotNullOfOrNull { item ->
                if (item.isJsonPrimitive && item.asJsonPrimitive.isString) {
                    item.asString.trim().takeIf(::isValidHttpUrl)
                } else null
            }
            else -> null
        }
    }

    private fun isValidHttpUrl(value: String?): Boolean {
        val url = value?.toHttpUrlOrNull() ?: return false
        return url.scheme == "https" || url.scheme == "http"
    }
}
