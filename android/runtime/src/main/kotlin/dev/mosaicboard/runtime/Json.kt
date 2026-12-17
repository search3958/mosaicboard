package dev.mosaicboard.runtime

/**
 * Minimal JSON reader/writer.
 *
 * mosaicboard only needs to read manifest.json and the locale JSON files, and to
 * write small JSON payloads (Device.info, storage entries). A tiny
 * dependency-free parser keeps the runtime identical on Android and in plain
 * JVM unit tests, where org.json is only a stub.
 */
object Json {

    class JsonException(message: String, val offset: Int = -1) : Exception(message)

    fun parse(text: String): Any? {
        val reader = Reader(text)
        reader.skipWhitespace()
        val value = reader.readValue(0)
        reader.skipWhitespace()
        if (!reader.eof()) reader.fail("Unexpected trailing content")
        return value
    }

    /** Parses a JSON object and fails with a readable error for anything else. */
    fun parseObject(text: String): Map<String, Any?> {
        val value = parse(text)
        if (value !is Map<*, *>) throw JsonException("Expected a JSON object")
        @Suppress("UNCHECKED_CAST")
        return value as Map<String, Any?>
    }

    fun stringify(value: Any?): String = buildString { writeValue(this, value) }

    /** JSON string literal for one text value. */
    fun quote(text: String): String = buildString { writeString(this, text) }

    private fun writeValue(out: StringBuilder, value: Any?) {
        when (value) {
            null -> out.append("null")
            is String -> writeString(out, value)
            is Boolean -> out.append(if (value) "true" else "false")
            is Int, is Long -> out.append(value.toString())
            is Number -> {
                val d = value.toDouble()
                if (d.isFinite() && d == Math.floor(d) && Math.abs(d) < 1e15) {
                    out.append(d.toLong().toString())
                } else {
                    out.append(d.toString())
                }
            }
            is Map<*, *> -> {
                out.append('{')
                var first = true
                for ((k, v) in value) {
                    if (!first) out.append(',')
                    first = false
                    writeString(out, k.toString())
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
            else -> writeString(out, value.toString())
        }
    }

    private fun writeString(out: StringBuilder, text: String) {
        out.append('"')
        for (ch in text) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                else -> if (ch < ' ') out.append("\\u%04x".format(ch.code)) else out.append(ch)
            }
        }
        out.append('"')
    }

    private class Reader(val src: String) {
        var index = 0
        fun eof() = index >= src.length
        fun fail(message: String): Nothing = throw JsonException("$message at offset $index", index)
        fun skipWhitespace() {
            while (!eof() && src[index] in " \t\n\r") index++
        }

        fun readValue(depth: Int): Any? {
            if (depth > 64) fail("JSON nesting is too deep")
            if (eof()) fail("Unexpected end of JSON")
            return when (val ch = src[index]) {
                '{' -> readObject(depth)
                '[' -> readArray(depth)
                '"' -> readString()
                't' -> readLiteral("true", true)
                'f' -> readLiteral("false", false)
                'n' -> readLiteral("null", null)
                else -> if (ch == '-' || ch.isDigit()) readNumber() else fail("Unexpected character '$ch'")
            }
        }

        fun readObject(depth: Int): Map<String, Any?> {
            index++ // {
            val out = LinkedHashMap<String, Any?>()
            skipWhitespace()
            if (!eof() && src[index] == '}') { index++; return out }
            while (true) {
                skipWhitespace()
                if (eof() || src[index] != '"') fail("Expected a string key")
                val key = readString()
                skipWhitespace()
                if (eof() || src[index] != ':') fail("Expected ':'")
                index++
                skipWhitespace()
                out[key] = readValue(depth + 1)
                skipWhitespace()
                if (eof()) fail("Unterminated object")
                when (src[index]) {
                    ',' -> index++
                    '}' -> { index++; return out }
                    else -> fail("Expected ',' or '}'")
                }
            }
        }

        fun readArray(depth: Int): List<Any?> {
            index++ // [
            val out = ArrayList<Any?>()
            skipWhitespace()
            if (!eof() && src[index] == ']') { index++; return out }
            while (true) {
                skipWhitespace()
                out.add(readValue(depth + 1))
                skipWhitespace()
                if (eof()) fail("Unterminated array")
                when (src[index]) {
                    ',' -> index++
                    ']' -> { index++; return out }
                    else -> fail("Expected ',' or ']'")
                }
            }
        }

        fun readString(): String {
            val out = StringBuilder()
            index++ // opening quote
            while (true) {
                if (eof()) fail("Unterminated string")
                val ch = src[index++]
                when (ch) {
                    '"' -> return out.toString()
                    '\\' -> {
                        if (eof()) fail("Unterminated escape")
                        when (val esc = src[index++]) {
                            '"' -> out.append('"')
                            '\\' -> out.append('\\')
                            '/' -> out.append('/')
                            'b' -> out.append('\b')
                            'f' -> out.append('\u000C')
                            'n' -> out.append('\n')
                            'r' -> out.append('\r')
                            't' -> out.append('\t')
                            'u' -> {
                                if (index + 4 > src.length) fail("Invalid \\u escape")
                                val hex = src.substring(index, index + 4)
                                val code = hex.toIntOrNull(16) ?: fail("Invalid \\u escape")
                                out.append(code.toChar())
                                index += 4
                            }
                            else -> fail("Invalid escape '\\$esc'")
                        }
                    }
                    else -> out.append(ch)
                }
            }
        }

        fun readNumber(): Double {
            val start = index
            if (!eof() && src[index] == '-') index++
            while (!eof() && src[index].isDigit()) index++
            if (!eof() && src[index] == '.') {
                index++
                while (!eof() && src[index].isDigit()) index++
            }
            if (!eof() && (src[index] == 'e' || src[index] == 'E')) {
                index++
                if (!eof() && (src[index] == '+' || src[index] == '-')) index++
                while (!eof() && src[index].isDigit()) index++
            }
            return src.substring(start, index).toDoubleOrNull() ?: fail("Invalid number")
        }

        fun <T> readLiteral(text: String, value: T): T {
            if (!src.startsWith(text, index)) fail("Invalid literal")
            index += text.length
            return value
        }
    }
}

// --- Small helpers used by the manifest / locale readers ------------------------

@Suppress("UNCHECKED_CAST")
fun Any?.asJsonObject(): Map<String, Any?>? = this as? Map<String, Any?>

fun Any?.asJsonArray(): List<Any?>? = this as? List<Any?>

fun Any?.asJsonString(): String? = when (this) {
    is String -> this
    is Number -> if (this is Int || this is Long) toString() else numberToString(toDouble())
    is Boolean -> toString()
    else -> null
}

fun Any?.asJsonNumber(): Double? = when (this) {
    is Number -> toDouble()
    is String -> toDoubleOrNull()
    else -> null
}

/** Formats a number the way JavaScript's String(number) does. */
fun numberToString(value: Double): String {
    if (!value.isFinite()) return value.toString()
    if (value == Math.floor(value) && Math.abs(value) < 1e15) return value.toLong().toString()
    return value.toString()
}
