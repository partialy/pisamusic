package cn.partialy.pm.player.source

import cn.partialy.pm.network.auth.GuestPlaybackQuotaException
import cn.partialy.pm.network.config.ConfigManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import retrofit2.HttpException
import java.io.IOException

class NoAvailableSourceException(
    message: String = "该歌曲无可用源",
    val attempts: List<PlaybackSourceAttempt> = emptyList(),
    cause: Throwable? = null,
) : IOException(message, cause) {
    companion object {
        fun find(error: Throwable?): NoAvailableSourceException? =
            generateSequence(error) { it.cause?.takeUnless { cause -> cause === it } }
                .take(16)
                .filterIsInstance<NoAvailableSourceException>()
                .firstOrNull()
    }
}

object PlaybackSourceErrorClassifier {
    fun isTerminalNonSourceError(error: Throwable): Boolean {
        if (error is TimeoutCancellationException) return false
        if (error is CancellationException) return true
        if (cn.partialy.pm.player.cache.PlaceholderMediaException.find(error) != null) return true
        if (GuestPlaybackQuotaException.find(error) != null) return true

        val apiError = generateSequence(error) { it.cause?.takeUnless { c -> c === it } }
            .take(16)
            .filterIsInstance<ConfigManager.ApiException>()
            .firstOrNull()
        if (apiError != null) {
            if (apiError.code == 401 || apiError.httpStatus == 401 || apiError.code == -233 || apiError.errorKey == "ACCOUNT_BANNED") {
                return true
            }
        }

        val httpError = generateSequence(error) { it.cause?.takeUnless { c -> c === it } }
            .take(16)
            .filterIsInstance<HttpException>()
            .firstOrNull()
        if (httpError != null && httpError.code() == 401) {
            return true
        }

        val stateError = generateSequence(error) { it.cause?.takeUnless { c -> c === it } }
            .take(16)
            .filterIsInstance<IllegalStateException>()
            .firstOrNull()
        if (stateError != null) {
            val msg = stateError.message.orEmpty()
            if ("账号状态已变更" in msg || "登录已失效" in msg || "设备身份不可用" in msg) {
                return true
            }
        }
        return false
    }
}
