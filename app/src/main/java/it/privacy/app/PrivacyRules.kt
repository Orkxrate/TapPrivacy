package it.privacy.app

// Fase 5 Privacy Switch: logica pura, testabile senza telefono.
// Sicurezza: i comandi privilegiati nascono SOLO da package validato con
// regex stretta e permessi in whitelist enum. Nessuna shell libera da input.

object IconPolicy {
    const val STATIC = "static"; const val DYNAMIC = "dynamic"
    fun normalize(v: String?) = if (v == DYNAMIC) DYNAMIC else STATIC
    fun aliasFor(mode: String) = if (normalize(mode) == DYNAMIC) ".IconDynamic" else ".IconStatic"
}

object SupportLinks {
    const val EMAIL = "app.krylo@gmail.com"
    const val DONATE_URL = "https://revolut.me/stefanyh5g"
    fun bugBody(version: String, diagnosis: String?): String {
        val b = StringBuilder()
        b.append("Tap Privacy ").append(version).append("\n\nDescrivi il bug / Describe the bug:\n\n")
        if (!diagnosis.isNullOrBlank()) b.append("\n--- Diagnosi sensori (consenso utente) ---\n").append(diagnosis).append("\n")
        return b.toString()
    }
}

/** Tema app e barre sistema: stessa decisione per Home, sezioni e sheet. */
object ThemeChromePolicy {
    fun resolveDark(mode: String?, systemNight: Boolean): Boolean = when (mode) {
        "dark" -> true
        "light" -> false
        else -> systemNight
    }
    /** True = icone scure, da usare su sfondo chiaro Monet. */
    fun darkIconsOn(backgroundArgb: Int): Boolean {
        fun linear(channel: Int): Double {
            val c = channel / 255.0
            return if (c <= 0.04045) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4)
        }
        val luminance = 0.2126 * linear((backgroundArgb shr 16) and 0xFF) +
            0.7152 * linear((backgroundArgb shr 8) and 0xFF) +
            0.0722 * linear(backgroundArgb and 0xFF)
        return luminance > 0.35
    }
    fun lightBars(darkTheme: Boolean): Boolean = !darkTheme
}

object BuildInfo {
    // Canale compilato: build.sh stable lo ribalta in staging (marker dex
    // verificato), beta resta false. Mai dedurlo da firma o permessi.
    const val STABLE_CHANNEL = false
    const val CHANNEL = "beta"
    const val CHANNEL_MARKER = "privacy-channel:beta"
    const val VERSION_CODE = 33
    const val VERSION_LABEL = "0.7.1-beta vc33"
}

/**
 * Notifica foreground: Android la richiede per tenere vivo il servizio.
 * Nascosta = canale minimo separato, niente badge/lockscreen; il servizio
 * resta foreground, mai stopForeground/cancel che lo demansionerebbe.
 */
object ForegroundNotificationPolicy {
    const val NORMAL_CHANNEL = "privacy_switch"
    const val HIDDEN_CHANNEL = "privacy_switch_hidden"
    const val IMPORTANCE_LOW = 2
    const val IMPORTANCE_MIN = 1
    fun channelId(hidden: Boolean): String = if (hidden) HIDDEN_CHANNEL else NORMAL_CHANNEL
    fun importance(hidden: Boolean): Int = if (hidden) IMPORTANCE_MIN else IMPORTANCE_LOW
    fun showBadge(hidden: Boolean): Boolean = !hidden
    fun keepsServiceForeground(hidden: Boolean): Boolean = true

    /**
     * Stato vero per notifica e Home, da stato sistema letto davvero.
     * Mai "sensori spenti" se un sensore gestito è aperto, non leggibile,
     * l'aiuto Shizuku/root è morto o c'è un problema non risolto.
     */
    fun statusKey(
        automationEnabled: Boolean,
        helperReady: Boolean,
        managed: Set<PrivPerm>,
        actual: Map<PrivPerm, Boolean?>,
        problemPresent: Boolean
    ): String = when {
        !automationEnabled -> "automation_off"
        !helperReady -> "helper_not_ready"
        managed.isEmpty() -> "no_sensors_managed"
        managed.any { actual[it] == null } -> "unknown"
        managed.any { actual[it] == true } -> "some_open"
        problemPresent -> "check_problem"
        else -> "all_off"
    }
    fun openSensors(managed: Set<PrivPerm>, actual: Map<PrivPerm, Boolean?>): List<PrivPerm> =
        PrivPerm.values().filter { it in managed && actual[it] == true }
}

/** Navigazione in background: segnale reale = notifica ongoing di navigazione. */
object NavigationPolicy {
    fun isNavigation(category: String?, ongoing: Boolean): Boolean =
        ongoing && (category == "navigation" || category == "transport")
    const val MAX_AGE_MS = 12L * 60 * 60 * 1000
    fun active(savedAt: Long, now: Long): Boolean =
        savedAt > 0L && now - savedAt in 0..MAX_AGE_MS
}

/** Snapshot "come prima": l'originale non si sovrascrive da solo. */
object SnapshotPolicy {
    /** Cattura automatica solo se non esiste ancora nessuna copia. */
    fun shouldAutoCapture(existingExists: Boolean): Boolean = !existingExists
    /** Sostituzione solo su richiesta esplicita dell'utente. */
    fun shouldReplace(existingExists: Boolean, explicitUserRequest: Boolean): Boolean =
        !existingExists || explicitUserRequest
}

/** Aggiornamento GitHub trovato: solo release beta più nuove, mai downgrade. */
data class UpdateInfo(
    val tag: String, val versionName: String, val versionCode: Int,
    val assetName: String, val downloadUrl: String,
    val sizeBytes: Long, val sha256: String, val releaseUrl: String
)

/**
 * Canale aggiornamento interno come Krylo: SOLO beta (INTERNET iniettata
 * in staging da build.sh); stable senza INTERNET, aggiornamenti da store
 * o pagina GitHub aperta dall'utente. Logica pura testabile.
 */
object UpdatePolicy {
    const val REPO = "Orkxrate/TapPrivacy"
    const val RELEASES_API = "https://api.github.com/repos/Orkxrate/TapPrivacy/releases?per_page=20"
    const val RELEASES_PAGE = "https://github.com/Orkxrate/TapPrivacy/releases"
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60 * 60 * 1000
    const val MAX_APK_BYTES = 64L * 1024 * 1024
    fun enabled(stableChannel: Boolean): Boolean = !stableChannel
    fun internetOnlyInBeta(stableChannel: Boolean): Boolean = !stableChannel
    fun autoCheckDue(auto: Boolean, lastCheckMs: Long, nowMs: Long): Boolean =
        auto && (lastCheckMs <= 0L || nowMs - lastCheckMs >= AUTO_CHECK_INTERVAL_MS)
    fun versionCodeOf(text: String): Int? =
        Regex("""vc(\d+)""").find(text)?.groupValues?.get(1)?.toIntOrNull()
    // Nomi beta reali: quello pubblicato (TapPrivacy-beta-0.6.9-vc28.apk)
    // e quello prodotto da build.sh (TapPrivacy-0.7.1-beta-vc33.apk).
    // Un asset stable senza marcatore beta non è un aggiornamento beta.
    fun isBetaAsset(name: String): Boolean =
        Regex("""^TapPrivacy-(?:beta-[0-9.]+|[0-9.]+-beta)-vc\d+\.apk$""").matches(name)
    fun betaVersionName(assetName: String): String {
        val core = assetName.removePrefix("TapPrivacy-").removeSuffix(".apk")
            .substringBeforeLast("-vc").removePrefix("beta-")
        return if (core.endsWith("-beta")) core else "$core-beta"
    }
    fun shaOf(digest: String?, body: String?): String {
        val fromDigest = digest.orEmpty().removePrefix("sha256:").trim().lowercase()
        if (Regex("^[0-9a-f]{64}$").matches(fromDigest)) return fromDigest
        return Regex("""[0-9a-fA-F]{64}""").find(body.orEmpty())?.value?.lowercase().orEmpty()
    }
    /** Sceglie la prerelease beta con versionCode più alto del corrente. */
    fun pickRelease(json: String, currentVersionCode: Int): UpdateInfo? {
        val root = try { JsonMini.parse(json) } catch (e: Throwable) { return null }
        val releases = root as? List<*> ?: return null
        var best: UpdateInfo? = null
        for (item in releases) {
            val rel = item as? Map<*, *> ?: continue
            if (rel["draft"] == true || rel["prerelease"] != true) continue
            val tag = rel["tag_name"] as? String ?: continue
            if (!tag.contains("beta")) continue
            val body = rel["body"] as? String
            val assets = rel["assets"] as? List<*> ?: continue
            for (a in assets) {
                val asset = a as? Map<*, *> ?: continue
                val name = asset["name"] as? String ?: continue
                if (!isBetaAsset(name)) continue
                val vc = versionCodeOf(name) ?: continue
                if (vc <= currentVersionCode) continue
                val url = asset["browser_download_url"] as? String ?: continue
                if (!url.startsWith("https://github.com/$REPO/releases/download/")) continue
                val size = (asset["size"] as? Number)?.toLong() ?: 0L
                if (size <= 0L || size > MAX_APK_BYTES) continue
                val info = UpdateInfo(
                    tag = tag,
                    versionName = betaVersionName(name),
                    versionCode = vc, assetName = name, downloadUrl = url,
                    sizeBytes = size,
                    sha256 = shaOf(asset["digest"] as? String, body),
                    releaseUrl = (rel["html_url"] as? String) ?: RELEASES_PAGE
                )
                if (best == null || vc > best!!.versionCode) best = info
            }
        }
        return best
    }
    /** Download accettato solo con dimensione e (se dichiarata) SHA-256 giusti. */
    fun verifyDownload(expectedSize: Long, actualSize: Long,
                       expectedSha256: String, actualSha256: String): Boolean {
        if (actualSize <= 0L || actualSize > MAX_APK_BYTES) return false
        if (expectedSize > 0L && actualSize != expectedSize) return false
        if (expectedSha256.isNotEmpty() &&
            !expectedSha256.equals(actualSha256, ignoreCase = true)) return false
        return true
    }
    fun verifyApk(packageName: String?, apkVersionCode: Long,
                  expectedVersionCode: Int, currentVersionCode: Int): Boolean =
        packageName == "it.privacy.app" &&
            apkVersionCode == expectedVersionCode.toLong() &&
            apkVersionCode > currentVersionCode
}

/** Gli switch sensore agiscono subito; la conferma resta solo per il ripristino completo. */
object SensorSwitchPolicy {
    fun requiresConfirmation(fullRestore: Boolean): Boolean = fullRestore
    fun showCancelDialog(error: Boolean, fullRestore: Boolean): Boolean = error || fullRestore
    /** Switch selezionato = sensore spento; deselezionato = sensore acceso. */
    fun targetOpen(selected: Boolean): Boolean = !selected
    /** Comando manuale immediato: mai ritardo chiusura automatizzazione. */
    const val MANUAL_DELAY_MS = 0L
    fun pendingKey(selected: Boolean): String = if (selected) "turning_off" else "turning_on"
    /**
     * Dopo "Ripristina tutto" (o spegnimento esplicito) selezionare un
     * sensore lo spegne a mano e NON riaccende tutta l'automatizzazione:
     * quella si riaccende solo dal suo interruttore in App.
     */
    fun automationAfterManual(explicitlyOff: Boolean, managedEmpty: Boolean): Boolean =
        !explicitlyOff && !managedEmpty
    fun canEnableAutomation(managedEmpty: Boolean): Boolean = !managedEmpty
}

/** Stato sensore semplice da mostrare grande in Home, senza gergo tecnico. */
object SensorStateDisplay {
    fun key(actualOpen: Boolean?): String = when (actualOpen) {
        false -> "off_verified"
        true -> "on"
        null -> "unknown"
    }
    fun icon(actualOpen: Boolean?): String = when (actualOpen) {
        false -> "✓"
        true -> "●"
        null -> "?"
    }
}

/** Vc9: tempi live/apertura e priorità sensori, testabili. */
object AutomationPolicy {
    const val SERVICE_TICK_MS = 250L
    const val HOME_LIVE_REFRESH_MS = 350L
    // Vc27: audit periodico stato desiderato vs sistema vero. Anche se
    // Android/Shizuku/un'app riaccende un sensore, viene richiuso.
    const val RECONCILIATION_AUDIT_MS = 15_000L
    const val TICK_STALE_MS = 60_000L
    fun auditDue(lastAuditAt: Long, now: Long): Boolean =
        lastAuditAt <= 0L || now - lastAuditAt >= RECONCILIATION_AUDIT_MS
    /** Riapertura esterna: desiderato chiuso invariato, sistema aperto, nessun ritardo chiusura in corso. */
    fun externalReopen(desiredOpen: Boolean, actualOpen: Boolean?, desiredChanged: Boolean, pendingSince: Long?): Boolean =
        !desiredOpen && actualOpen == true && !desiredChanged && pendingSince == null
    fun tickStale(startedAt: Long, now: Long): Boolean =
        startedAt > 0L && now - startedAt >= TICK_STALE_MS
    fun openingOrder(perms: Collection<PrivPerm>): List<PrivPerm> =
        listOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA, PrivPerm.LOCATION).filter { it in perms }
    // Vc28: apertura sensore mai in backoff lungo. Chiamata in arrivo e
    // messaggio vocale WhatsApp partono subito: retry entro 2s, non 120s.
    const val OPEN_RETRY_MS = 2_000L
    fun openBackoffMs(failures: Int): Long =
        listOf(1_000L, 2_000L, 5_000L)[minOf(maxOf(failures - 1, 0), 2)]
    fun openRetryDue(lastAttemptAt: Long, now: Long, desiredChanged: Boolean): Boolean =
        desiredChanged || lastAttemptAt <= 0L || now - lastAttemptAt >= OPEN_RETRY_MS
    // AudioManager: 1=MODE_RINGTONE, 2=MODE_IN_CALL. Squillo in arrivo
    // conta come chiamata (microfono aperto prima di rispondere).
    // 3=MODE_IN_COMMUNICATION da solo no: un'app VoIP puo lasciarlo impostato.
    fun callAudioActive(audioMode: Int): Boolean = audioMode == 1 || audioMode == 2
    // Vc30 schermo bloccato: isInCall puo restare falso mentre squilla,
    // AudioManager.mode puo non diventare RINGTONE (silenzioso/vibrazione)
    // e il foreground e null a schermo spento: il solo polling arrivava
    // dopo la risposta e Android chiedeva di sbloccare il microfono.
    // Ora lo squillo e un evento (CallScreeningService, notifica Telefono,
    // cambio audio mode) che apre subito il microfono e tiene un hold:
    // il tick lo considera chiamata finche non scade o la notifica
    // chiamata sparisce. Rinfrescato finche un segnale chiamata e vivo.
    const val RING_HOLD_MS = 60_000L
    fun ringHoldUntil(now: Long): Long = now + RING_HOLD_MS
    fun ringHoldActive(until: Long, now: Long): Boolean = until > now
    fun callDesired(callActive: Boolean, ringHoldUntil: Long, now: Long): Boolean =
        callActive || ringHoldActive(ringHoldUntil, now)
    // Vc30 app scelte a lockscreen: hold non solo microfono Telefono.
    // Chiamata/notifica app scelta tiene aperti TUTTI i sensori scelti
    // per quell'app (microfono, fotocamera, posizione), finche hold vivo.
    fun activeHoldSensors(until: Long, now: Long, held: Set<PrivPerm>): Set<PrivPerm> =
        if (ringHoldActive(until, now)) held else emptySet()
    /** Notifica chiamata Telefono dai soli metadati, contenuto mai letto. */
    fun dialerCallNotification(pkg: String?, category: String?, hasFullScreen: Boolean,
                               defaultDialer: String?): Boolean {
        if (pkg.isNullOrBlank()) return false
        if (category != "call" && !hasFullScreen) return false
        if (pkg in setOf("com.android.systemui", "com.android.settings",
                "com.android.permissioncontroller",
                "com.google.android.permissioncontroller")) return false
        return pkg == defaultDialer || pkg.contains("dialer") ||
            pkg.contains("telecom") || pkg.contains("incallui")
    }
}

/**
 * Vc28 foreground per attivita, non per singolo evento.
 * WhatsApp/Telefono cambiano activity interna (lista -> chat -> vocale,
 * squillo -> chiamata): la PAUSED della vecchia activity arrivava dopo
 * la RESUMED della nuova e azzerava il primo piano, microfono mai aperto.
 * Qui un package resta in primo piano finche ha un'activity resumed;
 * se l'app sopra si chiude si torna alla precedente ancora resumed;
 * grazia breve sulle transizioni senza activity resumed nota.
 */
class ForegroundTracker {
    private val resumed = mutableMapOf<String, MutableSet<String>>()
    private val lastResume = mutableMapOf<String, Long>()
    private var currentPkg: String? = null
    private var gracePkg: String? = null
    private var graceUntil: Long = 0L
    fun onResumed(pkg: String, className: String, ts: Long) {
        resumed.getOrPut(pkg) { mutableSetOf() }.add(className.ifEmpty { pkg })
        if (ts >= (lastResume[pkg] ?: 0L)) lastResume[pkg] = ts
        currentPkg = pkg; gracePkg = null; graceUntil = 0L
    }
    fun onPaused(pkg: String, className: String, ts: Long) {
        val set = resumed[pkg]
        set?.remove(className.ifEmpty { pkg })
        if (set != null && set.isEmpty()) resumed.remove(pkg)
        if (currentPkg != pkg) return
        if (resumed[pkg]?.isNotEmpty() == true) return
        val fallback = resumed.keys.maxByOrNull { lastResume[it] ?: 0L }
        if (fallback != null) {
            currentPkg = fallback; gracePkg = null; graceUntil = 0L
        } else {
            gracePkg = pkg; graceUntil = ts + GRACE_MS; currentPkg = pkg
        }
    }
    fun currentAt(now: Long): String? {
        val g = gracePkg
        if (g != null && now > graceUntil && resumed[g].isNullOrEmpty()) {
            currentPkg = null; gracePkg = null; graceUntil = 0L
        }
        return currentPkg
    }
    companion object { const val GRACE_MS = 1_500L }
}

/** Politica movimento pura: rispetta la scala animazioni di sistema. */
object ChosenAppsPolicy {
    const val MAX_VISIBLE = 40
    const val START_EXPANDED = false
}

/** Catalogo app: preload fuori UI, cache e pagina visiva limitata. */
object AppCatalogPolicy {
    const val PAGE_SIZE = 40
    const val SEARCH_DEBOUNCE_MS = 120L
    const val PRELOAD_ON_START = true
    const val CACHE_DECLARED_PERMISSIONS = true
    const val CACHE_ICONS = true
    fun pageCount(total: Int): Int =
        if (total <= 0) 0 else (total + PAGE_SIZE - 1) / PAGE_SIZE
}

/** Registro: mai centinaia di righe create insieme nella schermata. */
object RegisterPolicy {
    const val PAGE_SIZE = 30
    const val SEARCH_DEBOUNCE_MS = 120L
    fun visibleCount(total: Int, pagesShown: Int, pageSize: Int = PAGE_SIZE): Int =
        minOf(total.coerceAtLeast(0), pagesShown.coerceAtLeast(1) * pageSize)
    fun hasMore(total: Int, pagesShown: Int, pageSize: Int = PAGE_SIZE): Boolean =
        visibleCount(total, pagesShown, pageSize) < total
    fun filter(entries: List<LogEntry>, query: String): List<LogEntry> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries
        return entries.filter { e ->
            listOf(e.number, e.action, e.reason, e.contactName, e.kind, e.preview)
                .any { it.lowercase().contains(q) } ||
                (q in listOf("prova", "test") && e.isTest)
        }
    }
}

object UiLayoutPolicy {
    // Vc23: bottom nav stretta (46dp esatti, testo centrato intero),
    // altri tasti con margine vero per font grandi.
    const val BUTTON_MIN_HEIGHT_DP = 54
    const val ROW_BUTTON_MIN_HEIGHT_DP = 58
    const val NAV_MIN_HEIGHT_DP = 46
    const val INPUT_MIN_HEIGHT_DP = 52
    const val NAV_BOTTOM_PADDING_DP = 8
    const val BODY_BOTTOM_PADDING_DP = 24
    const val WHOLE_TEXT_NO_CLIP = true
    // Vc24: pills nav premute mai tagliate sotto (nav non ricreata,
    // scala ancorata al bordo basso, niente elevation di stato).
    const val NAV_PRESS_ANCHORED_BOTTOM = true
    const val NAV_NO_STATE_ELEVATION = true
    const val HOME_ESSENTIAL_ONLY = true
    const val RESTORE_DIAGNOSIS_ONLY_IN_MORE = true
}

object UiSheetPolicy {
    const val CORNER_RADIUS_DP = 28
    const val ACTION_MIN_HEIGHT_DP = 54
    const val SOURCE_LIST_HEIGHT_DP = 430
    const val CUSTOM_BOTTOM_SHEET = true
}

object MotionPolicy {
    fun reduced(animatorScale: Float): Boolean = animatorScale <= 0.01f
    fun durationMs(baseMs: Long, animatorScale: Float): Long =
        if (reduced(animatorScale)) 0L else (baseMs * animatorScale.coerceIn(0.25f, 1.5f)).toLong().coerceAtLeast(1L)
    fun translationDp(baseDp: Int, animatorScale: Float): Int =
        if (reduced(animatorScale)) 0 else baseDp
    fun staggerMs(index: Int, animatorScale: Float): Long =
        if (reduced(animatorScale)) 0L else (index.coerceIn(0, 5) * 28L * animatorScale.coerceIn(0.25f, 1.5f)).toLong()
    fun hapticAllowed(systemEnabled: Boolean): Boolean = systemEnabled
    const val MAX_ANIMATED_LIST_ITEMS = 12
    fun animateListItem(index: Int): Boolean = index in 0 until MAX_ANIMATED_LIST_ITEMS
}

enum class PrivPerm(val label: String, val androidPerms: List<String>, val appOps: List<String>) {
    CAMERA("Fotocamera",
        listOf("android.permission.CAMERA"),
        listOf("CAMERA")),
    MICROPHONE("Microfono",
        listOf("android.permission.RECORD_AUDIO"),
        listOf("RECORD_AUDIO")),
    LOCATION("Posizione",
        listOf("android.permission.ACCESS_FINE_LOCATION", "android.permission.ACCESS_COARSE_LOCATION"),
        listOf("FINE_LOCATION", "COARSE_LOCATION"))
}

/**
 * Prima apertura/installazione: avviso chiaro, mai blocco app.
 * Lato Privacy (toggle + automatizzazione) richiede root o Shizuku;
 * filtro chiamate e notifiche chiamate funzionano senza.
 */
object FirstRunPolicy {
    /** Solo prima apertura di una installazione nuova: aggiornamenti mai. */
    fun shouldShow(seen: Boolean, freshInstall: Boolean = true): Boolean = !seen && freshInstall
    fun privacyNeedsRootOrShizuku(): Boolean = true
    fun callsNeedRootOrShizuku(): Boolean = false
    fun blocksApp(): Boolean = false
}

/** Stato semplice della preparazione Privacy, senza gergo in primo piano. */
enum class PrivacySetupState {
    READY_SHIZUKU, READY_ROOT, MANUAL,
    SHIZUKU_NOT_INSTALLED, SHIZUKU_NOT_RUNNING, SHIZUKU_NOT_GRANTED,
    ROOT_NOT_VERIFIED, ROOT_NOT_GRANTED, NO_HELPER
}

object PrivacySetup {
    fun state(
        backend: PrivBackend,
        shizukuInstalled: Boolean,
        shizukuRunning: Boolean,
        shizukuGranted: Boolean,
        rootBinary: Boolean,
        rootVerified: Boolean?
    ): PrivacySetupState {
        if (backend == PrivBackend.MANUAL) return PrivacySetupState.MANUAL
        val shizukuReady = shizukuInstalled && shizukuRunning && shizukuGranted
        val rootReady = rootBinary && rootVerified == true
        return when (backend) {
            PrivBackend.SHIZUKU -> when {
                shizukuReady -> PrivacySetupState.READY_SHIZUKU
                !shizukuInstalled -> PrivacySetupState.SHIZUKU_NOT_INSTALLED
                !shizukuRunning -> PrivacySetupState.SHIZUKU_NOT_RUNNING
                else -> PrivacySetupState.SHIZUKU_NOT_GRANTED
            }
            PrivBackend.ROOT -> when {
                rootReady -> PrivacySetupState.READY_ROOT
                !rootBinary -> PrivacySetupState.NO_HELPER
                rootVerified == false -> PrivacySetupState.ROOT_NOT_GRANTED
                else -> PrivacySetupState.ROOT_NOT_VERIFIED
            }
            PrivBackend.AUTO -> when {
                shizukuReady -> PrivacySetupState.READY_SHIZUKU
                rootReady -> PrivacySetupState.READY_ROOT
                shizukuInstalled && shizukuRunning && !shizukuGranted ->
                    PrivacySetupState.SHIZUKU_NOT_GRANTED
                shizukuInstalled && !shizukuRunning ->
                    PrivacySetupState.SHIZUKU_NOT_RUNNING
                rootBinary && rootVerified == false -> PrivacySetupState.ROOT_NOT_GRANTED
                rootBinary -> PrivacySetupState.ROOT_NOT_VERIFIED
                !shizukuInstalled -> PrivacySetupState.SHIZUKU_NOT_INSTALLED
                else -> PrivacySetupState.NO_HELPER
            }
            PrivBackend.MANUAL -> PrivacySetupState.MANUAL
        }
    }

    fun ready(state: PrivacySetupState): Boolean =
        state == PrivacySetupState.READY_SHIZUKU || state == PrivacySetupState.READY_ROOT

    fun title(state: PrivacySetupState): String = when (state) {
        PrivacySetupState.READY_SHIZUKU -> "Shizuku pronto ✓"
        PrivacySetupState.READY_ROOT -> "Root pronto ✓"
        PrivacySetupState.MANUAL -> "Modalità manuale"
        PrivacySetupState.SHIZUKU_NOT_INSTALLED -> "Shizuku non installato"
        PrivacySetupState.SHIZUKU_NOT_RUNNING -> "Shizuku non avviato"
        PrivacySetupState.SHIZUKU_NOT_GRANTED -> "Shizuku da concedere"
        PrivacySetupState.ROOT_NOT_VERIFIED -> "Root da verificare"
        PrivacySetupState.ROOT_NOT_GRANTED -> "Root non concesso"
        PrivacySetupState.NO_HELPER -> "Serve Shizuku o root"
    }

    fun nextStep(state: PrivacySetupState): String = when (state) {
        PrivacySetupState.READY_SHIZUKU ->
            "Tap Privacy può accendere e spegnere i sensori. Ora controlla l'accesso utilizzo qui sotto."
        PrivacySetupState.READY_ROOT ->
            "Tap Privacy può accendere e spegnere i sensori. Ora controlla l'accesso utilizzo qui sotto."
        PrivacySetupState.MANUAL ->
            "Hai scelto manuale: i sensori non si muovono da soli."
        PrivacySetupState.SHIZUKU_NOT_INSTALLED ->
            "Su Pixel installa Shizuku, avvialo e torna qui. Su POCO con root puoi invece verificare KernelSU. Finché manca, Tap Privacy automatica è ferma."
        PrivacySetupState.SHIZUKU_NOT_RUNNING ->
            "Apri Shizuku e avvialo. Su Pixel dopo un riavvio va avviato di nuovo. Poi torna qui e tocca Riprova."
        PrivacySetupState.SHIZUKU_NOT_GRANTED ->
            "Shizuku è avviato. Tocca Concedi e approva Tap Privacy, poi Riprova."
        PrivacySetupState.ROOT_NOT_VERIFIED ->
            "Tocca Verifica root e approva Tap Privacy in KernelSU se te lo chiede."
        PrivacySetupState.ROOT_NOT_GRANTED ->
            "KernelSU non ha concesso Tap Privacy. Concedilo in KernelSU, poi tocca Verifica root."
        PrivacySetupState.NO_HELPER ->
            "Questo telefono non ha un aiuto pronto: serve Shizuku avviato e concesso, oppure root concesso. Tap Privacy automatica è ferma."
    }
}

enum class PrivBackend(val label: String) {
    AUTO("Automatico"), SHIZUKU("Shizuku"), ROOT("Root KernelSU"), MANUAL("Manuale")
}

data class PrivacyRule(
    val pkg: String,
    val label: String = "",
    val camera: Boolean = false,
    val microphone: Boolean = false,
    val location: Boolean = false,
    val exceptionCall: Boolean = true,
    val exceptionNav: Boolean = true
) {
    fun perms(): List<PrivPerm> = buildList {
        if (camera) add(PrivPerm.CAMERA)
        if (microphone) add(PrivPerm.MICROPHONE)
        if (location) add(PrivPerm.LOCATION)
    }
}

/** App apribile dalla schermata Home, mostrata nel selettore Privacy. */
data class PrivacyAppChoice(
    val pkg: String,
    val label: String,
    val alreadyAdded: Boolean = false,
    val system: Boolean = false
)

data class PrivacyConfig(
    val enabled: Boolean = false,
    val backend: PrivBackend = PrivBackend.AUTO,
    val delaySec: Int = 15,
    val confirmed: Boolean = false,
    val rules: List<PrivacyRule> = emptyList(),
    // Vc11 globale: sensori scelti spenti per tutte le app; si aprono solo
    // per app in primo piano/chiamata/navigazione che li dichiarano.
    val globalCamera: Boolean = true,
    val globalMicrophone: Boolean = true,
    val globalLocation: Boolean = true,
    val globalConfirmed: Boolean = false,
    // Eccezioni: campi true = sensore mai aperto automaticamente per quell'app.
    val exceptions: List<PrivacyRule> = emptyList(),
    // Telefono automatico di base: solo microfono, disattivabile in App.
    val phoneAutomation: Boolean = true,
    // Automatizzazione spenta di proposito (Ripristina tutto, import
    // backup o suo interruttore): lo switch sensore manuale non la
    // riaccende da solo.
    val automationExplicitlyOff: Boolean = false
) {
    fun globalEnabled(perm: PrivPerm): Boolean = when (perm) {
        PrivPerm.CAMERA -> globalCamera
        PrivPerm.MICROPHONE -> globalMicrophone
        PrivPerm.LOCATION -> globalLocation
    }
    fun managedSensors(): Set<PrivPerm> = PrivPerm.values().filter { globalEnabled(it) }.toSet()
}

data class GlobalDesired(
    val grants: Map<GrantKey, String>,
    val sensors: Map<PrivPerm, String>
)

data class GrantKey(val pkg: String, val perm: PrivPerm) {
    fun encode(): String = "$pkg|${perm.name}"
    companion object {
        fun decode(s: String): GrantKey? {
            val pkg = s.substringBefore("|", "")
            val perm = try { PrivPerm.valueOf(s.substringAfter("|", "")) } catch (e: Exception) { null }
            return if (perm != null && PrivacyRules.isValidPackage(pkg)) GrantKey(pkg, perm) else null
        }
    }
}

data class PrivacyPlan(
    val toGrant: Set<GrantKey>,
    val toRevokeNow: Set<GrantKey>,
    val toRevokeLater: Set<GrantKey>,
    val reasons: Map<GrantKey, String>
)

object PrivacyRules {
    fun filterChosenRules(rules: List<PrivacyRule>, query: String): List<PrivacyRule> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return rules
        return rules.filter { rule ->
            rule.label.lowercase().contains(q) || rule.pkg.lowercase().contains(q) ||
                rule.perms().any {
                    it.label.lowercase().contains(q) || when (it) {
                        PrivPerm.CAMERA -> "camera".contains(q)
                        PrivPerm.MICROPHONE -> "microphone".contains(q)
                        PrivPerm.LOCATION -> "location".contains(q)
                    }
                }
        }
    }

    private val PACKAGE_REGEX = Regex("^[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+$")

    // Package mai comandabili: noi stessi, sistema critico, Shizuku, installer.
    val PROTECTED_PACKAGES = setOf(
        "it.privacy.app", "android", "com.android.systemui",
        "com.android.settings", "com.android.packageinstaller",
        "com.google.android.packageinstaller", "moe.shizuku.privileged.api",
        "com.android.permissioncontroller", "com.google.android.permissioncontroller",
        "com.google.android.gms", "com.android.bluetooth",
        "com.google.android.inputmethod.latin", "com.android.inputmethod.latin",
        // Dialer/emergenza noti: mai comandati per-app; il motore apre solo
        // il sensore globale durante chiamata per non rompere telefonate.
        "com.google.android.dialer", "com.android.dialer", "com.android.server.telecom",
        "com.android.emergency", "com.google.android.emergency"
    )

    fun isValidPackage(pkg: String): Boolean =
        pkg.length in 3..128 && PACKAGE_REGEX.matches(pkg)

    fun isCommandable(pkg: String): Boolean =
        isValidPackage(pkg) && pkg !in PROTECTED_PACKAGES

    fun sanitizeRule(rule: PrivacyRule): PrivacyRule? {
        val pkg = rule.pkg.trim()
        // Eccezioni/regole toggle globale: tutte le app, Telefono/sistema inclusi.
        if (!isValidPackage(pkg) || pkg == "it.privacy.app") return null
        return rule.copy(pkg = pkg, label = rule.label.replace("\n", " ").trim().take(60))
    }

    /**
     * Prepara il selettore app: niente duplicati, niente package protetti,
     * ordine alfabetico per nome. Le app già con regola restano visibili ma
     * marcate, così l'utente capisce perché non può aggiungerle di nuovo.
     */
    fun prepareAppChoices(
        choices: List<PrivacyAppChoice>,
        existingPackages: Set<String>
    ): List<PrivacyAppChoice> {
        val seen = mutableSetOf<String>()
        return choices.mapNotNull { choice ->
            val pkg = choice.pkg.trim()
            if (!isValidPackage(pkg) || pkg == "it.privacy.app" || !seen.add(pkg)) null
            else PrivacyAppChoice(
                pkg = pkg,
                label = choice.label.replace("\n", " ").trim().ifEmpty { "App senza nome" }.take(60),
                alreadyAdded = pkg in existingPackages,
                system = choice.system
            )
        }.sortedWith(compareBy<PrivacyAppChoice> { normalizeSearch(it.label) }.thenBy { it.pkg })
    }

    /** Ricerca per nome app, senza distinzione maiuscole/accenti. */
    fun filterAppChoices(choices: List<PrivacyAppChoice>, query: String): List<PrivacyAppChoice> {
        val q = normalizeSearch(query)
        if (q.isEmpty()) return choices
        return choices.filter {
            normalizeSearch(it.label).contains(q) || normalizeSearch(it.pkg).contains(q) ||
                (it.system && ("sistema".contains(q) || "system".contains(q)))
        }
    }

    private fun normalizeSearch(value: String): String =
        java.text.Normalizer.normalize(value.trim().lowercase(), java.text.Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")

    fun dedupeRules(rules: List<PrivacyRule>): List<PrivacyRule> {
        val seen = mutableSetOf<String>(); val out = mutableListOf<PrivacyRule>()
        for (r in rules) {
            val clean = sanitizeRule(r) ?: continue
            if (seen.add(clean.pkg)) out.add(clean)
        }
        return out.take(100)
    }

    /**
     * Comando privilegiato da whitelist: solo pm grant/revoke e appops set
     * con package validato e permessi enum. null se package non comandabile.
     */
    fun commandFor(pkg: String, perm: PrivPerm, grant: Boolean): String? {
        if (!isCommandable(pkg)) return null
        val pmVerb = if (grant) "grant" else "revoke"
        val opsMode = if (grant) "allow" else "ignore"
        val parts = mutableListOf<String>()
        perm.androidPerms.forEach { parts.add("pm $pmVerb $pkg $it") }
        perm.appOps.forEach { parts.add("appops set $pkg $it $opsMode") }
        // && : se un comando fallisce, exit code lo dice (niente fallimenti mascherati).
        return parts.joinToString(" && ")
    }

    /** Solo id: verifica backend, nessun dato utente. */
    const val ID_COMMAND = "id"

    /**
     * Toggle globale quick settings. Attenzione semantica Android:
     * sensor_privacy enable = privacy attiva = sensore SPENTO;
     * disable = sensore aperto. Posizione usa master location.
     */
    fun globalCommand(perm: PrivPerm, open: Boolean, userId: Int): String? =
        globalCommands(perm, open, userId).firstOrNull()

    /**
     * Comando toggle supportato: user+nome. Sul telefono di Stefano
     * (SDK 37) la variante numerica risponde "Invalid sensor", quindi
     * non va mai provata. Lo stato si legge da dumpsys e si verifica.
     */
    fun globalCommands(perm: PrivPerm, open: Boolean, userId: Int): List<String> {
        if (userId !in 0..999) return emptyList()
        val verb = if (open) "disable" else "enable"
        return when (perm) {
            PrivPerm.CAMERA -> listOf("cmd sensor_privacy $verb $userId camera")
            PrivPerm.MICROPHONE -> listOf("cmd sensor_privacy $verb $userId microphone")
            PrivPerm.LOCATION -> listOf("cmd location set-location-enabled $open --user $userId")
        }
    }

    fun globalQueryCommand(perm: PrivPerm, userId: Int): String? {
        if (userId !in 0..999) return null
        return when (perm) {
            // Vc14: is-enabled non esiste sul Pixel di Stefano (exit 255
            // Unknown command). Stato camera/mic da dumpsys sensor_privacy.
            PrivPerm.CAMERA, PrivPerm.MICROPHONE -> "dumpsys sensor_privacy"
            PrivPerm.LOCATION -> "cmd location is-location-enabled --user $userId"
        }
    }

    /** Query stato in ordine: dumpsys, poi is-enabled varianti ROM. */
    fun globalQueryCommands(perm: PrivPerm, userId: Int): List<String> {
        if (userId !in 0..999) return emptyList()
        return when (perm) {
            PrivPerm.CAMERA -> listOf("dumpsys sensor_privacy",
                "cmd sensor_privacy is-enabled $userId camera",
                "cmd sensor_privacy is-enabled camera")
            PrivPerm.MICROPHONE -> listOf("dumpsys sensor_privacy",
                "cmd sensor_privacy is-enabled $userId microphone",
                "cmd sensor_privacy is-enabled microphone")
            PrivPerm.LOCATION -> listOf("cmd location is-location-enabled --user $userId")
        }
    }

    /**
     * Parser dumpsys sensor_privacy, varianti viste su Android:
     * - proto: is_enabled globale + individual_enabled_sensor={sensor=1
     *   is_enabled=true} (solo sensori con privacy attiva possono esserci);
     * - sensor1/sensor2 con is_enabled nelle vicinanze;
     * - umano: All sensor privacy: false, User 0, Sensor: 1, enabled: false.
     * Privacy enabled=true significa sensore SPENTO. Ritorna true=sensore
     * aperto, false=spento, null=dump non riconosciuto/utente assente.
     */
    fun parseSensorPrivacyDump(perm: PrivPerm, output: String, userId: Int = 0): Boolean? {
        if (perm == PrivPerm.LOCATION || output.isBlank()) return null
        val sensorId = if (perm == PrivPerm.MICROPHONE) 1 else 2
        val sensorName = if (perm == PrivPerm.MICROPHONE) "microphone" else "camera"

        // Se il dump è diviso per utente, usa solo la sezione richiesta:
        // mai leggere lo stato di un altro profilo come nostro.
        val userHeaders = Regex("(?im)^\\s*(?:User\\s*[:=]?\\s*|user_?id\\s*[:=]\\s*)(\\d+)\\b").findAll(output).toList()
        val scoped = if (userHeaders.isEmpty()) output else {
            val idx = userHeaders.indexOfFirst { it.groupValues[1].toIntOrNull() == userId }
            if (idx < 0) return null
            val start = userHeaders[idx].range.first
            val end = userHeaders.getOrNull(idx + 1)?.range?.first ?: output.length
            output.substring(start, end)
        }

        fun boolValue(raw: String?): Boolean? = when (raw?.lowercase()) {
            "true", "1", "enabled", "on" -> true
            "false", "0", "disabled", "off" -> false
            else -> null
        }

        // Globale: blocca entrambi i sensori anche se individual è aperto.
        val globalPrivacy = listOf(
            Regex("(?i)all\\s+sensor\\s+privacy\\s*[:=]\\s*(true|false)"),
            Regex("(?i)global(?:_sensor)?(?:_privacy)?(?:_is)?_enabled\\s*[:=]\\s*(true|false)"),
            Regex("(?i)mSensorPrivacyEnabled\\s*[:=]\\s*(true|false|1|0)")
        ).firstNotNullOfOrNull { it.find(scoped)?.groupValues?.get(1) }
            ?.let { boolValue(it) }
            ?: run {
                // Proto: primo is_enabled prima di individual_enabled_sensor
                // è lo stato globale.
                val individualAt = scoped.indexOf("individual_enabled_sensor", ignoreCase = true)
                val sensorAt = Regex("(?i)\\bsensor\\s*[:=]").find(scoped)?.range?.first ?: -1
                val cut = listOf(individualAt, sensorAt).filter { it >= 0 }.minOrNull() ?: scoped.length
                val head = scoped.substring(0, cut)
                Regex("(?i)\\b(?:is_enabled|isEnabled|privacy_enabled)\\s*[:=]\\s*(true|false|1|0)")
                    .find(head)?.groupValues?.get(1)?.let { boolValue(it) }
            }
        if (globalPrivacy == true) return false

        // Individuale: raccogli tutte le voci del sensore (software/hardware
        // possono coesistere: se una dice privacy attiva, sensore spento).
        val individualPrivacy = mutableListOf<Boolean>()
        val boolPat = "(true|false|1|0|enabled|disabled)"
        val patterns = listOf(
            Regex("(?is)\\bsensor\\s*[:=]\\s*(?:$sensorId|${sensorName.uppercase()})\\b.{0,220}?\\b(?:is_enabled|isEnabled|privacy_enabled|enabled)\\s*[:=]\\s*$boolPat"),
            Regex("(?is)\\bsensor\\s*$sensorId\\b.{0,220}?\\b(?:is_enabled|isEnabled|privacy_enabled|enabled)\\s*[:=]\\s*$boolPat"),
            Regex("(?is)\\b$sensorName\\b.{0,160}?\\b(?:is_enabled|isEnabled|privacy_enabled|enabled)\\s*[:=]\\s*$boolPat"),
            Regex("(?is)\\b$sensorName\\s*[:=]\\s*$boolPat"),
        )
        patterns.forEach { pattern ->
            pattern.findAll(scoped).forEach { match ->
                boolValue(match.groupValues[1])?.let { individualPrivacy.add(it) }
            }
        }
        // Formato reale SensorPrivacyStateControllerImpl (SDK 37):
        // users={ user_id=0 sensors=[ sensor=1 toggles=[
        // toggle_type=1 state_type=1 last_change=... ] ] }
        // state_type: 1=ENABLED (privacy attiva, sensore SPENTO),
        // 2=DISABLED (aperto), 3=ENABLED_EXCEPT_ALLOWLISTED_APPS.
        // La sola presenza di sensor=1/2 NON basta: l'entry resta
        // anche da disattivata, conta state_type.
        Regex("(?is)\\bsensor\\s*[:=]?\\s*(?:$sensorId|${sensorName.uppercase()})\\b.{0,260}?\\bstate(?:_type)?\\s*[:=]\\s*([123]|ENABLED|DISABLED|ENABLED_EXCEPT_ALLOWLISTED_APPS)\\b")
            .findAll(scoped).forEach { match ->
                individualPrivacy.add(match.groupValues[1].uppercase() != "2" && match.groupValues[1].uppercase() != "DISABLED")
            }

        if (individualPrivacy.isNotEmpty()) return individualPrivacy.none { it }

        // Dump riconosciuto ma nessuna voce individuale: nel formato proto
        // compaiono solo i sensori con privacy attiva, quindi aperto.
        // Solo intestazione non basta: dump troncato/illeggibile = ignoto.
        val recognized = globalPrivacy != null ||
            scoped.contains("individual_enabled_sensor", ignoreCase = true) ||
            scoped.contains("individual sensor privacy", ignoreCase = true) ||
            scoped.contains("Sensor Tap Privacy Service", ignoreCase = true) ||
            scoped.contains("SENSOR PRIVACY MANAGER STATE", ignoreCase = true) ||
            scoped.contains("SensorPrivacyStateControllerImpl", ignoreCase = true)
        if (!recognized) return null
        // Entry presente ma senza enabled/state_type leggibile (dump
        // troncato): ignoto, mai aperto presunto. Entry assente in un
        // dump utente riconosciuto = default Android privacy spenta.
        val entryPresent = Regex("(?i)\\bsensor\\s*[:=]\\s*(?:$sensorId|${sensorName.uppercase()})\\b")
            .containsMatchIn(scoped)
        return if (entryPresent) null else true
    }

    /** true=sensore aperto, false=spento, null=output non capito. */
    fun parseGlobalOpen(perm: PrivPerm, output: String, userId: Int = 0): Boolean? {
        if (perm != PrivPerm.LOCATION &&
            (output.contains("sensor_privacy", ignoreCase = true) ||
                output.contains("individual_enabled_sensor", ignoreCase = true) ||
                output.contains("individual sensor privacy", ignoreCase = true) ||
                output.contains("all sensor privacy", ignoreCase = true) || output.contains("Sensor Tap Privacy Service", ignoreCase = true))) {
            return parseSensorPrivacyDump(perm, output, userId)
        }
        // Output query semplici legacy: "true"/"false", a volte con warning
        // o "is_enabled=true". Nessun valore = sconosciuto, mai indovinare.
        val matches = Regex("(?i)(?:is_enabled|isEnabled|privacy_enabled|enabled)?\\s*[:=]?\\s*\\b(true|false|1|0)\\b")
            .findAll(output).toList()
        val rawBool = matches.lastOrNull()?.groupValues?.get(1)?.lowercase()
        val bool = when (rawBool) { "true", "1" -> true; "false", "0" -> false; else -> null }
            ?: return null
        // sensor_privacy enabled true significa privacy attiva/sensore spento.
        return if (perm == PrivPerm.LOCATION) bool else !bool
    }

    /** Diagnosi copiabile: solo righe sensori, niente package/dati utente. */
    fun sanitizeDiagnosis(raw: String): String = raw.lines()
        .map { it.trim() }
        .filter { line ->
            val l = line.lowercase()
            listOf("sensor", "privacy", "camera", "microphone", "enabled", "state_type", "toggle_type", "last_change", "users", "user", "unknown command", "permission", "exception", "error")
                .any { it in l } && !line.contains("@") && line.length <= 220
        }.distinct().take(40).joinToString("\n").take(4000)

    enum class GlobalReconcile { NONE, OPEN, CLOSE, WAIT_CLOSE }

    /**
     * Riconciliazione stato sistema vero vs desiderato.
     * Vc11 bug: actual sconosciuto + non tracciato = assunto spento e mai
     * richiuso. Qui sconosciuto desiderato chiuso = chiudi e verifica
     * dopo il ritardo; desiderato aperto = apri e verifica.
     */
    fun reconcileGlobal(
        desiredOpen: Boolean,
        actualOpen: Boolean?,
        pendingSince: Long?,
        now: Long,
        delayMs: Long
    ): GlobalReconcile = when {
        desiredOpen && actualOpen == true -> GlobalReconcile.NONE
        desiredOpen -> GlobalReconcile.OPEN
        !desiredOpen && actualOpen == false -> GlobalReconcile.NONE
        delayMs <= 0L -> GlobalReconcile.CLOSE
        pendingSince == null -> GlobalReconcile.WAIT_CLOSE
        now - pendingSince >= delayMs -> GlobalReconcile.CLOSE
        else -> GlobalReconcile.WAIT_CLOSE
    }

    fun systemStateLabel(actualOpen: Boolean?): String = when (actualOpen) {
        true -> "APERTO"; false -> "SPENTO"; null -> "NON LEGGIBILE"
    }

    /** Protetto solo se ogni sensore gestito è letto e uguale al desiderato. */
    fun globalVerified(desired: Map<PrivPerm, Boolean>, actual: Map<PrivPerm, Boolean?>): Boolean =
        desired.isNotEmpty() && desired.all { (perm, want) -> actual[perm] == want }

    /**
     * Permessi che devono restare accesi ora:
     * - app con regola in primo piano: tutti i permessi scelti;
     * - chiamata in corso + eccezione chiamata: microfono (e fotocamera se scelta);
     * - navigazione attiva + eccezione navigazione: posizione.
     */
    fun desiredGrants(
        config: PrivacyConfig,
        foregroundPkg: String?,
        callActive: Boolean,
        navPkgs: Set<String>,
        callPkg: String? = foregroundPkg
    ): Map<GrantKey, String> {
        if (!config.enabled || config.backend == PrivBackend.MANUAL) return emptyMap()
        val exceptions = dedupeRules(config.exceptions).associateBy { it.pkg }
        fun blocked(pkg: String, perm: PrivPerm) =
            exceptions[pkg]?.perms()?.contains(perm) == true
        val out = mutableMapOf<GrantKey, String>()
        for (rule in dedupeRules(config.rules)) {
            if (rule.pkg == foregroundPkg) {
                rule.perms().filter { !blocked(rule.pkg, it) }
                    .forEach { out[GrantKey(rule.pkg, it)] = "App in primo piano" }
            }
            // Eccezione chiamata solo per app coinvolta (in primo piano o
            // app della chiamata), mai per tutte le regole in background.
            // "Mai automatico" vale anche in chiamata.
            if (callActive && rule.exceptionCall && (rule.pkg == foregroundPkg || rule.pkg == callPkg)) {
                if (rule.microphone && !blocked(rule.pkg, PrivPerm.MICROPHONE))
                    out[GrantKey(rule.pkg, PrivPerm.MICROPHONE)] = "Chiamata in corso"
                if (rule.camera && !blocked(rule.pkg, PrivPerm.CAMERA))
                    out[GrantKey(rule.pkg, PrivPerm.CAMERA)] = "Chiamata in corso"
            }
            if (rule.exceptionNav && rule.location && rule.pkg in navPkgs &&
                !blocked(rule.pkg, PrivPerm.LOCATION)) {
                out[GrantKey(rule.pkg, PrivPerm.LOCATION)] = "Navigazione attiva"
            }
        }
        return out
    }

    /**
     * Vc11 globale: qualsiasi app launcher in primo piano apre solo sensori
     * dichiarati e scelti globalmente, salvo eccezione app/sensore.
     * Chiamata tiene mic/camera dell'app coinvolta; navigazione tiene
     * posizione delle app nav. App protette/dialer non ricevono grant
     * per-app, ma possono tenere aperto il toggle globale per non rompere
     * chiamata/navigazione di sistema.
     */
    fun globalDesired(
        config: PrivacyConfig,
        declared: Map<String, Set<PrivPerm>>,
        foregroundPkg: String?,
        callActive: Boolean,
        callPkg: String?,
        navPkgs: Set<String>,
        protectedPkgs: Set<String> = emptySet(),
        noOpenPkgs: Set<String> = emptySet()
    ): GlobalDesired {
        if (!config.enabled || !config.globalConfirmed || config.backend == PrivBackend.MANUAL) {
            return GlobalDesired(emptyMap(), emptyMap())
        }
        val exceptions = dedupeRules(config.exceptions).associateBy { it.pkg }
        val chosen = dedupeRules(config.rules).associateBy { it.pkg }
        val sensors = mutableMapOf<PrivPerm, String>()
        fun blocked(pkg: String, perm: PrivPerm) = exceptions[pkg]?.perms()?.contains(perm) == true
        fun add(pkg: String?, perms: Collection<PrivPerm>, reason: String) {
            if (pkg == null || !isValidPackage(pkg) || pkg == "it.privacy.app") return
            perms.forEach { perm ->
                if (!config.globalEnabled(perm)) return@forEach
                if (blocked(pkg, perm)) return@forEach
                val label = chosen[pkg]?.label?.ifEmpty { pkg } ?: exceptions[pkg]?.label?.ifEmpty { pkg } ?: pkg
                sensors.putIfAbsent(perm, "$reason: $label")
            }
        }
        fun isDialer(pkg: String?) = pkg != null && (pkg in protectedPkgs ||
            pkg.contains("dialer") || pkg.contains("telecom") || pkg.contains("emergency"))
        // Vc9 intento Stefano: automatizzazione SOLO app scelte dall'utente.
        // Telefono è l'unica eccezione di base e richiama solo microfono;
        // una regola Telefono scelta dall'utente sostituisce il default.
        if (foregroundPkg != null && foregroundPkg !in noOpenPkgs) {
            val rule = chosen[foregroundPkg]
            when {
                rule != null -> add(foregroundPkg, rule.perms(),
                    if (isDialer(foregroundPkg)) "Telefono scelto da te" else "App scelta da te")
                isDialer(foregroundPkg) && config.phoneAutomation ->
                    add(foregroundPkg, setOf(PrivPerm.MICROPHONE), "Telefono in primo piano")
            }
        }
        if (callActive) {
            val target = callPkg ?: foregroundPkg
            val rule = target?.let { chosen[it] }
            // Priorità chiamata: microfono subito. Fotocamera solo se
            // l'utente l'ha scelta per quell'app; posizione mai per chiamata.
            // "Mai automatico" vale anche in chiamata, e l'automatizzazione
            // Telefono vale solo per il Telefono, non per qualsiasi app.
            if ((isDialer(target) && config.phoneAutomation) || rule?.microphone == true)
                add(target, setOf(PrivPerm.MICROPHONE), "Chiamata in corso")
            if (rule?.camera == true)
                add(target, setOf(PrivPerm.CAMERA), "Chiamata in corso")
        }
        // Navigazione: solo app scelta dall'utente con posizione attiva.
        navPkgs.forEach { pkg ->
            val rule = chosen[pkg]
            if (rule?.exceptionNav == true && rule.location)
                add(pkg, setOf(PrivPerm.LOCATION), "Navigazione app scelta")
        }
        // Mai grant/revoke per-app: grants sempre vuoto.
        return GlobalDesired(emptyMap(), sensors)
    }

    /**
     * Sensori apribili allo squillo per un'app: solo gestiti globalmente,
     * mai quelli in eccezione "mai automatico" per quell'app. Package
     * sconosciuto (Telefono non risolto): se esiste un'eccezione per un
     * package Telefono/dialer, non aprire nulla alla cieca.
     */
    fun callSensorsAllowed(
        config: PrivacyConfig,
        pkg: String?,
        sensors: Set<PrivPerm>
    ): Set<PrivPerm> {
        val exceptions = dedupeRules(config.exceptions)
        val blocked: Set<PrivPerm> = if (pkg != null) {
            exceptions.firstOrNull { it.pkg == pkg }?.perms()?.toSet().orEmpty()
        } else {
            exceptions.filter {
                it.pkg.contains("dialer") || it.pkg.contains("telecom") ||
                    it.pkg.contains("emergency")
            }.flatMap { it.perms() }.toSet()
        }
        return sensors.filter { config.globalEnabled(it) && it !in blocked }.toSet()
    }

    /**
     * Piano transizione. Le revoche aspettano il ritardo regolabile:
     * pendingSince registra da quando un permesso non serve più.
     */
    fun plan(
        config: PrivacyConfig,
        foregroundPkg: String?,
        callActive: Boolean,
        navPkgs: Set<String>,
        currentlyGranted: Set<GrantKey>,
        pendingSince: Map<GrantKey, Long>,
        now: Long
    ): PrivacyPlan {
        val desired = desiredGrants(config, foregroundPkg, callActive, navPkgs, foregroundPkg)
        return planDesired(config, desired, currentlyGranted, pendingSince, now)
    }

    fun planDesired(
        config: PrivacyConfig,
        desired: Map<GrantKey, String>,
        currentlyGranted: Set<GrantKey>,
        pendingSince: Map<GrantKey, Long>,
        now: Long,
        revokeImmediately: Set<GrantKey> = emptySet()
    ): PrivacyPlan {
        val toGrant = desired.keys - currentlyGranted
        val noLonger = currentlyGranted - desired.keys
        val delayMs = config.delaySec.coerceIn(0, 300) * 1000L
        val revokeNow = mutableSetOf<GrantKey>()
        val revokeLater = mutableSetOf<GrantKey>()
        for (key in noLonger) {
            val since = pendingSince[key]
            when {
                key in revokeImmediately -> revokeNow.add(key)
                delayMs == 0L -> revokeNow.add(key)
                // Prima osservazione: parte il ritardo, non revoca subito.
                since == null -> revokeLater.add(key)
                now - since >= delayMs -> revokeNow.add(key)
                else -> revokeLater.add(key)
            }
        }
        // Eccezioni attive o app tornata in primo piano annullano la revoca:
        // sono in desired, quindi non compaiono in noLonger.
        val reasons = mutableMapOf<GrantKey, String>()
        toGrant.forEach { reasons[it] = desired[it] ?: "Regola attiva" }
        revokeNow.forEach { reasons[it] = "App chiusa o in background, ritardo scaduto" }
        revokeLater.forEach { reasons[it] = "In attesa ritardo ${config.delaySec}s" }
        return PrivacyPlan(toGrant, revokeNow, revokeLater, reasons)
    }

    /** Spiegazione simulazione in parole semplici. */
    fun describePlan(plan: PrivacyPlan, labels: Map<String, String>): String {
        fun name(k: GrantKey) = "${labels[k.pkg] ?: k.pkg} ${k.perm.label.lowercase()}"
        val lines = mutableListOf<String>()
        plan.toGrant.sortedBy { it.encode() }.forEach {
            lines.add("ACCENDI ${name(it)} — ${plan.reasons[it]}")
        }
        plan.toRevokeNow.sortedBy { it.encode() }.forEach {
            lines.add("SPEGNI ${name(it)} — ${plan.reasons[it]}")
        }
        plan.toRevokeLater.sortedBy { it.encode() }.forEach {
            lines.add("SPEGNERÒ ${name(it)} — ${plan.reasons[it]}")
        }
        return if (lines.isEmpty()) "Nessun cambio: permessi già come devono essere."
        else lines.joinToString("\n")
    }

    fun describeGlobal(desired: GlobalDesired, labels: Map<String, String>): String {
        val lines = mutableListOf<String>()
        PrivPerm.values().forEach { perm ->
            val reason = desired.sensors[perm]
            lines.add(if (reason == null) "GLOBALE ${perm.label}: spento per tutte le app"
            else "GLOBALE ${perm.label}: aperto — $reason")
        }
        desired.grants.keys.sortedBy { it.encode() }.forEach { key ->
            lines.add("App ${labels[key.pkg] ?: key.pkg}: ${key.perm.label.lowercase()} acceso — ${desired.grants[key]}")
        }
        if (desired.grants.isEmpty()) lines.add("Nessuna app autorizzata ora: permessi delle app tenuti chiusi.")
        return lines.joinToString("\n")
    }
}
