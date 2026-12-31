package it.privacy.app

import android.Manifest
import android.app.Notification
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager

/**
 * Listener OPZIONALE, due soli usi scelti dall'utente:
 * 1) import numero dal servizio privato (app sorgente scelta);
 * 2) filtro chiamate app (WhatsApp ecc.): solo app scelte e solo
 *    notifiche che Android marca come chiamata/full-screen/canale call.
 * Le notifiche messaggio normali sono ignorate dai metadati, senza
 * leggerne contenuto. Niente messaggi letti, salvati o inviati.
 */
class PrivateNotificationListener : NotificationListenerService() {
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val pkg = sbn.packageName ?: return
            if (pkg == packageName) return
            handleRingTrigger(sbn, pkg)
            handleAppCall(sbn, pkg)
            handlePrivateImport(sbn, pkg)
        } catch (e: Exception) { /* mai crashare per una notifica */ }
    }

    /**
     * Vc30 squillo a schermo bloccato: notifica chiamata Telefono o di
     * app scelta con microfono = apri microfono subito. Solo metadati
     * (categoria/full-screen/package), contenuto mai letto qui.
     * Indipendente dal filtro chiamate app: serve all'automatizzazione.
     */
    private fun handleRingTrigger(sbn: StatusBarNotification, pkg: String) {
        val notification = sbn.notification ?: return
        val dialer = try {
            getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        } catch (e: Throwable) { null }
        if (AutomationPolicy.dialerCallNotification(
                pkg, notification.category,
                notification.fullScreenIntent != null, dialer)) {
            PrivacyEngine.onIncomingRing(this, "notifica Telefono")
            return
        }
        val rule = Store.loadPrivacy(this).rules.firstOrNull { it.pkg == pkg } ?: return
        // Vc30: app scelta a lockscreen apre TUTTI i sensori scelti
        // per lei (microfono, fotocamera, posizione), non solo mic.
        if (rule.perms().isEmpty()) return
        if (!AppCallRules.metadataLooksLikeCall(
                notification.category,
                notification.fullScreenIntent != null,
                notification.channelId)) return
        PrivacyEngine.onIncomingRing(this, "notifica app scelta",
            sensors = rule.perms().toSet(), chosenApp = true)
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        try {
            if (sbn == null) return
            val pkg = sbn.packageName ?: return
            val notification = sbn.notification ?: return
            val dialer = try {
                getSystemService(TelecomManager::class.java)?.defaultDialerPackage
            } catch (e: Throwable) { null }
            val chosenMic = Store.loadPrivacy(this).rules
                .any { it.pkg == pkg && it.perms().isNotEmpty() }
            if (AutomationPolicy.dialerCallNotification(
                    pkg, notification.category,
                    notification.fullScreenIntent != null, dialer) ||
                (chosenMic && AppCallRules.metadataLooksLikeCall(
                    notification.category,
                    notification.fullScreenIntent != null,
                    notification.channelId))) {
                PrivacyEngine.clearRingHold(this)
            }
        } catch (e: Exception) { }
    }

    private fun appLabel(pkg: String): String = try {
        packageManager.getApplicationLabel(
            packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    private fun isContact(caller: String): Boolean {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) !=
            PackageManager.PERMISSION_GRANTED) return false
        val number = CallRules.normalize(caller)
        try {
            if (number.isNotEmpty()) {
                val uri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
                contentResolver.query(uri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cur ->
                    if (cur.moveToFirst()) return true
                }
            }
            // Titolo WhatsApp/Telegram spesso = nome contatto: match esatto nome.
            contentResolver.query(
                ContactsContract.Contacts.CONTENT_URI,
                arrayOf(ContactsContract.Contacts._ID),
                ContactsContract.Contacts.DISPLAY_NAME + " = ? COLLATE NOCASE",
                arrayOf(caller.trim()), null)?.use { cur ->
                return cur.moveToFirst()
            }
        } catch (e: Exception) { }
        return false
    }

    private fun handleAppCall(sbn: StatusBarNotification, pkg: String) {
        val config = Store.loadAppCalls(this)
        if (!config.enabled) return
        val rule = config.rules.firstOrNull { it.pkg == pkg } ?: return
        val notification = sbn.notification ?: return
        // Gate metadati: messaggi normali ignorati senza leggere contenuto.
        if (!AppCallRules.metadataLooksLikeCall(
                notification.category,
                notification.fullScreenIntent != null,
                notification.channelId)) return
        val extras = notification.extras ?: return
        val caller = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim().orEmpty()
        if (!AppCallRules.isIncomingCallText(caller, text)) return
        val calls = Store.loadCalls(this)
        val decision = AppCallRules.decide(
            config, rule, caller, isContact(caller), calls.filtered, calls.allowed)
        val label = rule.label.ifEmpty { appLabel(pkg) }
        when (decision.action) {
            CallAction.PASS -> Unit
            CallAction.SILENCE -> try {
                // Rimanda la notifica chiamata: non rifiuta la chiamata vera.
                snoozeNotification(sbn.key, 2 * 60 * 1000L)
            } catch (e: Exception) {
                try { cancelNotification(sbn.key) } catch (e2: Exception) { }
            }
            CallAction.BLOCK -> try {
                // Cancella notifica e aggiornamenti successivi: non rifiuto vero.
                cancelNotification(sbn.key)
            } catch (e: Exception) { }
        }
        // Registro con dedupe aggiornamenti stessa chiamata (2 minuti).
        val shownCaller = caller.ifEmpty { "Sconosciuto" }
        val actionText = when (decision.action) {
            CallAction.PASS -> "PASSATA"
            CallAction.SILENCE -> "SILENZIATA"
            CallAction.BLOCK -> "BLOCCATA"
        }
        val recent = Store.log(this).firstOrNull {
            it.kind == "app-call" && it.preview == pkg && it.number == shownCaller &&
                it.action == actionText
        }
        if (recent != null && System.currentTimeMillis() - recent.time < 2 * 60 * 1000) return
        Store.addLog(this, LogEntry(
            time = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis(),
            number = shownCaller,
            action = actionText,
            reason = "$label · ${decision.reason}. Solo notifica: non rifiuto telefonico vero.",
            contactName = "",
            kind = "app-call",
            preview = pkg
        ))
    }

    private fun handlePrivateImport(sbn: StatusBarNotification, pkg: String) {
        if (!Store.privateImportEnabled(this)) return
        if (pkg !in Store.privateImportPackages(this)) return
        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString() ?: ""
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString() ?: ""
        val big = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: ""
        val sub = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString() ?: ""
        val full = listOf(title, text, big, sub).filter { it.isNotBlank() }.joinToString("\n")
        if (full.isBlank()) return
        val fromWhooming = pkg == PrivateServiceParser.WHOOMING_PACKAGE
        if (!PrivateServiceParser.looksLikeServiceResult(full, fromWhooming)) return
        val result = PrivateServiceParser.parse(full) ?: return
        val recent = Store.log(this).firstOrNull { it.kind == "private-service" }
        if (recent != null && recent.number == result.number &&
            System.currentTimeMillis() - recent.time < 5 * 60 * 1000) return
        val sourceLabel = appLabel(pkg)
        Store.addLog(this, LogEntry(
            time = sbn.postTime.takeIf { it > 0 } ?: System.currentTimeMillis(),
            number = result.number,
            action = if (result.masked) "NUMERO MASCHERATO" else "NUMERO SERVIZIO",
            reason = "Fonte: $sourceLabel" +
                (if (result.timeText.isNotEmpty()) " · orario servizio ${result.timeText}" else "") +
                (if (result.masked) " · ultime cifre oscurate dal piano" else ""),
            contactName = "",
            kind = "private-service",
            preview = sourceLabel
        ))
        Store.savePrivateImportLast(this, "${result.number} · $sourceLabel")
    }
}
