package cn.partialy.pm.network.nativeapi

import cn.partialy.pm.model.HotSearchInfo
import cn.partialy.pm.model.HotSearchResponse
import cn.partialy.pm.model.SearchKeyword
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser

/** Public KG hot_tab response. Unlike song search, the status envelope uses errcode. */
internal object KgHotSearchParser {
    private fun JsonElement?.obj(): JsonObject? = this?.takeIf { it.isJsonObject }?.asJsonObject
    private fun JsonElement?.number(): Long? =
        this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isNumber }?.let { runCatching { it.asLong }.getOrNull() }
    private fun JsonElement?.text(): String =
        this?.takeIf { it.isJsonPrimitive && it.asJsonPrimitive.isString }?.asString.orEmpty()
    private fun JsonElement?.rows() = this?.takeIf { it.isJsonArray }?.asJsonArray

    fun parse(raw: String): HotSearchResponse {
        val root = runCatching { JsonParser.parseString(raw).obj() }.getOrNull()
            ?: throw NativeSourceException("酷狗热搜响应结构异常")
        val code = (root.get("errcode") ?: root.get("error_code")).number()
        if (root.get("status").number() != 1L || code != 0L) {
            throw NativeSourceException("酷狗热搜请求失败", code?.toInt())
        }
        val data = root.get("data").obj()
        val rows = data?.get("info").rows() ?: data?.get("list").rows() ?: root.get("info").rows()
            ?: throw NativeSourceException("酷狗热搜响应结构异常")
        val groups = rows.mapNotNull groupLoop@ { group ->
            val entry = group.obj() ?: return@groupLoop null
            val children = entry.get("keywords").rows()?.toList() ?: listOf(entry)
            val keywords = children.mapNotNull keywordLoop@ { child ->
                val item = child.obj() ?: return@keywordLoop null
                val keyword = item.get("keyword").text().trim().ifBlank { item.get("name").text().trim() }
                if (keyword.isEmpty()) return@keywordLoop null
                SearchKeyword(item.get("reason").text().trim(), "", "", keyword,
                    item.get("is_cover_word").number()?.toInt() ?: 0,
                    item.get("type").number()?.toInt() ?: 0, item.get("icon").number()?.toInt() ?: 0)
            }
            if (keywords.isEmpty()) null else HotSearchInfo(entry.get("name").text(), keywords)
        }
        if (rows.size() > 0 && groups.isEmpty()) throw NativeSourceException("酷狗热搜响应结构异常")
        return HotSearchResponse(data?.get("timestamp").number() ?: 0L, groups)
    }
}
