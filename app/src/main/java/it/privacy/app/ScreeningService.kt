package it.privacy.app

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.telecom.Call
import android.telecom.CallScreeningService

class ScreeningService : CallScreeningService() {
    override fun onScreenCall(details: Call.Details) {
        try { screen(details) } catch (e: Throwable) {
            try { respondToCall(details, CallResponse.Builder().build()) } catch (e2: Throwable) { }
        }
    }
    private fun screen(details: Call.Details) {
        if (details.callDirection != Call.Details.DIRECTION_INCOMING) {
            respondToCall(details, CallResponse.Builder().build()); return
        }
        val raw = details.handle?.schemeSpecificPart
        val contactsKnown = checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED
        val contactName = if (contactsKnown && !raw.isNullOrBlank()) lookupContact(raw) else null
        val config = Store.loadCalls(this)
        val decision = CallRules.decide(config, raw, contactName != null, contactsKnown)
        val builder = CallResponse.Builder().setSkipCallLog(false)
        when (decision.action) {
            CallAction.BLOCK -> builder.setDisallowCall(true).setRejectCall(true).setSkipNotification(false)
            CallAction.SILENCE -> builder.setSilenceCall(true).setSkipNotification(false)
            CallAction.PASS -> { }
        }
        // Vc30: screening e il segnale piu precoce, anche a schermo
        // bloccato e prima dello squillo vero. Apri microfono ora
        // (async, non blocca la risposta allo screening), mai se la
        // chiamata viene bloccata/rifiutata dal filtro.
        if (decision.action != CallAction.BLOCK)
            PrivacyEngine.onIncomingRing(this, "screening")
        respondToCall(details, builder.build())
        if (decision.action != CallAction.PASS) {
            val shown = CallRules.normalize(raw).ifEmpty { "Numero privato" }
            Store.addLog(this, LogEntry(System.currentTimeMillis(), shown, decision.action.name,
                decision.reason, contactName ?: ""))
            if (Store.notifyBlocked(this)) notifyBlocked(shown, decision)
        }
    }
    private fun lookupContact(number: String): String? = try {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    } catch (e: Exception) { null }

    private fun notifyBlocked(number: String, decision: CallDecision) {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(NotificationChannel("calls", "Chiamate filtrate", NotificationManager.IMPORTANCE_LOW))
        val intent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val verb = if (decision.action == CallAction.BLOCK) "Bloccata" else "Silenziata"
        val notif = Notification.Builder(this, "calls")
            .setSmallIcon(android.R.drawable.ic_lock_lock)
            .setContentTitle("$verb chiamata")
            .setContentText("$number — ${decision.reason}")
            .setContentIntent(intent).setAutoCancel(true).build()
        try { nm.notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notif) } catch (e: Exception) { }
    }
}

class BootReceiver : android.content.BroadcastReceiver() {
    override fun onReceive(ctx: android.content.Context, intent: android.content.Intent?) {
        if (intent?.action == android.content.Intent.ACTION_BOOT_COMPLETED) PrivacySwitchService.sync(ctx)
    }
}
