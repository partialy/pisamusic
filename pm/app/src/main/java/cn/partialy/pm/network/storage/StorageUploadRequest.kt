package cn.partialy.pm.network.storage

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MultipartBody
import okhttp3.Request
import okhttp3.RequestBody

data class StorageUploadPartRequest(val partNumbers: List<Int>)
data class StorageUploadPart(val partNumber: Int, val uploadUrl: String)

fun storageUploadRequest(
    uploadUrl: String,
    method: String?,
    headers: Map<String, String>?,
    uploadToken: String,
    key: String,
    fileName: String,
    body: RequestBody,
): Request {
    val url = uploadUrl.toHttpUrlOrNull()
    require(url != null && url.isHttps && url.username.isEmpty() && url.password.isEmpty()) {
        "对象存储地址必须为有效的 HTTPS 地址"
    }
    val request = Request.Builder().url(url)
    if (method == "PUT") {
        headers.orEmpty().forEach { (name, value) -> request.header(name, value) }
        return request.put(body).build()
    }
    require(method == null || method == "POST") { "上传协议无效" }
    val form = MultipartBody.Builder().setType(MultipartBody.FORM)
        .addFormDataPart("token", uploadToken)
        .addFormDataPart("key", key)
        .addFormDataPart("x:name", fileName)
        .addFormDataPart("file", fileName, body)
        .build()
    return request.post(form).build()
}
