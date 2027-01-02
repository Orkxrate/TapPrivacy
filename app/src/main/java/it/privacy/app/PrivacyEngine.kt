package it.privacy.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.os.Process
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.app.AppOpsManager
import android.telecom.TelecomManager
import rikka.shizuku.Shizuku
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

// Fase 5 Privacy Switch: backend privilegiati e motore in background.
// Esegue SOLO comandi costruiti da PrivacyRules.commandFor (whitelist
// pm grant/revoke + appops) e "id" per verifica. Nessuna shell libera.

enum class BackendState { READY, NOT_RUNNING, NOT_GRANTED, ABSENT, MANUAL, UNKNOWN }

data class BackendStatus(
    val shizuku: BackendState,
    val rootBinary: Boolean,
    val rootVerified: Boolean?,
    val active: PrivBackend?
)

object PrivilegedExec {
    @Volatile private var dumpCacheAt: Long = 0L
    @Volatile private var dumpCacheBackend: PrivBackend? = null
    @Volatile private var dumpCacheResult: Pair<Int, String>? = null

    fun clearDumpCache() { dumpCacheAt = 0L; dumpCacheBackend = null; dumpCacheResult = null }

    fun shizukuState(): BackendState = try {
        when {
            !Shizuku.pingBinder() -> BackendState.NOT_RUNNING
            Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED -> BackendState.READY
            else -> BackendState.NOT_GRANTED
        }
    } catch (e: Throwable) { BackendState.NOT_RUNNING }

    fun shizukuInstalled(ctx: Context): Boolean = try {
        ctx.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0); true
    } catch (e: Throwable) { false }

    fun requestShizukuPermission(code: Int = 1001) {
        try { Shizuku.requestPermission(code) } catch (e: Throwable) { }
    }

    fun rootBinaryPresent(): Boolean =
        listOf("/system/bin/su", "/system/xbin/su", "/sbin/su", "/data/adb/ksu/bin/su")
            .any { try { File(it).exists() } catch (e: Exception) { false } }

    fun status(ctx: Context, config: PrivacyConfig): BackendStatus {
        val shizuku = shizukuState()
        val rootBin = rootBinaryPresent()
        val rootVerified = Store.rootVerified(ctx)
        val active = when (config.backend) {
            PrivBackend.MANUAL -> PrivBackend.MANUAL
            PrivBackend.SHIZUKU -> if (shizuku == BackendState.READY) PrivBackend.SHIZUKU else null
            // Root pronto solo dopo verifica id riuscita: il solo binario su
            // non dice se KernelSU ha concesso Privacy.
            PrivBackend.ROOT -> if (rootBin && rootVerified == true) PrivBackend.ROOT else null
            PrivBackend.AUTO -> when {
                shizuku == BackendState.READY -> PrivBackend.SHIZUKU
                rootBin && rootVerified == true -> PrivBackend.ROOT
                else -> null
            }
        }
        return BackendStatus(shizuku, rootBin, rootVerified, active)
    }

    private fun readCapped(input: java.io.InputStream, cap: Int = 64 * 1024): String {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(4096)
        while (true) {
            val n = input.read(buf)
            if (n < 0) break
            if (out.size() + n > cap) break
            out.write(buf, 0, n)
        }
        return out.toString(Charsets.UTF_8.name())
    }

    /** Solo thread di lavoro. cmd deve venire da PrivacyRules whitelist o ID_COMMAND. */
    fun exec(backend: PrivBackend, cmd: String, timeoutMs: Long = 15_000): Pair<Int, String>? {
        // Difesa in profondità: rifiuta qualsiasi comando fuori whitelist nota.
        val allowed = cmd == PrivacyRules.ID_COMMAND ||
            cmd == "dumpsys sensor_privacy" ||
            cmd.matches(Regex("^cmd sensor_privacy is-enabled ([0-9]{1,3} )?(camera|microphone)$")) ||
            cmd.matches(Regex("^cmd sensor_privacy (enable|disable) [0-9]{1,3} (camera|microphone)$")) ||
            cmd.matches(Regex("^cmd location (set-location-enabled (true|false)|is-location-enabled) --user [0-9]{1,3}$")) ||
            cmd.split(" && ").all { part ->
                part.matches(Regex("^pm (grant|revoke) [a-zA-Z][a-zA-Z0-9_.]* android\\.permission\\.(CAMERA|RECORD_AUDIO|ACCESS_FINE_LOCATION|ACCESS_COARSE_LOCATION)$")) ||
                part.matches(Regex("^appops set [a-zA-Z][a-zA-Z0-9_.]* (CAMERA|RECORD_AUDIO|FINE_LOCATION|COARSE_LOCATION) (allow|ignore|default)$"))
            }
        if (!allowed) return null
        val nowMs = System.currentTimeMillis()
        if (cmd == "dumpsys sensor_privacy" && dumpCacheBackend == backend &&
            nowMs - dumpCacheAt < 250L) return dumpCacheResult
        if (cmd.startsWith("cmd sensor_privacy enable") ||
            cmd.startsWith("cmd sensor_privacy disable")) {
            dumpCacheAt = 0L; dumpCacheResult = null
        }
        val result = try {
            when (backend) {
                PrivBackend.SHIZUKU -> {
                    if (shizukuState() != BackendState.READY) return null
                    val service = moe.shizuku.server.IShizukuService.Stub
                        .asInterface(Shizuku.getBinder()) ?: return null
                    val proc = service.newProcess(arrayOf("sh", "-c", cmd), null, null) ?: return null
                    var outText = ""; var errText = ""
                    val t1 = thread {
                        try { outText = readCapped(ParcelFileDescriptor.AutoCloseInputStream(proc.inputStream)) }
                        catch (e: Exception) { }
                    }
                    val t2 = thread {
                        try { errText = readCapped(ParcelFileDescriptor.AutoCloseInputStream(proc.errorStream)) }
                        catch (e: Exception) { }
                    }
                    val finished = try {
                        proc.waitForTimeout(timeoutMs, TimeUnit.MILLISECONDS.name)
                    } catch (e: Exception) { false }
                    if (!finished) {
                        try { proc.destroy() } catch (e: Exception) { }
                        t1.join(500); t2.join(500); return null
                    }
                    t1.join(1000); t2.join(1000)
                    proc.exitValue() to (outText + errText)
                }
                PrivBackend.ROOT -> {
                    val proc = Runtime.getRuntime().exec(arrayOf("su", "-c", cmd))
                    var outText = ""; var errText = ""
                    val t1 = thread { try { outText = readCapped(proc.inputStream) } catch (e: Exception) { } }
                    val t2 = thread { try { errText = readCapped(proc.errorStream) } catch (e: Exception) { } }
                    val finished = proc.waitFor(timeoutMs, TimeUnit.MILLISECONDS)
                    if (!finished) {
                        try { proc.destroyForcibly() } catch (e: Exception) { proc.destroy() }
                        t1.join(500); t2.join(500); return null
                    }
                    t1.join(1000); t2.join(1000)
                    proc.exitValue() to (outText + errText)
                }
                else -> null
            }
        } catch (e: Exception) { null }
        if (cmd == "dumpsys sensor_privacy" && result != null) {
            dumpCacheAt = System.currentTimeMillis(); dumpCacheBackend = backend; dumpCacheResult = result
        }
        return result
    }

    fun execWhitelisted(backend: PrivBackend, cmd: String): Boolean {
        val result = exec(backend, cmd) ?: return false
        return result.first == 0
    }

    fun applyGrant(backend: PrivBackend, key: GrantKey, grant: Boolean): Boolean {
        val cmd = PrivacyRules.commandFor(key.pkg, key.perm, grant) ?: return false
        val result = exec(backend, cmd) ?: return false
        return result.first == 0
    }

    fun userId(): Int = Process.myUid() / 100000

    data class GlobalState(
        val perm: PrivPerm, val open: Boolean?, val raw: String,
        val exit: Int?, val source: String, val error: String
    )
    data class GlobalApply(
        val ok: Boolean, val before: GlobalState, val after: GlobalState, val error: String
    )

    /** Stato toggle dal sistema vero, con sorgente ed errore espliciti. */
    fun globalState(ctx: Context, backend: PrivBackend?, perm: PrivPerm): GlobalState {
        if (perm == PrivPerm.LOCATION) {
            try {
                val lm = ctx.getSystemService(LocationManager::class.java)
                if (lm != null && Build.VERSION.SDK_INT >= 28) {
                    val open = lm.isLocationEnabled
                    return GlobalState(perm, open, open.toString(), 0, "LocationManager", "")
                }
            } catch (e: Throwable) { }
        }
        if (backend == null || backend == PrivBackend.MANUAL) {
            return GlobalState(perm, null, "", null, "nessuna",
                "aiuto telefono non pronto: stato ${perm.label} non leggibile")
        }
        val attempts = mutableListOf<String>()
        for (cmd in PrivacyRules.globalQueryCommands(perm, userId())) {
            val result = exec(backend, cmd, 5_000)
            if (result == null) { attempts.add("$cmd -> nessuna risposta"); continue }
            val raw = result.second.trim().take(4000)
            attempts.add("$cmd -> exit ${result.first}\n" + PrivacyRules.sanitizeDiagnosis(raw))
            if (result.first != 0) continue
            val open = PrivacyRules.parseGlobalOpen(perm, result.second, userId())
            if (open != null) {
                return GlobalState(perm, open, attempts.joinToString("\n---\n").take(4000),
                    result.first, cmd, "")
            }
        }
        return GlobalState(perm, null, attempts.joinToString("\n---\n").take(4000), null,
            backend.label, "stato sistema non leggibile dal telefono")
    }

    /** Stato toggle globale: true aperto, false spento, null non leggibile. */
    fun globalOpen(ctx: Context, backend: PrivBackend?, perm: PrivPerm): Boolean? =
        globalState(ctx, backend, perm).open

    /**
     * Apre/chiude toggle globale e verifica STRETTA vc12: successo solo
     * se stato sistema riletto dopo il comando è quello voluto.
     * Vc11 accettava verified==null: log/UI dicevano spento anche se
     * il toggle restava aperto. Ora sconosciuto = fallito dichiarato.
     */
    fun applyGlobalDetailed(ctx: Context, backend: PrivBackend, perm: PrivPerm, open: Boolean, knownOpen: Boolean? = null): GlobalApply {
        val before = if (knownOpen != null) GlobalState(perm, knownOpen, "stato appena letto", 0, "cache live", "") else globalState(ctx, backend, perm)
        if (before.open == open) return GlobalApply(true, before, before, "")
        val commands = PrivacyRules.globalCommands(perm, open, userId())
        if (commands.isEmpty()) return GlobalApply(false, before, before, "user id non valido")
        var after = before
        // Solo user+nome: la variante numerica sul telefono di Stefano
        // risponde "Invalid sensor". Successo solo se stato sistema
        // riletto da dumpsys è quello voluto.
        for (cmd in commands) {
            val result = exec(backend, cmd)
            if (result != null && result.first == 0) {
                after = globalState(ctx, backend, perm)
                var attempt = 0
                while (after.open != open && attempt < 2) {
                    attempt++
                    try { Thread.sleep(60L * attempt) } catch (e: Exception) { }
                    after = globalState(ctx, backend, perm)
                }
                if (after.open == open) return GlobalApply(true, before, after, "")
            } else {
                after = globalState(ctx, backend, perm)
                if (after.open == open) return GlobalApply(true, before, after, "")
            }
        }
        return GlobalApply(false, before, after,
            "${perm.label}: non riesco a verificarla sul telefono")
    }

    fun applyGlobal(ctx: Context, backend: PrivBackend, perm: PrivPerm, open: Boolean): Boolean =
        applyGlobalDetailed(ctx, backend, perm, open).ok
}

object PrivacyEngine {

    fun usageAccessOk(ctx: Context): Boolean {
        return try {
            val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return false
            val now = System.currentTimeMillis()
            val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000, now)
            !stats.isNullOrEmpty()
        } catch (e: Exception) { false }
    }

    private val fgTracker = ForegroundTracker()
    private var fgLastScan: Long = 0L

    fun foregroundPackage(ctx: Context): String? {
        return try {
            val usm = ctx.getSystemService(UsageStatsManager::class.java)
                ?: return fgTracker.currentAt(System.currentTimeMillis())
            val now = System.currentTimeMillis()
            // Prima scansione 24h, poi incrementale con overlap: il tracker
            // per activity regge replay e transizioni interne (WhatsApp
            // chat/vocale, Telefono squillo/chiamata) senza perdere fg.
            val from = if (fgLastScan == 0L) now - 24L * 3600 * 1000 else fgLastScan - 5000
            val events = usm.queryEvents(from, now)
            val event = UsageEvents.Event()
            while (events.hasNextEvent()) {
                events.getNextEvent(event)
                val pkg = event.packageName ?: continue
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED ->
                        fgTracker.onResumed(pkg, event.className ?: pkg, event.timeStamp)
                    UsageEvents.Event.ACTIVITY_PAUSED, 23 -> // 23 = ACTIVITY_STOPPED
                        fgTracker.onPaused(pkg, event.className ?: pkg, event.timeStamp)
                }
            }
            fgLastScan = now
            // Vc30: tracker NON distrutto a schermo spento e fg grezzo
            // restituito sempre; e il tick a decidere: a lockscreen il
            // fg conta solo con squillo/hold o navigazione attiva, cosi
            // app scelta in chiamata/video/navigazione tiene i sensori
            // ma bloccare il telefono con app aperta li chiude.
            fgTracker.currentAt(now)
        } catch (e: Throwable) { fgTracker.currentAt(System.currentTimeMillis()) }
    }

    /** Chiamata telefonica vera (Telecom), distinta dal segnale audio. */
    fun phoneCallActive(ctx: Context): Boolean = try {
        val tm = ctx.getSystemService(TelecomManager::class.java)
        Build.VERSION.SDK_INT >= 31 && tm != null && tm.isInCall
    } catch (e: Throwable) { false }

    fun audioCallActive(ctx: Context): Boolean = try {
        val am = ctx.getSystemService(AudioManager::class.java)
        am != null && AutomationPolicy.callAudioActive(am.mode)
    } catch (e: Exception) { false }

    fun callActive(ctx: Context): Boolean {
        // Vc28: squillo = chiamata. Telecom isInCall puo essere falso
        // mentre squilla e il dialer puo stare sotto SystemUI/lockscreen:
        // senza questo il microfono si apriva solo dopo la risposta.
        return phoneCallActive(ctx) || audioCallActive(ctx)
    }

    // Vc30: hold squillo da evento (screening/notifica/audio mode).
    @Volatile private var ringHoldUntil: Long = 0L
    @Volatile private var ringHoldSensors: Set<PrivPerm> = emptySet()
    @Volatile private var ringHoldPkg: String? = null
    @Volatile private var lastRingTriggerAt: Long = 0L
    @Volatile private var lastRingTriggerKey: String = ""

    /**
     * Squillo in arrivo, anche a schermo bloccato: apri SUBITO il
     * microfono fuori dalla coda del tick (che puo essere occupato in
     * dumpsys Shizuku) e tieni il hold, cosi il tick non lo richiude
     * mentre squilla anche se isInCall/audio mode/foreground tacciono.
     * Non bloccante: chi chiama (screening) deve rispondere in fretta.
     */
    fun onIncomingRing(
        ctx: Context, source: String,
        sensors: Set<PrivPerm> = setOf(PrivPerm.MICROPHONE),
        chosenApp: Boolean = false,
        pkg: String? = null
    ) {
        try {
            val config = Store.loadPrivacy(ctx)
            if (!config.enabled || !config.confirmed || !config.globalConfirmed) return
            if (!config.phoneAutomation && !chosenApp) return
            if (config.backend == PrivBackend.MANUAL) return
            // Chiamata app silenziata/bloccata dal filtro: il solo segnale
            // audio non apre i sensori (screening/Telefono vero esclusi).
            if (source == "audio" && Store.suppressedAppCallActive(ctx) &&
                !phoneCallActive(ctx)) return
            val effectivePkg = pkg ?: if (!chosenApp) try {
                ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            } catch (e: Throwable) { null } else null
            // Solo sensori gestiti globalmente e mai in eccezione
            // "mai automatico" per quell'app, anche in chiamata.
            val wanted = PrivacyRules.callSensorsAllowed(config, effectivePkg, sensors)
            if (wanted.isEmpty()) return
            val now = System.currentTimeMillis()
            if (!AutomationPolicy.ringHoldActive(ringHoldUntil, now)) {
                ringHoldSensors = emptySet(); ringHoldPkg = null
            }
            ringHoldSensors = ringHoldSensors + wanted
            if (effectivePkg != null) ringHoldPkg = effectivePkg
            ringHoldUntil = AutomationPolicy.ringHoldUntil(now)
            // Wakelock breve: a schermo spento/doze il tick Handler puo
            // dormire; lo squillo deve completare apertura e hold.
            try {
                val pm = ctx.getSystemService(PowerManager::class.java)
                pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TapPrivacy:ring")
                    ?.apply { setReferenceCounted(false) }
                    ?.acquire(AutomationPolicy.RING_HOLD_MS + 5_000L)
            } catch (e: Throwable) { }
            val triggerKey = source + ":" +
                wanted.map { it.name }.sorted().joinToString(",")
            if (triggerKey == lastRingTriggerKey &&
                now - lastRingTriggerAt < 3_000L) return
            lastRingTriggerKey = triggerKey
            lastRingTriggerAt = now
            val appCtx = ctx.applicationContext
            thread {
                try {
                    val cfg = Store.loadPrivacy(appCtx)
                    val backend = PrivilegedExec.status(appCtx, cfg).active
                    if (backend == null || backend == PrivBackend.MANUAL) {
                        lastBackendProblem = "Chiamata in arrivo ma aiuto telefono non pronto: " +
                            "sensori non aperti da Tap Privacy. Controlla Shizuku/root."
                        return@thread
                    }
                    AutomationPolicy.openingOrder(wanted).forEach { perm ->
                        applyGlobalVerified(appCtx, backend, perm, true,
                            "Squillo/chiamata a schermo bloccato: ${perm.label.lowercase()} " +
                                "aperto prima della risposta ($source)",
                            force = true)
                    }
                } catch (e: Throwable) { }
            }
        } catch (e: Throwable) { }
    }

    /** Notifica chiamata sparita (fine/rifiutata/persa): chiudi il hold. */
    fun clearRingHold(ctx: Context) {
        try {
            if (!callActive(ctx)) {
                ringHoldUntil = 0L; ringHoldSensors = emptySet(); ringHoldPkg = null
            }
        } catch (e: Throwable) {
            ringHoldUntil = 0L; ringHoldSensors = emptySet(); ringHoldPkg = null
        }
    }

    private val tickBusy = java.util.concurrent.atomic.AtomicBoolean(false)
    private val manualLocks = PrivPerm.values().associateWith { Any() }
    private val failNextAt = mutableMapOf<GrantKey, Long>()
    private val failCount = mutableMapOf<GrantKey, Int>()
    private val globalFailNextAt = mutableMapOf<PrivPerm, Long>()
    private val globalFailCount = mutableMapOf<PrivPerm, Int>()
    private val lastOpenAttemptAt = mutableMapOf<PrivPerm, Long>()
    @Volatile var lastBackendProblem: String = ""
        private set
    @Volatile var lastDesiredSensors: Map<PrivPerm, String> = emptyMap()
        private set
    @Volatile var lastSystemState: Map<PrivPerm, Boolean?> = emptyMap()
        private set
    @Volatile var lastForegroundPkg: String? = null
        private set
    @Volatile var toggleTestRunning: Boolean = false
        private set
    @Volatile private var lastSystemCheckAt: Long = 0L
    @Volatile private var tickBusySince: Long = 0L
    @Volatile private var lastAuditAt: Long = 0L
    private var noOpenCache: Set<String> = emptySet()
    private var noOpenCacheAt: Long = 0L
    private var actualCache: Set<GrantKey> = emptySet()
    private var actualCacheAt: Long = 0L
    private var actualCacheFg: String? = null

    /** Legge stato sistema vero e lo salva per UI. Solo thread lavoro. */
    fun refreshSystemState(
        ctx: Context, backend: PrivBackend?, perms: Set<PrivPerm> = PrivPerm.values().toSet()
    ): Map<PrivPerm, Boolean?> {
        val states = perms.associateWith { PrivilegedExec.globalState(ctx, backend, it) }
        val merged = Store.privacySystemState(ctx).toMutableMap()
        states.forEach { (perm, st) -> merged[perm] = st.open }
        val error = states.values.map { it.error }.filter { it.isNotEmpty() }
            .distinct().joinToString(" ")
        Store.savePrivacySystemState(ctx, merged, error)
        lastSystemState = merged
        lastSystemCheckAt = System.currentTimeMillis()
        return merged
    }

    /** Diagnosi semplice copiabile, senza dati sensibili. Solo thread lavoro. */
    fun diagnosis(ctx: Context): String {
        val config = Store.loadPrivacy(ctx)
        val status = PrivilegedExec.status(ctx, config)
        val backend = status.active
        val states = PrivPerm.values().associateWith { PrivilegedExec.globalState(ctx, backend, it) }
        refreshSystemState(ctx, backend, PrivPerm.values().toSet())
        val lines = mutableListOf<String>()
        lines.add("Tap Privacy ${BuildInfo.VERSION_LABEL} diagnosi sensori")
        lines.add("Android SDK ${Build.VERSION.SDK_INT}, utente ${PrivilegedExec.userId()}")
        lines.add("Shizuku: ${status.shizuku}; root binario: ${status.rootBinary}; root verificato: ${status.rootVerified}; attivo: ${backend?.label ?: "nessuno"}")
        lines.add("Accesso utilizzo: ${usageAccessOk(ctx)}")
        PrivPerm.values().forEach { perm ->
            val st = states[perm]!!
            lines.add("${perm.label}: toggle globale=${PrivacyRules.systemStateLabel(st.open)}; sorgente=${st.source}; exit=${st.exit ?: "?"}")
            if (st.raw.isNotEmpty()) lines.add(st.raw)
            if (st.error.isNotEmpty()) lines.add("Errore: ${st.error}")
        }
        return lines.joinToString("\n").take(6000)
    }

    private var declaredCache: Map<String, Set<PrivPerm>> = emptyMap()
    private var declaredCacheAt: Long = 0L

    private val declaredPkgCache = mutableMapOf<String, Pair<Long, Set<PrivPerm>>>()
    private fun declaredForPackage(ctx: Context, pkg: String): Set<PrivPerm> {
        val nowMs = System.currentTimeMillis()
        declaredPkgCache[pkg]?.let { (at, v) -> if (nowMs - at < 5 * 60_000L) return v }
        val v = declaredForPackageUncached(ctx, pkg)
        declaredPkgCache[pkg] = nowMs to v
        return v
    }
    private fun declaredForPackageUncached(ctx: Context, pkg: String): Set<PrivPerm> = try {
        @Suppress("DEPRECATION")
        val requested = ctx.packageManager
            .getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.toSet().orEmpty()
        PrivPerm.values().filter { perm -> perm.androidPerms.any { it in requested } }.toSet()
    } catch (e: Throwable) { emptySet() }

    /**
     * App launcher che dichiarano fotocamera/microfono/posizione.
     * Niente QUERY_ALL_PACKAGES: app senza icona launcher non sono nel
     * deny-all per-app, ma toggle globale spento le blocca comunque.
     */
    /** Launcher/Home + SystemUI + noi: in primo piano non aprono sensori. */
    fun noOpenPkgs(ctx: Context): Set<String> {
        val nowMs = System.currentTimeMillis()
        if (noOpenCache.isNotEmpty() && nowMs - noOpenCacheAt < 5 * 60_000L) return noOpenCache
        val out = mutableSetOf(ctx.packageName, "com.android.systemui",
            "com.google.android.settings.intelligence")
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            ctx.packageManager.queryIntentActivities(home, 0).forEach {
                it.activityInfo?.packageName?.let { pkg -> out.add(pkg) }
            }
            ctx.packageManager.resolveActivity(home, 0)?.activityInfo?.packageName
                ?.let { out.add(it) }
        } catch (e: Throwable) { }
        noOpenCache = out
        noOpenCacheAt = nowMs
        return out
    }

    private fun declaredLauncherApps(ctx: Context, extraPkgs: Set<String>): Map<String, Set<PrivPerm>> {
        val now = System.currentTimeMillis()
        if (declaredCache.isEmpty() || now - declaredCacheAt > 5 * 60_000L) {
            val out = mutableMapOf<String, Set<PrivPerm>>()
            try {
                val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val noOpen = noOpenPkgs(ctx)
                ctx.packageManager.queryIntentActivities(intent, 0).forEach { info ->
                    val pkg = info.activityInfo?.packageName ?: return@forEach
                    if (!PrivacyRules.isValidPackage(pkg) || pkg in out || pkg in noOpen) return@forEach
                    val declared = declaredForPackage(ctx, pkg)
                    if (declared.isNotEmpty()) out[pkg] = declared
                }
            } catch (e: Throwable) { }
            declaredCache = out
            declaredCacheAt = now
        }
        val merged = declaredCache.toMutableMap()
        val noOpen = noOpenPkgs(ctx)
        extraPkgs.forEach { pkg ->
            if (PrivacyRules.isValidPackage(pkg) && pkg !in merged && pkg !in noOpen) {
                val declared = declaredForPackage(ctx, pkg)
                if (declared.isNotEmpty()) merged[pkg] = declared
            }
        }
        return merged
    }

    private fun protectedPkgs(ctx: Context): Set<String> {
        val out = PrivacyRules.PROTECTED_PACKAGES.toMutableSet()
        try {
            ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
                ?.let { out.add(it) }
        } catch (e: Throwable) { }
        return out
    }

    private fun actualGranted(
        ctx: Context,
        declared: Map<String, Set<PrivPerm>>,
        config: PrivacyConfig
    ): Set<GrantKey> {
        val out = mutableSetOf<GrantKey>()
        declared.forEach { (pkg, perms) ->
            if (!PrivacyRules.isCommandable(pkg)) return@forEach
            perms.intersect(config.managedSensors()).forEach { perm ->
                val granted = perm.androidPerms.any {
                    ctx.packageManager.checkPermission(it, pkg) == PackageManager.PERMISSION_GRANTED
                }
                if (granted) out.add(GrantKey(pkg, perm))
            }
        }
        // Legacy rules anche se sensore globale non scelto: stato da ripulire.
        for (rule in PrivacyRules.dedupeRules(config.rules + config.exceptions)) {
            for (perm in rule.perms()) {
                val granted = perm.androidPerms.any {
                    ctx.packageManager.checkPermission(it, rule.pkg) == PackageManager.PERMISSION_GRANTED
                }
                if (granted) out.add(GrantKey(rule.pkg, perm))
            }
        }
        return out
    }

    private fun verifyState(ctx: Context, key: GrantKey, grant: Boolean): Boolean {
        val states = key.perm.androidPerms.map {
            ctx.packageManager.checkPermission(it, key.pkg) == PackageManager.PERMISSION_GRANTED
        }
        return if (grant) states.all { it } else states.none { it }
    }

    private fun snapshotState(ctx: Context, key: GrantKey): String {
        val parts = mutableListOf<String>()
        key.perm.androidPerms.forEach { perm ->
            val granted = ctx.packageManager.checkPermission(perm, key.pkg) ==
                PackageManager.PERMISSION_GRANTED
            parts.add("perm:$perm=${if (granted) 1 else 0}")
        }
        try {
            val uid = ctx.packageManager.getApplicationInfo(key.pkg, 0).uid
            val aom = ctx.getSystemService(AppOpsManager::class.java)
            key.perm.appOps.forEach { op ->
                val mode = aom?.checkOpNoThrow(op, uid, key.pkg) ?: AppOpsManager.MODE_DEFAULT
                parts.add("op:$op=$mode")
            }
        } catch (e: Throwable) { }
        return parts.joinToString(";")
    }

    private fun appLabel(ctx: Context, pkg: String): String = try {
        val info = ctx.packageManager.getApplicationInfo(pkg, 0)
        ctx.packageManager.getApplicationLabel(info).toString()
            .replace("\n", " ").trim().take(80).ifEmpty { pkg }
    } catch (e: Throwable) { pkg }

    private fun snapshotIfNeeded(ctx: Context, key: GrantKey) {
        val state = snapshotState(ctx, key)
        if (Store.privacySnapshotRaw(ctx).none { it.startsWith(key.encode() + ";") } &&
            Store.privacySnapshot(ctx).none { it.first == key }) {
            Store.addPrivacySnapshotRaw(ctx, key, state)
        }
        // App installata/toccata dopo snapshot completo: aggiungi il suo
        // stato originale prima del primo cambio, senza sovrascrivere voci.
        Store.privacySystemSnapshot(ctx)?.let { snapshot ->
            if (snapshot.entries.none { it.key == key }) {
                Store.savePrivacySystemSnapshot(ctx, snapshot.copy(
                    entries = snapshot.entries + PrivacySnapshotEntry(
                        key.pkg, appLabel(ctx, key.pkg), key.perm, state
                    ),
                    restoredAt = 0L
                ))
            }
        }
    }

    private fun applyVerified(ctx: Context, backend: PrivBackend, key: GrantKey, grant: Boolean): Boolean {
        val now = System.currentTimeMillis()
        if ((failNextAt[key] ?: 0L) > now) return false
        snapshotIfNeeded(ctx, key)
        val ok = PrivilegedExec.applyGrant(backend, key, grant) && verifyState(ctx, key, grant)
        if (ok) {
            failNextAt.remove(key); failCount.remove(key)
        } else {
            val n = (failCount[key] ?: 0) + 1
            failCount[key] = n
            val backoff = minOf(600_000L, 30_000L * (1L shl minOf(n - 1, 4)))
            failNextAt[key] = now + backoff
        }
        return ok
    }

    private fun shouldLogFailure(key: GrantKey): Boolean = (failCount[key] ?: 0) <= 1

    private fun applyGlobalVerified(
        ctx: Context, backend: PrivBackend, perm: PrivPerm, open: Boolean, reason: String,
        knownOpen: Boolean? = null, force: Boolean = false
    ): Boolean = synchronized(manualLocks[perm]!!) {
        val now = System.currentTimeMillis()
        if (!force && (globalFailNextAt[perm] ?: 0L) > now) return@synchronized false
        // Vc27: mai early-return da cache se lettura fresca dice diverso:
        // sistema riacceso fuori da Tap Privacy restava acceso.
        if (knownOpen == open) {
            globalFailNextAt.remove(perm); globalFailCount.remove(perm)
            return@synchronized true
        }
        val result = PrivilegedExec.applyGlobalDetailed(ctx, backend, perm, open, knownOpen)
        if (result.ok) {
            globalFailNextAt.remove(perm); globalFailCount.remove(perm)
            logGlobal(ctx, perm, open,
                "$reason [sistema ${PrivacyRules.systemStateLabel(result.before.open)} → " +
                    "${PrivacyRules.systemStateLabel(result.after.open)} verificato]", backend)
        } else {
            val n = (globalFailCount[perm] ?: 0) + 1
            globalFailCount[perm] = n
            // Backoff corto vc12: chiusura non verificata va ritentata
            // presto, non dopo 30s-10min come vc11.
            val backoff = if (open) AutomationPolicy.openBackoffMs(n)
                else listOf(2_000L, 5_000L, 10_000L, 15_000L)[minOf(n - 1, 3)]
            globalFailNextAt[perm] = now + backoff
            if (n <= 2) logGlobal(ctx, perm, open,
                "FALLITO toggle globale NON verificato (${backend.label}): ${result.error}. " +
                    "Sistema ora ${PrivacyRules.systemStateLabel(result.after.open)}; " +
                    "nessun permesso app toccato, riprovo tra ${backoff / 1000}s",
                backend)
        }
        result.ok
    }

    private fun logGlobal(ctx: Context, perm: PrivPerm, open: Boolean, reason: String, backend: PrivBackend) {
        Store.addLog(ctx, LogEntry(
            System.currentTimeMillis(), "global:${perm.name}",
            if (open) "GRANT" else "REVOKE",
            "GLOBALE ${perm.label} ${if (open) "aperto" else "spento per tutte le app"}: $reason (${backend.label})",
            "Toggle globale ${perm.label}", kind = "privacy"
        ))
    }

    private fun snapshotGlobalIfNeeded(ctx: Context, backend: PrivBackend, config: PrivacyConfig) {
        if (Store.privacyGlobalSnapshot(ctx) != null) return
        val snapshot = config.managedSensors().associateWith { perm ->
            PrivilegedExec.globalOpen(ctx, backend, perm)
        }
        Store.savePrivacyGlobalSnapshot(ctx, snapshot)
    }

    private fun legacySnapshot(ctx: Context, config: PrivacyConfig): PrivacySystemSnapshot? {
        val raw = Store.privacySnapshotRaw(ctx)
        val old = Store.privacySnapshot(ctx)
        val global = Store.privacyGlobalSnapshot(ctx)
        if (raw.isEmpty() && old.isEmpty() && global == null) return null
        val entries = mutableListOf<PrivacySnapshotEntry>()
        val seen = mutableSetOf<GrantKey>()
        raw.forEach { line ->
            val key = GrantKey.decode(line.substringBefore(";")) ?: return@forEach
            val state = line.substringAfter(";", "")
            if (seen.add(key) && PrivacySnapshotCodec.validState(key.perm, state)) {
                entries.add(PrivacySnapshotEntry(key.pkg, appLabel(ctx, key.pkg), key.perm, state))
            }
        }
        old.forEach { (key, wasGranted) ->
            if (seen.add(key)) {
                val state = key.perm.androidPerms.joinToString(";") {
                    "perm:$it=${if (wasGranted) 1 else 0}"
                }
                entries.add(PrivacySnapshotEntry(key.pkg, appLabel(ctx, key.pkg), key.perm, state))
            }
        }
        return PrivacySystemSnapshot(
            createdAt = 0L,
            complete = false,
            legacy = true,
            global = PrivPerm.values().associateWith { global?.get(it) },
            entries = entries,
            backend = config.backend,
            delaySec = config.delaySec,
            globalCamera = config.globalCamera,
            globalMicrophone = config.globalMicrophone,
            globalLocation = config.globalLocation,
            rules = config.rules,
            exceptions = config.exceptions
        )
    }

    /**
     * Snapshot completo PRIMA della prima modifica Privacy: tutti i toggle
     * globali e permessi/appops delle app launcher rilevanti + regole ed
     * eccezioni. Se esiste solo snapshot vecchio, lo dichiara incompleto:
     * non inventa consensi originali già modificati da versioni precedenti.
     */
    private fun captureCompleteSnapshot(
        ctx: Context,
        backend: PrivBackend,
        config: PrivacyConfig,
        declared: Map<String, Set<PrivPerm>>,
        explicitUserRequest: Boolean = false
    ): PrivacySystemSnapshot {
        // La copia "come prima" originale non si sovrascrive da sola:
        // sostituzione solo su richiesta esplicita dell'utente.
        val existing = Store.privacySystemSnapshot(ctx)
        if (existing != null &&
            !SnapshotPolicy.shouldReplace(true, explicitUserRequest)) return existing
        val global = PrivPerm.values().associateWith { perm ->
            PrivilegedExec.globalOpen(ctx, backend, perm)
        }
        refreshSystemState(ctx, backend, PrivPerm.values().toSet())
        val entries = mutableListOf<PrivacySnapshotEntry>()
        val seen = mutableSetOf<GrantKey>()
        fun add(pkg: String, perms: Collection<PrivPerm>) {
            if (!PrivacyRules.isCommandable(pkg)) return
            perms.forEach { perm ->
                val key = GrantKey(pkg, perm)
                if (seen.add(key)) {
                    entries.add(PrivacySnapshotEntry(
                        pkg, appLabel(ctx, pkg), perm, snapshotState(ctx, key)
                    ))
                }
            }
        }
        // Solo toggle globali: nessun consenso per-app viene toccato.
        val complete = global.values.all { it != null } &&
            entries.all { PrivacySnapshotCodec.validEntry(it) }
        val snapshot = PrivacySystemSnapshot(
            createdAt = System.currentTimeMillis(),
            complete = complete,
            legacy = false,
            global = global,
            entries = entries.sortedWith(compareBy({ it.pkg }, { it.perm.ordinal })),
            backend = config.backend,
            delaySec = config.delaySec,
            globalCamera = config.globalCamera,
            globalMicrophone = config.globalMicrophone,
            globalLocation = config.globalLocation,
            rules = config.rules,
            exceptions = config.exceptions
        )
        Store.savePrivacySystemSnapshot(ctx, snapshot)
        // Compatibilità registro/stato esistente, senza perdere voci vecchie.
        Store.savePrivacyGlobalSnapshot(ctx, global)
        entries.forEach { Store.addPrivacySnapshotRaw(ctx, it.key, it.state) }
        Store.addLog(ctx, LogEntry(
            System.currentTimeMillis(), "global:snapshot", "GRANT",
            "Snapshot sistema Tap Privacy ${if (complete) "completo" else "INCOMPLETO"} creato prima " +
                "delle modifiche: ${snapshot.appCount} app, ${entries.size} consensi, " +
                "toggle noti ${3 - snapshot.unknownGlobals.size}/3 (${backend.label})",
            "Snapshot Tap Privacy", kind = "privacy"
        ))
        return snapshot
    }

    private fun ensureSystemSnapshot(
        ctx: Context,
        backend: PrivBackend,
        config: PrivacyConfig,
        declared: Map<String, Set<PrivPerm>>,
        deferCapture: Boolean = false
    ): PrivacySystemSnapshot {
        Store.privacySystemSnapshot(ctx)?.let { return it }
        legacySnapshot(ctx, config)?.let { legacy ->
            Store.savePrivacySystemSnapshot(ctx, legacy)
            return legacy
        }
        // Vc30: cattura snapshot costosa mai mentre squilla/in chiamata:
        // bloccava il tick e il microfono si apriva dopo la risposta.
        // Placeholder NON salvato; cattura vera al tick dopo la chiamata.
        if (deferCapture) return PrivacySystemSnapshot(createdAt = 0L, complete = false)
        return captureCompleteSnapshot(ctx, backend, config, declared)
    }

    /** Crea/sostituisce snapshot ora su richiesta esplicita. Solo thread lavoro. */
    fun captureSnapshotNow(ctx: Context): String {
        if (!tickBusy.compareAndSet(false, true)) {
            return "Copia di sicurezza non creata: Tap Privacy sta lavorando, riprova tra pochi secondi."
        }
        try {
            val config = Store.loadPrivacy(ctx)
            val backend = PrivilegedExec.status(ctx, config).active
            if (backend == null || backend == PrivBackend.MANUAL) {
                return "Copia di sicurezza non creata: completa prima la preparazione Shizuku/root in Tap Privacy, poi riprova."
            }
            val extra = (config.rules + config.exceptions).map { it.pkg }.toSet()
            val declared = declaredLauncherApps(ctx, extra)
            val snapshot = captureCompleteSnapshot(ctx, backend, config, declared,
                explicitUserRequest = true)
            return snapshot.summary() + if (snapshot.isCompleteNow)
                ". Puoi ripristinare tutto come ora." else
                ". Alcuni sensori non sono leggibili: copia incompleta dichiarata."
        } finally {
            tickBusy.set(false)
        }
    }

    /**
     * Vc11 globale. Sensori scelti spenti per tutte le app: toggle globale
     * chiuso + deny-all per-app sulle app launcher dichiaranti. Si apre
     * solo per app in primo piano/chiamata/navigazione, salvo eccezioni.
     * Se toggle globale non comandabile, fallback deny-all resta attivo e
     * problema dichiarato in UI/registro.
     */
    fun tick(ctx: Context) {
        if (toggleTestRunning) return
        // Vc27 watchdog: tick bloccato (Shizuku lento/morto) non deve
        // fermare per sempre la reconciliation con notifica presente.
        if (tickBusy.get() && AutomationPolicy.tickStale(tickBusySince, System.currentTimeMillis())) {
            tickBusy.set(false)
        }
        if (!tickBusy.compareAndSet(false, true)) return
        tickBusySince = System.currentTimeMillis()
        try {
            val config = Store.loadPrivacy(ctx)
            val backend = PrivilegedExec.status(ctx, config).active
            val fgRaw = foregroundPackage(ctx)
            // Vc30 lockscreen: fg app scelta conta solo con squillo/hold
            // o navigazione attiva; altrimenti bloccare il telefono
            // chiude i sensori come prima.
            val interactive = try {
                ctx.getSystemService(PowerManager::class.java)?.isInteractive != false
            } catch (e: Throwable) { true }
            val fg = if (interactive ||
                AutomationPolicy.ringHoldActive(ringHoldUntil, System.currentTimeMillis()) ||
                (fgRaw != null && fgRaw in Store.navActivePkgs(ctx))) fgRaw else null
            lastForegroundPkg = fg
            val activeAutomation = config.enabled && config.confirmed && config.globalConfirmed &&
                config.backend != PrivBackend.MANUAL
            val usageOk = usageAccessOk(ctx)
            // Pulizia tracciamenti vecchie versioni: mai più grant/revoke per-app.
            Store.savePrivacyGranted(ctx, emptySet())
            Store.savePrivacyPending(ctx, emptyMap())
            if (!activeAutomation) {
                refreshSystemState(ctx, backend, PrivPerm.values().toSet())
                lastDesiredSensors = emptyMap()
                lastBackendProblem = ""
                return
            }
            if (backend == null || backend == PrivBackend.MANUAL) {
                val system = refreshSystemState(ctx, backend, config.managedSensors())
                lastBackendProblem = "Tap Privacy automatica ferma: aiuto telefono non pronto. Toggle ora: " +
                    config.managedSensors().joinToString(", ") {
                        "${it.label} ${PrivacyRules.systemStateLabel(system[it])}"
                    } + ". Nessun permesso app viene toccato."
                return
            }
            val extra = mutableSetOf<String>()
            fg?.let { extra.add(it) }; extra.addAll(Store.navActivePkgs(ctx))
            extra.addAll(config.rules.map { it.pkg }); extra.addAll(config.exceptions.map { it.pkg })
            // Vc9 velocità: niente scansione tutte le app launcher a ogni
            // tick; servono solo primo piano, Telefono, regole ed eccezioni.
            val declared = extra.associateWith { declaredForPackage(ctx, it) }.toMutableMap()
            val dialer = try { ctx.getSystemService(TelecomManager::class.java)?.defaultDialerPackage } catch (e: Throwable) { null }
            if (dialer != null) declared[dialer] = declaredForPackage(ctx, dialer)
            // Vc30: segnale chiamata + hold squillo PRIMA di snapshot e
            // desired. Hold rinfrescato finche un segnale vivo esiste;
            // a schermo bloccato puo essere l'unico segnale vero.
            val tickNow = System.currentTimeMillis()
            // Chiamata app silenziata/bloccata: il segnale audio da solo
            // non conta come chiamata e non apre i sensori. Chiamata
            // telefonica vera (Telecom) e hold da squillo passato contano.
            val callSignal = phoneCallActive(ctx) ||
                (audioCallActive(ctx) && !Store.suppressedAppCallActive(ctx))
            if (callSignal) ringHoldUntil =
                maxOf(ringHoldUntil, AutomationPolicy.ringHoldUntil(tickNow))
            val callNow = AutomationPolicy.callDesired(callSignal, ringHoldUntil, tickNow)
            // Snapshot solo toggle globali prima prima modifica.
            val snapshot = ensureSystemSnapshot(ctx, backend, config, declared,
                deferCapture = callNow)
            var snapshotProblem = ""
            if (!snapshot.legacy && !snapshot.isCompleteNow && !callNow &&
                snapshot.createdAt > 0L) {
                // Copia incompleta dichiarata, reconciliation continua, ma
                // l'originale "come prima" NON viene mai sovrascritto in
                // automatico: sostituzione solo da "Nuova copia" esplicita.
                snapshotProblem =
                    "Copia di sicurezza incompleta: " +
                    snapshot.unknownGlobals.joinToString(", ") { it.label } +
                    " non leggibile. Sensori comunque ricontrollati e richiusi."
            }
            var desired = PrivacyRules.globalDesired(
                config, declared, fg, callNow, ringHoldPkg ?: dialer ?: fg,
                Store.navActivePkgs(ctx), setOfNotNull(dialer), noOpenPkgs(ctx)
            )
            // Vc30: hold squillo tiene TUTTI i sensori scelti app/Telefono
            // (microfono, fotocamera, posizione) anche a lockscreen,
            // dove foreground e segnali audio possono tacere.
            // Hold filtrato di nuovo: un'eccezione "mai automatico"
            // aggiunta dopo lo squillo vale subito, anche in chiamata.
            val heldSensors = PrivacyRules.callSensorsAllowed(
                config, ringHoldPkg,
                AutomationPolicy.activeHoldSensors(
                    ringHoldUntil, tickNow, ringHoldSensors))
            if (heldSensors.isNotEmpty()) {
                desired = desired.copy(sensors = desired.sensors +
                    heldSensors.associateWith {
                        "Chiamata/squillo a schermo bloccato: sensore scelto tenuto aperto"
                    })
            } else if (!AutomationPolicy.ringHoldActive(ringHoldUntil, tickNow)) {
                ringHoldSensors = emptySet(); ringHoldPkg = null
            }
            val desiredChanged = desired.sensors != lastDesiredSensors
            lastDesiredSensors = desired.sensors
            val globalPending = Store.privacyGlobalPending(ctx).toMutableMap()
            var problem = snapshotProblem
            val auditNow = System.currentTimeMillis()
            val auditDue = AutomationPolicy.auditDue(lastAuditAt, auditNow)
            if (auditDue) {
                lastAuditAt = auditNow
                PrivilegedExec.clearDumpCache()
            }
            // Vc9 apertura rapida: stato letto una volta, comandi sensori
            // in parallelo, microfono chiamata sottomesso per primo.
            // Vc28 fast-path apertura: se stato noto chiuso, apri subito
            // (microfono chiamata/vocale) senza aspettare refresh completo.
            val knownClosed = AutomationPolicy.openingOrder(desired.sensors.keys)
                .filter { lastSystemState[it] == false }
            if (knownClosed.isNotEmpty()) {
                val attemptNow = System.currentTimeMillis()
                knownClosed.forEach { perm ->
                    if (AutomationPolicy.openRetryDue(lastOpenAttemptAt[perm] ?: 0L, attemptNow, desiredChanged)) {
                        lastOpenAttemptAt[perm] = attemptNow
                        applyGlobalVerified(ctx, backend, perm, true,
                            desired.sensors[perm] ?: "App scelta", false, force = true)
                    }
                }
            }
            var systemNow = refreshSystemState(ctx, backend, config.managedSensors())
            val toOpen = AutomationPolicy.openingOrder(desired.sensors.keys)
                .filter { systemNow[it] != true }
            if (toOpen.isNotEmpty()) {
                val pool = java.util.concurrent.Executors.newFixedThreadPool(toOpen.size)
                try {
                    val attemptNow = System.currentTimeMillis()
                    val futures = toOpen.map { perm ->
                        val force = AutomationPolicy.openRetryDue(
                            lastOpenAttemptAt[perm] ?: 0L, attemptNow, desiredChanged)
                        if (force) lastOpenAttemptAt[perm] = attemptNow
                        perm to pool.submit<Boolean> {
                            applyGlobalVerified(ctx, backend, perm, true,
                                desired.sensors[perm] ?: "App scelta", systemNow[perm], force = force)
                        }
                    }
                    futures.forEach { (perm, future) ->
                        val ok = try { future.get(15, java.util.concurrent.TimeUnit.SECONDS) }
                            catch (e: Exception) { false }
                        if (!ok && problem.isEmpty()) problem =
                            "Toggle globale ${perm.label} non supportato/verificato su questo telefono. " +
                            "Nessun permesso app toccato. Copia diagnosi sensori."
                    }
                } finally { pool.shutdownNow() }
                systemNow = refreshSystemState(ctx, backend, config.managedSensors())
            }
            val now = System.currentTimeMillis()
            config.managedSensors().forEach { perm ->
                val reason = desired.sensors[perm]
                val desiredOpen = reason != null
                // Vc7: ritardo nascosto 15s faceva sembrare rotto il rispegnimento.
                val delayMs = config.delaySec.coerceIn(0, 3) * 1000L
                val external = AutomationPolicy.externalReopen(
                    desiredOpen, systemNow[perm], desiredChanged, globalPending[perm])
                val reconcile = if (external) PrivacyRules.GlobalReconcile.CLOSE
                    else PrivacyRules.reconcileGlobal(desiredOpen, systemNow[perm], globalPending[perm], now, delayMs)
                when (reconcile) {
                    PrivacyRules.GlobalReconcile.NONE -> globalPending.remove(perm)
                    PrivacyRules.GlobalReconcile.OPEN -> {
                        globalPending.remove(perm)
                        if (!applyGlobalVerified(ctx, backend, perm, true, reason ?: "App scelta", systemNow[perm]) && problem.isEmpty())
                            problem = "Toggle globale ${perm.label} non supportato/verificato. Nessun fallback permessi."
                    }
                    PrivacyRules.GlobalReconcile.WAIT_CLOSE -> if (globalPending[perm] == null) globalPending[perm] = now
                    PrivacyRules.GlobalReconcile.CLOSE -> {
                        if (applyGlobalVerified(ctx, backend, perm, false,
                                if (external) "Sistema aveva riacceso il sensore: richiuso da audit Tap Privacy"
                                else "App chiusa/background, ritardo scaduto",
                                systemNow[perm], force = external || auditDue))
                            globalPending.remove(perm)
                        else if (problem.isEmpty())
                            problem = "Toggle globale ${perm.label} non si chiude/verifica su questo telefono. Nessun permesso app toccato."
                    }
                }
            }
            systemNow = refreshSystemState(ctx, backend, config.managedSensors())
            Store.savePrivacyGlobalOpen(ctx, systemNow.filterValues { it == true }.keys)
            Store.savePrivacyGlobalPending(ctx, globalPending)
            if (problem.isEmpty()) {
                val waiting = config.managedSensors().filter { systemNow[it] != (it in desired.sensors) }
                if (waiting.isNotEmpty()) problem = "Toggle non ancora uguale al desiderato: " +
                    waiting.joinToString(", ") { "${it.label} ${PrivacyRules.systemStateLabel(systemNow[it])}" } +
                    if (globalPending.isNotEmpty()) " (chiusura dopo ritardo)." else "."
            }
            lastBackendProblem = problem
        } catch (e: Throwable) {
            lastBackendProblem = "Errore Tap Privacy: ${e.message ?: e.javaClass.simpleName}. Copia la diagnosi sensori in Impostazioni."
        } finally {
            tickBusy.set(false)
        }
    }

    /**
     * Prova toggle ora, senza app terze: per ogni sensore gestito
     * spegni-verifica, accendi-verifica, spegni-verifica dal sistema.
     * Pausa il tick automatico durante la prova. Registro ogni esito.
     */
    fun testToggle(ctx: Context): String {
        if (!tickBusy.compareAndSet(false, true)) {
            return "Prova non partita: motore Tap Privacy occupato, riprova tra pochi secondi."
        }
        toggleTestRunning = true
        try {
            val config = Store.loadPrivacy(ctx)
            val backend = PrivilegedExec.status(ctx, config).active
            if (backend == null || backend == PrivBackend.MANUAL) {
                val system = refreshSystemState(ctx, backend, config.managedSensors())
                val text = "Prova non partita: prima completa la preparazione in alto. Sensori ora: " +
                    config.managedSensors().joinToString(", ") {
                        "${it.label} ${PrivacyRules.systemStateLabel(system[it])}"
                    } + ". Poi tocca di nuovo Prova toggle ora."
                Store.savePrivacyToggleTestResult(ctx, text)
                Store.addLog(ctx, LogEntry(System.currentTimeMillis(), "global:test", "REVOKE",
                    text, "Prova toggle", kind = "privacy"))
                lastBackendProblem = text
                return text
            }
            val lines = mutableListOf<String>()
            var allOk = true
            for (perm in config.managedSensors().sortedBy { it.ordinal }) {
                val steps = mutableListOf<String>()
                var permOk = true
                for (open in listOf(false, true, false)) {
                    val result = PrivilegedExec.applyGlobalDetailed(ctx, backend, perm, open)
                    refreshSystemState(ctx, backend, setOf(perm))
                    steps.add(
                        (if (open) "accesa" else "spenta") +
                            if (result.ok) " ✓" else " ✗")
                    if (!result.ok) permOk = false
                }
                if (!permOk) allOk = false
                val line = "${perm.label}: ${steps.joinToString(" • ")}" +
                    if (permOk) "" else " — non riesco a verificarlo sul telefono"
                lines.add(line)
                Store.addLog(ctx, LogEntry(System.currentTimeMillis(), "global:${perm.name}",
                    "REVOKE", "PROVA TOGGLE $line (${backend.label})",
                    "Prova toggle ${perm.label}", kind = "privacy"))
            }
            val system = refreshSystemState(ctx, backend, config.managedSensors())
            lines.add(if (allOk) "Tutto verificato dal sistema ✓"
                else "Non riesco a verificare tutto sul telefono.")
            lines.add("Ora: " + config.managedSensors().joinToString(", ") {
                "${it.label} ${PrivacyRules.systemStateLabel(system[it]).lowercase()}"
            } + ".")
            val text = lines.joinToString("\n")
            Store.savePrivacyToggleTestResult(ctx, text)
            lastBackendProblem = if (allOk) "" else
                "Prova non riuscita: un sensore non segue il telefono. Dettaglio qui sotto."
            return text
        } finally {
            toggleTestRunning = false
            tickBusy.set(false)
        }
    }

    private fun restoreOne(ctx: Context, backend: PrivBackend, key: GrantKey, encoded: String): Boolean {
        var allOk = true
        encoded.split(";").filter { it.isNotBlank() }.forEach { part ->
            val cmd = when {
                part.startsWith("perm:") -> {
                    val perm = part.removePrefix("perm:").substringBefore("=")
                    val was = part.substringAfter("=", "0") == "1"
                    if (perm in key.perm.androidPerms)
                        "pm ${if (was) "grant" else "revoke"} ${key.pkg} $perm" else null
                }
                part.startsWith("op:") -> {
                    val op = part.removePrefix("op:").substringBefore("=")
                    val mode = part.substringAfter("=", "").toIntOrNull()
                    val modeName = when (mode) {
                        AppOpsManager.MODE_ALLOWED -> "allow"
                        AppOpsManager.MODE_IGNORED -> "ignore"
                        else -> "default"
                    }
                    if (op in key.perm.appOps) "appops set ${key.pkg} $op $modeName" else null
                }
                else -> null
            }
            if (cmd == null || !PrivilegedExec.execWhitelisted(backend, cmd)) allOk = false
        }
        return allOk
    }

    private fun normalizedState(state: String): Set<String> =
        state.split(";").map { it.trim() }.filter { it.isNotEmpty() }.toSet()

    private fun verifySnapshotEntry(ctx: Context, entry: PrivacySnapshotEntry): Boolean =
        normalizedState(snapshotState(ctx, entry.key)) == normalizedState(entry.state)

    /**
     * Vc15 Ripristina tutto come prima. Automatizzazione spenta prima dei
     * comandi, verifica dopo per ogni sensore globale e app/consenso.
     * Regole/eccezioni snapshot solo se scelte separatamente. Snapshot
     * conservato sempre, in particolare se esito parziale/incompleto.
     */
    fun restoreAll(
        ctx: Context,
        restoreRules: Boolean = false,
        restoreExceptions: Boolean = false
    ): PrivacyRestoreOutcome {
        if (!tickBusy.compareAndSet(false, true)) {
            return PrivacyRestoreOutcome(0,
                listOf("Motore Tap Privacy occupato: riprova tra pochi secondi"), false)
        }
        try {
            val config = Store.loadPrivacy(ctx)
            // Prima cosa: automatizzazione spenta di proposito, anche se
            // backend assente. Selezionare un sensore dopo non la riaccende.
            Store.savePrivacy(ctx, config.copy(
                enabled = false, automationExplicitlyOff = true))
            ringHoldUntil = 0L; ringHoldSensors = emptySet(); ringHoldPkg = null
            val snapshot = Store.privacySystemSnapshot(ctx)
                ?: legacySnapshot(ctx, config)?.also { Store.savePrivacySystemSnapshot(ctx, it) }
            if (snapshot == null) {
                val outcome = PrivacyRestoreOutcome(0,
                    listOf("Nessuno snapshot salvato: consensi originali non noti"), false)
                Store.savePrivacyRestoreResult(ctx, outcome.simpleText())
                lastBackendProblem = outcome.simpleText()
                return outcome
            }
            val backend = PrivilegedExec.status(ctx, config).active
            if (backend == null || backend == PrivBackend.MANUAL) {
                val outcome = PrivacyRestoreOutcome(0,
                    listOf("Aiuto telefono non pronto: completa la preparazione Shizuku/root in alto, poi riprova"),
                    snapshot.isCompleteNow)
                Store.savePrivacyRestoreResult(ctx, outcome.simpleText())
                lastBackendProblem = outcome.simpleText()
                return outcome
            }

            var ok = 0
            val failures = mutableListOf<String>()
            // App/consensi prima, toggle globali dopo: alla fine il sistema
            // torna allo stato snapshot anche se un toggle era spento.
            snapshot.entries.forEach { entry ->
                val installed = try {
                    ctx.packageManager.getApplicationInfo(entry.pkg, 0); true
                } catch (e: Throwable) { false }
                val restored = installed &&
                    restoreOne(ctx, backend, entry.key, entry.state) &&
                    verifySnapshotEntry(ctx, entry)
                if (restored) {
                    ok++
                } else {
                    failures.add(
                        "${entry.label.ifEmpty { entry.pkg }} — ${entry.perm.label.lowercase()}" +
                            if (!installed) " (app non installata)" else " (non verificato)"
                    )
                }
            }
            PrivPerm.values().forEach { perm ->
                val target = snapshot.global[perm]
                if (target == null) {
                    failures.add("${perm.label} globale — stato originale non salvato")
                } else if (applyGlobalVerified(
                        ctx, backend, perm, target, "Ripristina tutto come prima"
                    ) && PrivilegedExec.globalOpen(ctx, backend, perm) == target) {
                    ok++
                } else {
                    failures.add("${perm.label} globale — non verificato dal sistema")
                }
            }

            val current = Store.loadPrivacy(ctx)
            // Selezione sensori azzerata: gli switch Home non dichiarano
            // "spento" sensori rimessi come prima. L'utente riseleziona
            // a mano; l'automatizzazione si riaccende solo dal suo
            // interruttore in App.
            Store.savePrivacy(ctx, current.copy(
                enabled = false,
                automationExplicitlyOff = true,
                backend = if (restoreRules || restoreExceptions) snapshot.backend else current.backend,
                delaySec = if (restoreRules || restoreExceptions) snapshot.delaySec else current.delaySec,
                globalCamera = false,
                globalMicrophone = false,
                globalLocation = false,
                rules = if (restoreRules) snapshot.rules else current.rules,
                exceptions = if (restoreExceptions) snapshot.exceptions else current.exceptions
            ))
            Store.savePrivacyGranted(ctx, emptySet())
            Store.savePrivacyPending(ctx, emptyMap())
            Store.savePrivacyGlobalPending(ctx, emptyMap())
            val system = refreshSystemState(ctx, backend, PrivPerm.values().toSet())
            Store.savePrivacyGlobalOpen(ctx, system.filterValues { it == true }.keys)

            val outcome = PrivacyRestoreOutcome(ok, failures, snapshot.isCompleteNow)
            if (outcome.success) {
                Store.savePrivacySystemSnapshot(ctx,
                    snapshot.copy(restoredAt = System.currentTimeMillis()))
                lastBackendProblem = ""
            } else {
                // Mai cancellare snapshot se parziale: resta per riprovare.
                Store.savePrivacySystemSnapshot(ctx, snapshot.copy(restoredAt = 0L))
                lastBackendProblem = outcome.simpleText()
            }
            Store.savePrivacyRestoreResult(ctx, outcome.simpleText())
            Store.addLog(ctx, LogEntry(
                System.currentTimeMillis(), "global:restore",
                if (outcome.success) "GRANT" else "REVOKE",
                outcome.simpleText().replace("\n", " ") + " (${backend.label})",
                "Ripristina tutto", kind = "privacy"
            ))
            return outcome
        } finally {
            tickBusy.set(false)
        }
    }

    /**
     * Switch manuale vc14, causa precisa corretta dal log vc13:
     * selezionato = sensore spento subito, deselezionato = sensore acceso
     * subito. Non ripristina snapshot/consensi app in sequenza (OFF camera
     * impiegava 5,2s) e non usa target snapshot (posizione già spenta nello
     * snapshot non veniva riaccesa). Nessun ritardo automatizzazione.
     */
    fun manualSensor(ctx: Context, perm: PrivPerm, selected: Boolean): PrivacyRestoreOutcome {
        val started = System.currentTimeMillis()
        synchronized(manualLocks[perm]!!) {
            var waitedMs = 0L
            while (!tickBusy.compareAndSet(false, true)) {
                if (waitedMs >= 2_000L) return PrivacyRestoreOutcome(0,
                    listOf("Motore Tap Privacy occupato: riprova tra pochi secondi"), false)
                try { Thread.sleep(10L) } catch (e: Exception) { }
                waitedMs += 10L
            }
            try {
                val config = Store.loadPrivacy(ctx)
                val backend = PrivilegedExec.status(ctx, config).active
                if (backend == null || backend == PrivBackend.MANUAL) {
                    val outcome = PrivacyRestoreOutcome(0,
                        listOf("${perm.label}: aiuto telefono non pronto, sensore non mosso"), false)
                    lastBackendProblem = outcome.simpleText()
                    return outcome
                }
                if (selected && Store.privacySystemSnapshot(ctx) == null &&
                    legacySnapshot(ctx, config) == null) {
                    // Solo toggle globali, nessuna scansione app: snapshot
                    // prima della prima modifica senza rallentare lo switch.
                    captureCompleteSnapshot(ctx, backend, config, emptyMap())
                }
                val updated = when (perm) {
                    PrivPerm.CAMERA -> config.copy(globalCamera = selected)
                    PrivPerm.MICROPHONE -> config.copy(globalMicrophone = selected)
                    PrivPerm.LOCATION -> config.copy(globalLocation = selected)
                }.let {
                    // Dopo Ripristina tutto lo switch è solo manuale:
                    // non riaccende tutta l'automatizzazione.
                    it.copy(enabled = SensorSwitchPolicy.automationAfterManual(
                            it.automationExplicitlyOff, it.managedSensors().isEmpty()),
                        confirmed = true, globalConfirmed = true)
                }
                Store.savePrivacy(ctx, updated)
                Store.savePrivacyGlobalPending(ctx,
                    Store.privacyGlobalPending(ctx).filterKeys { it != perm })
                globalFailNextAt.remove(perm); globalFailCount.remove(perm)
                val targetOpen = SensorSwitchPolicy.targetOpen(selected)
                val knownOpen = if (System.currentTimeMillis() - lastSystemCheckAt < 700L)
                    lastSystemState[perm] else null
                val result = PrivilegedExec.applyGlobalDetailed(
                    ctx, backend, perm, targetOpen, knownOpen)
                val system = refreshSystemState(ctx, backend, setOf(perm))
                Store.savePrivacyGlobalOpen(ctx, system.filterValues { it == true }.keys)
                val elapsed = System.currentTimeMillis() - started
                if (result.ok && system[perm] == targetOpen) {
                    lastBackendProblem = ""
                    val text = "${perm.label}: sensore ${if (targetOpen) "acceso" else "spento"} ✓ verificato dal sistema."
                    Store.addLog(ctx, LogEntry(System.currentTimeMillis(),
                        "global:${perm.name}", if (targetOpen) "GRANT" else "REVOKE",
                        "$text Switch manuale immediato ${elapsed}ms (${backend.label})",
                        "Switch ${perm.label}", kind = "privacy"))
                    return PrivacyRestoreOutcome(1, emptyList(), true, actualOpen = system[perm])
                }
                // Comando non verificato: config torna allo stato precedente,
                // così switch UI non dichiara una protezione inesistente.
                Store.savePrivacy(ctx, config)
                val outcome = PrivacyRestoreOutcome(0,
                    listOf("${perm.label}: comando non verificato dal sistema"), false,
                    actualOpen = system[perm])
                lastBackendProblem = outcome.simpleText()
                return outcome
            } finally {
                tickBusy.set(false)
            }
        }
    }

    /** Compatibilità chiamate vecchie: ora usa ripristino completo vc15. */
    fun restore(ctx: Context): Int {
        val outcome = restoreAll(ctx)
        return when {
            outcome.success -> outcome.okCount
            outcome.failures.any { it.contains("Backend non pronto") } -> -1
            else -> -2
        }
    }

}

class PrivacySwitchService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    // Vc30: cambio audio mode = evento squillo/in-call immediato, senza
    // aspettare il polling del tick a schermo bloccato.
    private var audioModeListener: AudioManager.OnModeChangedListener? = null
    private var running = false
    private val tickRunning = java.util.concurrent.atomic.AtomicBoolean(false)
    private var skippedTicks = 0
    @Volatile private var tickStartedAt: Long = 0L
    private val loop = object : Runnable {
        override fun run() {
            if (!running) return
            if (tickRunning.get() && AutomationPolicy.tickStale(tickStartedAt, System.currentTimeMillis())) {
                tickRunning.set(false)
            }
            if (tickRunning.compareAndSet(false, true)) {
                tickStartedAt = System.currentTimeMillis()
                thread {
                    try { PrivacyEngine.tick(this@PrivacySwitchService) }
                    catch (e: Throwable) {
                    } finally {
                        tickRunning.set(false)
                        // Notifica sempre dallo stato sistema appena letto.
                        handler.post { updateForegroundNotification() }
                    }
                }
            } else {
                skippedTicks++
            }
            handler.postDelayed(this, AutomationPolicy.SERVICE_TICK_MS)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForegroundNotification()
        if (Build.VERSION.SDK_INT >= 31 && audioModeListener == null) {
            try {
                val listener = AudioManager.OnModeChangedListener { mode ->
                    if (AutomationPolicy.callAudioActive(mode))
                        PrivacyEngine.onIncomingRing(this@PrivacySwitchService, "audio")
                }
                getSystemService(AudioManager::class.java)
                    ?.addOnModeChangedListener(
                        java.util.concurrent.Executor { r -> handler.post(r) }, listener)
                audioModeListener = listener
            } catch (e: Throwable) { }
        }
        if (!running) {
            running = true
            handler.post(loop)
        }
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        handler.removeCallbacks(loop)
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                audioModeListener?.let {
                    getSystemService(AudioManager::class.java)
                        ?.removeOnModeChangedListener(it)
                }
            } catch (e: Throwable) { }
            audioModeListener = null
        }
        // Ultimo giro di pulizia: se Privacy è spenta revoca il tracciato.
        thread { try { PrivacyEngine.tick(this@PrivacySwitchService) } catch (e: Throwable) { } }
        super.onDestroy()
    }

    @Volatile private var lastNotificationText: String = ""

    /** Titolo+testo veri: stato sistema, aiuto pronto, problema aperto. */
    private fun notificationTitleText(): Pair<String, String> {
        val config = Store.loadPrivacy(this)
        val helperReady = PrivilegedExec.status(this, config).active != null &&
            config.backend != PrivBackend.MANUAL
        val managed = config.managedSensors()
        val actual = Store.privacySystemState(this)
        val key = ForegroundNotificationPolicy.statusKey(
            automationEnabled = config.enabled && config.confirmed &&
                config.globalConfirmed && config.backend != PrivBackend.MANUAL,
            helperReady = helperReady,
            managed = managed,
            actual = actual,
            problemPresent = PrivacyEngine.lastBackendProblem.isNotEmpty()
        )
        val locales = resources.configuration.locales
        val systemLanguages = (0 until locales.size()).map { locales[it].language }
            .ifEmpty { listOf(Locale.getDefault().language) }
        val lang = I18n.resolve(Store.language(this), systemLanguages)
        fun permName(perm: PrivPerm) = when (perm) {
            PrivPerm.CAMERA -> I18n.text(lang, "Fotocamera", "Camera")
            PrivPerm.MICROPHONE -> I18n.text(lang, "Microfono", "Microphone")
            PrivPerm.LOCATION -> I18n.text(lang, "Posizione", "Location")
        }
        val onTitle = I18n.text(lang, "Tap Privacy attivo", "Tap Privacy is on")
        val checkTitle = I18n.text(lang, "Tap Privacy: controlla", "Tap Privacy: check")
        return when (key) {
            "all_off" -> onTitle to I18n.text(lang,
                "Sensori spenti · solo app scelte da te",
                "Sensors off · only your chosen apps")
            "some_open" -> onTitle to I18n.text(lang,
                "Sensore acceso ora: %s · solo app scelte da te",
                "Sensor on now: %s · only your chosen apps")
                .format(ForegroundNotificationPolicy.openSensors(managed, actual)
                    .joinToString(", ") { permName(it) })
            "helper_not_ready" -> checkTitle to I18n.text(lang,
                "Shizuku/root non pronto · i sensori possono restare come sono",
                "Shizuku/root not ready · sensors may stay as they are")
            "unknown" -> checkTitle to I18n.text(lang,
                "Stato sensori non leggibile · controlla Tap Privacy",
                "Sensor state can't be read · check Tap Privacy")
            "no_sensors_managed" -> checkTitle to I18n.text(lang,
                "Nessun sensore selezionato · scegline uno in Home",
                "No sensor selected · pick one in Home")
            "check_problem" -> checkTitle to I18n.text(lang,
                "Controlla Tap Privacy: un sensore non ha seguito",
                "Check Tap Privacy: a sensor did not follow")
            else -> I18n.text(lang,
                "Tap Privacy: automatizzazione spenta",
                "Tap Privacy: automation off") to I18n.text(lang,
                "Automatizzazione spenta · sensori come li hai lasciati",
                "Automation off · sensors stay as you left them")
        }
    }

    private fun buildForegroundNotification(): Notification {
        val hideNotification = Store.hideForegroundNotification(this)
        val channelId = ForegroundNotificationPolicy.channelId(hideNotification)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm != null) {
            val channel = NotificationChannel(
                channelId, "Tap Privacy",
                ForegroundNotificationPolicy.importance(hideNotification))
            channel.setShowBadge(ForegroundNotificationPolicy.showBadge(hideNotification))
            channel.lockscreenVisibility = if (hideNotification)
                Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE
            channel.setSound(null, null)
            channel.enableVibration(false)
            nm.createNotificationChannel(channel)
        }
        val (title, text) = notificationTitleText()
        lastNotificationText = "$title\n$text"
        val builder = if (Build.VERSION.SDK_INT >= 26)
            Notification.Builder(this, channelId) else Notification.Builder(this)
        return builder
            .setContentTitle(title)
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(if (hideNotification)
                Notification.VISIBILITY_SECRET else Notification.VISIBILITY_PRIVATE)
            .setPriority(if (hideNotification)
                Notification.PRIORITY_MIN else Notification.PRIORITY_LOW)
            .apply {
                if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(
                    if (hideNotification) Notification.FOREGROUND_SERVICE_DEFERRED
                    else Notification.FOREGROUND_SERVICE_IMMEDIATE)
            }
            .build()
    }

    private fun updateForegroundNotification() {
        if (!running) return
        try {
            val (title, text) = notificationTitleText()
            if ("$title\n$text" == lastNotificationText) return
            val nm = getSystemService(NotificationManager::class.java) ?: return
            nm.notify(77, buildForegroundNotification())
        } catch (e: Throwable) { }
    }

    private fun startForegroundNotification() {
        try {
            val notif = buildForegroundNotification()
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(77, notif,
                    android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(77, notif)
            }
        } catch (e: Throwable) {
            // Mai FGSDidNotStart crash: se startForeground fallisce, fermati.
            running = false; handler.removeCallbacks(loop); stopSelf()
        }
    }

    companion object {
        fun sync(ctx: Context) {
            val config = Store.loadPrivacy(ctx)
            // Gira anche da spento finché ci sono permessi da revocare.
            val shouldRun = (config.enabled && config.confirmed && config.globalConfirmed &&
                config.backend != PrivBackend.MANUAL) ||
                Store.privacyGranted(ctx).isNotEmpty()
            try {
                if (shouldRun) {
                    val intent = Intent(ctx, PrivacySwitchService::class.java)
                    if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(intent)
                    else ctx.startService(intent)
                } else {
                    ctx.stopService(Intent(ctx, PrivacySwitchService::class.java))
                }
            } catch (e: Throwable) {
            }
        }
    }
}
