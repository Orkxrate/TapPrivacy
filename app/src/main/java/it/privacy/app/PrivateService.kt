package it.privacy.app

// Import risultato servizio numero privato (tipo Whooming).
// Nessuna API pubblica: il numero arriva da notifica app/email del servizio
// o da incolla manuale. Parser puro, testabile senza telefono.

data class PrivateServiceResult(
    val number: String,
    val timeText: String = "",
    val masked: Boolean = false
)

object PrivateServiceParser {
    const val WHOOMING_PACKAGE = "com.whooming.WhoomingMobile"

    // Numeri di servizio/deviazione noti: mai scambiarli per il chiamante.
    private val serviceNumbers = setOf(
        "+390694802015", "+390694500075", "0694802015", "0694500075"
    )

    private val keywords = listOf(
        "whooming", "numero privato", "chiamata anonima", "anonimo", "anonima",
        "private number", "anonymous call", "caller", "chiamante"
    )

    /** True se il testo sembra un risultato del servizio (non altra posta). */
    fun looksLikeServiceResult(text: String, fromWhoomingApp: Boolean): Boolean {
        if (fromWhoomingApp) return true
        val low = text.lowercase()
        return keywords.any { low.contains(it) }
    }

    private fun digitsOf(s: String) = s.count { it.isDigit() }

    fun parse(text: String): PrivateServiceResult? {
        val clean = text.replace('\u00A0', ' ').trim()
        if (clean.isEmpty()) return null
        val timeText = extractTime(clean)

        // Candidati: numeri interi e numeri mascherati (ultime cifre X/*).
        val candidateRegex = Regex("""\+?\d[\d\s\-().]{5,}\d(?:[\s\-]*[xX*]{2,})?|\+?\d{3,}[\s\-]*[xX*]{2,}""")
        data class Cand(val raw: String, val score: Int, val masked: Boolean)
        val cands = mutableListOf<Cand>()
        for (m in candidateRegex.findAll(clean)) {
            val raw = m.value.trim()
            val masked = raw.any { it == 'x' || it == 'X' || it == '*' }
            val digits = digitsOf(raw)
            if (!masked && digits !in 7..15) continue
            if (masked && digits < 3) continue
            val normalized = if (masked) raw.replace(Regex("[\\s\\-().]"), "")
            else CallRules.normalize(raw)
            if (!masked && normalized.isEmpty()) continue
            if (normalized in serviceNumbers || raw.replace(Regex("[\\s\\-().]"), "") in serviceNumbers) continue
            // Date/orari non sono numeri: scarta candidati che sono la data trovata.
            if (timeText.isNotEmpty() && timeText.contains(raw)) continue
            var score = digits
            val before = clean.substring(maxOf(0, m.range.first - 60), m.range.first).lowercase()
            if (listOf("numero", "chiamante", "caller", "number", "da:", "from", "chiamata da")
                    .any { before.contains(it) }) score += 50
            if (listOf("deviazione", "servizio", "forwarding", "service number")
                    .any { before.contains(it) }) score -= 80
            if (raw.startsWith("+")) score += 10
            if (masked) score -= 5
            cands.add(Cand(if (masked) normalized else normalized, score, masked))
        }
        val best = cands.maxByOrNull { it.score } ?: return null
        if (best.score < 0) return null
        return PrivateServiceResult(best.raw, timeText, best.masked)
    }

    private fun extractTime(text: String): String {
        val dateTime = Regex("""\b\d{1,2}[/.\-]\d{1,2}(?:[/.\-]\d{2,4})?(?:\s+(?:alle|at|ore)?\s*\d{1,2}:\d{2}(?::\d{2})?)?""")
        val timeOnly = Regex("""\b(?:alle|at|ore)\s+\d{1,2}:\d{2}(?::\d{2})?""", RegexOption.IGNORE_CASE)
        return dateTime.find(text)?.value?.trim()
            ?: timeOnly.find(text)?.value?.trim()
            ?: ""
    }
}
