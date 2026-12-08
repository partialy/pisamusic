package cn.partialy.pm.ui.player.theme.model

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonEncoder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.roundToInt

/**
 * 参数值类型枚举。
 */
enum class ThemeParameterType(val id: String) {
    INT("int"),
    FLOAT("float"),
    BOOLEAN("boolean"),
    COLOR("color"),
    ENUM("enum"),
    ;

    companion object {
        fun fromId(raw: String?): ThemeParameterType =
            entries.firstOrNull { it.id == raw?.trim()?.lowercase() } ?: FLOAT
    }
}

/**
 * 强类型参数值，直接序列化为 JSON 原生标量（数字/布尔/字符串），便于与配置协议及 Admin JSON 互通。
 */
@Serializable(with = ThemeParamValueSerializer::class)
sealed class ThemeParamValue {
    data class IntValue(val value: Int) : ThemeParamValue()
    data class FloatValue(val value: Float) : ThemeParamValue()
    data class BoolValue(val value: Boolean) : ThemeParamValue()
    data class StringValue(val value: String) : ThemeParamValue()

    fun asIntOrNull(): Int? = when (this) {
        is IntValue -> value
        is FloatValue -> if (value.isFinite()) value.roundToInt() else null
        is StringValue -> value.trim().toIntOrNull()
        is BoolValue -> null
    }

    fun asFloatOrNull(): Float? = when (this) {
        is FloatValue -> value.takeIf { it.isFinite() }
        is IntValue -> value.toFloat()
        is StringValue -> value.trim().toFloatOrNull()?.takeIf { it.isFinite() }
        is BoolValue -> null
    }

    fun asBoolOrNull(): Boolean? = when (this) {
        is BoolValue -> value
        is StringValue -> when (value.trim().lowercase()) {
            "true" -> true
            "false" -> false
            else -> null
        }
        else -> null
    }

    fun asStringOrNull(): String? = when (this) {
        is StringValue -> value
        is IntValue -> value.toString()
        is FloatValue -> value.toString()
        is BoolValue -> value.toString()
    }

    fun toJsonPrimitive(): JsonPrimitive = when (this) {
        is IntValue -> JsonPrimitive(value)
        is FloatValue -> JsonPrimitive(if (value.isFinite()) value else 0f)
        is BoolValue -> JsonPrimitive(value)
        is StringValue -> JsonPrimitive(value)
    }

    companion object {
        fun fromJsonPrimitive(primitive: JsonPrimitive): ThemeParamValue? {
            if (primitive.isString) {
                return StringValue(primitive.content)
            }
            primitive.booleanOrNull?.let { return BoolValue(it) }
            val content = primitive.content
            if (!content.contains('.') && !content.contains('e', ignoreCase = true)) {
                primitive.intOrNull?.let { return IntValue(it) }
                primitive.longOrNull?.let {
                    if (it in Int.MIN_VALUE..Int.MAX_VALUE) return IntValue(it.toInt())
                }
            }
            primitive.doubleOrNull?.takeIf { it.isFinite() }?.let { return FloatValue(it.toFloat()) }
            return null
        }
    }
}

object ThemeParamValueSerializer : KSerializer<ThemeParamValue> {
    override val descriptor: SerialDescriptor = JsonPrimitive.serializer().descriptor

    override fun serialize(encoder: Encoder, value: ThemeParamValue) {
        val jsonEncoder = encoder as? JsonEncoder
        if (jsonEncoder != null) {
            jsonEncoder.encodeJsonElement(value.toJsonPrimitive())
        } else {
            encoder.encodeString(value.asStringOrNull().orEmpty())
        }
    }

    override fun deserialize(decoder: Decoder): ThemeParamValue {
        val jsonDecoder = decoder as? JsonDecoder
            ?: return ThemeParamValue.StringValue(decoder.decodeString())
        val element = jsonDecoder.decodeJsonElement()
        val primitive = element as? JsonPrimitive
            ?: return ThemeParamValue.StringValue(element.toString())
        return ThemeParamValue.fromJsonPrimitive(primitive)
            ?: ThemeParamValue.StringValue(primitive.content)
    }
}

/**
 * 单个声明式参数的定义与合法区间。
 */
@Serializable
data class ThemeParameterDef(
    val key: String,
    val label: String = "",
    val type: String = ThemeParameterType.FLOAT.id,
    val defaultValue: ThemeParamValue,
    val min: Float? = null,
    val max: Float? = null,
    val step: Float? = null,
    val options: List<String> = emptyList(),
) {
    val parameterType: ThemeParameterType
        get() = ThemeParameterType.fromId(type)

    fun normalizeValue(raw: ThemeParamValue?): ThemeParamValue {
        if (raw == null) return normalizeDefault()
        return when (parameterType) {
            ThemeParameterType.INT -> {
                val parsed = raw.asIntOrNull() ?: return normalizeDefault()
                val minInt = min?.roundToInt() ?: Int.MIN_VALUE
                val maxInt = max?.roundToInt() ?: Int.MAX_VALUE
                val clamped = if (minInt <= maxInt) parsed.coerceIn(minInt, maxInt) else parsed
                ThemeParamValue.IntValue(clamped)
            }
            ThemeParameterType.FLOAT -> {
                val parsed = raw.asFloatOrNull() ?: return normalizeDefault()
                val low = min?.takeIf { it.isFinite() } ?: -Float.MAX_VALUE
                val high = max?.takeIf { it.isFinite() } ?: Float.MAX_VALUE
                val clamped = if (low <= high) parsed.coerceIn(low, high) else parsed
                val snapped = step?.takeIf { it.isFinite() && it > 0f }?.let { s ->
                    val base = min?.takeIf { it.isFinite() } ?: 0f
                    val steps = ((clamped - base) / s).roundToInt()
                    val candidate = base + steps * s
                    if (low <= high) candidate.coerceIn(low, high) else candidate
                } ?: clamped
                ThemeParamValue.FloatValue(roundToTwoDecimals(snapped))
            }
            ThemeParameterType.BOOLEAN -> {
                val parsed = raw.asBoolOrNull() ?: return normalizeDefault()
                ThemeParamValue.BoolValue(parsed)
            }
            ThemeParameterType.COLOR -> {
                val text = raw.asStringOrNull()?.trim()
                val valid = normalizeHexColor(text) ?: return normalizeDefault()
                ThemeParamValue.StringValue(valid)
            }
            ThemeParameterType.ENUM -> {
                val text = raw.asStringOrNull()?.trim() ?: return normalizeDefault()
                if (options.isEmpty() || text in options) {
                    ThemeParamValue.StringValue(text)
                } else {
                    normalizeDefault()
                }
            }
        }
    }

    fun normalizeDefault(): ThemeParamValue = when (parameterType) {
        ThemeParameterType.INT -> {
            val base = defaultValue.asIntOrNull() ?: 0
            val minInt = min?.roundToInt() ?: Int.MIN_VALUE
            val maxInt = max?.roundToInt() ?: Int.MAX_VALUE
            ThemeParamValue.IntValue(if (minInt <= maxInt) base.coerceIn(minInt, maxInt) else base)
        }
        ThemeParameterType.FLOAT -> {
            val base = defaultValue.asFloatOrNull() ?: 0f
            val low = min?.takeIf { it.isFinite() } ?: -Float.MAX_VALUE
            val high = max?.takeIf { it.isFinite() } ?: Float.MAX_VALUE
            ThemeParamValue.FloatValue(if (low <= high) base.coerceIn(low, high) else base)
        }
        ThemeParameterType.BOOLEAN -> ThemeParamValue.BoolValue(defaultValue.asBoolOrNull() ?: false)
        ThemeParameterType.COLOR -> ThemeParamValue.StringValue(
            normalizeHexColor(defaultValue.asStringOrNull()) ?: "#FFFFFF",
        )
        ThemeParameterType.ENUM -> {
            val text = defaultValue.asStringOrNull()?.trim().orEmpty()
            val resolved = when {
                options.isEmpty() -> text
                text in options -> text
                else -> options.first()
            }
            ThemeParamValue.StringValue(resolved)
        }
    }
}

/**
 * 主题参数 Schema：负责按声明对用户输入或持久化参数做全量归一化与越界钳制。
 */
@Serializable
data class ThemeParameterSchema(
    val parameters: List<ThemeParameterDef> = emptyList(),
) {
    fun defaults(): Map<String, ThemeParamValue> =
        parameters.associate { it.key to it.normalizeDefault() }

    fun normalize(raw: Map<String, ThemeParamValue>): Map<String, ThemeParamValue> {
        if (parameters.isEmpty()) return raw
        val result = linkedMapOf<String, ThemeParamValue>()
        for (def in parameters) {
            result[def.key] = def.normalizeValue(raw[def.key])
        }
        return result
    }

    companion object {
        val EMPTY = ThemeParameterSchema()
    }
}

private val HEX_COLOR_REGEX = Regex("^#([0-9a-fA-F]{6}|[0-9a-fA-F]{8})$")

internal fun normalizeHexColor(raw: String?): String? {
    val trimmed = raw?.trim() ?: return null
    return if (HEX_COLOR_REGEX.matches(trimmed)) trimmed.uppercase() else null
}

private fun roundToTwoDecimals(value: Float): Float = (value * 100f).roundToInt() / 100f
