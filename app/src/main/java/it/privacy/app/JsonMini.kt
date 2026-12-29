package it.privacy.app

object JsonMini {
    fun parse(text: String): Any? {
        val p = Parser(text)
        val v = p.value()
        p.ws()
        if (!p.end()) throw IllegalArgumentException("Contenuto extra nel file")
        return v
    }

    private class Parser(private val s: String) {
        private var i = 0
        private var depth = 0
        fun end() = i >= s.length
        fun ws() { while (i < s.length && s[i] in " \t\n\r") i++ }
        private fun peek(): Char {
            ws()
            if (end()) throw IllegalArgumentException("File troncato")
            return s[i]
        }
        fun value(): Any? {
            // File ostile annidato in profondità: rifiuta prima dello stack overflow.
            if (++depth > 32) throw IllegalArgumentException("File troppo annidato")
            try {
                return when (peek()) {
                    '{' -> obj()
                    '[' -> arr()
                    '"' -> str()
                    't' -> lit("true", true)
                    'f' -> lit("false", false)
                    'n' -> lit("null", null)
                    else -> num()
                }
            } finally { depth-- }
        }
        private fun lit(word: String, v: Any?): Any? {
            if (!s.startsWith(word, i)) throw IllegalArgumentException("Valore non valido nel file")
            i += word.length
            return v
        }
        private fun obj(): Map<String, Any?> {
            i++; val out = LinkedHashMap<String, Any?>()
            if (peek() == '}') { i++; return out }
            while (true) {
                val k = str()
                if (peek() != ':') throw IllegalArgumentException("JSON non valido")
                i++
                out[k] = value()
                when (peek()) {
                    ',' -> i++
                    '}' -> { i++; return out }
                    else -> throw IllegalArgumentException("JSON non valido")
                }
            }
        }
        private fun arr(): List<Any?> {
            i++; val out = mutableListOf<Any?>()
            if (peek() == ']') { i++; return out }
            while (true) {
                out.add(value())
                when (peek()) {
                    ',' -> i++
                    ']' -> { i++; return out }
                    else -> throw IllegalArgumentException("JSON non valido")
                }
            }
        }
        private fun str(): String {
            if (peek() != '"') throw IllegalArgumentException("Stringa attesa nel file")
            i++; val sb = StringBuilder()
            while (i < s.length) {
                val ch = s[i++]
                when (ch) {
                    '"' -> return sb.toString()
                    '\\' -> {
                        if (i >= s.length) break
                        when (val e = s[i++]) {
                            '"' -> sb.append('"'); '\\' -> sb.append('\\'); '/' -> sb.append('/')
                            'b' -> sb.append('\b'); 'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n'); 'r' -> sb.append('\r'); 't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw IllegalArgumentException("Escape non valido")
                                sb.append(s.substring(i, i + 4).toInt(16).toChar()); i += 4
                            }
                            else -> throw IllegalArgumentException("Escape non valido: $e")
                        }
                    }
                    else -> sb.append(ch)
                }
            }
            throw IllegalArgumentException("Stringa non chiusa nel file")
        }
        private fun num(): Double {
            val start = i
            if (i < s.length && s[i] == '-') i++
            while (i < s.length && s[i] in "0123456789.eE+-") i++
            if (start == i) throw IllegalArgumentException("Numero atteso nel file")
            return s.substring(start, i).toDoubleOrNull()
                ?: throw IllegalArgumentException("Numero non valido nel file")
        }
    }
}
