package com.rs.ca2.sdk

internal object JsonText {
    fun obj(vararg fields: Pair<String, Any?>): String = encode(linkedMapOf(*fields))

    fun encode(value: Any?): String = when (value) {
        null -> "null"
        is String -> quote(value)
        is Boolean -> value.toString()
        is Int -> value.toString()
        is Long -> value.toString()
        is Double -> encodeDouble(value)
        is Float -> encodeDouble(value.toDouble())
        is Map<*, *> -> value.entries.joinToString(separator = ",", prefix = "{", postfix = "}") { (key, item) ->
            quote(key.toString()) + ":" + encode(item)
        }
        is Iterable<*> -> value.joinToString(separator = ",", prefix = "[", postfix = "]") { encode(it) }
        else -> throw IllegalArgumentException("Không ghi được ${value.javaClass.name}")
    }

    fun parse(text: String): Any? = JsonReader(text).parse()

    private fun encodeDouble(value: Double): String {
        if (value.isNaN() || value.isInfinite()) {
            throw IllegalArgumentException("Số JSON không hợp lệ")
        }
        if (value % 1.0 == 0.0 && value <= Long.MAX_VALUE && value >= Long.MIN_VALUE) {
            return value.toLong().toString()
        }
        return value.toString()
    }

    private fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        value.forEach { char ->
            when (char) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000C' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                else -> if (char < ' ') {
                    out.append("\\u%04x".format(char.code))
                } else {
                    out.append(char)
                }
            }
        }
        out.append('"')
        return out.toString()
    }
}

private class JsonReader(private val text: String) {
    private var index = 0

    fun parse(): Any? {
        val value = readValue()
        skip()
        if (index != text.length) {
            throw IllegalArgumentException("JSON thừa tại vị trí $index")
        }
        return value
    }

    private fun readValue(): Any? {
        skip()
        if (index >= text.length) throw IllegalArgumentException("JSON rỗng")
        return when (val char = text[index]) {
            '{' -> readObject()
            '[' -> readArray()
            '"' -> readString()
            't' -> literal("true", true)
            'f' -> literal("false", false)
            'n' -> literal("null", null)
            else -> if (char == '-' || char.isDigit()) readNumber() else {
                throw IllegalArgumentException("JSON không hợp lệ tại vị trí $index")
            }
        }
    }

    private fun readObject(): Map<String, Any?> {
        index++
        val fields = linkedMapOf<String, Any?>()
        skip()
        if (peek('}')) {
            index++
            return fields
        }
        while (true) {
            skip()
            val key = readString()
            skip()
            expect(':')
            fields[key] = readValue()
            skip()
            when {
                peek('}') -> {
                    index++
                    return fields
                }
                peek(',') -> index++
                else -> throw IllegalArgumentException("JSON thiếu dấu phẩy tại vị trí $index")
            }
        }
    }

    private fun readArray(): List<Any?> {
        index++
        val items = mutableListOf<Any?>()
        skip()
        if (peek(']')) {
            index++
            return items
        }
        while (true) {
            items.add(readValue())
            skip()
            when {
                peek(']') -> {
                    index++
                    return items
                }
                peek(',') -> index++
                else -> throw IllegalArgumentException("JSON thiếu dấu phẩy tại vị trí $index")
            }
        }
    }

    private fun readString(): String {
        expect('"')
        val out = StringBuilder()
        while (index < text.length) {
            when (val char = text[index++]) {
                '"' -> return out.toString()
                '\\' -> out.append(readEscape())
                else -> out.append(char)
            }
        }
        throw IllegalArgumentException("Chuỗi JSON chưa đóng")
    }

    private fun readEscape(): Char {
        if (index >= text.length) throw IllegalArgumentException("JSON cụt phần escape")
        return when (val char = text[index++]) {
            '"', '\\', '/' -> char
            'b' -> '\b'
            'f' -> '\u000C'
            'n' -> '\n'
            'r' -> '\r'
            't' -> '\t'
            'u' -> {
                if (index + 4 > text.length) throw IllegalArgumentException("JSON cụt mã unicode")
                val hex = text.substring(index, index + 4)
                index += 4
                hex.toInt(16).toChar()
            }
            else -> throw IllegalArgumentException("Escape JSON không hợp lệ")
        }
    }

    private fun readNumber(): Any {
        val start = index
        if (peek('-')) index++
        while (index < text.length && text[index].isDigit()) index++
        var decimal = false
        if (peek('.')) {
            decimal = true
            index++
            while (index < text.length && text[index].isDigit()) index++
        }
        if (index < text.length && (text[index] == 'e' || text[index] == 'E')) {
            decimal = true
            index++
            if (index < text.length && (text[index] == '+' || text[index] == '-')) index++
            while (index < text.length && text[index].isDigit()) index++
        }
        val raw = text.substring(start, index)
        if (raw == "-" || raw.endsWith(".") || raw.endsWith("+") || raw.endsWith("-")) {
            throw IllegalArgumentException("Số JSON không hợp lệ")
        }
        return if (decimal) raw.toDouble() else raw.toLong()
    }

    private fun literal(token: String, value: Any?): Any? {
        if (!text.startsWith(token, index)) {
            throw IllegalArgumentException("JSON không hợp lệ tại vị trí $index")
        }
        index += token.length
        return value
    }

    private fun skip() {
        while (index < text.length && text[index].isWhitespace()) index++
    }

    private fun peek(char: Char) = index < text.length && text[index] == char

    private fun expect(char: Char) {
        if (!peek(char)) throw IllegalArgumentException("JSON cần '$char' tại vị trí $index")
        index++
    }
}
