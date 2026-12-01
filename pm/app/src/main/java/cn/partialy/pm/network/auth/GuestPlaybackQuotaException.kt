package cn.partialy.pm.network.auth

import org.json.JSONObject
import retrofit2.HttpException
import java.io.IOException

class GuestPlaybackQuotaException(message: String, val exhausted: Boolean) : IOException(message) {
    companion object {
        fun find(error: Throwable): GuestPlaybackQuotaException? =
            generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
                .filterIsInstance<GuestPlaybackQuotaException>().firstOrNull()

        fun parse(error: Throwable): GuestPlaybackQuotaException? {
            find(error)?.let { return it }
            val http = error as? HttpException ?: return null
            if (http.code() !in listOf(403, 409)) return null
            return runCatching {
                val body = JSONObject(http.response()?.errorBody()?.string().orEmpty())
                val reason = body.optJSONObject("data")?.optString("reason")
                if (reason != "GUEST_PLAYBACK_QUOTA_EXCEEDED" && reason != "GUEST_PLAYBACK_QUOTA_BUSY") null
                else GuestPlaybackQuotaException(body.optString("msg", "播放次数已用完"), reason == "GUEST_PLAYBACK_QUOTA_EXCEEDED")
            }.getOrNull()
        }
    }
}
