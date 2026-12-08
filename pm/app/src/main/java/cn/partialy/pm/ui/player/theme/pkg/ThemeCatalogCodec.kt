package cn.partialy.pm.ui.player.theme.pkg

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 兼容旧裸目录；业务失败或无效结构不得覆盖离线缓存。 */
object ThemeCatalogCodec {
    private val json = Json { ignoreUnknownKeys = true }

    fun decode(body: String, endpoint: String): RemoteThemeCatalogResponse {
        val root = json.parseToJsonElement(body) as? JsonObject ?: error("主题目录格式错误")
        val payload = if ("code" in root || "success" in root || "data" in root) {
            require(root["success"]?.jsonPrimitive?.booleanOrNull == true &&
                root["code"]?.jsonPrimitive?.intOrNull == 0) { "主题目录请求失败" }
            root["data"] as? JsonObject ?: error("主题目录数据缺失")
        } else root
        require("items" in payload && "categories" in payload) { "主题目录数据缺失" }
        val catalog = json.decodeFromJsonElement<RemoteThemeCatalogResponse>(payload)
        require(catalog.schemaVersion == 1) { "主题目录协议不兼容" }
        val base = endpoint.toHttpUrlOrNull() ?: error("主题目录地址非法")
        fun resolve(url: String): String {
            if (url.isBlank()) return ""
            if (url.startsWith("//")) return ""
            val resolved = url.toHttpUrlOrNull() ?: if (url.startsWith("/")) base.resolve(url) else null
            return resolved?.takeIf { it.username.isEmpty() && it.password.isEmpty() &&
                (base.scheme != "https" || it.scheme == "https") }?.toString().orEmpty()
        }
        return catalog.copy(items = catalog.items.map {
            it.copy(packageUrl = resolve(it.packageUrl), thumbnailUrl = it.thumbnailUrl?.let(::resolve)?.takeIf(String::isNotBlank))
        })
    }
}
