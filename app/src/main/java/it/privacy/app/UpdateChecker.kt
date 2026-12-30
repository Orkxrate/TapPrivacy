package it.privacy.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Canale aggiornamento interno beta, come Krylo: controllo release GitHub
 * Orkxrate/TapPrivacy, notifica, download in cache privata verificato
 * (dimensione, SHA-256 se dichiarato, package e versionCode reale) e
 * installer scelto dall'utente. Solo beta: stable non ha INTERNET e
 * questo codice resta inerte (UpdatePolicy.enabled).
 */
object UpdateChecker {
    fun currentVersionCode(ctx: Context): Int = try {
        val info = ctx.packageManager.getPackageInfo(ctx.packageName, 0)
        if (Build.VERSION.SDK_INT >= 28) info.longVersionCode.toInt()
        else @Suppress("DEPRECATION") info.versionCode
    } catch (e: Throwable) { BuildInfo.VERSION_CODE }

    /** Rete sincrona: chiamare fuori dal thread UI. Null = nessuna beta nuova. */
    fun check(ctx: Context): UpdateInfo? {
        if (!UpdatePolicy.enabled(BuildInfo.STABLE_CHANNEL)) return null
        val json = httpGet(UpdatePolicy.RELEASES_API, 2 * 1024 * 1024)
        Store.setLastUpdateCheck(ctx, System.currentTimeMillis())
        val found = UpdatePolicy.pickRelease(json, currentVersionCode(ctx))
        if (found != null) Store.savePendingUpdate(ctx, found)
        else Store.clearPendingUpdate(ctx)
        return found
    }

    private fun httpGet(url: String, maxBytes: Int): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 12000; conn.readTimeout = 20000
        conn.setRequestProperty("Accept", "application/vnd.github+json")
        conn.setRequestProperty("User-Agent", "TapPrivacy/${BuildInfo.VERSION_LABEL}")
        try {
            if (conn.responseCode !in 200..299)
                throw IllegalStateException("GitHub HTTP ${conn.responseCode}")
            val bytes = conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384); var total = 0
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    total += n
                    if (total > maxBytes) throw IllegalStateException("Risposta troppo grande")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
            return String(bytes, Charsets.UTF_8)
        } finally { conn.disconnect() }
    }

    fun notifyAvailable(ctx: Context, info: UpdateInfo, title: String, text: String) {
        try {
            if (Build.VERSION.SDK_INT >= 33 &&
                ctx.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                PackageManager.PERMISSION_GRANTED) return
            val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(NotificationChannel(
                "updates", "Aggiornamenti", NotificationManager.IMPORTANCE_DEFAULT))
            val open = Intent(ctx, MainActivity::class.java)
                .putExtra("openUpdate", true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            val pending = PendingIntent.getActivity(ctx, 77, open,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            val n = Notification.Builder(ctx, "updates")
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle(title).setContentText(text)
                .setStyle(Notification.BigTextStyle().bigText(text))
                .setContentIntent(pending).setAutoCancel(true).build()
            nm.notify(7700 + info.versionCode, n)
        } catch (e: Throwable) { }
    }

    /**
     * Scarica e verifica in cache privata. Ritorna il file pronto per
     * l'installer scelto dall'utente; su verifica fallita cancella e lancia.
     */
    fun downloadAndVerify(ctx: Context, info: UpdateInfo,
                          onProgress: (Int) -> Unit): File {
        if (!UpdatePolicy.enabled(BuildInfo.STABLE_CHANNEL))
            throw IllegalStateException("Stable: niente download interno")
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { if (it.name != info.assetName) it.delete() }
        val dest = File(dir, info.assetName)
        val tmp = File(dir, info.assetName + ".part")
        val conn = URL(info.downloadUrl).openConnection() as HttpURLConnection
        conn.connectTimeout = 15000; conn.readTimeout = 60000
        conn.setRequestProperty("User-Agent", "TapPrivacy/${BuildInfo.VERSION_LABEL}")
        try {
            if (conn.responseCode !in 200..299)
                throw IllegalStateException("Download HTTP ${conn.responseCode}")
            val digest = MessageDigest.getInstance("SHA-256")
            var total = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { out ->
                    val buf = ByteArray(32768)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        total += n
                        if (total > UpdatePolicy.MAX_APK_BYTES)
                            throw IllegalStateException("APK troppo grande")
                        digest.update(buf, 0, n); out.write(buf, 0, n)
                        if (info.sizeBytes > 0)
                            onProgress((total * 100 / info.sizeBytes).toInt().coerceIn(0, 100))
                    }
                }
            }
            val sha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!UpdatePolicy.verifyDownload(info.sizeBytes, total, info.sha256, sha)) {
                tmp.delete()
                throw IllegalStateException("Verifica download fallita (dimensione/SHA-256)")
            }
        } finally { conn.disconnect() }
        if (dest.exists()) dest.delete()
        if (!tmp.renameTo(dest)) { tmp.copyTo(dest, overwrite = true); tmp.delete() }
        // Package e versionCode reali dell'APK, mai fidarsi solo del nome file.
        val archive = ctx.packageManager.getPackageArchiveInfo(dest.absolutePath, 0)
        val apkVc = if (archive == null) -1L
            else if (Build.VERSION.SDK_INT >= 28) archive.longVersionCode
            else @Suppress("DEPRECATION") archive.versionCode.toLong()
        if (!UpdatePolicy.verifyApk(archive?.packageName, apkVc,
                info.versionCode, currentVersionCode(ctx))) {
            dest.delete()
            throw IllegalStateException("APK scaricato non è un aggiornamento valido di Tap Privacy")
        }
        return dest
    }

    /** Installer scelto dall'utente: selettore di sistema, mai imposto. */
    fun installIntent(ctx: Context, apk: File): Intent {
        val uri = Uri.parse("content://it.privacy.app.updatefiles/${apk.name}")
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return Intent.createChooser(view, null).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or
                Intent.FLAG_ACTIVITY_NEW_TASK)
        }
    }
}

/** Serve solo l'APK di aggiornamento dalla cache privata, in sola lettura. */
class UpdateFileProvider : ContentProvider() {
    private fun fileFor(uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        if (!UpdatePolicy.isBetaAsset(name)) return null
        val ctx = context ?: return null
        val f = File(File(ctx.cacheDir, "updates"), name)
        return if (f.isFile) f else null
    }
    override fun onCreate(): Boolean = true
    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor? {
        if (mode != "r") return null
        val f = fileFor(uri) ?: return null
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)
    }
    override fun getType(uri: Uri): String = "application/vnd.android.package-archive"
    override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
                       selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
        val f = fileFor(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val cursor = MatrixCursor(cols)
        cursor.addRow(cols.map { col ->
            when (col) {
                OpenableColumns.DISPLAY_NAME -> f.name
                OpenableColumns.SIZE -> f.length()
                else -> null
            }
        }.toTypedArray())
        return cursor
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?,
                        selectionArgs: Array<out String>?): Int = 0
}
