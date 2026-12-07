package cn.partialy.pm.fault

import cn.partialy.pm.logging.privacy.LogSanitizer
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject

object PlaybackFaultSanitizer {
    const val MAX_URL_LENGTH = 2048
    const val MAX_PARAMS_LENGTH = 4096
    const val MAX_RESPONSE_LENGTH = 4096
    const val MAX_ERROR_LENGTH = 2048
    const val MAX_STACK_LENGTH = 4096

    private val sensitiveKeys = setOf(
        "authorization", "cookie", "set-cookie", "token", "access_token", "refresh_token",
        "signature", "sign", "secret", "password", "s", "x-pm-random",
    )

    fun sanitizeUrl(url: HttpUrl): String =
        limit(LogSanitizer.sanitizeUrl(url.toString()), MAX_URL_LENGTH)

    fun sanitizeUrlString(raw: String?): String =
        limit(LogSanitizer.sanitizeUrl(raw.orEmpty()), MAX_URL_LENGTH)

    fun paramsJson(url: HttpUrl): String {
        val json = JSONObject()
        for (name in url.queryParameterNames) {
            val values = url.queryParameterValues(name)
            val safe: Any = if (name.lowercase() in sensitiveKeys) {
                "[REDACTED]"
            } else if (values.size == 1) {
                values.firstOrNull().orEmpty()
            } else {
                JSONArray(values)
            }
            json.put(name, safe)
        }
        return limit(LogSanitizer.sanitizeJsonString(json.toString(), MAX_PARAMS_LENGTH), MAX_PARAMS_LENGTH)
    }

    /**
     * 仅保留结构化脱敏 JSON；解析失败直接丢弃原文返回 `"{}"`。
     */
    fun sanitizeResponse(raw: String): String {
        if (raw.isBlank()) return ""
        return limit(LogSanitizer.sanitizeJsonString(raw, MAX_RESPONSE_LENGTH), MAX_RESPONSE_LENGTH)
    }

    fun errorMessage(raw: String?): String =
        limit(LogSanitizer.sanitizeText(raw, MAX_ERROR_LENGTH), MAX_ERROR_LENGTH)

    fun stackTrace(error: Throwable?): String =
        limit(LogSanitizer.sanitizeStackTrace(error, MAX_STACK_LENGTH), MAX_STACK_LENGTH)

    fun limit(value: String, maxLength: Int): String = if (value.length <= maxLength) value else value.take(maxLength)
}
