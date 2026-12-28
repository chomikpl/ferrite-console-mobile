package com.rt950pro.repo.ultimate

import java.math.BigDecimal
import java.security.MessageDigest
import java.util.Locale
import java.util.zip.CRC32

/**
 * Strict, zero-dependency JSON parser and serializer for JVM + Android.
 * Guards against oversized or deeply nested malformed files and keeps object key order
 * so unknown fields survive import -> export round trips unchanged.
 */
object MiniJson {
    const val DEFAULT_MAX_CHARS: Int = 32 * 1024 * 1024
    const val MAX_DEPTH: Int = 64
    private const val MAX_VALUES: Int = 4_000_000

    fun parse(text: String, maxChars: Int = DEFAULT_MAX_CHARS): Any? {
        require(text.length <= maxChars) { "JSON too large (${text.length} chars, max $maxChars)" }
        val p = Parser(text)
        p.skipWs()
        val v = p.readValue(0)
        p.skipWs()
        if (p.pos != text.length) throw IllegalArgumentException("Trailing characters at offset ${p.pos}")
        return v
    }

    fun parseObject(text: String, maxChars: Int = DEFAULT_MAX_CHARS): MutableMap<String, Any?> {
        val v = parse(text, maxChars)
        return (v as? MutableMap<String, Any?>)
            ?: throw IllegalArgumentException("Expected JSON object at root, got ${typeName(v)}")
    }

    private fun typeName(v: Any?): String = when (v) {
        null -> "null"
        is Map<*, *> -> "object"
        is List<*> -> "array"
        is String -> "string"
        is Number -> "number"
        is Boolean -> "boolean"
        else -> v::class.simpleName ?: "unknown"
    }

    private class Parser(val s: String) {
        var pos: Int = 0
        private var valueCount: Int = 0

        fun skipWs() {
            while (pos < s.length) {
                when (s[pos]) {
                    ' ', '\t', '\n', '\r' -> pos++
                    else -> return
                }
            }
        }

        private fun err(msg: String): Nothing = throw IllegalArgumentException("$msg at offset $pos")

        private fun tick() {
            valueCount++
            if (valueCount > MAX_VALUES) err("Too many JSON values (limit $MAX_VALUES)")
        }

        fun readValue(depth: Int): Any? {
            if (depth > MAX_DEPTH) err("Maximum JSON nesting depth exceeded ($MAX_DEPTH)")
            tick()
            if (pos >= s.length) err("Unexpected end of input")
            return when (val c = s[pos]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                '-', in '0'..'9' -> readNumber()
                else -> err("Unexpected character '$c'")
            }
        }

        private fun readLiteral(lit: String, value: Any?): Any? {
            if (!s.startsWith(lit, pos)) err("Invalid literal, expected '$lit'")
            pos += lit.length
            return value
        }

        private fun readObject(depth: Int): MutableMap<String, Any?> {
            pos++ // {
            val map = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return map }
            while (true) {
                skipWs()
                if (pos >= s.length || s[pos] != '"') err("Expected object key string")
                val key = readString()
                skipWs()
                if (pos >= s.length || s[pos] != ':') err("Expected ':' after key '$key'")
                pos++
                skipWs()
                map[key] = readValue(depth + 1)
                skipWs()
                if (pos >= s.length) err("Unterminated object")
                when (s[pos]) {
                    ',' -> { pos++ }
                    '}' -> { pos++; return map }
                    else -> err("Expected ',' or '}' in object")
                }
            }
        }

        private fun readArray(depth: Int): MutableList<Any?> {
            pos++ // [
            val list = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return list }
            while (true) {
                skipWs()
                list.add(readValue(depth + 1))
                skipWs()
                if (pos >= s.length) err("Unterminated array")
                when (s[pos]) {
                    ',' -> { pos++ }
                    ']' -> { pos++; return list }
                    else -> err("Expected ',' or ']' in array")
                }
            }
        }

        private fun readString(): String {
            pos++ // "
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                when {
                    c == '"' -> return sb.toString()
                    c == '\\' -> {
                        if (pos >= s.length) err("Unterminated escape")
                        when (val e = s[pos++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (pos + 4 > s.length) err("Incomplete \\u escape")
                                val hex = s.substring(pos, pos + 4)
                                val code = hex.toIntOrNull(16) ?: err("Invalid \\u escape '$hex'")
                                sb.append(code.toChar())
                                pos += 4
                            }
                            else -> err("Invalid escape '\\$e'")
                        }
                    }
                    c.code < 0x20 -> err("Unescaped control character in string")
                    else -> sb.append(c)
                }
            }
            err("Unterminated string")
        }

        private fun readNumber(): Any {
            val start = pos
            if (s[pos] == '-') pos++
            if (pos >= s.length) err("Incomplete number")
            if (s[pos] == '0') {
                pos++
                if (pos < s.length && s[pos] in '0'..'9') err("Leading zeros not allowed")
            } else if (s[pos] in '1'..'9') {
                while (pos < s.length && s[pos] in '0'..'9') pos++
            } else {
                err("Invalid number")
            }
            var isFloat = false
            if (pos < s.length && s[pos] == '.') {
                isFloat = true
                pos++
                if (pos >= s.length || s[pos] !in '0'..'9') err("Expected digit after decimal point")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            if (pos < s.length && (s[pos] == 'e' || s[pos] == 'E')) {
                isFloat = true
                pos++
                if (pos < s.length && (s[pos] == '+' || s[pos] == '-')) pos++
                if (pos >= s.length || s[pos] !in '0'..'9') err("Expected digit in exponent")
                while (pos < s.length && s[pos] in '0'..'9') pos++
            }
            val token = s.substring(start, pos)
            if (!isFloat) {
                token.toLongOrNull()?.let { return it }
            }
            val d = token.toDoubleOrNull() ?: err("Invalid number '$token'")
            if (!d.isFinite()) err("Non-finite number '$token'")
            return d
        }
    }

    fun stringify(value: Any?, pretty: Boolean = false): String {
        val sb = StringBuilder()
        writeValue(sb, value, pretty, 0)
        return sb.toString()
    }

    private fun writeValue(sb: StringBuilder, v: Any?, pretty: Boolean, depth: Int) {
        if (depth > MAX_DEPTH + 4) throw IllegalArgumentException("Object graph too deep to serialize")
        when (v) {
            null -> sb.append("null")
            is Boolean -> sb.append(if (v) "true" else "false")
            is String -> writeString(sb, v)
            is Int, is Long, is Short, is Byte -> sb.append(v.toString())
            is Float -> {
                val d = v.toDouble()
                if (!d.isFinite()) sb.append("null") else sb.append(formatDouble(d))
            }
            is Double -> sb.append(if (v.isFinite()) formatDouble(v) else "null")
            is BigDecimal -> sb.append(v.stripTrailingZeros().toPlainString())
            is Number -> sb.append(v.toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) { sb.append('\n'); indent(sb, depth + 1) }
                    writeString(sb, k?.toString() ?: "null")
                    sb.append(if (pretty) ": " else ":")
                    writeValue(sb, value, pretty, depth + 1)
                }
                if (pretty && v.isNotEmpty()) { sb.append('\n'); indent(sb, depth) }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    if (pretty) { sb.append('\n'); indent(sb, depth + 1) }
                    writeValue(sb, item, pretty, depth + 1)
                }
                if (pretty && v is Collection<*> && v.isNotEmpty()) { sb.append('\n'); indent(sb, depth) }
                sb.append(']')
            }
            is IntArray -> writeValue(sb, v.toList(), pretty, depth)
            is LongArray -> writeValue(sb, v.toList(), pretty, depth)
            is BooleanArray -> writeValue(sb, v.toList(), pretty, depth)
            else -> throw IllegalArgumentException("Unsupported JSON value type: ${v::class.qualifiedName}")
        }
    }

    private fun formatDouble(d: Double): String {
        if (d == 0.0) return "0"
        return BigDecimal.valueOf(d).stripTrailingZeros().toPlainString()
    }

    private fun indent(sb: StringBuilder, depth: Int) {
        repeat(depth * 2) { sb.append(' ') }
    }

    private fun writeString(sb: StringBuilder, s: String) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> if (c.code < 0x20 || c.code == 0x2028 || c.code == 0x2029) {
                    sb.append(String.format(Locale.US, "\\u%04x", c.code))
                } else {
                    sb.append(c)
                }
            }
        }
        sb.append('"')
    }
}

@Suppress("UNCHECKED_CAST")
fun Any?.asJsonObjectOrNull(): MutableMap<String, Any?>? = this as? MutableMap<String, Any?>

@Suppress("UNCHECKED_CAST")
fun Any?.asJsonListOrNull(): List<Any?>? = this as? List<Any?>

fun Map<String, Any?>.str(key: String, default: String = ""): String = (this[key] as? String) ?: default
fun Map<String, Any?>.strOrNull(key: String): String? = this[key] as? String
fun Map<String, Any?>.int(key: String, default: Int = 0): Int = when (val v = this[key]) {
    is Number -> v.toInt()
    is String -> v.toIntOrNull() ?: default
    else -> default
}
fun Map<String, Any?>.long(key: String, default: Long = 0L): Long = when (val v = this[key]) {
    is Number -> v.toLong()
    is String -> v.toLongOrNull() ?: default
    else -> default
}
fun Map<String, Any?>.double(key: String, default: Double = 0.0): Double = when (val v = this[key]) {
    is Number -> v.toDouble()
    is String -> v.toDoubleOrNull() ?: default
    else -> default
}
fun Map<String, Any?>.bool(key: String, default: Boolean = false): Boolean = when (val v = this[key]) {
    is Boolean -> v
    is String -> v.toBooleanStrictOrNull() ?: default
    is Number -> v.toInt() != 0
    else -> default
}
@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.obj(key: String): MutableMap<String, Any?>? = this[key] as? MutableMap<String, Any?>

fun MutableMap<String, Any?>.objOrNew(key: String): MutableMap<String, Any?> =
    obj(key) ?: LinkedHashMap<String, Any?>().also { this[key] = it }

@Suppress("UNCHECKED_CAST")
fun Map<String, Any?>.list(key: String): List<Any?> = this[key] as? List<Any?> ?: emptyList()

fun Map<String, Any?>.stringList(key: String): List<String> =
    list(key).mapNotNull { it as? String }

fun Map<String, Any?>.intList(key: String): List<Int> =
    list(key).mapNotNull { (it as? Number)?.toInt() }

fun Map<String, Any?>.longList(key: String): List<Long> =
    list(key).mapNotNull { (it as? Number)?.toLong() }

fun Map<String, Any?>.strMap(key: String): Map<String, String> {
    val m = obj(key) ?: return emptyMap()
    return m.entries.associate { (k, v) -> k to (v as? String ?: MiniJson.stringify(v)) }
}

fun ByteArray.toHexLower(): String {
    val sb = StringBuilder(size * 2)
    for (b in this) sb.append(HEX_DIGITS[(b.toInt() ushr 4) and 0xF]).append(HEX_DIGITS[b.toInt() and 0xF])
    return sb.toString()
}

private val HEX_DIGITS = "0123456789abcdef".toCharArray()

fun String.hexToByteArrayOrNull(): ByteArray? {
    val clean = trim().replace(" ", "").replace(":", "")
    if (clean.length % 2 != 0) return null
    val out = ByteArray(clean.length / 2)
    for (i in out.indices) {
        val hi = clean[i * 2].digitToIntOrNull(16) ?: return null
        val lo = clean[i * 2 + 1].digitToIntOrNull(16) ?: return null
        out[i] = ((hi shl 4) or lo).toByte()
    }
    return out
}

fun sha256Bytes(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

fun sha256Hex(data: ByteArray): String = sha256Bytes(data).toHexLower()

fun sha256Hex(text: String): String = sha256Hex(text.encodeToByteArray())

fun crc32Of(data: ByteArray): Long {
    val c = CRC32()
    c.update(data)
    return c.value
}

/** Official radio_fingerprint: first 8 lowercase hex digits of SHA-256 over the 12-byte UID. */
fun radioFingerprintFromUid(uid12: ByteArray): String? {
    if (uid12.size != 12) return null
    return sha256Hex(uid12).take(8)
}
