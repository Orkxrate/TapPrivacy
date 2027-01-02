package it.privacy.app

import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// Vc15: snapshot sistema Privacy completo e ripristino verificato.
// Logica pura: encoding JSON con checksum, validazione stretta e esito semplice.

data class PrivacySnapshotEntry(
    val pkg: String,
    val label: String,
    val perm: PrivPerm,
    // Formato esistente: perm:android.permission...=0/1;op:CAMERA=mode
    val state: String
) {
    val key: GrantKey get() = GrantKey(pkg, perm)
}

data class PrivacySystemSnapshot(
    val createdAt: Long,
    val complete: Boolean,
    val legacy: Boolean = false,
    val restoredAt: Long = 0L,
    val global: Map<PrivPerm, Boolean?> = emptyMap(),
    val entries: List<PrivacySnapshotEntry> = emptyList(),
    val backend: PrivBackend = PrivBackend.AUTO,
    val delaySec: Int = 15,
    val globalCamera: Boolean = true,
    val globalMicrophone: Boolean = true,
    val globalLocation: Boolean = true,
    val rules: List<PrivacyRule> = emptyList(),
    val exceptions: List<PrivacyRule> = emptyList()
) {
    val appCount: Int get() = entries.map { it.pkg }.distinct().size
    val unknownGlobals: List<PrivPerm>
        get() = PrivPerm.values().filter { global[it] == null }
    val isCompleteNow: Boolean
        get() = complete && !legacy && unknownGlobals.isEmpty() &&
            entries.all { PrivacySnapshotCodec.validEntry(it) }

    /**
     * Testo vero sui consensi: la copia automatica salva i sensori
     * globali; consensi app solo se presenti davvero nella copia
     * (vecchia/importata). Mai promettere consensi non salvati.
     */
    fun summary(lang: String = "it"): String {
        val locale = when (lang) {
            "it" -> Locale.ITALIAN; "es" -> Locale("es"); "fr" -> Locale.FRENCH
            "de" -> Locale.GERMAN; "pt" -> Locale("pt"); else -> Locale.ENGLISH
        }
        fun fmt(at: Long) = SimpleDateFormat("d MMMM yyyy HH:mm", locale).format(Date(at))
        val date = if (createdAt > 0) fmt(createdAt)
            else I18n.text(lang, "data non nota", "unknown date")
        val restored = if (restoredAt > 0)
            I18n.text(lang, " Già rimessa il %s.", " Already restored on %s.")
                .format(fmt(restoredAt))
        else ""
        val consents = if (entries.isEmpty())
            I18n.text(lang,
                " Nessun consenso app salvato: Tap Privacy non tocca i permessi delle app.",
                " No app consents saved: Tap Privacy does not touch app permissions.")
        else
            I18n.text(lang,
                " Più %d consensi salvati di %d app.",
                " Plus %d saved consents from %d apps.")
                .format(entries.size, appCount)
        return if (isCompleteNow)
            I18n.text(lang,
                "Copia di sicurezza completa del %s: posso rimettere i sensori globali come erano.",
                "Complete safety copy from %s: I can restore the global sensors as they were.")
                .format(date) + consents + restored
        else
            I18n.text(lang,
                "Copia vecchia o incompleta (%s): posso rimettere solo i sensori noti.",
                "Old or incomplete copy (%s): I can restore only the known sensors.")
                .format(date) + consents +
            I18n.text(lang,
                " I consensi mai salvati non posso inventarli.",
                " Consents never saved cannot be invented.") + restored
    }
}

data class PrivacyRestoreOutcome(
    val okCount: Int,
    val failures: List<String>,
    val completeSnapshot: Boolean,
    val automationOff: Boolean = true,
    val actualOpen: Boolean? = null
) {
    val success: Boolean get() = failures.isEmpty() && completeSnapshot && automationOff

    // Mai cancellare snapshot dopo ripristino parziale/incompleto.
    val keepSnapshot: Boolean get() = !success

    fun simpleText(): String {
        if (success) return "Tutto rimesso come prima ✓ Ho controllato $okCount voci sul telefono. " +
            "Tap Privacy automatico è spento e la copia di sicurezza resta salvata."
        val shown = failures.take(8).map { failure ->
            when {
                failure.contains("backend", true) || failure.contains("Shizuku", true) ||
                    failure.contains("root", true) ->
                    "Aiuto telefono non pronto: completa la preparazione Shizuku/root in alto, poi riprova"
                else -> failure
            }
        }.distinct()
        val extra = if (failures.size > shown.size)
            "\n…e altre ${failures.size - shown.size} voci da sistemare." else ""
        val incomplete = if (!completeSnapshot)
            "\nLa copia è vecchia o incompleta: il ripristino copre solo sensori noti " +
            "e consensi davvero salvati; quelli mai salvati non posso inventarli." else ""
        val details = if (shown.isEmpty()) "" else
            "\nResta da sistemare:\n" + shown.joinToString("\n") { "• $it" } + extra
        return "Rimesso solo in parte: $okCount voci controllate, ${failures.size} non riuscite. " +
            "Tap Privacy automatico è spento e la copia di sicurezza non è stata cancellata." +
            details + incomplete +
            "\nCosa fare: completa la preparazione in alto e tocca di nuovo “Ripristina tutto come prima”."
    }
}

object PrivacySnapshotCodec {
    const val VERSION = 1
    const val MAX_BYTES = 2_000_000
    const val MAX_ENTRIES = 3000

    private fun esc(s: String): String {
        val sb = StringBuilder()
        for (ch in s) when (ch) {
            '"' -> sb.append("\\\"")
            '\\' -> sb.append("\\\\")
            '\n' -> sb.append("\\n")
            '\r' -> sb.append("\\r")
            '\t' -> sb.append("\\t")
            else -> if (ch.code < 0x20) sb.append(String.format("\\u%04x", ch.code)) else sb.append(ch)
        }
        return sb.toString()
    }
    private fun q(s: String) = "\"" + esc(s) + "\""

    fun checksum(data: String): String =
        MessageDigest.getInstance("SHA-256").digest(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    fun validState(perm: PrivPerm, state: String): Boolean {
        if (state.isBlank() || state.length > 1000) return false
        val parts = state.split(";").filter { it.isNotBlank() }
        if (parts.isEmpty()) return false
        val seen = mutableSetOf<String>()
        return parts.all { part ->
            when {
                part.startsWith("perm:") -> {
                    val name = part.removePrefix("perm:").substringBefore("=")
                    val value = part.substringAfter("=", "")
                    name in perm.androidPerms && value in setOf("0", "1") && seen.add("perm:$name")
                }
                part.startsWith("op:") -> {
                    val name = part.removePrefix("op:").substringBefore("=")
                    val mode = part.substringAfter("=", "").toIntOrNull()
                    name in perm.appOps && mode != null && mode in -10..10 && seen.add("op:$name")
                }
                else -> false
            }
        }
    }

    fun validEntry(entry: PrivacySnapshotEntry): Boolean =
        PrivacyRules.isCommandable(entry.pkg) && entry.label.length <= 80 &&
            validState(entry.perm, entry.state)

    private fun ruleJson(rule: PrivacyRule): String =
        "{\"pkg\":${q(rule.pkg)},\"label\":${q(rule.label)},\"camera\":${rule.camera}," +
            "\"mic\":${rule.microphone},\"loc\":${rule.location}," +
            "\"excCall\":${rule.exceptionCall},\"excNav\":${rule.exceptionNav}}"

    fun encodeData(s: PrivacySystemSnapshot): String {
        val global = PrivPerm.values().joinToString(",") { perm ->
            "${q(perm.name)}:${when (s.global[perm]) { true -> "true"; false -> "false"; null -> "null" }}"
        }
        val entries = s.entries.sortedWith(compareBy({ it.pkg }, { it.perm.ordinal }))
            .joinToString(",") { e ->
                "{\"pkg\":${q(e.pkg)},\"label\":${q(e.label)},\"perm\":${q(e.perm.name)}," +
                    "\"state\":${q(e.state)}}"
            }
        return "{\"createdAt\":${s.createdAt},\"complete\":${s.complete},\"legacy\":${s.legacy}," +
            "\"restoredAt\":${s.restoredAt},\"global\":{$global},\"entries\":[$entries]," +
            "\"backend\":${q(s.backend.name)},\"delaySec\":${s.delaySec.coerceIn(0, 300)}," +
            "\"globalCamera\":${s.globalCamera},\"globalMicrophone\":${s.globalMicrophone}," +
            "\"globalLocation\":${s.globalLocation}," +
            "\"rules\":[${PrivacyRules.dedupeRules(s.rules).joinToString(",") { ruleJson(it) }}]," +
            "\"exceptions\":[${PrivacyRules.dedupeRules(s.exceptions).joinToString(",") { ruleJson(it) }}]}"
    }

    fun encode(s: PrivacySystemSnapshot, exportedAt: Long = System.currentTimeMillis()): String {
        val data = encodeData(s)
        return "{\"app\":\"TapPrivacy\",\"kind\":\"privacy-snapshot\",\"version\":$VERSION," +
            "\"exportedAt\":$exportedAt,\"checksum\":${q(checksum(data))},\"data\":$data}"
    }

    private fun map(v: Any?): Map<*, *> = v as? Map<*, *> ?: emptyMap<String, Any?>()
    private fun bool(m: Map<*, *>, k: String, def: Boolean): Boolean = (m[k] as? Boolean) ?: def
    private fun long(m: Map<*, *>, k: String): Long = (m[k] as? Number)?.toLong() ?: 0L
    private fun str(m: Map<*, *>, k: String): String = (m[k] as? String) ?: ""

    private fun rules(raw: Any?): List<PrivacyRule> {
        val list = raw as? List<*> ?: return emptyList()
        if (list.size > 200) throw IllegalArgumentException("Snapshot con troppe regole")
        return PrivacyRules.dedupeRules(list.map { item ->
            val m = map(item)
            PrivacyRule(
                pkg = str(m, "pkg"),
                label = str(m, "label").replace("\n", " ").take(80),
                camera = bool(m, "camera", false),
                microphone = bool(m, "mic", false),
                location = bool(m, "loc", false),
                exceptionCall = bool(m, "excCall", true),
                exceptionNav = bool(m, "excNav", true)
            )
        })
    }

    fun decode(text: String): PrivacySystemSnapshot {
        if (text.toByteArray(Charsets.UTF_8).size > MAX_BYTES)
            throw IllegalArgumentException("File snapshot troppo grande")
        val root = JsonMini.parse(text) as? Map<*, *>
            ?: throw IllegalArgumentException("File snapshot non valido")
        if ((root["app"] != "TapPrivacy" && root["app"] != "Privacy" && root["app"] != "FiltroSpam") || root["kind"] != "privacy-snapshot")
            throw IllegalArgumentException("Non è un backup Tap Privacy")
        val version = (root["version"] as? Number)?.toInt()
            ?: throw IllegalArgumentException("Versione snapshot mancante")
        if (version != VERSION) throw IllegalArgumentException("Versione snapshot $version non supportata")
        val data = map(root["data"])
        if (data.isEmpty()) throw IllegalArgumentException("Dati snapshot mancanti")
        val globalMap = map(data["global"])
        val global = PrivPerm.values().associateWith { perm ->
            when (globalMap[perm.name]) { true -> true; false -> false; else -> null }
        }
        val rawEntries = data["entries"] as? List<*>
            ?: throw IllegalArgumentException("Consensi snapshot mancanti")
        if (rawEntries.size > MAX_ENTRIES) throw IllegalArgumentException("Snapshot con troppe app/consensi")
        val seen = mutableSetOf<GrantKey>()
        val entries = rawEntries.map { item ->
            val m = map(item)
            val perm = try { PrivPerm.valueOf(str(m, "perm")) }
                catch (e: Exception) { throw IllegalArgumentException("Sensore non valido nello snapshot") }
            val entry = PrivacySnapshotEntry(
                pkg = str(m, "pkg").trim(),
                label = str(m, "label").replace("\n", " ").trim().take(80),
                perm = perm,
                state = str(m, "state").trim()
            )
            if (!validEntry(entry)) throw IllegalArgumentException("Consenso non valido nello snapshot: ${entry.pkg}")
            if (!seen.add(entry.key)) throw IllegalArgumentException("Consenso duplicato nello snapshot: ${entry.pkg}")
            entry
        }
        val backend = try { PrivBackend.valueOf(str(data, "backend").ifEmpty { "AUTO" }) }
            catch (e: Exception) { throw IllegalArgumentException("Backend non valido nello snapshot") }
        val snapshot = PrivacySystemSnapshot(
            createdAt = long(data, "createdAt"),
            complete = bool(data, "complete", false),
            legacy = bool(data, "legacy", false),
            restoredAt = long(data, "restoredAt"),
            global = global,
            entries = entries,
            backend = backend,
            delaySec = ((data["delaySec"] as? Number)?.toInt() ?: 15).coerceIn(0, 300),
            globalCamera = bool(data, "globalCamera", true),
            globalMicrophone = bool(data, "globalMicrophone", true),
            globalLocation = bool(data, "globalLocation", true),
            rules = rules(data["rules"]),
            exceptions = rules(data["exceptions"])
        )
        val expected = root["checksum"] as? String
            ?: throw IllegalArgumentException("Checksum snapshot mancante")
        if (checksum(encodeData(snapshot)) != expected.lowercase())
            throw IllegalArgumentException("Checksum snapshot non coincide: file danneggiato o modificato")
        return snapshot
    }
}
