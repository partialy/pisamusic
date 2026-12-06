package cn.partialy.pm.model

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.annotations.SerializedName

data class KgSearchSuggestionResponse(
    @SerializedName("status") val status: Int? = null,
    @SerializedName("error_code") val errorCode: Int? = null,
    @SerializedName("data") val data: JsonElement? = null,
) {
    fun keywords(): List<String> {
        check(status == 1 && errorCode == 0) { "酷狗搜索联想请求失败" }
        val payload = checkNotNull(data) { "酷狗搜索联想缺少数据" }
        val labels = when {
            payload.isJsonArray -> gson.fromJson(payload, Array<KgSearchSuggestionGroup>::class.java)
                .filterNotNull()
                .filter { it.label.isNullOrBlank() }
                .flatMap { group -> group.records.orEmpty().mapNotNull { it?.hint } }
            payload.isJsonObject -> checkNotNull(gson.fromJson(payload, LegacyKgSuggestionData::class.java).lists) {
                "酷狗搜索联想缺少曲目"
            }.mapNotNull { it?.displayTitle() }
            else -> error("酷狗搜索联想数据异常")
        }
        return labels.map(String::trim).filter(String::isNotEmpty).distinct()
    }

    private companion object {
        val gson = Gson()
    }
}

private data class KgSearchSuggestionGroup(
    @SerializedName("LableName") val label: String? = null,
    @SerializedName("RecordDatas") val records: List<KgSearchSuggestionRecord?>? = null,
)

private data class KgSearchSuggestionRecord(
    @SerializedName("HintInfo") val hint: String? = null,
)

private data class LegacyKgSuggestionData(
    @SerializedName("lists") val lists: List<SearchSongInfo?>? = null,
)
