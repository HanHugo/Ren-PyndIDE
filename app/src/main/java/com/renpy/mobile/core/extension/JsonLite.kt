package com.renpy.mobile.core.extension

/**
 * 纯 JVM 轻量 JSON 解析/序列化（内核与扩展台账专用，不依赖 Android 的 org.json，可直接跑主机单元测试）。
 * 支持 object / array / string（含转义与 unicode）/ number / boolean / null。
 */
object JsonLite {

    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.parseValue()
        p.skipWs()
        if (p.pos < text.length) throw IllegalArgumentException("JSON 尾部有多余字符（位置 ${p.pos}）")
        return v
    }

    fun parseObject(text: String): Map<String, Any?> =
        parse(text) as? Map<String, Any?> ?: throw IllegalArgumentException("JSON 根节点不是对象")

    fun stringify(value: Any?): String {
        val sb = StringBuilder()
        writeValue(value, sb)
        return sb.toString()
    }

    @Suppress("UNCHECKED_CAST")
    private fun writeValue(v: Any?, sb: StringBuilder) {
        when (v) {
            null -> sb.append("null")
            is String -> writeString(v, sb)
            is Boolean, is Int, is Long -> sb.append(v.toString())
            is Number -> sb.append(v.toDouble().toString())
            is Map<*, *> -> {
                sb.append('{')
                var first = true
                for ((k, value) in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeString(k.toString(), sb)
                    sb.append(':')
                    writeValue(value, sb)
                }
                sb.append('}')
            }
            is Iterable<*> -> {
                sb.append('[')
                var first = true
                for (item in v) {
                    if (!first) sb.append(',')
                    first = false
                    writeValue(item, sb)
                }
                sb.append(']')
            }
            else -> writeString(v.toString(), sb)
        }
    }

    private fun writeString(s: String, sb: StringBuilder) {
        sb.append('"')
        for (c in s) {
            when (c) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                else -> if (c < ' ') sb.append(String.format("\\u%04x", c.code)) else sb.append(c)
            }
        }
        sb.append('"')
    }

    private class Parser(private val s: String) {
        var pos = 0

        fun skipWs() {
            while (pos < s.length && s[pos].isWhitespace()) pos++
        }

        private fun expect(c: Char) {
            skipWs()
            if (pos >= s.length || s[pos] != c) throw IllegalArgumentException("JSON 期望 '$c'，位置 $pos")
            pos++
        }

        fun parseValue(): Any? {
            skipWs()
            if (pos >= s.length) throw IllegalArgumentException("JSON 意外结束")
            return when (s[pos]) {
                '{' -> parseObj()
                '[' -> parseArr()
                '"' -> parseStr()
                't' -> parseLiteral("true", true)
                'f' -> parseLiteral("false", false)
                'n' -> parseLiteral("null", null)
                else -> parseNum()
            }
        }

        private fun parseLiteral(word: String, value: Any?): Any? {
            if (!s.startsWith(word, pos)) throw IllegalArgumentException("JSON 非法字面量，位置 $pos")
            pos += word.length
            return value
        }

        private fun parseObj(): Map<String, Any?> {
            expect('{')
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (pos < s.length && s[pos] == '}') { pos++; return out }
            while (true) {
                skipWs()
                val key = parseStr()
                expect(':')
                out[key] = parseValue()
                skipWs()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect('}')
                return out
            }
        }

        private fun parseArr(): List<Any?> {
            expect('[')
            val out = ArrayList<Any?>()
            skipWs()
            if (pos < s.length && s[pos] == ']') { pos++; return out }
            while (true) {
                out.add(parseValue())
                skipWs()
                if (pos < s.length && s[pos] == ',') { pos++; continue }
                expect(']')
                return out
            }
        }

        private fun parseStr(): String {
            skipWs()
            if (pos >= s.length || s[pos] != '"') throw IllegalArgumentException("JSON 期望字符串，位置 $pos")
            pos++
            val sb = StringBuilder()
            while (pos < s.length) {
                val c = s[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    if (pos >= s.length) throw IllegalArgumentException("JSON 转义不完整")
                    when (val esc = s[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'b' -> sb.append('\b')
                        'f' -> sb.append('\u000C')
                        'u' -> {
                            if (pos + 4 > s.length) throw IllegalArgumentException("JSON unicode 转义不完整")
                            sb.append(s.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> throw IllegalArgumentException("未知 JSON 转义 \\$esc")
                    }
                } else {
                    sb.append(c)
                }
            }
            throw IllegalArgumentException("JSON 字符串未闭合")
        }

        private fun parseNum(): Any? {
            val start = pos
            while (pos < s.length && (s[pos] in '0'..'9' || s[pos] == '-' || s[pos] == '+' || s[pos] == '.' || s[pos] == 'e' || s[pos] == 'E')) pos++
            if (start == pos) throw IllegalArgumentException("JSON 非法值，位置 $pos")
            val tok = s.substring(start, pos)
            return tok.toLongOrNull() ?: tok.toDoubleOrNull()
                ?: throw IllegalArgumentException("JSON 非法数字 $tok")
        }
    }
}
