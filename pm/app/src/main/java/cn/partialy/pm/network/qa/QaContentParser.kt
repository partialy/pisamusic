package cn.partialy.pm.network.qa

import cn.partialy.pm.action.PmActionBinding
import cn.partialy.pm.action.PmActionProtocol
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import java.net.URI
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.regex.Pattern

object QaContentParser {

    private val HEX_COLOR_PATTERN = Pattern.compile("^#(?:[0-9a-fA-F]{3,4}|[0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")
    private val COLOR_PRESET_MAP = mapOf(
        "neutral" to "#64748B",
        "muted" to "#64748B",
        "primary" to "#0077FF",
        "info" to "#0284C7",
        "success" to "#059669",
        "warning" to "#D97706",
        "danger" to "#E11D48",
    )
    private val LINK_OPERATIONS = setOf("open_url", "open_page", "join_room", "open_share")
    private val ANDROID_SUPPORTED_PAGES = setOf(
        "player",
        "discover",
        "settings",
        "announcements",
        "profile",
        "downloads",
        "favorites",
        "about",
        "data_management",
        "download_settings",
        "playback_settings",
        "login",
        "search",
        "local_music",
        "playlist_management",
        "third_party_accounts",
        "credential_contribution",
        "redemption",
    )
    private val ANDROID_OVERLAY_PAGES = setOf("redemption")
    private val ANDROID_OVERLAY_OPERATIONS = setOf("share_app")

    private val gson = Gson()

    fun clampEndWrap(raw: Int?, defaultWrap: Int): Int =
        (raw ?: defaultWrap).coerceIn(0, 3)

    fun isAllowedHttpsUrl(raw: String?): Boolean {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return false
        val uri = runCatching { URI(value) }.getOrNull() ?: return false
        return uri.scheme.equals("https", ignoreCase = true) && !uri.host.isNullOrBlank() && uri.userInfo == null
    }

    fun isValidColor(raw: String?): Boolean {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return false
        return COLOR_PRESET_MAP.containsKey(trimmed.lowercase(Locale.ROOT)) ||
            HEX_COLOR_PATTERN.matcher(trimmed).matches()
    }

    fun resolveColorInt(color: String?, defaultColor: Int, primaryColor: Int, mutedColor: Int): Int {
        if (color.isNullOrBlank()) return defaultColor
        val trimmed = color.trim()
        val key = trimmed.lowercase(Locale.ROOT)
        if (key == "primary") return primaryColor
        if (key == "muted" || key == "neutral") return mutedColor
        val hex = COLOR_PRESET_MAP[key] ?: trimmed
        if (!HEX_COLOR_PATTERN.matcher(hex).matches()) return defaultColor
        return try {
            val digits = hex.drop(1)
            val rgba = if (digits.length <= 4) digits.map { "$it$it" }.joinToString("") else digits
            val androidHex = if (rgba.length == 8) rgba.takeLast(2) + rgba.take(6) else "FF$rgba"
            androidHex.toLong(16).toInt()
        } catch (_: Exception) {
            defaultColor
        }
    }

    fun isAndroidActionSupportedUri(uri: String): Boolean = runCatching {
        val action = PmActionProtocol.parse(uri)
        if (!PmActionProtocol.supports(action, "android")) return@runCatching false
        if (action.operation == "open_page") {
            return@runCatching ANDROID_SUPPORTED_PAGES.contains(action.params["page"])
        }
        true
    }.getOrDefault(false)

    fun parseAndroidAction(json: JsonElement?): PmActionBinding? {
        if (json == null || !json.isJsonObject) return null
        return runCatching {
            val obj = json.asJsonObject
            val defaultUri = obj.get("default")?.takeIf { it.isJsonPrimitive }?.asString ?: return null
            PmActionProtocol.parse(defaultUri)
            val overrides = obj.get("overrides")?.takeIf { it.isJsonObject }?.asJsonObject?.entrySet()
                ?.associate { (platform, value) ->
                    require(platform == "android" || platform == "desktop")
                    val uri = value.asString
                    require(PmActionProtocol.supports(PmActionProtocol.parse(uri), platform))
                    platform to uri
                }
            val binding = PmActionBinding(defaultUri, overrides)
            val selected = binding.select("android")
            binding.takeIf { isAndroidActionSupportedUri(selected) }
        }.getOrNull()
    }

    fun androidActionOperation(action: PmActionBinding?): String? = runCatching {
        val uri = action?.select("android") ?: return@runCatching null
        if (!isAndroidActionSupportedUri(uri)) return@runCatching null
        PmActionProtocol.parse(uri).operation
    }.getOrNull()

    fun shouldUnderlineAction(action: PmActionBinding?): Boolean =
        androidActionOperation(action) in LINK_OPERATIONS

    fun isCopyAction(action: PmActionBinding?): Boolean =
        androidActionOperation(action) == "copy_text"

    fun isSheetOverlayAction(action: PmActionBinding?): Boolean = runCatching {
        val uri = action?.select("android") ?: return@runCatching false
        val parsed = PmActionProtocol.parse(uri)
        when {
            parsed.operation == "open_page" -> parsed.params["page"] in ANDROID_OVERLAY_PAGES
            parsed.operation in ANDROID_OVERLAY_OPERATIONS -> true
            else -> false
        }
    }.getOrDefault(false)

    fun normalizeBlocks(
        rawBlocks: List<QaBlockRawDto>?,
        fallbackAnswer: String? = null,
    ): List<QaRenderedBlock> {
        val indexed = ArrayList<Pair<Int, QaRenderedBlock>>()
        rawBlocks.orEmpty().forEachIndexed { idx, raw ->
            when (raw.type.trim().lowercase(Locale.ROOT)) {
                "text" -> {
                    if (raw.content.isEmpty()) return@forEachIndexed
                    val hasRawAction = raw.action != null && !raw.action.isJsonNull
                    val parsedAction = parseAndroidAction(raw.action)
                    val color = raw.color?.trim()?.takeIf { isValidColor(it) }?.lowercase(Locale.ROOT)
                    indexed.add(
                        idx to QaRenderedBlock.Text(
                            sort = raw.sort,
                            content = raw.content,
                            color = color,
                            bold = raw.bold == true,
                            italic = raw.italic == true,
                            action = parsedAction,
                            unsupportedAction = hasRawAction && parsedAction == null,
                            endWrap = clampEndWrap(raw.endWrap, defaultWrap = 0),
                        ),
                    )
                }
                "image" -> {
                    val fileId = raw.fileId.trim()
                    val url = raw.content.trim().takeIf { isAllowedHttpsUrl(it) }.orEmpty()
                    if (fileId.isEmpty() && url.isEmpty()) return@forEachIndexed
                    indexed.add(
                        idx to QaRenderedBlock.Image(
                            sort = raw.sort,
                            fileId = fileId,
                            url = url,
                            alt = raw.alt?.trim().orEmpty(),
                            endWrap = clampEndWrap(raw.endWrap, defaultWrap = 1),
                        ),
                    )
                }
            }
        }
        val sorted = indexed
            .sortedWith(compareBy<Pair<Int, QaRenderedBlock>>({ it.second.sort }, { it.first }))
            .map { it.second }

        if (sorted.isEmpty() && !fallbackAnswer.isNullOrBlank()) {
            return listOf(
                QaRenderedBlock.Text(
                    sort = 0,
                    content = fallbackAnswer.trim(),
                    endWrap = 0,
                ),
            )
        }
        return sorted
    }

    fun normalizePostCommentResponse(raw: JsonElement?): QaPostCommentOutcome {
        val obj = raw?.takeIf { it.isJsonObject }?.asJsonObject
            ?: return QaPostCommentOutcome.TopLevel(QaCommentDto())
        val kind = obj.get("kind")?.takeIf { it.isJsonPrimitive }?.asString
        if (kind == "reply" && obj.get("reply")?.isJsonObject == true) {
            return QaPostCommentOutcome.Reply(gson.fromJson(obj.get("reply"), QaReplyDto::class.java))
        }
        if (kind == "comment" && obj.get("comment")?.isJsonObject == true) {
            return QaPostCommentOutcome.TopLevel(gson.fromJson(obj.get("comment"), QaCommentDto::class.java))
        }
        val rootId = obj.stringOrNull("rootCommentId")
        return if (!rootId.isNullOrBlank()) {
            QaPostCommentOutcome.Reply(gson.fromJson(obj, QaReplyDto::class.java))
        } else {
            QaPostCommentOutcome.TopLevel(gson.fromJson(obj, QaCommentDto::class.java))
        }
    }

    private fun JsonObject.stringOrNull(key: String): String? =
        get(key)?.takeIf { it.isJsonPrimitive }?.asString
}

class QaRequestIdTracker(
    private val prefix: String,
    private val idGenerator: () -> String = {
        "${prefix}_${UUID.randomUUID().toString().replace("-", "").take(16)}".take(64)
    },
) {
    private var pendingKey: String? = null
    private var pendingId: String? = null

    fun acquire(payloadKey: String): String {
        val existing = pendingId
        if (pendingKey == payloadKey && !existing.isNullOrBlank()) {
            return existing
        }
        val created = idGenerator()
        pendingKey = payloadKey
        pendingId = created
        return created
    }

    fun clear() {
        pendingKey = null
        pendingId = null
    }
}

object QaTimeFormatter {
    fun formatDate(timestampMs: Long?, withTime: Boolean = false, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        val target = Calendar.getInstance().apply { timeInMillis = timestampMs }
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }
        val pattern = when {
            withTime -> "yyyy-MM-dd HH:mm"
            target.get(Calendar.YEAR) == now.get(Calendar.YEAR) -> "MM-dd"
            else -> "yyyy-MM-dd"
        }
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatDetailDate(timestampMs: Long?): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        return SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(timestampMs))
    }

    fun formatRelative(timestampMs: Long?, nowMs: Long = System.currentTimeMillis()): String {
        if (timestampMs == null || timestampMs <= 0L) return ""
        val diff = nowMs - timestampMs
        return when {
            diff < 60_000L -> "刚刚"
            diff < 3_600_000L -> "${diff / 60_000L} 分钟前"
            diff < 86_400_000L -> "${diff / 3_600_000L} 小时前"
            diff < 7 * 86_400_000L -> "${diff / 86_400_000L} 天前"
            else -> formatDate(timestampMs, withTime = false, nowMs = nowMs)
        }
    }
}
