package it.privacy.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

object Store {
    // Un lock per read-modify-write: servizi e UI non si pestano i piedi.
    private val lock = Any()
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("privacy", Context.MODE_PRIVATE)


    private fun list(p: android.content.SharedPreferences, k: String): List<String> =
        try {
            (p.getString(k, "") ?: "").split("\n").map { it.trim().take(500) }
                .filter { it.isNotEmpty() }.take(5000)
        } catch (e: Throwable) { emptyList() }

    private fun bool(p: android.content.SharedPreferences, k: String, def: Boolean): Boolean =
        try { p.getBoolean(k, def) } catch (e: Throwable) { def }
    private fun int(p: android.content.SharedPreferences, k: String, def: Int): Int =
        try { p.getInt(k, def) } catch (e: Throwable) { def }
    private fun long(p: android.content.SharedPreferences, k: String, def: Long): Long =
        try { p.getLong(k, def) } catch (e: Throwable) { def }
    private fun str(p: android.content.SharedPreferences, k: String, def: String = ""): String =
        try { p.getString(k, def) ?: def } catch (e: Throwable) { def }

    fun theme(ctx: Context): String = str(prefs(ctx), "theme", "system")
    fun setTheme(ctx: Context, v: String) = prefs(ctx).edit().putString("theme", v).commit()
    fun notifyBlocked(ctx: Context): Boolean = bool(prefs(ctx), "notifyBlocked", true)
    fun setNotifyBlocked(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("notifyBlocked", v).commit()
    fun hideForegroundNotification(ctx: Context): Boolean =
        bool(prefs(ctx), "hideForegroundNotification", false)
    fun setHideForegroundNotification(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("hideForegroundNotification", v).commit()

    fun log(ctx: Context): List<LogEntry> {
        val raw = str(prefs(ctx), "log", "[]")
        val out = mutableListOf<LogEntry>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(LogEntry(o.optLong("t"), o.optString("n"), o.optString("a"), o.optString("r"), o.optString("c"), o.optBoolean("test"), o.optString("k", "call"), o.optString("p"), o.optString("id")))
            }
        } catch (e: Throwable) { }
        return out
    }

    fun addLog(ctx: Context, e: LogEntry) = synchronized(lock) {
        val merged = listOf(e) + log(ctx)
        val perKind = mutableMapOf<String, Int>()
        val entries = merged.filter { entry ->
            val n = (perKind[entry.kind] ?: 0) + 1
            perKind[entry.kind] = n
            n <= 300
        }.take(900)
        val arr = JSONArray()
        entries.forEach {
            arr.put(JSONObject().put("t", it.time).put("n", it.number).put("a", it.action).put("r", it.reason).put("c", it.contactName).put("test", it.isTest).put("k", it.kind).put("p", it.preview).put("id", it.smsId))
        }
        prefs(ctx).edit().putString("log", arr.toString()).commit()
    }

    fun clearLog(ctx: Context) = synchronized(lock) {
        prefs(ctx).edit().putString("log", "[]").commit()
    }
    private fun clearKindLog(ctx: Context, kind: String) = synchronized(lock) {
        val keep = log(ctx).filter { it.kind != kind }
        val arr = JSONArray()
        keep.forEach { arr.put(JSONObject().put("t", it.time).put("n", it.number).put("a", it.action).put("r", it.reason).put("c", it.contactName).put("test", it.isTest).put("k", it.kind).put("p", it.preview).put("id", it.smsId)) }
        prefs(ctx).edit().putString("log", arr.toString()).commit()
    }

    fun loadPrivacy(ctx: Context): PrivacyConfig = synchronized(lock) {
        val p = prefs(ctx)
        val backend = try { PrivBackend.valueOf(p.getString("privBackend", "AUTO") ?: "AUTO") }
            catch (e: Throwable) { PrivBackend.AUTO }
        fun parseRules(key: String): List<PrivacyRule> {
            val out = mutableListOf<PrivacyRule>()
            try {
                val arr = JSONArray(p.getString(key, "[]") ?: "[]")
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    out.add(PrivacyRule(
                        pkg = o.optString("pkg"), label = o.optString("label"),
                        camera = o.optBoolean("camera"), microphone = o.optBoolean("mic"),
                        location = o.optBoolean("loc"),
                        exceptionCall = o.optBoolean("excCall", true),
                        exceptionNav = o.optBoolean("excNav", true)
                    ))
                }
            } catch (e: Throwable) { }
            return PrivacyRules.dedupeRules(out)
        }
        return PrivacyConfig(
            enabled = bool(p, "privEnabled", false),
            backend = backend,
            delaySec = int(p, "privDelay", 15),
            confirmed = bool(p, "privConfirmed", false),
            rules = parseRules("privRules"),
            globalCamera = bool(p, "privGlobalCamera", true),
            globalMicrophone = bool(p, "privGlobalMicrophone", true),
            globalLocation = bool(p, "privGlobalLocation", true),
            globalConfirmed = bool(p, "privGlobalConfirmed", false),
            exceptions = parseRules("privExceptions"),
            phoneAutomation = bool(p, "privPhoneAutomation", true),
            automationExplicitlyOff = bool(p, "privAutomationExplicitOff", false)
        )
    }

    fun savePrivacy(ctx: Context, c: PrivacyConfig) = synchronized(lock) {
        fun encode(rules: List<PrivacyRule>): String {
            val arr = JSONArray()
            PrivacyRules.dedupeRules(rules).forEach {
                arr.put(JSONObject().put("pkg", it.pkg).put("label", it.label)
                    .put("camera", it.camera).put("mic", it.microphone).put("loc", it.location)
                    .put("excCall", it.exceptionCall).put("excNav", it.exceptionNav))
            }
            return arr.toString()
        }
        prefs(ctx).edit()
            .putBoolean("privEnabled", c.enabled)
            .putString("privBackend", c.backend.name)
            .putInt("privDelay", c.delaySec.coerceIn(0, 300))
            .putBoolean("privConfirmed", c.confirmed)
            .putString("privRules", encode(c.rules))
            .putBoolean("privGlobalCamera", c.globalCamera)
            .putBoolean("privGlobalMicrophone", c.globalMicrophone)
            .putBoolean("privGlobalLocation", c.globalLocation)
            .putBoolean("privGlobalConfirmed", c.globalConfirmed)
            .putString("privExceptions", encode(c.exceptions))
            .putBoolean("privPhoneAutomation", c.phoneAutomation)
            .putBoolean("privAutomationExplicitOff", c.automationExplicitlyOff)
            .commit()
    }

    fun privacyGranted(ctx: Context): Set<GrantKey> =
        list(prefs(ctx), "privGranted").mapNotNull { GrantKey.decode(it) }.toSet()

    fun savePrivacyGranted(ctx: Context, keys: Set<GrantKey>) =
        prefs(ctx).edit().putString("privGranted", keys.joinToString("\n") { it.encode() }).commit()

    fun privacyPending(ctx: Context): Map<GrantKey, Long> {
        val out = mutableMapOf<GrantKey, Long>()
        list(prefs(ctx), "privPending").forEach { line ->
            val key = GrantKey.decode(line.substringBeforeLast(":", ""))
            val time = line.substringAfterLast(":", "").toLongOrNull()
            if (key != null && time != null) out[key] = time
        }
        return out
    }

    fun savePrivacyPending(ctx: Context, pending: Map<GrantKey, Long>) =
        prefs(ctx).edit().putString("privPending",
            pending.entries.joinToString("\n") { "${it.key.encode()}:${it.value}" }).commit()

    fun privacyGlobalOpen(ctx: Context): Set<PrivPerm> =
        list(prefs(ctx), "privGlobalOpen").mapNotNull {
            try { PrivPerm.valueOf(it) } catch (e: Throwable) { null }
        }.toSet()

    fun savePrivacyGlobalOpen(ctx: Context, perms: Set<PrivPerm>) =
        prefs(ctx).edit().putString("privGlobalOpen", perms.joinToString("\n") { it.name }).commit()

    fun privacyGlobalPending(ctx: Context): Map<PrivPerm, Long> {
        val out = mutableMapOf<PrivPerm, Long>()
        list(prefs(ctx), "privGlobalPending").forEach { line ->
            val perm = try { PrivPerm.valueOf(line.substringBeforeLast(":", "")) }
                catch (e: Throwable) { null }
            val time = line.substringAfterLast(":", "").toLongOrNull()
            if (perm != null && time != null) out[perm] = time
        }
        return out
    }

    fun savePrivacyGlobalPending(ctx: Context, pending: Map<PrivPerm, Long>) =
        prefs(ctx).edit().putString("privGlobalPending",
            pending.entries.joinToString("\n") { "${it.key.name}:${it.value}" }).commit()

    // Vc12: stato toggle letto dal sistema vero, non desiderato.
    // CAMERA=1 aperto, 0 spento, ?=non leggibile.
    fun privacySystemState(ctx: Context): Map<PrivPerm, Boolean?> {
        val out = mutableMapOf<PrivPerm, Boolean?>()
        list(prefs(ctx), "privSystemState").forEach { line ->
            val perm = try { PrivPerm.valueOf(line.substringBefore("=", "")) }
                catch (e: Throwable) { null }
            if (perm != null) out[perm] = when (line.substringAfter("=", "?")) {
                "1" -> true; "0" -> false; else -> null
            }
        }
        return out
    }
    fun privacySystemCheckedAt(ctx: Context): Long =
        try { prefs(ctx).getLong("privSystemCheckedAt", 0L) } catch (e: Throwable) { 0L }
    fun privacySystemError(ctx: Context): String =
        try { prefs(ctx).getString("privSystemError", "") ?: "" } catch (e: Throwable) { "" }
    fun savePrivacySystemState(ctx: Context, state: Map<PrivPerm, Boolean?>, error: String = "") =
        prefs(ctx).edit()
            .putString("privSystemState", state.entries.joinToString("\n") {
                "${it.key.name}=${when (it.value) { true -> "1"; false -> "0"; null -> "?" }}"
            })
            .putLong("privSystemCheckedAt", System.currentTimeMillis())
            .putString("privSystemError", error.take(500))
            .commit()
    fun privacyToggleTestResult(ctx: Context): String =
        try { prefs(ctx).getString("privToggleTest", "") ?: "" } catch (e: Throwable) { "" }
    fun savePrivacyToggleTestResult(ctx: Context, text: String) =
        prefs(ctx).edit().putString("privToggleTest", text.take(4000)).commit()

    /** Snapshot toggle globali originali: CAMERA=1 aperto, 0 spento, ?=ignoto. */
    fun privacyGlobalSnapshot(ctx: Context): Map<PrivPerm, Boolean?>? {
        val raw = prefs(ctx).getString("privGlobalSnapshot", null) ?: return null
        val out = mutableMapOf<PrivPerm, Boolean?>()
        raw.lines().forEach { line ->
            val perm = try { PrivPerm.valueOf(line.substringBefore("=", "")) }
                catch (e: Throwable) { null }
            if (perm != null) out[perm] = when (line.substringAfter("=", "?")) {
                "1" -> true; "0" -> false; else -> null
            }
        }
        return out
    }

    fun savePrivacyGlobalSnapshot(ctx: Context, snapshot: Map<PrivPerm, Boolean?>) =
        prefs(ctx).edit().putString("privGlobalSnapshot",
            snapshot.entries.joinToString("\n") {
                "${it.key.name}=${when (it.value) { true -> "1"; false -> "0"; null -> "?" }}"
            }).commit()

    fun privacySnapshot(ctx: Context): List<Pair<GrantKey, Boolean>> =
        list(prefs(ctx), "privSnapshot").mapNotNull { line ->
            val key = GrantKey.decode(line.substringBeforeLast(":", ""))
            val was = line.substringAfterLast(":", "")
            if (key != null && (was == "1" || was == "0")) key to (was == "1") else null
        }

    fun addPrivacySnapshot(ctx: Context, key: GrantKey, wasGranted: Boolean) {
        val current = privacySnapshot(ctx)
        if (current.any { it.first == key }) return
        prefs(ctx).edit().putString("privSnapshot",
            (current + (key to wasGranted)).joinToString("\n") {
                "${it.first.encode()}:${if (it.second) 1 else 0}"
            }).commit()
    }

    fun privacySnapshotRaw(ctx: Context): List<String> = list(prefs(ctx), "privSnapshotRaw")
    fun addPrivacySnapshotRaw(ctx: Context, key: GrantKey, encodedState: String) = synchronized(lock) {
        val current = privacySnapshotRaw(ctx)
        if (current.any { it.startsWith(key.encode() + ";") }) return@synchronized
        prefs(ctx).edit().putString("privSnapshotRaw",
            (current + "${key.encode()};$encodedState").joinToString("\n")).commit()
    }
    fun removePrivacySnapshot(ctx: Context, key: GrantKey) = synchronized(lock) {
        val raw = privacySnapshotRaw(ctx).filter { !it.startsWith(key.encode() + ";") }
        val old = privacySnapshot(ctx).filter { it.first != key }
        prefs(ctx).edit()
            .putString("privSnapshotRaw", raw.joinToString("\n"))
            .putString("privSnapshot", old.joinToString("\n") {
                "${it.first.encode()}:${if (it.second) 1 else 0}" })
            .commit()
    }

    fun clearPrivacyState(ctx: Context) {
        prefs(ctx).edit().remove("privGranted").remove("privPending")
            .remove("privSnapshot").remove("privSnapshotRaw")
            .remove("privGlobalOpen").remove("privGlobalPending")
            .remove("privGlobalSnapshot").commit()
    }

    // Vc15 snapshot sistema completo. Conservato anche dopo ripristino
    // riuscito; mai cancellato dopo ripristino parziale.
    fun privacySystemSnapshot(ctx: Context): PrivacySystemSnapshot? {
        val raw = str(prefs(ctx), "privSystemSnapshot")
        if (raw.isBlank()) return null
        return try { PrivacySnapshotCodec.decode(raw) } catch (e: Throwable) { null }
    }

    fun savePrivacySystemSnapshot(ctx: Context, snapshot: PrivacySystemSnapshot): Boolean =
        synchronized(lock) {
            prefs(ctx).edit()
                .putString("privSystemSnapshot", PrivacySnapshotCodec.encode(snapshot))
                .commit()
        }

    fun privacyRestoreResult(ctx: Context): String = str(prefs(ctx), "privRestoreResult")
    fun savePrivacyRestoreResult(ctx: Context, text: String) =
        prefs(ctx).edit().putString("privRestoreResult", text.take(6000)).commit()

    fun rootVerified(ctx: Context): Boolean? {
        val p = prefs(ctx)
        return if (p.contains("privRootVerified")) bool(p, "privRootVerified", false) else null
    }

    fun setRootVerified(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("privRootVerified", v).commit()

    // App con navigazione attiva, da notifiche ongoing categoria
    // navigation/transport (solo metadati, contenuto mai letto).
    fun navActivePkgs(ctx: Context): Set<String> {
        val now = System.currentTimeMillis()
        return list(prefs(ctx), "privNavPkgs").mapNotNull { line ->
            val pkg = line.substringBeforeLast(":", line)
            val time = line.substringAfterLast(":", "").toLongOrNull()
            // Voci vecchie senza data o scadute non tengono la posizione accesa.
            if (time != null && NavigationPolicy.active(time, now) &&
                PrivacyRules.isValidPackage(pkg)) pkg else null
        }.toSet()
    }

    fun setNavActive(ctx: Context, pkg: String, active: Boolean) = synchronized(lock) {
        val now = System.currentTimeMillis()
        val current = list(prefs(ctx), "privNavPkgs")
            .filter { it.substringBeforeLast(":", it) != pkg }.toMutableList()
        if (active && PrivacyRules.isValidPackage(pkg)) current.add("$pkg:$now")
        prefs(ctx).edit().putString("privNavPkgs", current.joinToString("\n")).commit()
    }

    fun clearNavActive(ctx: Context) =
        prefs(ctx).edit().remove("privNavPkgs").commit()

    /** Riconciliazione da notifiche attive vere (listener collegato). */
    fun replaceNavActive(ctx: Context, pkgs: Set<String>) = synchronized(lock) {
        val now = System.currentTimeMillis()
        val clean = pkgs.filter { PrivacyRules.isValidPackage(it) }.take(20)
        prefs(ctx).edit().putString("privNavPkgs",
            clean.joinToString("\n") { "$it:$now" }).commit()
    }

    // Chiamata app silenziata/bloccata dal filtro: finché squilla, il
    // solo segnale audio non apre i sensori.
    fun suppressAppCall(ctx: Context, pkg: String) = synchronized(lock) {
        if (!PrivacyRules.isValidPackage(pkg)) return@synchronized
        prefs(ctx).edit()
            .putString("privSuppressedCallPkg", pkg)
            .putLong("privSuppressedCallUntil",
                System.currentTimeMillis() + AppCallRules.SUPPRESS_MS)
            .commit()
    }
    fun clearSuppressedAppCall(ctx: Context, pkg: String? = null) = synchronized(lock) {
        val current = str(prefs(ctx), "privSuppressedCallPkg")
        if (pkg == null || current == pkg) {
            prefs(ctx).edit().remove("privSuppressedCallPkg")
                .remove("privSuppressedCallUntil").commit()
        }
    }
    fun suppressedAppCallActive(ctx: Context): Boolean {
        val until = long(prefs(ctx), "privSuppressedCallUntil", 0L)
        return AppCallRules.suppressionActive(until, System.currentTimeMillis())
    }

    fun clearPrivacyLog(ctx: Context) = clearKindLog(ctx, "privacy")



    // --- Filtro chiamate semplice ---
    fun loadCalls(ctx: Context): CallConfig {
        val p = prefs(ctx)
        fun act(k: String, def: CallAction) = try { CallAction.valueOf(p.getString(k, def.name) ?: def.name) } catch (e: Throwable) { def }
        return CallConfig(
            enabled = bool(p, "callEnabled", true),
            unknownAction = act("callUnknown", CallAction.SILENCE),
            privateAction = act("callPrivate", CallAction.BLOCK),
            filtered = list(p, "callFiltered"),
            allowed = list(p, "callAllowed")
        )
    }
    fun saveCalls(ctx: Context, c: CallConfig) = synchronized(lock) {
        val filtered = CallRules.dedupe(c.filtered)
        val allowedKeys = CallRules.dedupe(c.allowed).map { CallRules.normalize(CallRules.entryNumber(it)) }.toSet()
        val cleanFiltered = filtered.filter { CallRules.normalize(CallRules.entryNumber(it)) !in allowedKeys }
        prefs(ctx).edit()
            .putBoolean("callEnabled", c.enabled)
            .putString("callUnknown", c.unknownAction.name)
            .putString("callPrivate", c.privateAction.name)
            .putString("callFiltered", cleanFiltered.joinToString("\n"))
            .putString("callAllowed", CallRules.dedupe(c.allowed).joinToString("\n"))
            .commit()
    }
    // Import numero privato da servizio: consenso e sorgenti scelte dall'utente.
    fun privateImportEnabled(ctx: Context): Boolean = bool(prefs(ctx), "privImportEnabled", false)
    fun setPrivateImportEnabled(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("privImportEnabled", v).commit()
    fun privateImportPackages(ctx: Context): Set<String> =
        list(prefs(ctx), "privImportPkgs").filter { PrivacyRules.isValidPackage(it) }.toSet()
    fun savePrivateImportPackages(ctx: Context, pkgs: Set<String>) =
        prefs(ctx).edit().putString("privImportPkgs",
            pkgs.filter { PrivacyRules.isValidPackage(it) }.take(10).joinToString("\n")).commit()
    fun privateImportLast(ctx: Context): String = str(prefs(ctx), "privImportLast")
    fun savePrivateImportLast(ctx: Context, v: String) =
        prefs(ctx).edit().putString("privImportLast", v.take(300)).commit()

    // Filtro chiamate app (WhatsApp ecc.): regole per app scelta.
    fun loadAppCalls(ctx: Context): AppCallConfig {
        val p = prefs(ctx); val rules = mutableListOf<AppCallRule>()
        try {
            val arr = JSONArray(p.getString("appCallRules", "[]") ?: "[]")
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val action = try { CallAction.valueOf(o.optString("action", "SILENCE")) }
                    catch (e: Throwable) { CallAction.SILENCE }
                rules.add(AppCallRule(
                    pkg = o.optString("pkg"), label = o.optString("label"),
                    action = action, contactsPass = o.optBoolean("contactsPass", true)))
            }
        } catch (e: Throwable) { }
        return AppCallConfig(
            enabled = bool(p, "appCallEnabled", false),
            rules = AppCallRules.dedupe(rules))
    }
    fun saveAppCalls(ctx: Context, c: AppCallConfig) = synchronized(lock) {
        val arr = JSONArray()
        AppCallRules.dedupe(c.rules).forEach {
            arr.put(JSONObject().put("pkg", it.pkg).put("label", it.label)
                .put("action", it.action.name).put("contactsPass", it.contactsPass))
        }
        prefs(ctx).edit()
            .putBoolean("appCallEnabled", c.enabled)
            .putString("appCallRules", arr.toString())
            .commit()
    }
    /** Installazione nuova = nessuna preferenza salvata prima di vc17. */
    fun isFreshInstall(ctx: Context): Boolean = try { prefs(ctx).all.isEmpty() } catch (e: Throwable) { false }
    fun firstRunWarnSeen(ctx: Context): Boolean = bool(prefs(ctx), "firstRunWarnSeen", false)
    fun setFirstRunWarnSeen(ctx: Context) =
        prefs(ctx).edit().putBoolean("firstRunWarnSeen", true).commit()
    fun language(ctx: Context): String = str(prefs(ctx), "language", "auto")
    fun setLanguage(ctx: Context, v: String) = prefs(ctx).edit().putString("language", v).commit()
    fun iconMode(ctx: Context): String = str(prefs(ctx), "iconMode", "static")
    fun setIconMode(ctx: Context, v: String) = prefs(ctx).edit().putString("iconMode", v).commit()

    // Aggiornamenti beta (canale interno GitHub, disattivabile).
    fun updateAuto(ctx: Context): Boolean = bool(prefs(ctx), "updateAuto", true)
    fun setUpdateAuto(ctx: Context, v: Boolean) =
        prefs(ctx).edit().putBoolean("updateAuto", v).commit()
    fun lastUpdateCheck(ctx: Context): Long = long(prefs(ctx), "lastUpdateCheck", 0L)
    fun setLastUpdateCheck(ctx: Context, v: Long) =
        prefs(ctx).edit().putLong("lastUpdateCheck", v).commit()
    fun savePendingUpdate(ctx: Context, u: UpdateInfo) = prefs(ctx).edit()
        .putString("updTag", u.tag).putString("updName", u.versionName)
        .putInt("updVc", u.versionCode).putString("updAsset", u.assetName)
        .putString("updUrl", u.downloadUrl).putLong("updSize", u.sizeBytes)
        .putString("updSha", u.sha256).putString("updPage", u.releaseUrl).commit()
    fun pendingUpdate(ctx: Context): UpdateInfo? {
        val p = prefs(ctx); val vc = int(p, "updVc", 0)
        val asset = str(p, "updAsset"); val url = str(p, "updUrl")
        if (vc <= BuildInfo.VERSION_CODE || asset.isEmpty() || url.isEmpty()) return null
        return UpdateInfo(str(p, "updTag"), str(p, "updName"), vc, asset, url,
            long(p, "updSize", 0L), str(p, "updSha"), str(p, "updPage"))
    }
    fun clearPendingUpdate(ctx: Context) = prefs(ctx).edit()
        .remove("updTag").remove("updName").remove("updVc").remove("updAsset")
        .remove("updUrl").remove("updSize").remove("updSha").remove("updPage").commit()
}
