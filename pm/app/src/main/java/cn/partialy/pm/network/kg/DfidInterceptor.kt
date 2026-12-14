package cn.partialy.pm.network.kg

import okhttp3.Interceptor
import okhttp3.Response

/**
 * 在 KG 请求查询参数中附加 `dfid`（若已存在、未就绪或请求 `/register/dev` 则跳过）。
 */
class DfidInterceptor(
    private val holder: DfidHolder,
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val url = original.url
        if (url.encodedPath.endsWith("/register/dev") || url.queryParameter("dfid") != null) {
            return chain.proceed(original)
        }
        if (url.queryParameter("userid")?.let { it != "0" } == true ||
            !url.queryParameter("token").isNullOrBlank() ||
            original.header("Cookie")?.contains("token=", ignoreCase = true) == true) {
            return chain.proceed(original)
        }
        val dfid = holder.dfid?.trim()
        if (dfid.isNullOrEmpty()) {
            return chain.proceed(original)
        }
        val newUrl = url.newBuilder().addQueryParameter("dfid", dfid).build()
        return chain.proceed(original.newBuilder().url(newUrl).build())
    }
}
