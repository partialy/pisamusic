package cn.partialy.pm.ui.account

import android.graphics.Color
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import org.json.JSONArray

private val NoticeColor = Regex("^#[0-9a-fA-F]{6}$")
private val TitleLineBreaks = Regex("[\\r\\n]+")

internal data class LoginPageNotice(val title: String?, val body: CharSequence)

internal fun formatLoginPageNotice(content: String): LoginPageNotice {
    val items = JSONArray(content)
    var title: String? = null
    val body = SpannableStringBuilder().apply {
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val value = item.opt("text") as? String ?: continue
            if (title == null && item.opt("title") == "1" && value.isNotBlank()) {
                title = value.trim().replace(TitleLineBreaks, " ")
                continue
            }
            val start = length
            append(value)
            if (start < length) {
                if (item.opt("bold") == "1") {
                    setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                val color = item.opt("color") as? String
                if (color != null && NoticeColor.matches(color)) {
                    setSpan(ForegroundColorSpan(Color.parseColor(color)), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
            }
            val lineBreaks = (item.opt("lineBreaksAfter") as? String)?.toIntOrNull()?.coerceIn(0, 8) ?: 0
            append("\n".repeat(lineBreaks))
        }
        val end = indexOfLast { it != '\n' } + 1
        delete(end, length)
    }
    return LoginPageNotice(title, body)
}
