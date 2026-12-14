package com.asciibaker.player

/** Minimal dependency-free JSON parser: objects, arrays, strings, numbers,
 *  true/false/null. The .asciianim manifest is the only input, so no
 *  streaming or lazy parsing is needed. */
object Json {
    fun parse(text: String): Any? = Parser(text).apply { skipWs() }.let {
        val v = it.readValue()
        it.skipWs()
        require(it.pos == it.text.length) { "trailing JSON at ${it.pos}" }
        v
    }

    @Suppress("UNCHECKED_CAST")
    fun obj(text: String): Map<String, Any?> = parse(text) as Map<String, Any?>

    private class Parser(val text: String) {
        var pos = 0

        fun skipWs() {
            while (pos < text.length && text[pos].isWhitespace()) pos++
        }

        fun readValue(): Any? {
            skipWs()
            require(pos < text.length) { "unexpected end of JSON" }
            return when (val c = text[pos]) {
                '{' -> readObject()
                '[' -> readArray()
                '"' -> readString()
                't', 'f' -> readBool()
                'n' -> readNull()
                else -> readNumber()
            }
        }

        private fun readObject(): Map<String, Any?> {
            expect('{')
            val out = LinkedHashMap<String, Any?>()
            skipWs()
            if (peek() == '}') { pos++; return out }
            while (true) {
                skipWs()
                val key = readString()
                expect(':')
                out[key] = readValue()
                skipWs()
                when (text[pos]) {
                    ',' -> pos++
                    '}' -> { pos++; return out }
                    else -> error("bad object at $pos")
                }
            }
            @Suppress("UNREACHABLE_CODE")
            error("unreachable")
        }

        private fun readArray(): List<Any?> {
            expect('[')
            val out = ArrayList<Any?>()
            skipWs()
            if (peek() == ']') { pos++; return out }
            while (true) {
                out.add(readValue())
                skipWs()
                when (text[pos]) {
                    ',' -> pos++
                    ']' -> { pos++; return out }
                    else -> error("bad array at $pos")
                }
            }
        }

        private fun readString(): String {
            expect('"')
            val sb = StringBuilder()
            while (true) {
                val c = text[pos++]
                if (c == '"') return sb.toString()
                if (c == '\\') {
                    when (val e = text[pos++]) {
                        '"' -> sb.append('"')
                        '\\' -> sb.append('\\')
                        '/' -> sb.append('/')
                        'b' -> sb.append('\b')
                        'n' -> sb.append('\n')
                        'r' -> sb.append('\r')
                        't' -> sb.append('\t')
                        'u' -> {
                            sb.append(text.substring(pos, pos + 4).toInt(16).toChar())
                            pos += 4
                        }
                        else -> error("bad escape \\$e")
                    }
                } else sb.append(c)
            }
        }

        private fun readBool(): Boolean {
            if (text.startsWith("true", pos)) { pos += 4; return true }
            if (text.startsWith("false", pos)) { pos += 5; return false }
            error("bad literal at $pos")
        }

        private fun readNull(): Nothing? {
            if (text.startsWith("null", pos)) { pos += 4; return null }
            error("bad literal at $pos")
        }

        private fun readNumber(): Number {
            val start = pos
            if (peek() == '-' || peek() == '+') pos++
            while (pos < text.length &&
                (text[pos].isDigit() || text[pos] in ".eE+-")) pos++
            val s = text.substring(start, pos)
            return if ('.' in s || 'e' in s || 'E' in s) s.toDouble() else s.toLong()
        }

        private fun peek(): Char = text[pos]
        private fun expect(c: Char) {
            require(pos < text.length && text[pos] == c) { "expected $c at $pos" }
            pos++
        }
    }
}