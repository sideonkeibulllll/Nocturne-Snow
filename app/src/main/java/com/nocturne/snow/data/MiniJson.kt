package com.nocturne.snow.data

/**
 * 极简纯 Kotlin JSON 解析与序列化（不依赖 org.json，方便在纯 JVM 单测里验证）。
 *
 * 只覆盖项目用得到的 JSON 子集：对象 → Map<String, Any?>，数组 → List<Any?>，
 * 字符串、布尔、null、数字（整数 Long / 小数 Double）。对象保留键顺序。
 */
object MiniJson {
    class ParseException(message: String) : Exception(message)

    fun parse(text: String): Any? = Parser(text).parseDocument()

    fun stringify(value: Any?): String = buildString { writeValue(this, value) }

    fun asMap(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    fun asList(value: Any?): List<Any?>? = value as? List<Any?>

    @Suppress("UNCHECKED_CAST")
    fun map(value: Any?): Map<String, Any?>? = value as? Map<String, Any?>

    private class Parser(private val src: String) {
        private var pos = 0
        private var depth = 0

        fun parseDocument(): Any? {
            skipWs()
            if (pos >= src.length) throw ParseException("空内容")
            val value = parseValue()
            skipWs()
            if (pos != src.length) throw ParseException("多余的内容（位置 $pos）")
            return value
        }

        private fun skipWs() {
            while (pos < src.length && (src[pos] == ' ' || src[pos] == '\t' || src[pos] == '\n' || src[pos] == '\r')) pos++
        }

        private fun parseValue(): Any? {
            if (++depth > 64) throw ParseException("嵌套太深")
            try {
                skipWs()
                if (pos >= src.length) throw ParseException("内容意外结束")
                return when (val c = src[pos]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't', 'f' -> parseBoolean()
                    'n' -> parseNull()
                    else -> if (c == '-' || c.isDigit()) parseNumber() else throw ParseException("无法识别的字符 '$c'（位置 $pos）")
                }
            } finally {
                depth--
            }
        }

        private fun parseObject(): Map<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < src.length && src[pos] == '}') {
                pos++
                return map
            }
            while (true) {
                skipWs()
                if (pos >= src.length || src[pos] != '"') throw ParseException("对象的键必须是字符串（位置 $pos）")
                val key = parseString()
                skipWs()
                if (pos >= src.length || src[pos] != ':') throw ParseException("缺少冒号（位置 $pos）")
                pos++
                map[key] = parseValue()
                skipWs()
                if (pos >= src.length) throw ParseException("对象没有结束")
                when (src[pos]) {
                    ',' -> pos++
                    '}' -> {
                        pos++
                        return map
                    }
                    else -> throw ParseException("对象里缺少逗号（位置 $pos）")
                }
            }
        }

        private fun parseArray(): List<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < src.length && src[pos] == ']') {
                pos++
                return list
            }
            while (true) {
                list += parseValue()
                skipWs()
                if (pos >= src.length) throw ParseException("数组没有结束")
                when (src[pos]) {
                    ',' -> pos++
                    ']' -> {
                        pos++
                        return list
                    }
                    else -> throw ParseException("数组里缺少逗号（位置 $pos）")
                }
            }
        }

        private fun parseString(): String {
            pos++ // "
            val sb = StringBuilder()
            while (pos < src.length) {
                val c = src[pos++]
                when (c) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (pos >= src.length) throw ParseException("字符串转义不完整")
                        when (val e = src[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > src.length) throw ParseException("\\u 转义不完整")
                                val hex = src.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: throw ParseException("\\u 转义不合法")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> throw ParseException("不支持的转义 \\$e")
                        }
                    }
                    else -> sb.append(c)
                }
            }
            throw ParseException("字符串没有结束")
        }

        private fun parseBoolean(): Boolean {
            return when {
                src.startsWith("true", pos) -> {
                    pos += 4
                    true
                }
                src.startsWith("false", pos) -> {
                    pos += 5
                    false
                }
                else -> throw ParseException("布尔值不合法（位置 $pos）")
            }
        }

        private fun parseNull(): Any? {
            if (!src.startsWith("null", pos)) throw ParseException("null 不合法（位置 $pos）")
            pos += 4
            return null
        }

        private fun parseNumber(): Any {
            val start = pos
            if (pos < src.length && src[pos] == '-') pos++
            while (pos < src.length && src[pos].isDigit()) pos++
            var isFloat = false
            if (pos < src.length && src[pos] == '.') {
                isFloat = true
                pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            if (pos < src.length && (src[pos] == 'e' || src[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < src.length && (src[pos] == '+' || src[pos] == '-')) pos++
                while (pos < src.length && src[pos].isDigit()) pos++
            }
            val raw = src.substring(start, pos)
            if (raw.isEmpty() || raw == "-") throw ParseException("数字不合法（位置 $start）")
            return if (isFloat) raw.toDoubleOrNull() ?: throw ParseException("数字不合法：$raw")
            else raw.toLongOrNull() ?: raw.toDoubleOrNull() ?: throw ParseException("数字不合法：$raw")
        }
    }

    private fun writeValue(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Double -> {
                if (value.isNaN() || value.isInfinite()) out.append("null") else out.append(trimDouble(value))
            }
            is Float -> {
                if (value.isNaN() || value.isInfinite()) out.append("null") else out.append(trimDouble(value.toDouble()))
            }
            is Number -> out.append(value.toString())
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, k?.toString() ?: "")
                    out.append(':')
                    writeValue(out, v)
                }
                out.append('}')
            }
            is Iterable<*> -> {
                out.append('[')
                var first = true
                for (item in value) {
                    if (!first) out.append(',')
                    first = false
                    writeValue(out, item)
                }
                out.append(']')
            }
            is Array<*> -> writeValue(out, value.asList())
            else -> writeString(out, value.toString())
        }
    }

    private fun trimDouble(value: Double): String {
        val rounded = Math.round(value * 10000.0) / 10000.0
        return if (rounded == rounded.toLong().toDouble()) rounded.toLong().toString() else rounded.toString()
    }

    private fun writeString(out: StringBuilder, text: String) {
        out.append('"')
        for (c in text) {
            when (c) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (c.code < 0x20 || c.code == 0x7F) {
                    out.append("\\u").append("%04x".format(c.code))
                } else {
                    out.append(c)
                }
            }
        }
        out.append('"')
    }
}

/** 从解析结果里取字符串/布尔/长整型的小工具。 */
fun Map<String, Any?>.str(key: String): String? = when (val v = this[key]) {
    is String -> v
    is Number, is Boolean -> v.toString()
    else -> null
}

fun Map<String, Any?>.bool(key: String): Boolean? = when (val v = this[key]) {
    is Boolean -> v
    is String -> v.equals("true", ignoreCase = true) || v == "1"
    is Number -> v.toInt() != 0
    else -> null
}

fun Map<String, Any?>.long(key: String): Long? = when (val v = this[key]) {
    is Long -> v
    is Int -> v.toLong()
    is Number -> v.toLong()
    is String -> v.trim().toLongOrNull()
    else -> null
}

fun Map<String, Any?>.double(key: String): Double? = when (val v = this[key]) {
    is Number -> v.toDouble()
    is String -> v.trim().toDoubleOrNull()
    else -> null
}
