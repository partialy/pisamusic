package cn.partialy.pm.ui.comment

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.text.style.StyleSpan
import androidx.core.content.ContextCompat
import cn.partialy.pm.R
import cn.partialy.pm.network.comment.SongComment
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

data class ParsedReplyContent(
    val replyTo: String?,
    val body: String,
)

/**
 * 评论文本、回复链、时间与中括号表情/贴纸格式化工具。
 */
object CommentTextFormatter {

    private val REPLY_CHAIN_REGEX = Regex("""^([\s\S]*?)\s*//@[^:：\r\n]+[:：][\s\S]*$""")
    private val DIGITS_10_13_REGEX = Regex("""^\d{10,13}$""")
    private val DATE_TIME_REGEX = Regex("""^(\d{4})[-/](\d{1,2})[-/](\d{1,2})(?:[T\s](\d{1,2}):(\d{1,2})(?::(\d{1,2}))?)?$""")
    private val FALLBACK_SECONDS_REGEX = Regex("""(\d{1,2}:\d{2}):\d{2}\b""")
    private val BRACKET_TOKEN_REGEX = Regex("""\[([^\[\]\r\n]{1,12})\]""")

    private val TIME_HM_FMT = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
    private val DATE_MD_HM_FMT = DateTimeFormatter.ofPattern("MM-dd HH:mm", Locale.ROOT)
    private val DATE_YMD_HM_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
    private val DATE_MD_FMT = DateTimeFormatter.ofPattern("MM-dd", Locale.ROOT)
    private val DATE_YMD_FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd", Locale.ROOT)

    /** 常用 KG / WY 评论表情词 -> 系统原生 Emoji */
    private val EMOJI_MAP: Map<String, String> = mapOf(
        "大哭" to "😭", "哭哭" to "😢", "流泪" to "😢", "哀伤" to "😔", "难过" to "😞",
        "委屈" to "🥺", "可怜" to "🥺", "心碎" to "💔", "感动" to "🥹", "泪目" to "🥹",
        "微笑" to "🙂", "开心" to "😊", "大笑" to "😄", "偷笑" to "🤭", "憨笑" to "😁",
        "呲牙" to "😁", "坏笑" to "😏", "奸笑" to "😏", "笑哭" to "😂", "破涕为笑" to "😂",
        "可爱" to "🥰", "装可爱" to "😚", "亲亲" to "😘", "色" to "😍", "爱心" to "❤️",
        "红心" to "❤️", "紫心" to "💜", "蓝心" to "💙", "橙心" to "🧡", "绿心" to "💚",
        "黄心" to "💛", "黑心" to "🖤", "白心" to "🤍", "比心" to "🫰", "抱抱" to "🤗",
        "抱抱你" to "🫂", "调皮" to "😜", "害羞" to "😳", "发呆" to "😶", "呆" to "😶",
        "惊讶" to "😲", "惊呆" to "🤯", "惊恐" to "😱", "冷汗" to "😰", "尴尬" to "😅",
        "抓狂" to "😫", "晕" to "😵", "晕眩" to "😵", "困" to "😴", "睡" to "😴",
        "睡着" to "😴", "闭嘴" to "🤐", "嘘" to "🤫", "吐" to "🤮", "吐血" to "🩸",
        "白眼" to "🙄", "鄙视" to "😒", "傲慢" to "😤", "怒" to "😡", "生气" to "😠",
        "发怒" to "😡", "撇嘴" to "😕", "皱眉" to "😟", "衰" to "🫠", "唉" to "😮‍💨",
        "无语" to "😑", "疑问" to "❓", "阴险" to "😈", "抠鼻" to "🤧", "敲打" to "🔨",
        "奋斗" to "💪", "加油" to "💪", "机智" to "🧐", "口罩" to "😷", "拜" to "🙏",
        "祈祷" to "🙏", "许愿" to "🌠", "抱拳" to "🙏", "握手" to "🤝", "胜利" to "✌️",
        "耶" to "✌️", "强" to "👍", "赞" to "👍", "点赞" to "👍", "很棒" to "👍",
        "鼓掌" to "👏", "666" to "🤙", "捂脸" to "🤦", "偷乐" to "😆",
        "狗头" to "🐶", "狗狗" to "🐶", "猪头" to "🐷", "肥鸭" to "🦆",
        "玫瑰" to "🌹", "花" to "🌸", "鲜花" to "💐", "凋谢" to "🥀",
        "吃瓜" to "🍉", "咖啡" to "☕", "干杯" to "🍻", "礼物" to "🎁",
        "蛋糕" to "🎂", "生日" to "🎂", "太阳" to "☀️", "月亮" to "🌙",
        "星星" to "⭐", "火" to "🔥", "幽灵" to "👻", "圣诞" to "🎄",
        "锦鲤" to "🎏", "好运" to "🍀", "早安" to "🌅", "晚安" to "🌙",
        "听歌" to "🎧", "欣赏音乐" to "🎵", "EMO听歌" to "🎧", "音乐" to "🎵", "音符" to "🎶",
    )

    /** 平台专属文字贴纸白名单（渲染为淡底小圆角文字徽章，其余未知 [xxx] 原样保留） */
    private val STICKER_BADGE_SET: Set<String> = setOf(
        "超绝", "认可", "超好听", "多多调皮", "神曲", "循环", "单曲循环",
        "上头", "绝绝子", "入坑", "好听", "爆赞", "真香", "太棒了",
        "爱了", "绝了", "心动", "治愈", "催泪", "破防", "宝藏", "满分", "封神",
    )

    internal fun sortRepliesByLikes(replies: List<SongComment>): List<SongComment> =
        replies.sortedByDescending(SongComment::likes)

    internal fun resolveReplyNames(replies: List<SongComment>): Map<String, String> {
        val byCommentId = replies.associateBy { it.id }
        val byAuthorId = buildMap {
            for (reply in replies) {
                val authorId = reply.authorId ?: continue
                val name = reply.author.trim()
                if (name.isNotEmpty()) put(authorId, name)
            }
        }
        return buildMap {
            for (reply in replies) {
                val targetAuthorId = reply.replyToAuthorId
                val target = reply.replyToCommentId?.let(byCommentId::get)?.takeIf {
                    targetAuthorId == null || it.authorId == null || it.authorId == targetAuthorId
                }
                val name = (targetAuthorId ?: target?.authorId)?.let(byAuthorId::get)
                    ?: target?.author?.trim()?.takeIf { it.isNotEmpty() }
                    ?: reply.replyTo?.trim()?.takeIf { it.isNotEmpty() }
                if (name != null) put(reply.id, name)
            }
        }
    }

    fun parseReplyContent(
        rawContent: String,
        repliesToOwner: Boolean,
        replyToName: String?,
        hasReplyTarget: Boolean = false,
    ): ParsedReplyContent {
        val raw = rawContent.trim()
        val body = REPLY_CHAIN_REGEX.matchEntire(raw)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() }
        val target = when {
            repliesToOwner -> null
            !replyToName.isNullOrBlank() -> replyToName.trim()
            hasReplyTarget || body != null -> "该用户"
            else -> null
        }
        return ParsedReplyContent(replyTo = target, body = body ?: raw)
    }

    fun formatCommentTime(rawTime: String?, nowMillis: Long = System.currentTimeMillis()): String {
        val text = rawTime?.trim().orEmpty()
        if (text.isEmpty() || text == "0") return ""

        val zone = ZoneId.systemDefault()
        val nowDate = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate()

        var hasTime = true
        val targetDateTime: LocalDateTime? = if (DIGITS_10_13_REGEX.matches(text)) {
            val num = text.toLongOrNull() ?: return text
            val ms = if (text.length <= 10) num * 1000L else num
            runCatching { Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime() }.getOrNull()
        } else {
            val m = DATE_TIME_REGEX.matchEntire(text)
            if (m != null) {
                val year = m.groupValues[1].toIntOrNull()
                val month = m.groupValues[2].toIntOrNull()
                val day = m.groupValues[3].toIntOrNull()
                val hasHour = m.groupValues[4].isNotEmpty()
                hasTime = hasHour
                val hour = m.groupValues[4].toIntOrNull() ?: 0
                val minute = m.groupValues[5].toIntOrNull() ?: 0
                val second = m.groupValues[6].toIntOrNull() ?: 0
                if (year != null && month != null && day != null) {
                    runCatching { LocalDateTime.of(year, month, day, hour, minute, second) }.getOrNull()
                } else null
            } else {
                null
            }
        }

        if (targetDateTime == null) {
            return FALLBACK_SECONDS_REGEX.replace(text, "$1")
        }

        val targetDate = targetDateTime.toLocalDate()
        val yesterdayDate: LocalDate = nowDate.minusDays(1)
        return when {
            targetDate == nowDate -> if (hasTime) targetDateTime.format(TIME_HM_FMT) else "今天"
            targetDate == yesterdayDate -> if (hasTime) "昨天 ${targetDateTime.format(TIME_HM_FMT)}" else "昨天"
            targetDate.year == nowDate.year -> if (hasTime) targetDateTime.format(DATE_MD_HM_FMT) else targetDateTime.format(DATE_MD_FMT)
            else -> if (hasTime) targetDateTime.format(DATE_YMD_HM_FMT) else targetDateTime.format(DATE_YMD_FMT)
        }
    }

    fun formatLikes(likes: Long): String {
        if (likes < 10_000L) return NumberFormat.getIntegerInstance(Locale.US).format(likes.coerceAtLeast(0L))
        return String.format(Locale.ROOT, "%.1f", likes / 10_000.0).removeSuffix(".0") + "w"
    }

    fun formatTotalCount(total: Long): String = formatLikes(total)

    fun formatDurationSec(durationMs: Long?): String {
        val ms = durationMs ?: return "时长未知"
        if (ms <= 0L) return "时长未知"
        val sec = (ms / 1000L).coerceAtLeast(1L)
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60L, sec % 60L)
    }

    fun formatPositionSec(positionMs: Long): String {
        val sec = (positionMs / 1000L).coerceAtLeast(0L)
        return String.format(Locale.ROOT, "%02d:%02d", sec / 60L, sec % 60L)
    }

    fun buildCommentSpannable(
        context: Context,
        rawContent: String,
        repliesToOwner: Boolean = false,
        replyToName: String? = null,
        hasReplyTarget: Boolean = false,
        isReply: Boolean = false,
    ): CharSequence {
        val builder = SpannableStringBuilder()
        val bodyText: String
        if (isReply) {
            val parsed = parseReplyContent(rawContent, repliesToOwner, replyToName, hasReplyTarget)
            if (!parsed.replyTo.isNullOrEmpty()) {
                val secColor = ContextCompat.getColor(context, R.color.comment_text_secondary)
                val priColor = ContextCompat.getColor(context, R.color.comment_text_primary)
                val kwStart = builder.length
                builder.append("回复 ")
                builder.setSpan(ForegroundColorSpan(secColor), kwStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val targetStart = builder.length
                builder.append(parsed.replyTo)
                builder.setSpan(ForegroundColorSpan(priColor), targetStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                builder.setSpan(StyleSpan(Typeface.BOLD), targetStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

                val colonStart = builder.length
                builder.append("：")
                builder.setSpan(ForegroundColorSpan(secColor), colonStart, builder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            bodyText = parsed.body
        } else {
            bodyText = rawContent
        }

        appendRichTokens(context, builder, bodyText)
        return builder
    }

    private fun appendRichTokens(
        context: Context,
        builder: SpannableStringBuilder,
        text: String,
    ) {
        if (text.isEmpty()) return
        val density = context.resources.displayMetrics.density
        val badgeBg = ContextCompat.getColor(context, R.color.comment_sticker_badge_bg)
        val badgeText = ContextCompat.getColor(context, R.color.comment_sticker_badge_text)

        var cursor = 0
        for (match in BRACKET_TOKEN_REGEX.findAll(text)) {
            if (match.range.first > cursor) {
                builder.append(text.substring(cursor, match.range.first))
            }
            val tokenName = match.groupValues[1]
            val emoji = EMOJI_MAP[tokenName]
            when {
                emoji != null -> builder.append(emoji)
                tokenName in STICKER_BADGE_SET -> {
                    val start = builder.length
                    builder.append(tokenName)
                    builder.setSpan(
                        CommentStickerBadgeSpan(
                            bgColor = badgeBg,
                            textColor = badgeText,
                            cornerRadiusPx = 5f * density,
                            horizontalPadPx = 5f * density,
                            marginHorizontalPx = 2f * density,
                        ),
                        start,
                        builder.length,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
                    )
                }
                else -> builder.append(match.value)
            }
            cursor = match.range.last + 1
        }
        if (cursor < text.length) {
            builder.append(text.substring(cursor))
        }
    }

    private class CommentStickerBadgeSpan(
        private val bgColor: Int,
        private val textColor: Int,
        private val cornerRadiusPx: Float,
        private val horizontalPadPx: Float,
        private val marginHorizontalPx: Float,
    ) : ReplacementSpan() {

        private val rect = RectF()
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = bgColor }

        override fun getSize(
            paint: Paint,
            text: CharSequence,
            start: Int,
            end: Int,
            fm: Paint.FontMetricsInt?,
        ): Int {
            configureTextPaint(paint)
            val width = textPaint.measureText(text, start, end)
            return (width + horizontalPadPx * 2f + marginHorizontalPx * 2f).toInt()
        }

        override fun draw(
            canvas: Canvas,
            text: CharSequence,
            start: Int,
            end: Int,
            x: Float,
            top: Int,
            y: Int,
            bottom: Int,
            paint: Paint,
        ) {
            configureTextPaint(paint)
            val textWidth = textPaint.measureText(text, start, end)
            val fm = paint.fontMetrics
            val lineCenterY = y + (fm.ascent + fm.descent) * 0.5f
            val subFm = textPaint.fontMetrics
            val badgeHeight = (subFm.descent - subFm.ascent) * 1.25f
            val bgLeft = x + marginHorizontalPx
            val bgRight = bgLeft + textWidth + horizontalPadPx * 2f
            val bgTop = lineCenterY - badgeHeight * 0.5f
            val bgBottom = lineCenterY + badgeHeight * 0.5f
            rect.set(bgLeft, bgTop, bgRight, bgBottom)
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, bgPaint)

            val textBaseline = lineCenterY - (subFm.ascent + subFm.descent) * 0.5f
            canvas.drawText(text, start, end, bgLeft + horizontalPadPx, textBaseline, textPaint)
        }

        private fun configureTextPaint(src: Paint) {
            textPaint.set(src)
            textPaint.color = textColor
            textPaint.textSize = src.textSize * 0.82f
            textPaint.isFakeBoldText = false
        }
    }
}
