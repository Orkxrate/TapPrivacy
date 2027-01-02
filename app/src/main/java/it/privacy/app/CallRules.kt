package it.privacy.app

// Filtro chiamate NON spam: solo singolo numero/contatto, sconosciuti,
// privati/anonimi. Niente prefissi, internazionali, ripetitive, orari.
data class LogEntry(
    val time: Long, val number: String, val action: String,
    val reason: String, val contactName: String, val isTest: Boolean = false,
    val kind: String = "call", val preview: String = "", val smsId: String = ""
)

enum class CallAction { PASS, SILENCE, BLOCK }

data class CallConfig(
    val enabled: Boolean = true,
    val unknownAction: CallAction = CallAction.SILENCE,
    val privateAction: CallAction = CallAction.BLOCK,
    // Singoli numeri/contatti filtrati: "Nome|numero" o solo numero.
    val filtered: List<String> = emptyList(),
    // Eccezioni che passano sempre (anche se sconosciute).
    val allowed: List<String> = emptyList()
)

data class CallDecision(val action: CallAction, val reason: String)

object CallRules {
    val emergencyNumbers = setOf("112", "911", "999", "000", "110", "118", "115", "113")

    /** Normalizza IT: +39/0039/nazionale -> +39..., altro resta +...; vuoto = privato. */
    fun normalize(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var s = raw.trim().lowercase()
        if (s in setOf("private", "unknown", "withheld", "anonymous", "-1", "-2", "privato", "sconosciuto")) return ""
        s = s.replace(Regex("[\\s\\-()./]"), "")
        if (s.startsWith("00")) s = "+" + s.drop(2)
        val digits = s.removePrefix("+")
        if (digits.isEmpty() || !digits.all { it.isDigit() }) return ""
        if (!s.startsWith("+")) {
            if ((s.startsWith("3") && s.length in 9..10) || (s.startsWith("0") && s.length in 9..11)) return "+39$s"
            return s
        }
        return s
    }

    fun isPrivate(raw: String?): Boolean = normalize(raw).isEmpty()
    fun isEmergency(raw: String?): Boolean {
        val clean = (raw ?: "").trim().replace(Regex("[\\s\\-()./]"), "")
        return clean in emergencyNumbers || normalize(raw).removePrefix("+") in emergencyNumbers
    }
    fun entryName(e: String): String = e.substringBefore("|", "").trim()
    fun entryNumber(e: String): String = if (e.contains("|")) e.substringAfter("|").trim() else e.trim()
    fun makeEntry(name: String, number: String): String {
        val n = name.replace("|", " ").replace("\n", " ").trim()
        val num = number.replace("|", " ").trim()
        return if (n.isEmpty()) num else "$n|$num"
    }
    fun dedupe(entries: List<String>): List<String> {
        val seen = mutableSetOf<String>(); val out = mutableListOf<String>()
        for (e in entries) {
            val key = normalize(entryNumber(e)).ifEmpty { e.trim().lowercase() }
            if (key.isNotEmpty() && seen.add(key)) out.add(e)
        }
        return out.take(500)
    }
    private fun matches(n: String, list: List<String>): String? =
        list.firstOrNull { normalize(entryNumber(it)) == n && n.isNotEmpty() }

    /** Sposta in una lista togliendo dall'opposta. */
    fun moveTo(target: List<String>, opposite: List<String>, entry: String): Pair<List<String>, List<String>> {
        val key = normalize(entryNumber(entry))
        val opp = if (key.isEmpty()) opposite else opposite.filter { normalize(entryNumber(it)) != key }
        return dedupe(target + entry) to opp
    }

    fun decide(config: CallConfig, raw: String?, isContact: Boolean, contactsKnown: Boolean): CallDecision {
        if (!config.enabled) return CallDecision(CallAction.PASS, "Filtro chiamate spento")
        if (isEmergency(raw)) return CallDecision(CallAction.PASS, "Emergenza: passa sempre")
        val n = normalize(raw)
        if (n.isNotEmpty()) matches(n, config.allowed)?.let {
            return CallDecision(CallAction.PASS, "Eccezione: ${entryName(it).ifEmpty { n }} passa sempre")
        }
        if (n.isNotEmpty()) matches(n, config.filtered)?.let {
            return CallDecision(CallAction.BLOCK, "Filtrato da te: ${entryName(it).ifEmpty { n }}")
        }
        if (n.isEmpty()) return CallDecision(config.privateAction, "Numero privato/anonimo")
        if (isContact) return CallDecision(CallAction.PASS, "Contatto in rubrica")
        if (contactsKnown) return CallDecision(config.unknownAction, "Numero sconosciuto, non in rubrica")
        return CallDecision(CallAction.PASS, "Rubrica non concessa: sconosciuti non filtrati")
    }

    const val PRIVATE_HONEST =
        "Numero privato: Android e l'operatore non rivelano il numero nascosto, " +
        "nessuna app può scoprirlo davvero. Tap Privacy può solo bloccarlo, " +
        "silenziarlo e segnare l'orario nel registro."
}

/** Chiamate dentro app (WhatsApp/Telegram/ecc.): solo notifiche chiamata. */
data class AppCallRule(
    val pkg: String,
    val label: String,
    val action: CallAction = CallAction.SILENCE,
    val contactsPass: Boolean = true
)
data class AppCallConfig(
    val enabled: Boolean = false,
    val rules: List<AppCallRule> = emptyList()
)

object AppCallRules {
    const val HONEST_LIMIT =
        "Limite onesto: Tap Privacy agisce solo sulla notifica chiamata Android. " +
        "Silenzia la rimanda, Blocca la cancella e cancella gli aggiornamenti; " +
        "non è un rifiuto telefonico vero: la chiamata dentro l'app può continuare " +
        "finché chi chiama chiude o rispondi/rifiuti nell'app. Niente messaggi letti."

    fun dedupe(rules: List<AppCallRule>): List<AppCallRule> {
        val seen = mutableSetOf<String>(); val out = mutableListOf<AppCallRule>()
        for (r in rules) {
            val pkg = r.pkg.trim()
            if (pkg.isEmpty() || pkg == "it.privacy.app" || !seen.add(pkg)) continue
            out.add(r.copy(pkg = pkg, label = r.label.replace("\n", " ").trim().take(60)))
        }
        return out.take(50)
    }

    /**
     * Gate metadati prima di leggere titolo/testo: categoria chiamata,
     * full-screen intent o canale chiaramente call/voip. Le notifiche
     * messaggio normali vengono ignorate senza leggerne il contenuto.
     */
    fun metadataLooksLikeCall(category: String?, hasFullScreenIntent: Boolean, channelId: String?): Boolean {
        if (category == "call" || hasFullScreenIntent) return true
        val ch = channelId.orEmpty().lowercase()
        return listOf("call", "voip", "incoming", "chiamat").any { it in ch }
    }

    /** Solo una chiamata che passa il filtro può aprire i sensori. */
    fun opensSensors(action: CallAction): Boolean = action == CallAction.PASS

    // Chiamata app silenziata/bloccata: il segnale audio da solo non deve
    // aprire il microfono finché quella chiamata squilla.
    const val SUPPRESS_MS = 10L * 60 * 1000
    fun suppressionActive(until: Long, now: Long): Boolean = until > now

    enum class CallTextKind { INCOMING, ONGOING, MISSED, UNKNOWN }
    fun callTextKind(title: String, text: String): CallTextKind {
        val s = (title + " " + text).lowercase()
        if (listOf("chiamata persa", "missed call", "llamada perdida",
                "appel manqué", "verpasster anruf", "chamada perdida").any { it in s })
            return CallTextKind.MISSED
        if (listOf("chiamata in corso", "ongoing call", "llamada en curso",
                "appel en cours", "laufender anruf", "chamada em curso").any { it in s })
            return CallTextKind.ONGOING
        return if (isIncomingCallText(title, text)) CallTextKind.INCOMING
            else CallTextKind.UNKNOWN
    }

    fun isIncomingCallText(title: String, text: String): Boolean {
        val s = (title + " " + text).lowercase()
        val missed = listOf("chiamata persa", "missed call", "llamada perdida",
            "appel manqué", "verpasster anruf", "chamada perdida").any { it in s }
        if (missed) return false
        val ongoing = listOf("chiamata in corso", "ongoing call", "llamada en curso",
            "appel en cours", "laufender anruf", "chamada em curso").any { it in s }
        if (ongoing) return false
        val incoming = listOf(
            "chiamata in arrivo", "chiamata vocale in arrivo", "videochiamata in arrivo", "in arrivo", "sta chiamando", "ti sta chiamando",
            "incoming voice call", "incoming video call", "incoming call", "is calling",
            "llamada entrante", "videollamada entrante", "appel entrant", "appel vidéo entrant",
            "eingehender anruf", "eingehender videoanruf", "chamada recebida", "videochamada recebida"
        ).any { it in s }
        // Categoria/full-screen già verificati dal gate: titolo solo = chiamante.
        return incoming || text.isBlank()
    }

    private fun nameKey(s: String): String =
        java.text.Normalizer.normalize(s.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "").replace(Regex("\\s+"), " ")

    fun matchesCaller(caller: String, entries: List<String>): Boolean {
        val callerName = nameKey(caller)
        val callerNumber = CallRules.normalize(caller)
        return entries.any { entry ->
            val entryName = nameKey(CallRules.entryName(entry))
            val entryNumber = CallRules.normalize(CallRules.entryNumber(entry))
            (entryName.isNotEmpty() && entryName == callerName) ||
                (callerNumber.isNotEmpty() && entryNumber == callerNumber) ||
                (entryName.isEmpty() && nameKey(CallRules.entryNumber(entry)) == callerName)
        }
    }

    fun decide(
        config: AppCallConfig,
        rule: AppCallRule?,
        caller: String,
        isContact: Boolean,
        filtered: List<String>,
        allowed: List<String>
    ): CallDecision {
        if (!config.enabled || rule == null)
            return CallDecision(CallAction.PASS, "Filtro chiamate app spento o app non scelta")
        if (CallRules.isEmergency(caller))
            return CallDecision(CallAction.PASS, "Emergenza: passa sempre")
        if (matchesCaller(caller, filtered))
            return CallDecision(rule.action, "Filtrato da te in ${rule.label.ifEmpty { rule.pkg }}")
        if (matchesCaller(caller, allowed))
            return CallDecision(CallAction.PASS, "Eccezione: passa sempre")
        if (rule.contactsPass && isContact)
            return CallDecision(CallAction.PASS, "Contatto in rubrica: passa")
        return CallDecision(rule.action,
            "Regola ${rule.label.ifEmpty { rule.pkg }}: ${rule.action.name.lowercase()} notifica chiamata")
    }
}
