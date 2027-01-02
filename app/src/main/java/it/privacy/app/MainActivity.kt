package it.privacy.app

import android.Manifest
import android.app.Activity
import android.app.Dialog
import android.app.role.RoleManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.TelecomManager
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.thread

// Privacy da capo: solo root/Shizuku + filtro chiamate semplice.
// Home toggle veri, App automatizzazione per app, Chiamate singolo/sconosciuti/privati.
class MainActivity : Activity() {
    private var tab = "home"
    private var en = false
    private var lang = "it"
    private lateinit var root: LinearLayout
    private lateinit var content: ScrollView
    private lateinit var body: LinearLayout
    private lateinit var navBar: LinearLayout
    private val navButtons = linkedMapOf<String, Button>()
    private lateinit var headerTitle: TextView
    private lateinit var headerVersion: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var pendingContactTarget = "filtered" // filtered | allowed
    private var appSearch = ""
    private var chosenSearch = ""
    private var chosenVisiblePages = 1
    private val expandedChosen = mutableSetOf<String>()
    private var appFilter = "all" // all | user | system
    private var allAppsCache: List<PrivacyAppChoice>? = null
    private var allAppsLoading = false
    private val appPreloadCallbacks = mutableListOf<() -> Unit>()
    private var allAppsLoadedAt = 0L
    private val declaredPermsCache = ConcurrentHashMap<String, Set<PrivPerm>>()
    private val declaredPermsLock = Any()
    private val appIconCache = ConcurrentHashMap<String, Drawable>()
    private var appVisiblePages = 1
    private var logSearch = ""
    private var logVisiblePages = 1
    private var appSearchRunnable: Runnable? = null
    private var chosenSearchRunnable: Runnable? = null
    private var logSearchRunnable: Runnable? = null
    private var busy = false
    private var pendingTabDirection = 0
    private var firstRender = true
    private var firstRunSheetShown = false
    private var firstInstallCandidate = false
    private var refreshingSensors = false
    private var updateChecking = false
    private var updateStatus = ""
    private var autoUpdateCheckedThisRun = false
    private var activityResumed = false
    private val sensorStateViews = mutableMapOf<PrivPerm, TextView>()
    private val sensorIconViews = mutableMapOf<PrivPerm, TextView>()
    private val sensorSwitchViews = mutableMapOf<PrivPerm, Switch>()
    private val pendingSensorGeneration = mutableMapOf<PrivPerm, Int>()
    private var problemView: TextView? = null
    private var suppressSensorSwitch = false
    private val liveSensorLoop = object : Runnable {
        override fun run() {
            if (!activityResumed) return
            if (tab == "home") refreshSensorsLive()
            handler.postDelayed(this, AutomationPolicy.HOME_LIVE_REFRESH_MS)
        }
    }

    // Monet
    private var dark = false
    private var bg = 0; private var surface = 0; private var ink = 0; private var muted = 0
    private var accent = 0; private var onAccent = 0; private var accentSoft = 0; private var line = 0

    private fun t(it: String, enS: String) = I18n.text(lang, it, enS)
    private fun systemLanguages(): List<String> {
        val locales = resources.configuration.locales
        val out = mutableListOf<String>()
        for (i in 0 until locales.size()) out.add(locales[i].language)
        if (out.isEmpty()) out.add(Locale.getDefault().language)
        return out
    }
    private fun refreshLanguage() {
        lang = I18n.resolve(Store.language(this), systemLanguages())
        en = lang == "en"
    }
    private fun permLabel(perm: PrivPerm): String = when (perm) {
        PrivPerm.CAMERA -> t("Fotocamera", "Camera")
        PrivPerm.MICROPHONE -> t("Microfono", "Microphone")
        PrivPerm.LOCATION -> t("Posizione", "Location")
    }
    private fun setupTitle(state: PrivacySetupState): String = when (state) {
        PrivacySetupState.READY_SHIZUKU -> t("Shizuku pronto ✓", "Shizuku ready ✓")
        PrivacySetupState.READY_ROOT -> t("Root pronto ✓", "Root ready ✓")
        PrivacySetupState.MANUAL -> t("Modalità manuale", "Manual mode")
        PrivacySetupState.SHIZUKU_NOT_INSTALLED -> t("Shizuku non installato", "Shizuku not installed")
        PrivacySetupState.SHIZUKU_NOT_RUNNING -> t("Shizuku non avviato", "Shizuku not started")
        PrivacySetupState.SHIZUKU_NOT_GRANTED -> t("Shizuku da concedere", "Shizuku needs permission")
        PrivacySetupState.ROOT_NOT_VERIFIED -> t("Root da verificare", "Root to verify")
        PrivacySetupState.ROOT_NOT_GRANTED -> t("Root non concesso", "Root not granted")
        PrivacySetupState.NO_HELPER -> t("Serve Shizuku o root", "Shizuku or root needed")
    }
    private fun setupNextStep(state: PrivacySetupState): String = when (state) {
        PrivacySetupState.READY_SHIZUKU, PrivacySetupState.READY_ROOT -> t(
            "Tap Privacy può accendere e spegnere i sensori. Ora controlla l'accesso utilizzo qui sotto.",
            "Tap Privacy can turn sensors on and off. Now check usage access below.")
        PrivacySetupState.MANUAL -> t(
            "Hai scelto manuale: i sensori non si muovono da soli.",
            "You chose manual: sensors do not move by themselves.")
        PrivacySetupState.SHIZUKU_NOT_INSTALLED -> t(
            "Su Pixel installa Shizuku, avvialo e torna qui. Su POCO con root puoi invece verificare KernelSU. Finché manca, Tap Privacy automatica è ferma.",
            "On Pixel install Shizuku, start it and come back. On a rooted POCO you can verify KernelSU instead. Until then, automatic Tap Privacy is stopped.")
        PrivacySetupState.SHIZUKU_NOT_RUNNING -> t(
            "Apri Shizuku e avvialo. Su Pixel dopo un riavvio va avviato di nuovo. Poi torna qui e tocca Riprova.",
            "Open Shizuku and start it. On Pixel it must be started again after a reboot. Then come back and tap Retry.")
        PrivacySetupState.SHIZUKU_NOT_GRANTED -> t(
            "Shizuku è avviato. Tocca Concedi e approva Tap Privacy, poi Riprova.",
            "Shizuku is running. Tap Grant and approve Tap Privacy, then Retry.")
        PrivacySetupState.ROOT_NOT_VERIFIED -> t(
            "Tocca Verifica root e approva Tap Privacy in KernelSU se te lo chiede.",
            "Tap Verify root and approve Tap Privacy in KernelSU if asked.")
        PrivacySetupState.ROOT_NOT_GRANTED -> t(
            "KernelSU non ha concesso Tap Privacy. Concedilo in KernelSU, poi tocca Verifica root.",
            "KernelSU has not granted Tap Privacy. Grant it in KernelSU, then tap Verify root.")
        PrivacySetupState.NO_HELPER -> t(
            "Installa/avvia Shizuku oppure verifica root: senza aiuto telefono Tap Privacy non può muovere i toggle Android.",
            "Install/start Shizuku or verify root: without phone help Tap Privacy cannot move Android toggles.")
    }
    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun sysColor(id: Int, fallback: Int): Int =
        if (Build.VERSION.SDK_INT >= 31) try { getColor(id) } catch (e: Exception) { fallback } else fallback

    private fun applyChromeColors() {
        if (::root.isInitialized) root.setBackgroundColor(bg)
        if (::navBar.isInitialized) navBar.setBackgroundColor(bg)
        if (::headerTitle.isInitialized) headerTitle.setTextColor(ink)
        if (::headerVersion.isInitialized) headerVersion.setTextColor(muted)
    }
    /** Unico percorso cambio tema: palette Monet, sfondi chrome e icone barre. */
    private fun refreshTheme() {
        palette()
        applyImmersive()
        applyChromeColors()
    }
    private fun palette() {
        val night = resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        dark = ThemeChromePolicy.resolveDark(Store.theme(this), night == Configuration.UI_MODE_NIGHT_YES)
        if (dark) {
            bg = sysColor(android.R.color.system_neutral1_900, Color.rgb(18, 22, 21))
            surface = sysColor(android.R.color.system_neutral2_800, Color.rgb(34, 40, 38))
            ink = Color.rgb(240, 244, 242); muted = Color.rgb(175, 188, 182)
            accent = sysColor(android.R.color.system_accent1_200, Color.rgb(140, 220, 190))
            onAccent = sysColor(android.R.color.system_accent1_900, Color.rgb(10, 40, 30))
            accentSoft = sysColor(android.R.color.system_accent2_800, Color.rgb(38, 62, 52))
            line = Color.argb(70, 255, 255, 255)
        } else {
            bg = sysColor(android.R.color.system_neutral1_50, Color.rgb(247, 250, 248))
            surface = Color.WHITE
            ink = Color.rgb(22, 30, 27); muted = Color.rgb(95, 110, 103)
            accent = sysColor(android.R.color.system_accent1_600, Color.rgb(0, 110, 80))
            onAccent = Color.WHITE
            accentSoft = sysColor(android.R.color.system_accent2_100, Color.rgb(214, 238, 226))
            line = Color.argb(50, 0, 0, 0)
        }
    }

    private fun animatorScale(): Float = try {
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    } catch (e: Exception) { 1f }
    private fun haptic(view: View, strong: Boolean = false) {
        val enabled = try {
            Settings.System.getInt(contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
        } catch (e: Exception) { true }
        if (!MotionPolicy.hapticAllowed(enabled)) return
        view.isHapticFeedbackEnabled = true
        val constant = when {
            strong && Build.VERSION.SDK_INT >= 30 -> HapticFeedbackConstants.CONFIRM
            strong -> HapticFeedbackConstants.LONG_PRESS
            Build.VERSION.SDK_INT >= 27 -> HapticFeedbackConstants.KEYBOARD_TAP
            else -> HapticFeedbackConstants.CLOCK_TICK
        }
        try { view.performHapticFeedback(constant) } catch (e: Exception) { }
    }
    private fun pressFeedback(view: View, anchorBottom: Boolean = false) {
        view.setOnTouchListener { v, event ->
            val scale = animatorScale()
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> if (!MotionPolicy.reduced(scale)) {
                    // Vc24: pills nav ancorate al bordo basso, la scala
                    // premuta non sposta/taglia il bordo inferiore.
                    if (anchorBottom) { v.pivotX = v.width / 2f; v.pivotY = v.height.toFloat() }
                    v.animate().scaleX(0.97f).scaleY(0.97f)
                        .setDuration(MotionPolicy.durationMs(90, scale)).start()
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (!MotionPolicy.reduced(scale))
                    v.animate().scaleX(1f).scaleY(1f)
                        .setDuration(MotionPolicy.durationMs(140, scale))
                        .setInterpolator(DecelerateInterpolator()).start()
            }
            false
        }
    }
    private fun animateIn(view: View, index: Int = 0, direction: Int = 0) {
        if (!MotionPolicy.animateListItem(index)) {
            view.alpha = 1f; view.translationX = 0f; view.translationY = 0f; return
        }
        val scale = animatorScale()
        view.animate().cancel()
        if (MotionPolicy.reduced(scale)) {
            view.alpha = 1f; view.translationX = 0f; view.translationY = 0f; return
        }
        view.alpha = 0f
        view.translationX = dp(MotionPolicy.translationDp(18, scale) * direction).toFloat()
        view.translationY = if (direction == 0) dp(10).toFloat() else 0f
        view.animate().alpha(1f).translationX(0f).translationY(0f)
            .setStartDelay(MotionPolicy.staggerMs(index, scale))
            .setDuration(MotionPolicy.durationMs(230, scale))
            .setInterpolator(DecelerateInterpolator()).start()
    }
    private fun roundedBg(color: Int, radiusDp: Int = 18, strokeColor: Int? = null): GradientDrawable =
        GradientDrawable().apply {
            cornerRadius = dp(radiusDp).toFloat(); setColor(color)
            if (strokeColor != null) setStroke(dp(1), strokeColor)
        }
    private fun styleSwitch(sw: Switch): Switch = sw.apply {
        minHeight = dp(48); minWidth = dp(54)
        thumbTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(onAccent, muted))
        trackTintList = ColorStateList(
            arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(accent, accentSoft))
        pressFeedback(this)
    }
    private fun styleInput(input: EditText): EditText = input.apply {
        setTextColor(ink); setHintTextColor(muted); textSize = 16f
        background = roundedBg(accentSoft, 14, line)
        setPadding(dp(14), dp(10), dp(14), dp(10)); minHeight = dp(UiLayoutPolicy.INPUT_MIN_HEIGHT_DP)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(6); bottomMargin = dp(6) }
    }
    private data class SheetAction(val label: String, val primary: Boolean = false,
                                   val action: () -> Unit)
    /**
     * Bottom sheet Privacy custom: Monet, angoli stondati, tasti grandi,
     * animazione/haptic coerenti, safe area + tastiera. Niente dialog sistema.
     * L'azione riceve il Dialog così può chiuderlo solo se valida.
     */
    private fun showSheet(titleS: String, subtitle: String,
                          contentHeightDp: Int? = null,
                          buildContent: (LinearLayout, Dialog) -> Unit,
                          actions: List<SheetAction>): Dialog {
        val dialog = Dialog(this)
        val sheet = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadii = floatArrayOf(
                    dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(), dp(28).toFloat(),
                    0f, 0f, 0f, 0f)
                setColor(surface); setStroke(dp(1), line)
            }
            setPadding(dp(18), dp(8), dp(18), dp(14))
        }
        sheet.addView(View(this).apply {
            background = roundedBg(muted, 3)
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(5)).apply {
                gravity = Gravity.CENTER_HORIZONTAL; bottomMargin = dp(14)
            }
        })
        sheet.addView(TextView(this).apply {
            text = titleS; textSize = 23f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
            setPadding(0, 0, 0, dp(6))
        })
        if (subtitle.isNotEmpty()) sheet.addView(TextView(this).apply {
            text = subtitle; textSize = 15f; setTextColor(muted); setLineSpacing(0f, 1.2f)
            setPadding(0, 0, 0, dp(10))
        })
        val contentBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        buildContent(contentBox, dialog)
        if (contentHeightDp != null) {
            val scroll = ScrollView(this).apply {
                isFillViewport = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(contentHeightDp))
            }
            scroll.addView(contentBox); sheet.addView(scroll)
        } else sheet.addView(contentBox)
        actions.forEach { sheetAction ->
            sheet.addView(btn(sheetAction.label, primary = sheetAction.primary) {
                sheetAction.action()
            })
        }
        dialog.setContentView(sheet)
        dialog.setCanceledOnTouchOutside(true)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setGravity(Gravity.BOTTOM)
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setDimAmount(0.48f)
            @Suppress("DEPRECATION")
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        }
        // Anche lo sheet segue tema scelto: icone barre sullo sfondo vero.
        dialog.window?.let { applyWindowChrome(it, bg, surface) }
        // Tastiera e gesture bar non coprono tasti/testo del foglio.
        sheet.setOnApplyWindowInsetsListener { v, ins ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                val bars = ins.getInsets(WindowInsets.Type.systemBars())
                val ime = ins.getInsets(WindowInsets.Type.ime())
                maxOf(bars.bottom, ime.bottom)
            } else @Suppress("DEPRECATION") ins.systemWindowInsetBottom
            v.setPadding(dp(18), dp(8), dp(18), dp(14) + bottom)
            ins
        }
        dialog.show()
        sheet.requestApplyInsets()
        haptic(sheet)
        val scale = animatorScale()
        if (!MotionPolicy.reduced(scale)) {
            sheet.alpha = 0f; sheet.translationY = dp(42).toFloat()
            sheet.animate().alpha(1f).translationY(0f)
                .setDuration(MotionPolicy.durationMs(260, scale))
                .setInterpolator(DecelerateInterpolator()).start()
        }
        return dialog
    }
    private fun confirmSheet(titleS: String, msg: String, ok: String, action: () -> Unit) {
        lateinit var dialogRef: Dialog
        showSheet(titleS, msg, buildContent = { _, dialog -> dialogRef = dialog }, actions = listOf(
            SheetAction(ok, primary = true) {
                haptic(root, strong = true); dialogRef.dismiss(); action()
            },
            SheetAction(t("Annulla", "Cancel")) { dialogRef.dismiss() }
        ))
    }
    /**
     * Full immersive coerente col tema scelto (chiaro/scuro/sistema Monet):
     * barre trasparenti sullo sfondo app/sheet, icone scure su sfondo chiaro
     * e icone chiare su sfondo scuro. Niente scrim di contrasto imposto.
     */
    private fun applyWindowChrome(target: android.view.Window, statusBg: Int, navBg: Int) {
        target.statusBarColor = Color.TRANSPARENT
        target.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= 28) {
            target.attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        if (Build.VERSION.SDK_INT >= 29) {
            target.isStatusBarContrastEnforced = false
            target.isNavigationBarContrastEnforced = false
        }
        val darkStatusIcons = ThemeChromePolicy.darkIconsOn(statusBg)
        val darkNavIcons = ThemeChromePolicy.darkIconsOn(navBg)
        if (Build.VERSION.SDK_INT >= 30) {
            var appearance = 0
            if (darkStatusIcons)
                appearance = appearance or android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
            if (darkNavIcons)
                appearance = appearance or android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            // Vc21 crashava qui: prima di setContentView/show() la DecorView
            // non è attaccata e insetsController è null. Applica solo a
            // DecorView attaccata: post() accoda fino all'attach, poi gira.
            val decor = target.decorView
            val applyBars = {
                target.setDecorFitsSystemWindows(false)
                target.insetsController?.setSystemBarsAppearance(
                    appearance,
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                        android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
            if (decor.isAttachedToWindow) applyBars() else decor.post { applyBars() }
        } else {
            var flags = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
            if (darkStatusIcons) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            if (darkNavIcons) flags = flags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            @Suppress("DEPRECATION")
            target.decorView.systemUiVisibility = flags
        }
    }
    private fun applyImmersive() = applyWindowChrome(window, bg, bg)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createUi(savedInstanceState)
        handleUpdateIntent(intent)
    }
    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleUpdateIntent(intent)
    }
    private fun createUi(savedInstanceState: Bundle?) {
        // Prima di qualsiasi scrittura: installazione nuova o aggiornamento?
        firstInstallCandidate = Store.isFreshInstall(this)
        if (!firstInstallCandidate && !Store.firstRunWarnSeen(this))
            Store.setFirstRunWarnSeen(this) // aggiornamento: warn mai più
        refreshLanguage()
        palette()
        applyImmersive()
        root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setBackgroundColor(bg) }
        // Header fisso
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(10), dp(16), dp(4))
        }
        headerTitle = TextView(this).apply {
            text = "Tap Privacy"; textSize = 24f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(headerTitle)
        headerVersion = TextView(this).apply {
            text = BuildInfo.VERSION_LABEL; textSize = 12f; setTextColor(muted)
        }
        header.addView(headerVersion)
        root.addView(header)
        content = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(4), dp(14), dp(UiLayoutPolicy.BODY_BOTTOM_PADDING_DP))
        }
        content.addView(body); root.addView(content)
        navBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setPadding(dp(8), dp(4), dp(8), dp(UiLayoutPolicy.NAV_BOTTOM_PADDING_DP))
            setBackgroundColor(bg)
        }
        root.addView(navBar)
        setContentView(root)
        // Full immersive, ma contenuto sempre nella safe area vera.
        root.setOnApplyWindowInsetsListener { v, ins ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                val ime = ins.getInsets(WindowInsets.Type.ime())
                v.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom) + if (ime.bottom > bars.bottom) 0 else dp(4))
            } else {
                @Suppress("DEPRECATION")
                v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop,
                    ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
            }
            ins
        }
        root.requestApplyInsets()
        render()
        // Preload catalogo App fuori dal thread UI: prima apertura senza attesa.
        if (AppCatalogPolicy.PRELOAD_ON_START)
            handler.postDelayed({ preloadApps() }, 250L)
    }

    override fun onResume() {
        super.onResume()
        try {
            refreshLanguage(); refreshTheme()
            // Vc7: se servizio ucciso da Android, risincronizza a ogni apertura.
            try { PrivacySwitchService.sync(this) } catch (e: Throwable) { }
            render()
            activityResumed = true
            try { maybeShowFirstRunWarn() } catch (e: Throwable) { }
            try { preloadApps() } catch (e: Throwable) { }
            handler.removeCallbacks(liveSensorLoop)
            handler.post(liveSensorLoop)
            maybeAutoCheckUpdate()
        } catch (e: Throwable) { }
    }

    override fun onPause() {
        activityResumed = false
        handler.removeCallbacks(liveSensorLoop)
        super.onPause()
    }

    /** Rilegge toggle dal sistema vero: mai stato vecchio dopo Shizuku concesso. */
    private fun refreshSensorsLive() {
        if (refreshingSensors) {
            handler.postDelayed({ if (activityResumed && tab == "home") refreshSensorsLive() }, 120L)
            return
        }
        refreshingSensors = true
        thread {
            try {
                val config = Store.loadPrivacy(this)
                val backend = PrivilegedExec.status(this, config).active
                PrivacyEngine.refreshSystemState(this, backend, PrivPerm.values().toSet())
            } catch (e: Throwable) { }
            handler.post {
                refreshingSensors = false
                if (tab == "home") {
                    updateSensorStateViews(Store.privacySystemState(this))
                    updateProblemView()
                }
            }
        }
    }

    /** Feedback ottimistico immediato alla pressione, prima del comando. */
    private fun showSensorPending(perm: PrivPerm, selected: Boolean) {
        val key = SensorSwitchPolicy.pendingKey(selected)
        sensorStateViews[perm]?.apply {
            text = if (key == "turning_off") t("Spengo…", "Turning off…")
                else t("Accendo…", "Turning on…")
            setTextColor(accent); alpha = 1f
        }
        sensorIconViews[perm]?.apply {
            text = "◐"; setTextColor(accent)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(38, Color.red(accent), Color.green(accent), Color.blue(accent)))
                setStroke(dp(2), accent)
            }
        }
    }

    /** Aggiorna solo stato grande/icona sensori: niente render, scroll fermo. */
    private fun updateSensorStateViews(system: Map<PrivPerm, Boolean?>, force: Set<PrivPerm> = emptySet()) {
        PrivPerm.values().forEach { perm ->
            if (perm in pendingSensorGeneration && perm !in force) return@forEach
            val actual = system[perm]
            val key = SensorStateDisplay.key(actual)
            val color = when (key) {
                "off_verified" -> if (dark) Color.rgb(120, 220, 150) else Color.rgb(20, 110, 55)
                "on" -> if (dark) Color.rgb(255, 170, 120) else Color.rgb(180, 70, 20)
                else -> if (dark) Color.rgb(255, 205, 110) else Color.rgb(150, 95, 0)
            }
            sensorStateViews[perm]?.apply {
                val newText = when (key) {
                    "off_verified" -> t("Spento verificato", "Off, verified")
                    "on" -> t("Acceso", "On")
                    else -> t("Non riesco a leggere", "Can't read it")
                }
                if (text.toString() != newText) {
                    text = newText
                    if (!MotionPolicy.reduced(animatorScale())) {
                        alpha = 0.35f; animate().alpha(1f)
                            .setDuration(MotionPolicy.durationMs(180, animatorScale())).start()
                    }
                }
                setTextColor(color)
            }
            sensorIconViews[perm]?.apply {
                text = SensorStateDisplay.icon(actual); setTextColor(color)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(Color.argb(38, Color.red(color), Color.green(color), Color.blue(color)))
                    setStroke(dp(2), color)
                }
            }
        }
    }

    // ---- componenti ----
    private fun card(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = GradientDrawable().apply {
            cornerRadius = dp(20).toFloat(); setColor(surface); setStroke(dp(1), line)
        }
        setPadding(dp(16), dp(14), dp(16), dp(14))
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(10) }
    }
    private fun title(s: String, size: Float = 18f) = TextView(this).apply {
        text = s; textSize = size; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        setPadding(0, 0, 0, dp(6))
    }
    private fun sub(s: String) = TextView(this).apply {
        text = s; textSize = 14.5f; setTextColor(muted); setLineSpacing(0f, 1.18f)
        setPadding(0, 0, 0, dp(8))
    }
    private fun btn(label: String, primary: Boolean = false, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; textSize = 15f; maxLines = 2
        setPadding(dp(12), dp(9), dp(12), dp(9))
        gravity = Gravity.CENTER
        includeFontPadding = true
        if (Build.VERSION.SDK_INT >= 26)
            setAutoSizeTextTypeUniformWithConfiguration(12, 15, 1, 2)
        setTextColor(if (primary) onAccent else ink)
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(if (primary) accent else accentSoft)
            if (!primary) setStroke(dp(1), line)
        }
        minHeight = dp(UiLayoutPolicy.BUTTON_MIN_HEIGHT_DP)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            .apply { topMargin = dp(5) }
        pressFeedback(this)
        setOnClickListener { haptic(this); onClick() }
    }
    private fun rowBtns(vararg buttons: Button): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        buttons.forEachIndexed { index, b ->
            b.minHeight = dp(UiLayoutPolicy.ROW_BUTTON_MIN_HEIGHT_DP)
            b.layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply {
                    if (index < buttons.lastIndex) marginEnd = dp(6)
                    topMargin = dp(6)
                }
            addView(b)
        }
    }
    private fun switchRow(label: String, desc: String, checked: Boolean, onChange: (Boolean) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(accentSoft, 16, line)
            setPadding(dp(12), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(5); bottomMargin = dp(5) }
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply { text = label; textSize = 16f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD })
        if (desc.isNotEmpty()) col.addView(TextView(this).apply { text = desc; textSize = 13.5f; setTextColor(muted) })
        row.addView(col)
        val toggle = styleSwitch(Switch(this)).apply {
            isChecked = checked
            setOnCheckedChangeListener { view, v ->
                haptic(view, strong = true)
                if (!MotionPolicy.reduced(animatorScale())) {
                    row.animate().scaleX(1.012f).scaleY(1.012f)
                        .setDuration(MotionPolicy.durationMs(110, animatorScale()))
                        .withEndAction {
                            row.animate().scaleX(1f).scaleY(1f)
                                .setDuration(MotionPolicy.durationMs(150, animatorScale())).start()
                        }.start()
                }
                onChange(v)
            }
        }
        row.addView(toggle)
        row.isClickable = true; row.isFocusable = true; pressFeedback(row)
        row.setOnClickListener { toggle.isChecked = !toggle.isChecked }
        return row
    }
    /** Riga sensore Home: stato vero grande, con icona e colore, niente gergo. */
    private fun sensorRow(perm: PrivPerm, label: String, actualOpen: Boolean?, checked: Boolean,
                          onChange: (Boolean) -> Unit): LinearLayout {
        val stateKey = SensorStateDisplay.key(actualOpen)
        val stateText = when (stateKey) {
            "off_verified" -> t("Spento verificato", "Off, verified")
            "on" -> t("Acceso", "On")
            else -> t("Non riesco a leggere", "Can't read it")
        }
        val stateColor = when (stateKey) {
            "off_verified" -> if (dark) Color.rgb(120, 220, 150) else Color.rgb(20, 110, 55)
            "on" -> if (dark) Color.rgb(255, 170, 120) else Color.rgb(180, 70, 20)
            else -> if (dark) Color.rgb(255, 205, 110) else Color.rgb(150, 95, 0)
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(accentSoft, 18, line)
            setPadding(dp(12), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(5); bottomMargin = dp(5) }
        }
        row.addView(TextView(this).apply {
            sensorIconViews[perm] = this
            text = SensorStateDisplay.icon(actualOpen)
            textSize = 20f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
            setTextColor(stateColor)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.argb(38, Color.red(stateColor), Color.green(stateColor), Color.blue(stateColor)))
                setStroke(dp(2), stateColor)
            }
            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42)).apply { marginEnd = dp(10) }
        })
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(this).apply {
            text = label; textSize = 16.5f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD; maxLines = 1
        })
        col.addView(TextView(this).apply {
            sensorStateViews[perm] = this
            text = stateText; textSize = 18.5f; setTextColor(stateColor)
            typeface = Typeface.DEFAULT_BOLD; maxLines = 1
            if (Build.VERSION.SDK_INT >= 26)
                setAutoSizeTextTypeUniformWithConfiguration(14, 19, 1, 2)
        })
        row.addView(col)
        val toggle = styleSwitch(Switch(this)).apply {
            sensorSwitchViews[perm] = this
            isChecked = checked
            setOnCheckedChangeListener { view, v ->
                if (suppressSensorSwitch) return@setOnCheckedChangeListener
                haptic(view, strong = true)
                if (!MotionPolicy.reduced(animatorScale())) {
                    row.animate().scaleX(1.012f).scaleY(1.012f)
                        .setDuration(MotionPolicy.durationMs(110, animatorScale()))
                        .withEndAction {
                            row.animate().scaleX(1f).scaleY(1f)
                                .setDuration(MotionPolicy.durationMs(150, animatorScale())).start()
                        }.start()
                }
                onChange(v)
            }
        }
        row.addView(toggle)
        row.isClickable = true; row.isFocusable = true; pressFeedback(row)
        row.setOnClickListener { if (!suppressSensorSwitch) toggle.isChecked = !toggle.isChecked }
        return row
    }
    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    private fun confirm(titleS: String, msg: String, ok: String, action: () -> Unit) =
        confirmSheet(titleS, msg, ok, action)
    private fun work(label: String, job: () -> String) {
        if (busy) { toast(t("Aspetta, sto lavorando…", "Wait, working…")); return }
        busy = true; toast(label)
        thread {
            val out = try { job() } catch (e: Throwable) { t("Errore: ", "Error: ") + (e.message ?: "") }
            handler.post { busy = false; haptic(root, strong = true); toast(out); render() }
        }
    }

    // ---- navigazione ----
    private fun navTabs(): List<Pair<String, String>> = listOf(
        "home" to t("Home", "Home"), "app" to t("App", "Apps"),
        "calls" to t("Chiamate", "Calls"), "log" to t("Registro", "Log"),
        "more" to "⚙"
    )

    // Vc24: bottom nav costruita una volta sola. Prima render() la
    // distruggeva e ricreava a ogni pressione, mentre l'animazione di
    // scala premuta era ancora in corso: pills tagliate sotto.
    // Ora si aggiorna in posto selezione/testo/colori, stessa view.
    private fun buildNavIfNeeded() {
        if (navButtons.isNotEmpty()) return
        navTabs().forEach { (id, _) ->
            val button = Button(this).apply {
                isAllCaps = false
                textSize = if (id == "more") 19f else 13f; maxLines = 1
                setPadding(dp(2), 0, dp(2), 0)
                includeFontPadding = true
                minimumHeight = 0; minHeight = 0
                gravity = Gravity.CENTER
                // Niente elevation/ombra di stato Material: premuta
                // l'ombra si tagliava contro il bordo inferiore.
                stateListAnimator = null; elevation = 0f; translationZ = 0f
                if (Build.VERSION.SDK_INT >= 26)
                    setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, 2)
                layoutParams = LinearLayout.LayoutParams(0, dp(UiLayoutPolicy.NAV_MIN_HEIGHT_DP), 1f)
                    .apply { marginEnd = dp(4) }
                pressFeedback(this, anchorBottom = true)
                setOnClickListener {
                    if (tab != id) {
                        haptic(this)
                        val order = navTabs().map { it.first }
                        pendingTabDirection = if (order.indexOf(id) > order.indexOf(tab)) 1 else -1
                        tab = id; content.scrollTo(0, 0); render()
                    }
                }
            }
            navButtons[id] = button
            navBar.addView(button)
        }
    }

    private fun updateNav() {
        navTabs().forEach { (id, label) ->
            navButtons[id]?.apply {
                text = label
                contentDescription = if (id == "more") t("Impostazioni", "Settings") else label
                isSelected = tab == id
                setTextColor(if (tab == id) onAccent else ink)
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat()
                    setColor(if (tab == id) accent else surface); setStroke(dp(1), line)
                }
            }
        }
    }

    private fun render() {
        if (!::body.isInitialized) return
        body.removeAllViews()
        buildNavIfNeeded(); updateNav()
        try {
            when (tab) {
                "home" -> renderHome(); "app" -> renderApps(); "calls" -> renderCalls()
                "log" -> renderLog(); else -> renderMore()
            }
        } catch (e: Throwable) {
            body.addView(card().apply {
                addView(title(t("Sezione non caricata", "Section failed to load")))
                addView(sub((e.message ?: e.javaClass.simpleName) +
                    t("\nTocca un'altra sezione o riapri Tap Privacy.", "\nTap another section or reopen Tap Privacy.")))
            })
        }
        if (firstRender || pendingTabDirection != 0) {
            val direction = if (firstRender) 0 else pendingTabDirection
            for (i in 0 until body.childCount) animateIn(body.getChildAt(i), i, direction)
        }
        firstRender = false
        pendingTabDirection = 0
    }

    private fun setupState(): Pair<PrivacySetupState, BackendStatus> {
        val config = Store.loadPrivacy(this)
        val status = PrivilegedExec.status(this, config)
        val state = PrivacySetup.state(
            config.backend, PrivilegedExec.shizukuInstalled(this),
            status.shizuku != BackendState.NOT_RUNNING && status.shizuku != BackendState.ABSENT,
            status.shizuku == BackendState.READY, status.rootBinary, status.rootVerified
        )
        return state to status
    }

    /** Problema vero in Home: aiuto morto o errore motore, mai nascosto. */
    private fun currentProblemText(): String {
        val config = Store.loadPrivacy(this)
        val (state, _) = setupState()
        val ready = PrivacySetup.ready(state)
        val system = Store.privacySystemState(this)
        if (config.enabled && !ready) {
            val states = PrivPerm.values().joinToString(", ") { perm ->
                permLabel(perm) + " " + when (system[perm]) {
                    true -> t("Acceso", "On")
                    false -> t("Spento verificato", "Off, verified")
                    null -> t("Non riesco a leggere", "Can't read it")
                }
            }
            return "⚠️ " + t("Problema da controllare", "Problem to check") + "\n" +
                t("Automatizzazione ferma: Shizuku/root non pronto. Sensori ora: %s",
                    "Automation is stopped: Shizuku/root is not ready. Sensors now: %s")
                    .format(states)
        }
        val problem = PrivacyEngine.lastBackendProblem
        if (config.enabled && problem.isNotEmpty())
            return "⚠️ " + t("Problema da controllare", "Problem to check") + "\n" + problem
        return ""
    }
    private fun updateProblemView() {
        val view = problemView ?: return
        val text = currentProblemText()
        view.text = text
        view.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
    }

    private fun renderHome() {
        val config = Store.loadPrivacy(this)
        val (state, status) = setupState()
        val ready = PrivacySetup.ready(state)
        val usage = PrivacyEngine.usageAccessOk(this)
        val system = Store.privacySystemState(this)

        // 1) Preparazione guidata root/Shizuku
        val prep = card()
        prep.addView(title(t("Prepara Tap Privacy", "Set up Tap Privacy")))
        prep.addView(sub(
            t("Root o Shizuku + accesso utilizzo.",
              "Root or Shizuku + usage access.")
        ))
        prep.addView(TextView(this).apply {
            text = (if (ready) "✓ " else "• ") + setupTitle(state) +
                if (usage) t("  ·  Accesso utilizzo ✓", "  ·  Usage access ✓")
                else t("  ·  Accesso utilizzo da dare", "  ·  Usage access needed")
            textSize = 16f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
        })
        prep.addView(sub(setupNextStep(state)))
        prep.addView(rowBtns(
            btn(t("Apri Shizuku", "Open Shizuku")) { openShizuku() },
            btn(t("Concedi", "Grant")) { PrivilegedExec.requestShizukuPermission(); toast(t("Approva Tap Privacy in Shizuku, poi Riprova", "Approve Tap Privacy in Shizuku, then Retry")) }
        ))
        prep.addView(rowBtns(
            btn(t("Verifica root", "Verify root")) { verifyRoot() },
            btn(t("Riprova", "Retry")) { render(); refreshSensorsLive() }
        ))
        if (!usage) prep.addView(btn(t("Dai accesso utilizzo", "Grant usage access"), primary = true) {
            try { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } catch (e: Exception) { toast(t("Apri Impostazioni → Accesso utilizzo", "Open Settings → Usage access")) }
        })
        body.addView(prep)
        problemView = sub(currentProblemText()).apply {
            if (text.isEmpty()) visibility = View.GONE
        }
        body.addView(problemView)

        // 2) Toggle collegamento sensori: switch accendi/spegni reali
        val tog = card()
        sensorStateViews.clear(); sensorIconViews.clear(); sensorSwitchViews.clear()
        tog.addView(title(t("Sensori", "Sensors")))
        tog.addView(sub(t(
            "Selezionato: spento. Si riapre solo per le app scelte da te. Stato reale, in tempo reale.",
            "Selected: off. Reopens only for apps you choose. Real state, live.")))
        val labels = mapOf(
            PrivPerm.CAMERA to t("Fotocamera", "Camera"),
            PrivPerm.MICROPHONE to t("Microfono", "Microphone"),
            PrivPerm.LOCATION to t("Posizione", "Location")
        )
        PrivPerm.values().forEach { perm ->
            tog.addView(sensorRow(perm, labels[perm]!!, system[perm],
                config.globalEnabled(perm) &&
                    (config.enabled || config.automationExplicitlyOff)) { on ->
                sensorSwitch(perm, on)
            })
        }
        tog.addView(sub(
            if (config.enabled) t(
                "Automatizzazione attiva: le app scelte richiamano i sensori.",
                "Automation on: chosen apps recall sensors.")
            else t(
                "Automatizzazione spenta: i sensori si muovono solo con gli switch qui sopra. Riaccendila in App.",
                "Automation off: sensors move only with the switches above. Turn automation on in Apps.")))
        tog.addView(btn(t("Prova toggle ora", "Test toggles now")) {
            work(t("Prova toggle in corso…", "Testing toggles…")) { PrivacyEngine.testToggle(this) }
        })
        val testRes = Store.privacyToggleTestResult(this)
        if (testRes.isNotEmpty()) tog.addView(sub(testRes))
        body.addView(tog)

        if (!ready) body.addView(sub(t(
            "Senza root/Shizuku pronto i sensori non si muovono.",
            "Without root/Shizuku ready, sensors do not move.")))
    }

    // ---- Prima apertura: rilevamento root/Shizuku + warn, mai blocco ----
    private fun maybeShowFirstRunWarn() {
        if (firstRunSheetShown ||
            !FirstRunPolicy.shouldShow(Store.firstRunWarnSeen(this), firstInstallCandidate)) return
        firstRunSheetShown = true
        handler.postDelayed({
            if (activityResumed &&
                FirstRunPolicy.shouldShow(Store.firstRunWarnSeen(this), firstInstallCandidate))
                showFirstRunWarn()
        }, 450L)
    }
    private fun firstRunPrepare(dialog: Dialog) {
        Store.setFirstRunWarnSeen(this); dialog.dismiss()
        tab = "home"; content.scrollTo(0, 0); render()
        toast(t("Prepara Shizuku o root qui sotto", "Set up Shizuku or root below"))
    }
    private fun firstRunContinueWithout(dialog: Dialog) {
        Store.setFirstRunWarnSeen(this); dialog.dismiss()
        tab = "calls"; content.scrollTo(0, 0); render()
        toast(t("Filtro chiamate senza root/Shizuku", "Call filter without root/Shizuku"))
    }
    private fun showFirstRunWarn() {
        val (state, status) = setupState()
        val usage = PrivacyEngine.usageAccessOk(this)
        val shizukuLine = when {
            status.shizuku == BackendState.READY -> t("Shizuku: pronto ✓", "Shizuku: ready ✓")
            !PrivilegedExec.shizukuInstalled(this) -> t("Shizuku: non installato", "Shizuku: not installed")
            status.shizuku == BackendState.NOT_GRANTED -> t("Shizuku: avviato, da concedere", "Shizuku: running, grant needed")
            else -> t("Shizuku: installato, non avviato", "Shizuku: installed, not started")
        }
        val rootLine = when {
            status.rootVerified == true -> t("Root: pronto ✓", "Root: ready ✓")
            status.rootBinary && status.rootVerified == false -> t("Root: presente, non concesso", "Root: present, not granted")
            status.rootBinary -> t("Root: presente, da verificare", "Root: present, to verify")
            else -> t("Root: non rilevato", "Root: not detected")
        }
        lateinit var dialogRef: Dialog
        val dialog = showSheet(
            t("Prima di iniziare", "Before you start"),
            t("⚠️ Lato Privacy richiede root o Shizuku: senza, Tap Privacy non può muovere i toggle Android di fotocamera, microfono e posizione né automatizzare le app scelte. Filtro chiamate e notifiche chiamate invece funzionano senza root/Shizuku. Puoi continuare lo stesso: l'app non si blocca.",
              "⚠️ The Privacy side needs root or Shizuku: without it, Tap Privacy cannot move Android camera, microphone and location toggles or automate your chosen apps. Call filter and call notifications work without root/Shizuku instead. You can continue anyway: the app is not blocked."),
            buildContent = { box, dialog ->
                dialogRef = dialog
                box.addView(title(t("Rilevamento sul telefono", "Detected on this phone"), 16f))
                box.addView(sub((if (PrivacySetup.ready(state)) "✓ " else "• ") + setupTitle(state)))
                box.addView(sub(shizukuLine + "\n" + rootLine + "\n" +
                    if (usage) t("Accesso utilizzo: dato ✓", "Usage access: granted ✓")
                    else t("Accesso utilizzo: da dare (serve per l'automatizzazione)", "Usage access: needed (for automation)")))
            },
            actions = listOf(
                SheetAction(t("Prepara ora", "Set up now"), primary = true) { firstRunPrepare(dialogRef) },
                SheetAction(t("Come fare", "How to do it")) { dialogRef.dismiss(); showFirstRunGuide() },
                SheetAction(t("Continua senza", "Continue without")) { firstRunContinueWithout(dialogRef) }
            ))
        dialog.setOnCancelListener { Store.setFirstRunWarnSeen(this) }
    }
    private fun showFirstRunGuide() {
        lateinit var dialogRef: Dialog
        val dialog = showSheet(
            t("Come fare", "How to do it"),
            t("Scegli una strada sola: Shizuku oppure root. Non servono entrambi.",
              "Pick just one path: Shizuku or root. You do not need both."),
            buildContent = { box, dialog ->
                dialogRef = dialog
                box.addView(title(t("Con Shizuku (senza root)", "With Shizuku (no root)"), 16f))
                box.addView(sub(t(
                    "1) Installa Shizuku.  2) Avvialo (debug wireless o PC).  3) Torna qui, tocca Prepara ora → Concedi e approva Tap Privacy. Dopo un riavvio Shizuku va avviato di nuovo.",
                    "1) Install Shizuku.  2) Start it (wireless debugging or PC).  3) Come back, tap Set up now → Grant and approve Tap Privacy. After a reboot Shizuku must be started again.")))
                box.addView(title(t("Con root (KernelSU)", "With root (KernelSU)"), 16f))
                box.addView(sub(t(
                    "Tocca Prepara ora → Verifica root e approva Tap Privacy in KernelSU se te lo chiede.",
                    "Tap Set up now → Verify root and approve Tap Privacy in KernelSU if asked.")))
                box.addView(title(t("Poi", "Then"), 16f))
                box.addView(sub(t(
                    "Dai anche l'accesso utilizzo: serve a capire quale app è aperta per richiamare i sensori. Filtro chiamate e notifiche chiamate non richiedono root/Shizuku.",
                    "Also grant usage access: it tells which app is open so sensors can be recalled. Call filter and call notifications do not need root/Shizuku.")))
            },
            actions = listOf(
                SheetAction(t("Prepara ora", "Set up now"), primary = true) { firstRunPrepare(dialogRef) },
                SheetAction(t("Continua senza", "Continue without")) { firstRunContinueWithout(dialogRef) }
            ))
        dialog.setOnCancelListener { Store.setFirstRunWarnSeen(this) }
    }

    private fun sensorSwitch(perm: PrivPerm, selected: Boolean) {
        val generation = (pendingSensorGeneration[perm] ?: 0) + 1
        pendingSensorGeneration[perm] = generation
        // Immediato alla pressione: niente attesa comando/render/live loop.
        showSensorPending(perm, selected)
        thread {
            val outcome = try {
                val out = PrivacyEngine.manualSensor(this, perm, selected)
                PrivacySwitchService.sync(this)
                out
            } catch (e: Throwable) {
                PrivacyRestoreOutcome(0,
                    listOf(t("Errore: ", "Error: ") + (e.message ?: "")), false)
            }
            handler.post {
                if (pendingSensorGeneration[perm] != generation) return@post
                pendingSensorGeneration.remove(perm)
                haptic(root, strong = true)
                val actual = outcome.actualOpen
                    ?: if (outcome.success) SensorSwitchPolicy.targetOpen(selected)
                    else Store.privacySystemState(this)[perm]
                // Stato verificato sistema subito, solo questa riga: no render.
                updateSensorStateViews(mapOf(perm to actual), force = setOf(perm))
                suppressSensorSwitch = true
                sensorSwitchViews[perm]?.isChecked = if (outcome.success) selected else !selected
                suppressSensorSwitch = false
                refreshSensorsLive()
                if (outcome.success) {
                    toast(t(
                        "${perm.label}: sensore ${if (selected) "spento" else "acceso"} ✓",
                        "${perm.label}: sensor ${if (selected) "off" else "on"} ✓"))
                } else if (SensorSwitchPolicy.showCancelDialog(error = true, fullRestore = false)) {
                    lateinit var dialogRef: Dialog
                    showSheet(t("Sensore non mosso", "Sensor not moved"),
                        outcome.simpleText(),
                        buildContent = { _, dialog -> dialogRef = dialog },
                        actions = listOf(
                            SheetAction(t("Riprova", "Retry"), primary = true) {
                                haptic(root, strong = true); dialogRef.dismiss()
                                sensorSwitch(perm, selected)
                            },
                            SheetAction(t("Annulla", "Cancel")) { dialogRef.dismiss() }
                        ))
                }
            }
        }
    }

    private fun openShizuku() {
        val intent = packageManager.getLaunchIntentForPackage("moe.shizuku.privileged.api")
        if (intent != null) startActivity(intent)
        else toast(t("Shizuku non installato: su Pixel installalo e avvialo; su POCO verifica root.",
            "Shizuku not installed: on Pixel install and start it; on POCO verify root."))
    }

    private fun verifyRoot() {
        work(t("Verifico root… approva Tap Privacy in KernelSU se chiesto", "Verifying root… approve Tap Privacy in KernelSU if asked")) {
            val res = PrivilegedExec.exec(PrivBackend.ROOT, PrivacyRules.ID_COMMAND, 20_000)
            val ok = res != null && res.first == 0 && res.second.contains("uid=0")
            Store.setRootVerified(this, ok)
            if (ok) {
                val c = Store.loadPrivacy(this)
                if (c.backend == PrivBackend.MANUAL) Store.savePrivacy(this, c.copy(backend = PrivBackend.AUTO))
                t("Root pronto ✓", "Root ready ✓")
            } else t("Root non concesso: concedi Tap Privacy in KernelSU e riprova", "Root not granted: grant Tap Privacy in KernelSU and retry")
        }
    }

    // ---- App: automatizzazione per app ----
    private fun invalidateAppCatalog() {
        // Non buttare catalogo/icon cache per una regola: basta segnare
        // le scelte da ricalcolare; niente nuova scansione completa.
        allAppsLoadedAt = System.currentTimeMillis()
    }
    private fun loadAppsCatalog(): List<PrivacyAppChoice> {
        val installed = try { packageManager.getInstalledApplications(0) } catch (e: Exception) { emptyList() }
        val choices = installed.map { info ->
            val system = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
            PrivacyAppChoice(info.packageName,
                try { info.loadLabel(packageManager).toString() } catch (e: Exception) { info.packageName },
                system = system)
        }
        val config = Store.loadPrivacy(this)
        val prepared = PrivacyRules.prepareAppChoices(choices,
            (config.rules + config.exceptions).map { it.pkg }.toSet())
        // Fuori UI: permessi dichiarati di tutto il catalogo + icone app scelte/prime pagina.
        prepared.forEach { declaredPerms(it.pkg) }
        (config.rules.map { it.pkg } + prepared.take(AppCatalogPolicy.PAGE_SIZE).map { it.pkg })
            .distinct().forEach { appIcon(it) }
        return prepared
    }
    /** Preload/cache: getInstalledApplications e label mai sul thread UI. */
    private fun preloadApps(force: Boolean = false, onReady: (() -> Unit)? = null) {
        val fresh = allAppsCache != null &&
            System.currentTimeMillis() - allAppsLoadedAt < 5 * 60_000L
        if (!force && fresh) { onReady?.invoke(); return }
        if (allAppsLoading) {
            if (onReady != null) synchronized(appPreloadCallbacks) { appPreloadCallbacks.add(onReady) }
            return
        }
        allAppsLoading = true
        thread {
            val loaded = try { loadAppsCatalog() } catch (e: Throwable) { emptyList() }
            handler.post {
                allAppsCache = loaded
                allAppsLoadedAt = System.currentTimeMillis()
                allAppsLoading = false
                onReady?.invoke()
                if (tab == "app" && activityResumed) render()
            }
        }
    }
    private fun launcherApps(): List<PrivacyAppChoice> {
        allAppsCache?.let { return it }
        preloadApps()
        return emptyList()
    }
    private fun declaredPerms(pkg: String): Set<PrivPerm> {
        declaredPermsCache[pkg]?.let { return it }
        val loaded = try {
            @Suppress("DEPRECATION")
            val req = packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
                .requestedPermissions?.toSet().orEmpty()
            PrivPerm.values().filter { p -> p.androidPerms.any { it in req } }.toSet()
        } catch (e: Throwable) { emptySet() }
        declaredPermsCache.putIfAbsent(pkg, loaded)
        return declaredPermsCache[pkg] ?: loaded
    }
    private fun appIcon(pkg: String): Drawable? {
        appIconCache[pkg]?.let { return it.constantState?.newDrawable()?.mutate() ?: it }
        val icon = try { packageManager.getApplicationIcon(pkg) } catch (e: Exception) { null }
        if (icon != null && appIconCache.size < 300) appIconCache.putIfAbsent(pkg, icon)
        return icon?.constantState?.newDrawable()?.mutate() ?: icon
    }

    private fun defaultDialerPackage(): String? = try {
        getSystemService(TelecomManager::class.java)?.defaultDialerPackage
    } catch (e: Exception) { null }

    private fun renderApps() {
        val config = Store.loadPrivacy(this)
        val head = card()
        head.addView(title(t("Automatizzazione per app", "Per-app automation")))
        head.addView(sub(t(
            "Solo le app scelte da te richiamano i sensori all'apertura.",
            "Only apps you choose recall sensors when opened.")))
        head.addView(switchRow(
            t("Automatizzazione app scelte", "Chosen-app automation"),
            t("Richiamano i sensori per le app scelte da te. Dopo Ripristina tutto resta spenta finché non la riaccendi qui.",
              "Recalls sensors for your chosen apps. After Restore everything it stays off until you turn it on here."),
            config.enabled) { on ->
            val c = Store.loadPrivacy(this)
            if (on && !SensorSwitchPolicy.canEnableAutomation(c.managedSensors().isEmpty())) {
                toast(t("Scegli prima un sensore in Home", "Pick a sensor in Home first"))
                render()
            } else {
                Store.savePrivacy(this, c.copy(
                    enabled = on, automationExplicitlyOff = !on,
                    confirmed = true, globalConfirmed = true))
                PrivacySwitchService.sync(this)
            }
        })
        head.addView(switchRow(
            t("Telefono: microfono in chiamata", "Phone: microphone on calls"),
            t("Automatico anche se Telefono non è tra le app scelte. Spegnilo per usare solo le app scelte da te.",
              "Automatic even if Phone is not a chosen app. Turn it off to use only your chosen apps."),
            config.phoneAutomation) { on ->
            val c = Store.loadPrivacy(this)
            Store.savePrivacy(this, c.copy(phoneAutomation = on))
            PrivacySwitchService.sync(this)
        })
        head.addView(sub(t(
            "Navigazione in background (Maps a schermo spento) richiede l'accesso notifiche: Tap Privacy legge solo la categoria della notifica, mai il contenuto.",
            "Background navigation (Maps with screen off) needs notification access: Tap Privacy reads only the notification category, never its content.")))
        body.addView(head)

        // App scelte: compatte e richiudibili, mai lista infinita aperta.
        val rulesCard = card()
        rulesCard.addView(title(
            t("App scelte da te", "Apps chosen by you") + "  ·  ${config.rules.size}", 17f))
        if (config.rules.isEmpty()) {
            rulesCard.addView(sub(t(
                "Nessuna app scelta: nessun sensore si riapre da solo.",
                "No chosen apps: no sensor reopens by itself.")))
        } else {
            val chosenSearchInput = styleInput(EditText(this).apply {
                hint = t("Cerca nelle app scelte…", "Search chosen apps…")
                setText(chosenSearch); setSelection(text.length)
                maxLines = 1; isSingleLine = true
                imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
            })
            rulesCard.addView(chosenSearchInput)
            val chosenCount = sub("")
            rulesCard.addView(chosenCount)
            val chosenResults = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            rulesCard.addView(chosenResults)
            var chosenAnimated = false
            fun refreshChosen() {
                val animateRows = !chosenAnimated; chosenAnimated = true
                chosenResults.removeAllViews()
                val current = Store.loadPrivacy(this).rules
                val filtered = PrivacyRules.filterChosenRules(current, chosenSearch)
                val visible = filtered.take(ChosenAppsPolicy.MAX_VISIBLE)
                chosenCount.text = t(
                    "${filtered.size} di ${current.size} app scelte" +
                        if (filtered.size > visible.size) " · mostro ${visible.size}, cerca per restringere" else "",
                    "${filtered.size} of ${current.size} chosen apps" +
                        if (filtered.size > visible.size) " · showing ${visible.size}, search to narrow" else "")
                if (filtered.isEmpty()) chosenResults.addView(sub(
                    t("Nessuna app scelta trovata.", "No chosen app found.")))
                visible.forEachIndexed { index, rule ->
                    val appCard = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = roundedBg(accentSoft, 18, line)
                        setPadding(dp(11), dp(8), dp(11), dp(8))
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = dp(5); bottomMargin = dp(5) }
                    }
                    val header = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                        isClickable = true; isFocusable = true
                        pressFeedback(this)
                    }
                    try {
                        header.addView(ImageView(this).apply {
                            setImageDrawable(appIcon(rule.pkg))
                            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                                .apply { marginEnd = dp(12) }
                        })
                    } catch (e: Exception) {
                        header.addView(TextView(this).apply {
                            text = rule.label.ifEmpty { rule.pkg }.take(1).uppercase()
                            textSize = 18f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                            setTextColor(accent); background = roundedBg(surface, 14, line)
                            layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                                .apply { marginEnd = dp(12) }
                        })
                    }
                    val headCol = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                    }
                    headCol.addView(TextView(this).apply {
                        text = rule.label.ifEmpty { rule.pkg }; textSize = 16.5f
                        setTextColor(ink); typeface = Typeface.DEFAULT_BOLD; maxLines = 1
                    })
                    val chips = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = dp(5) }
                    }
                    val chipViews = mutableMapOf<PrivPerm, TextView>()
                    fun refreshChips(active: Collection<PrivPerm>) {
                        chips.removeAllViews(); chipViews.clear()
                        if (active.isEmpty()) {
                            chips.addView(TextView(this).apply {
                                text = t("Nessun sensore", "No sensors"); textSize = 11.5f
                                setTextColor(muted); background = roundedBg(surface, 12, line)
                                setPadding(dp(8), dp(3), dp(8), dp(3)); maxLines = 1
                            })
                        } else PrivPerm.values().filter { it in active }.forEach { perm ->
                            val chip = TextView(this).apply {
                                text = permLabel(perm); textSize = 11.5f; typeface = Typeface.DEFAULT_BOLD
                                setTextColor(onAccent); background = roundedBg(accent, 12)
                                setPadding(dp(8), dp(3), dp(8), dp(3)); maxLines = 1
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                                    .apply { marginEnd = dp(6) }
                            }
                            chipViews[perm] = chip; chips.addView(chip)
                        }
                    }
                    refreshChips(rule.perms())
                    headCol.addView(chips)
                    header.addView(headCol)
                    val chevron = TextView(this).apply {
                        text = if (rule.pkg in expandedChosen) "⌃" else "⌄"
                        textSize = 24f; gravity = Gravity.CENTER; setTextColor(accent)
                        typeface = Typeface.DEFAULT_BOLD
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(48))
                    }
                    header.addView(chevron)
                    appCard.addView(header)

                    val details = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        visibility = if (rule.pkg in expandedChosen) View.VISIBLE else View.GONE
                        setPadding(0, dp(6), 0, 0)
                    }
                    details.addView(sub(rule.pkg))
                    PrivPerm.values().forEach { perm ->
                        details.addView(switchRow(permLabel(perm),
                            t("Richiamato quando apri l'app", "Recalled when you open the app"),
                            perm in rule.perms()) { on ->
                            val c = Store.loadPrivacy(this)
                            val updated = c.rules.map { old ->
                                if (old.pkg != rule.pkg) old else when (perm) {
                                    PrivPerm.CAMERA -> old.copy(camera = on)
                                    PrivPerm.MICROPHONE -> old.copy(microphone = on)
                                    PrivPerm.LOCATION -> old.copy(location = on)
                                }
                            }
                            Store.savePrivacy(this, c.copy(rules = updated))
                            updated.firstOrNull { it.pkg == rule.pkg }?.let { refreshChips(it.perms()) }
                            PrivacySwitchService.sync(this)
                        })
                    }
                    val removeRow = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END
                    }
                    removeRow.addView(Button(this).apply {
                        text = t("Togli", "Remove"); isAllCaps = false; maxLines = 1; textSize = 13.5f
                        setTextColor(ink); background = roundedBg(surface, 14, line)
                        setPadding(dp(14), dp(5), dp(14), dp(5)); minHeight = dp(48)
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                            .apply { topMargin = dp(6) }
                        pressFeedback(this)
                        setOnClickListener {
                            haptic(this, strong = true)
                            val c = Store.loadPrivacy(this@MainActivity)
                            Store.savePrivacy(this@MainActivity,
                                c.copy(rules = c.rules.filter { it.pkg != rule.pkg }))
                            expandedChosen.remove(rule.pkg)
                            invalidateAppCatalog()
                            PrivacySwitchService.sync(this@MainActivity); render()
                        }
                    })
                    details.addView(removeRow)
                    appCard.addView(details)
                    header.setOnClickListener {
                        haptic(header)
                        val expand = details.visibility != View.VISIBLE
                        if (expand) expandedChosen.add(rule.pkg) else expandedChosen.remove(rule.pkg)
                        chevron.text = if (expand) "⌃" else "⌄"
                        if (MotionPolicy.reduced(animatorScale())) {
                            details.visibility = if (expand) View.VISIBLE else View.GONE
                        } else if (expand) {
                            details.visibility = View.VISIBLE
                            details.alpha = 0f; details.translationY = -dp(8).toFloat()
                            details.animate().alpha(1f).translationY(0f)
                                .setDuration(MotionPolicy.durationMs(220, animatorScale()))
                                .setInterpolator(DecelerateInterpolator()).start()
                        } else {
                            details.animate().alpha(0f).translationY(-dp(8).toFloat())
                                .setDuration(MotionPolicy.durationMs(160, animatorScale()))
                                .withEndAction {
                                    details.visibility = View.GONE
                                    details.alpha = 1f; details.translationY = 0f
                                }.start()
                        }
                    }
                    chosenResults.addView(appCard)
                    if (animateRows) animateIn(appCard, index)
                }
            }
            chosenSearchInput.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    chosenSearch = s?.toString().orEmpty(); chosenVisiblePages = 1
                    chosenSearchRunnable?.let { handler.removeCallbacks(it) }
                    val runnable = Runnable { refreshChosen() }
                    chosenSearchRunnable = runnable
                    handler.postDelayed(runnable, AppCatalogPolicy.SEARCH_DEBOUNCE_MS)
                }
                override fun afterTextChanged(s: Editable?) {}
            })
            chosenSearchInput.setOnFocusChangeListener { v, hasFocus ->
                if (hasFocus) v.postDelayed({
                    val rect = android.graphics.Rect(); v.getDrawingRect(rect)
                    content.offsetDescendantRectToMyCoords(v, rect)
                    content.smoothScrollTo(0, maxOf(0, rect.top - dp(90)))
                }, 220)
            }
            refreshChosen()
        }
        body.addView(rulesCard)

        // Eccezioni esistenti: sensori mai automatici per quell'app.
        val exc = card()
        exc.addView(title(t("Eccezioni (mai automatico)", "Exceptions (never automatic)"), 17f))
        if (config.exceptions.isEmpty()) exc.addView(sub(t("Nessuna eccezione.", "No exceptions.")))
        config.exceptions.forEach { rule ->
            exc.addView(switchRow(rule.label.ifEmpty { rule.pkg },
                rule.perms().joinToString(", ") { permLabel(it) }, true) { on ->
                if (!on) {
                    val c = Store.loadPrivacy(this)
                    Store.savePrivacy(this, c.copy(exceptions = c.exceptions.filter { it.pkg != rule.pkg }))
                    invalidateAppCatalog()
                    PrivacySwitchService.sync(this); render()
                }
            })
        }
        // Scelta app da elenco: utente + sistema, cerca live senza render totale.
        val pick = card()
        pick.addView(title(t("Aggiungi app", "Add app"), 17f))
        pick.addView(sub(t("Scegli un'app e quali sensori deve richiamare quando la apri: fotocamera, microfono, posizione.",
            "Pick an app and which sensors it should recall when opened: camera, microphone, location.")))
        val search = EditText(this).apply {
            hint = t("Cerca app o package…", "Search app or package…")
            setText(appSearch); setSelection(text.length); maxLines = 1
            isSingleLine = true; imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        }
        styleInput(search)
        pick.addView(search)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        var appAnimated = false
        fun refreshResults() {
            val animateRows = !appAnimated; appAnimated = true
            results.removeAllViews()
            if (allAppsCache == null) {
                results.addView(sub(t("Carico app…", "Loading apps…")))
                preloadApps()
                return
            }
            val filtered = PrivacyRules.filterAppChoices(launcherApps(), appSearch)
                .filter { when (appFilter) { "user" -> !it.system; "system" -> it.system; else -> true } }
            val visibleCount = minOf(filtered.size, appVisiblePages * AppCatalogPolicy.PAGE_SIZE)
            results.addView(sub(t(
                "${filtered.size} app trovate · mostro $visibleCount",
                "${filtered.size} apps found · showing $visibleCount")))
            if (filtered.isEmpty()) results.addView(sub(t("Nessuna app trovata.", "No apps found.")))
            filtered.take(visibleCount).forEachIndexed { index, choice ->
                val declared = declaredPerms(choice.pkg)
                val protectedApp = choice.pkg == packageName
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    setPadding(0, dp(5), 0, dp(5))
                }
                try {
                    row.addView(ImageView(this).apply {
                        setImageDrawable(appIcon(choice.pkg))
                        layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(10) }
                    })
                } catch (e: Exception) { }
                val col = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                }
                col.addView(TextView(this).apply { text = choice.label; textSize = 15.5f; setTextColor(ink); maxLines = 1 })
                col.addView(TextView(this).apply {
                    text = (if (choice.system) t("Sistema · ", "System · ") else t("Mia app · ", "My app · ")) + choice.pkg +
                        " · " + if (declared.isEmpty()) t("nessun sensore dichiarato", "no declared sensors")
                        else declared.joinToString(", ") { permLabel(it) }
                    textSize = 12f; setTextColor(muted); maxLines = 2
                })
                row.addView(col)
                row.addView(Button(this).apply {
                    text = when {
                        protectedApp -> t("Questa app", "This app")
                        choice.alreadyAdded -> t("Modifica", "Edit")
                        else -> t("Scegli", "Pick")
                    }
                    isAllCaps = false; maxLines = 2; textSize = 13.5f; isEnabled = !protectedApp
                    setPadding(dp(11), dp(5), dp(11), dp(5))
                    if (Build.VERSION.SDK_INT >= 26)
                        setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, 2)
                    setTextColor(ink)
                    background = GradientDrawable().apply {
                        cornerRadius = dp(14).toFloat(); setColor(accentSoft); setStroke(dp(1), line)
                    }
                    minHeight = dp(48); pressFeedback(this)
                    setOnClickListener { haptic(this); appOptions(choice, declared) }
                })
                results.addView(row)
                if (animateRows) animateIn(row, index)
            }
            if (visibleCount < filtered.size) results.addView(btn(t("Mostra altre", "Show more")) {
                appVisiblePages++; refreshResults()
            })
        }
        val filters = rowBtns(
            btn((if (appFilter == "all") "● " else "") + t("Tutte", "All"), primary = appFilter == "all") {
                appFilter = "all"; appVisiblePages = 1; render()
            },
            btn((if (appFilter == "user") "● " else "") + t("Mie app", "My apps"), primary = appFilter == "user") {
                appFilter = "user"; appVisiblePages = 1; render()
            },
            btn((if (appFilter == "system") "● " else "") + t("Sistema", "System"), primary = appFilter == "system") {
                appFilter = "system"; appVisiblePages = 1; render()
            }
        )
        pick.addView(filters)
        pick.addView(results)
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                appSearch = s?.toString().orEmpty(); appVisiblePages = 1
                appSearchRunnable?.let { handler.removeCallbacks(it) }
                val runnable = Runnable { refreshResults() }
                appSearchRunnable = runnable
                handler.postDelayed(runnable, AppCatalogPolicy.SEARCH_DEBOUNCE_MS)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        search.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) v.postDelayed({
                val rect = android.graphics.Rect(); v.getDrawingRect(rect)
                content.offsetDescendantRectToMyCoords(v, rect)
                content.smoothScrollTo(0, maxOf(0, rect.top - dp(90)))
            }, 220)
        }
        refreshResults()
        body.addView(pick)
        body.addView(exc)
    }

    private fun appOptions(choice: PrivacyAppChoice, declared: Set<PrivPerm>) {
        val config = Store.loadPrivacy(this)
        val existing = config.rules.firstOrNull { it.pkg == choice.pkg }
        val isDialer = choice.pkg == defaultDialerPackage()
        val checked = booleanArrayOf(
            existing?.camera ?: (!isDialer && PrivPerm.CAMERA in declared),
            existing?.microphone ?: (isDialer || PrivPerm.MICROPHONE in declared),
            existing?.location ?: (!isDialer && PrivPerm.LOCATION in declared)
        )
        lateinit var dialogRef: Dialog
        showSheet(
            choice.label,
            t("Quando apri questa app, quali sensori deve richiamare? Chiudendola si rispegnono.",
              "When you open this app, which sensors should it recall? Closing it turns them off again."),
            buildContent = { box, dialog ->
                dialogRef = dialog
                val sensors = listOf(
                    Triple(PrivPerm.CAMERA, t("Fotocamera", "Camera"),
                        t("Richiamata all'apertura", "Recalled when opened")),
                    Triple(PrivPerm.MICROPHONE, t("Microfono", "Microphone"),
                        t("Richiamato all'apertura", "Recalled when opened")),
                    Triple(PrivPerm.LOCATION, t("Posizione", "Location"),
                        t("Richiamata all'apertura", "Recalled when opened"))
                )
                sensors.forEachIndexed { index, (perm, label, desc) ->
                    val row = switchRow(label, desc, checked[index]) { on ->
                        checked[index] = on
                    }
                    // Icona sensore coerente con Home, dentro la riga.
                    row.addView(TextView(this).apply {
                        text = when (perm) {
                            PrivPerm.CAMERA -> "◉"; PrivPerm.MICROPHONE -> "●"; PrivPerm.LOCATION -> "◎"
                        }
                        textSize = 18f; gravity = Gravity.CENTER; typeface = Typeface.DEFAULT_BOLD
                        setTextColor(accent)
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.OVAL; setColor(accentSoft); setStroke(dp(1), line)
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(42), dp(42))
                            .apply { marginEnd = dp(12) }
                    }, 0)
                    box.addView(row)
                    animateIn(row, index)
                }
            },
            actions = listOf(
                SheetAction(t("Salva app scelta", "Save chosen app"), primary = true) {
                    if (!checked.any { it }) {
                        toast(t("Scegli almeno un sensore", "Pick at least one sensor"))
                        return@SheetAction
                    }
                    val c = Store.loadPrivacy(this)
                    val rule = PrivacyRule(choice.pkg, choice.label,
                        camera = checked[0], microphone = checked[1], location = checked[2])
                    Store.savePrivacy(this, c.copy(
                        rules = PrivacyRules.dedupeRules(c.rules.filter { it.pkg != choice.pkg } + rule),
                        exceptions = c.exceptions.filter { it.pkg != choice.pkg }))
                    invalidateAppCatalog()
                    haptic(root, strong = true); dialogRef.dismiss()
                    toast(t("App scelta salvata: ", "Chosen app saved: ") + choice.label)
                    PrivacySwitchService.sync(this); render()
                },
                SheetAction(t("Mai automatico", "Never automatic")) {
                    val c = Store.loadPrivacy(this)
                    val rule = PrivacyRule(choice.pkg, choice.label,
                        camera = PrivPerm.CAMERA in declared || declared.isEmpty(),
                        microphone = PrivPerm.MICROPHONE in declared || declared.isEmpty(),
                        location = PrivPerm.LOCATION in declared || declared.isEmpty())
                    Store.savePrivacy(this, c.copy(
                        rules = c.rules.filter { it.pkg != choice.pkg },
                        exceptions = PrivacyRules.dedupeRules(c.exceptions.filter { it.pkg != choice.pkg } + rule)))
                    invalidateAppCatalog()
                    haptic(root, strong = true); dialogRef.dismiss()
                    PrivacySwitchService.sync(this); render()
                },
                SheetAction(t("Annulla", "Cancel")) { dialogRef.dismiss() }
            ))
    }

    // ---- Chiamate ----
    private fun roleHeld(): Boolean = try {
        val rm = getSystemService(RoleManager::class.java)
        rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) &&
            rm.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
    } catch (e: Exception) { false }
    private fun contactsGranted() =
        checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    private fun actionPicker(label: String, current: CallAction, onPick: (CallAction) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, dp(4)) }
        row.addView(TextView(this).apply { text = label; textSize = 16f; setTextColor(ink); typeface = Typeface.DEFAULT_BOLD })
        val names = listOf(
            CallAction.PASS to t("Passa", "Allow"),
            CallAction.SILENCE to t("Silenzia", "Silence"),
            CallAction.BLOCK to t("Blocca", "Block")
        )
        row.addView(rowBtns(*names.map { (act, name) ->
            btn((if (act == current) "● " else "") + name, primary = act == current) { onPick(act) }
        }.toTypedArray()))
        return row
    }

    private fun listenerGranted(): Boolean = try {
        val enabled = Settings.Secure.getString(contentResolver, "enabled_notification_listeners") ?: ""
        enabled.split(":").any { it.startsWith("$packageName/") }
    } catch (e: Exception) { false }
    private fun appLabelOf(pkg: String): String = try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }
    private fun openListenerSettings() {
        try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        catch (e: Exception) { toast(t("Impostazioni → Notifiche → Accesso notifiche", "Settings → Notifications → Notification access")) }
    }
    private fun chooseImportSource() {
        chooseAppSheet(
            t("Scegli app email/servizio", "Choose email/service app"),
            t("Tap Privacy guarderà solo le notifiche dell'app scelta. Tocca di nuovo per toglierla.",
              "Tap Privacy will look only at notifications from the chosen app. Tap again to remove it."),
            Store.privateImportPackages(this)
        ) { choice ->
            val current = Store.privateImportPackages(this)
            if (choice.pkg in current) {
                Store.savePrivateImportPackages(this, current - choice.pkg)
                toast(t("Sorgente tolta: ", "Source removed: ") + choice.label)
            } else {
                Store.savePrivateImportPackages(this, current + choice.pkg)
                toast(t("Sorgente aggiunta: ", "Source added: ") + choice.label)
            }
            render()
        }
    }

    private fun chooseAppSheet(
        sheetTitle: String,
        sheetSubtitle: String,
        alreadyChosen: Set<String>,
        onPick: (PrivacyAppChoice) -> Unit
    ) {
        if (allAppsCache == null) {
            toast(t("Carico app…", "Loading apps…"))
            preloadApps { chooseAppSheet(sheetTitle, sheetSubtitle, alreadyChosen, onPick) }
            return
        }
        val apps = launcherApps().filter { it.pkg != packageName }
        if (apps.isEmpty()) { toast(t("Nessuna app trovata", "No apps found")); return }
        lateinit var dialogRef: Dialog
        showSheet(sheetTitle, sheetSubtitle, contentHeightDp = 430,
            buildContent = { box, dialog ->
                dialogRef = dialog
                val search = styleInput(EditText(this).apply {
                    hint = t("Cerca app…", "Search app…"); maxLines = 1; isSingleLine = true
                    imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                })
                box.addView(search)
                val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                box.addView(results)
                var animated = false
                fun refresh() {
                    val animateRows = !animated; animated = true
                    results.removeAllViews()
                    val filtered = PrivacyRules.filterAppChoices(
                        apps, search.text.toString()).take(AppCatalogPolicy.PAGE_SIZE)
                    if (filtered.isEmpty()) results.addView(sub(t("Nessuna app trovata.", "No apps found.")))
                    filtered.forEachIndexed { index, choice ->
                        val chosen = choice.pkg in alreadyChosen
                        val row = LinearLayout(this).apply {
                            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                            background = roundedBg(accentSoft, 18, line)
                            setPadding(dp(12), dp(10), dp(12), dp(10))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                                .apply { topMargin = dp(4); bottomMargin = dp(4) }
                            isClickable = true; isFocusable = true; pressFeedback(this)
                            contentDescription = choice.label +
                                if (chosen) t(", già scelta", ", already chosen") else ""
                            setOnClickListener {
                                haptic(this, strong = true); dialogRef.dismiss(); onPick(choice)
                            }
                        }
                        appIcon(choice.pkg)?.let { icon ->
                            row.addView(ImageView(this).apply {
                                setImageDrawable(icon); contentDescription = null
                                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                                    .apply { marginEnd = dp(12) }
                            })
                        }
                        val col = LinearLayout(this).apply {
                            orientation = LinearLayout.VERTICAL
                            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                        }
                        col.addView(TextView(this).apply {
                            text = choice.label + if (chosen) " ✓" else ""; textSize = 16f
                            setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
                        })
                        col.addView(TextView(this).apply {
                            text = choice.pkg; textSize = 12.5f; setTextColor(muted); maxLines = 2
                        })
                        row.addView(col)
                        row.addView(TextView(this).apply {
                            text = if (chosen) "✓" else "›"; textSize = 24f; setTextColor(accent)
                            typeface = Typeface.DEFAULT_BOLD
                        })
                        results.addView(row)
                        if (animateRows) animateIn(row, index)
                    }
                }
                search.addTextChangedListener(object : TextWatcher {
                    override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                    override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                        appSearchRunnable?.let { handler.removeCallbacks(it) }
                        val runnable = Runnable { refresh() }
                        appSearchRunnable = runnable
                        handler.postDelayed(runnable, AppCatalogPolicy.SEARCH_DEBOUNCE_MS)
                    }
                    override fun afterTextChanged(s: Editable?) {}
                })
                refresh()
            },
            actions = listOf(SheetAction(t("Annulla", "Cancel")) { dialogRef.dismiss() }))
    }

    private fun renderCalls() {
        val config = Store.loadCalls(this)
        val head = card()
        head.addView(title(t("Filtro chiamate", "Call filter")))
        head.addView(sub(t(
            "Non è anti-spam: filtri solo singoli numeri/contatti scelti da te, numeri sconosciuti e numeri privati. Contatti ed emergenze passano sempre.",
            "Not anti-spam: you filter only single numbers/contacts you pick, unknown numbers and private numbers. Contacts and emergencies always pass.")))
        head.addView(switchRow(t("Filtro attivo", "Filter on"),
            if (roleHeld()) t("Ruolo filtro chiamate ✓", "Call screening role ✓")
            else t("Ruolo filtro da dare, altrimenti non filtro nulla", "Screening role needed, otherwise I filter nothing"),
            config.enabled) { on ->
            Store.saveCalls(this, Store.loadCalls(this).copy(enabled = on)); render()
        })
        if (!roleHeld()) head.addView(btn(t("Dai ruolo filtro chiamate", "Grant call screening role"), primary = true) {
            try {
                val rm = getSystemService(RoleManager::class.java)
                if (rm != null && rm.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING))
                    startActivityForResult(rm.createRequestRoleIntent(RoleManager.ROLE_CALL_SCREENING), 41)
                else toast(t("Ruolo non disponibile su questo telefono", "Role unavailable on this phone"))
            } catch (e: Exception) { toast(t("Impostazioni → App predefinite → Filtro chiamate", "Settings → Default apps → Call screening")) }
        })
        if (!contactsGranted()) head.addView(btn(t("Dai rubrica (per riconoscere contatti)", "Grant contacts (to recognise contacts)")) {
            requestPermissions(arrayOf(Manifest.permission.READ_CONTACTS), 42)
        })
        body.addView(head)

        val rules = card()
        rules.addView(title(t("Sconosciuti e privati", "Unknown and private"), 17f))
        rules.addView(actionPicker(t("Numeri sconosciuti (non in rubrica)", "Unknown numbers (not in contacts)"), config.unknownAction) { act ->
            Store.saveCalls(this, Store.loadCalls(this).copy(unknownAction = act)); render()
        })
        rules.addView(actionPicker(t("Numeri privati / anonimi", "Private / anonymous numbers"), config.privateAction) { act ->
            Store.saveCalls(this, Store.loadCalls(this).copy(privateAction = act)); render()
        })
        rules.addView(sub(CallRules.PRIVATE_HONEST))
        body.addView(rules)

        body.addView(numberListCard(
            t("Numeri/contatti filtrati", "Filtered numbers/contacts"),
            t("Questi singoli numeri vengono bloccati.", "These single numbers are blocked."),
            config.filtered, "filtered"))
        body.addView(numberListCard(
            t("Eccezioni: passano sempre", "Exceptions: always pass"),
            t("Anche se sconosciuti.", "Even if unknown."),
            config.allowed, "allowed"))


        // Chiamate app: WhatsApp/Telegram/ecc., solo notifiche chiamata.
        val appCalls = Store.loadAppCalls(this)
        val ac = card()
        ac.addView(title(t("Chiamate app", "App calls"), 17f))
        ac.addView(sub(t(
            "WhatsApp e altre app: scegli l'app e cosa fare con la sua notifica chiamata. Niente messaggi letti: Tap Privacy guarda solo app scelte e notifiche che Android marca come chiamata.",
            "WhatsApp and other apps: choose the app and what to do with its call notification. No messages read: Tap Privacy looks only at chosen apps and notifications Android marks as calls.")))
        ac.addView(sub(AppCallRules.HONEST_LIMIT))
        ac.addView(switchRow(
            t("Filtro chiamate app", "App call filter"),
            if (listenerGranted()) t("Accesso notifiche ✓", "Notification access ✓")
            else t("Da completare: dai accesso notifiche Android", "To finish: grant Android notification access"),
            appCalls.enabled) { on ->
            Store.saveAppCalls(this, Store.loadAppCalls(this).copy(enabled = on)); render()
        })
        ac.addView(sub(
            (if (listenerGranted()) t("Accesso notifiche: dato ✓", "Notification access: granted ✓")
             else t("Accesso notifiche: non dato.", "Notification access: not granted.")) + "\n" +
            t("Guida: tocca «Dai accesso notifiche», attiva Tap Privacy. Se Android blocca con «impostazioni limitate»: Impostazioni → App → Tap Privacy → ⋮ → Consenti impostazioni limitate, poi torna qui. Per spegnere/revocare usa lo stesso pulsante.",
              "Guide: tap “Grant notification access”, enable Tap Privacy. If Android blocks with “restricted settings”: Settings → Apps → Tap Privacy → ⋮ → Allow restricted settings, then come back. Use the same button to turn off/revoke.")))
        ac.addView(btn(
            if (listenerGranted()) t("Gestisci/revoca accesso notifiche", "Manage/revoke notification access")
            else t("Dai accesso notifiche", "Grant notification access"),
            primary = !listenerGranted()) {
                try { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
                catch (e: Exception) { toast(t("Impostazioni → Accesso notifiche", "Settings → Notification access")) }
            })
        ac.addView(sub(t(
            "Contatti ed eccezioni: se «Contatti passano» è acceso, chi è in rubrica passa. Le Eccezioni sopra passano sempre; i Filtrati sopra subiscono l'azione dell'app anche se in rubrica. Emergente passa sempre. Ogni evento va nel Registro.",
            "Contacts and exceptions: if “Contacts pass” is on, people in contacts pass. Exceptions above always pass; Filtered above get the app action even if in contacts. Emergencies always pass. Every event goes to the Log.")))
        if (appCalls.rules.isEmpty()) ac.addView(sub(t(
            "Nessuna app scelta. Aggiungi WhatsApp o un'altra app chiamata.",
            "No app chosen. Add WhatsApp or another calling app.")))
        appCalls.rules.forEach { rule ->
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg(accentSoft, 18, line)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { topMargin = dp(6); bottomMargin = dp(6) }
            }
            val headRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            }
            appIcon(rule.pkg)?.let { icon ->
                headRow.addView(ImageView(this).apply {
                    setImageDrawable(icon); contentDescription = null
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(40)).apply { marginEnd = dp(12) }
                })
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = rule.label.ifEmpty { appLabelOf(rule.pkg) }; textSize = 16f
                setTextColor(ink); typeface = Typeface.DEFAULT_BOLD
            })
            col.addView(TextView(this).apply {
                text = rule.pkg; textSize = 12.5f; setTextColor(muted); maxLines = 2
            })
            headRow.addView(col)
            headRow.addView(btn(t("Togli", "Remove")) {
                val c = Store.loadAppCalls(this)
                Store.saveAppCalls(this, c.copy(rules = c.rules.filter { it.pkg != rule.pkg }))
                render()
            })
            box.addView(headRow)
            box.addView(actionPicker(
                t("Notifica chiamata", "Call notification"), rule.action) { act ->
                val c = Store.loadAppCalls(this)
                Store.saveAppCalls(this, c.copy(rules = c.rules.map {
                    if (it.pkg == rule.pkg) it.copy(action = act) else it
                })); render()
            })
            box.addView(switchRow(
                t("Contatti passano", "Contacts pass"),
                t("Chi è in rubrica non viene silenziato/bloccato, salvo Filtrati sopra.",
                  "People in contacts are not silenced/blocked, except Filtered above."),
                rule.contactsPass) { on ->
                val c = Store.loadAppCalls(this)
                Store.saveAppCalls(this, c.copy(rules = c.rules.map {
                    if (it.pkg == rule.pkg) it.copy(contactsPass = on) else it
                })); render()
            })
            ac.addView(box)
        }
        ac.addView(btn(t("Scegli app chiamata", "Choose calling app"), primary = true) {
            chooseAppSheet(
                t("Scegli app chiamata", "Choose calling app"),
                t("Solo notifiche chiamata di questa app. Niente messaggi.",
                  "Only call notifications from this app. No messages."),
                Store.loadAppCalls(this).rules.map { it.pkg }.toSet()
            ) { choice ->
                val c = Store.loadAppCalls(this)
                if (c.rules.any { it.pkg == choice.pkg }) {
                    toast(t("App già scelta: ", "App already chosen: ") + choice.label)
                } else {
                    Store.saveAppCalls(this, c.copy(
                        enabled = true,
                        rules = AppCallRules.dedupe(c.rules + AppCallRule(
                            pkg = choice.pkg, label = choice.label,
                            action = CallAction.SILENCE, contactsPass = true))))
                    toast(t("App chiamata aggiunta: ", "Calling app added: ") + choice.label)
                }
                render()
            }
        })
        body.addView(ac)

        // Numero privato: servizio esterno + import risultato in Registro
        val priv = card()
        priv.addView(title(t("Numero privato: mostra il numero del servizio", "Private number: show the service number"), 17f))
        priv.addView(sub(t(
            "Nessuna API pubblica del servizio: Tap Privacy non scopre il numero da sola. Loro possono perché la deviazione su occupato/rifiutata manda la chiamata privata al loro centralino, che sulla rete vede il numero reale e lo mostra in app loro/email. Qui importiamo quel risultato nel Registro.",
            "No public service API: Tap Privacy does not reveal the number by itself. They can because busy/rejected forwarding sends the private call to their switchboard, which sees the real number on the network and shows it in their app/email. Here we import that result into the Log.")))
        priv.addView(sub(t(
            "Guida: 1) Registrati tu sul servizio (account tuo) e associa il tuo numero. 2) Attiva dal tastierino la deviazione su occupato con il codice ufficiale che ti danno (tipo **67*numero-servizio#). 3) Quando arriva un privato, rifiuta subito. 4) Il numero arriva in app loro/email e Tap Privacy lo copia nel Registro. Spegnere deviazione: ##002#.",
            "Guide: 1) Register yourself with the service (your account) and link your number. 2) Enable busy forwarding from the dialer with the official code they give you (like **67*service-number#). 3) When a private call arrives, reject it at once. 4) The number arrives in their app/email and Tap Privacy copies it into the Log. Turn forwarding off: ##002#.")))
        priv.addView(sub(t(
            "Costi/privacy/legale: prova gratuita e piani cambiano, controlla prima di pagare; chiamate rifiutate passano dai loro sistemi, leggi privacy/termini; solo tua linea e per difenderti, per molestie anche operatore (override) e forze dell'ordine. Tap Privacy resta locale: niente internet, niente account nostro, nessun dato inviato.",
            "Costs/privacy/legal: free trial and plans change, check before paying; rejected calls pass through their systems, read privacy/terms; only your own line to defend yourself, for harassment also carrier override and law enforcement. Tap Privacy stays local: no internet, no account of ours, no data sent.")))

        val importOn = Store.privateImportEnabled(this)
        val sources = Store.privateImportPackages(this)
        priv.addView(switchRow(
            t("Importa numero da notifica", "Import number from notification"),
            t("Opzionale. Android concede accesso notifiche in blocco: Tap Privacy guarda SOLO le app sorgente scelte qui sotto e scarta tutto il resto senza salvarlo.",
              "Optional. Android grants notification access as a whole: Tap Privacy looks ONLY at the source apps chosen below and discards everything else without saving it."),
            importOn) { on ->
            Store.setPrivateImportEnabled(this, on)
            if (on && sources.isEmpty())
                Store.savePrivateImportPackages(this, setOf(PrivateServiceParser.WHOOMING_PACKAGE))
            render()
        })
        priv.addView(sub(
            (if (listenerGranted()) t("Accesso notifiche: dato ✓", "Notification access: granted ✓")
             else t("Accesso notifiche: non dato. Serve il permesso Android «Accesso notifiche» per Tap Privacy.",
                    "Notification access: not granted. Android “Notification access” permission for Tap Privacy is needed.")) +
            "\n" + t("Sorgenti scelte: ", "Chosen sources: ") +
            (if (sources.isEmpty()) t("nessuna", "none")
             else sources.joinToString(", ") { appLabelOf(it) }) +
            (Store.privateImportLast(this).takeIf { it.isNotEmpty() }
                ?.let { "\n" + t("Ultimo import: ", "Last import: ") + it } ?: "")
        ))
        if (!listenerGranted()) {
            priv.addView(sub(t(
                "Se Android blocca per app installata da file: Impostazioni → App → Tap Privacy → ⋮ → Consenti impostazioni limitate, poi torna qui e dai Accesso notifiche.",
                "If Android blocks a sideloaded app: Settings → Apps → Tap Privacy → ⋮ → Allow restricted settings, then come back and grant Notification access.")))
            priv.addView(btn(t("Dai accesso notifiche", "Grant notification access"), primary = true) { openListenerSettings() })
            priv.addView(btn(t("Info app / impostazioni limitate", "App info / restricted settings")) {
                try { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))) }
                catch (e: Exception) { }
            })
        }
        priv.addView(rowBtns(
            btn(t("Sorgente Whooming", "Whooming source")) {
                Store.savePrivateImportPackages(this, Store.privateImportPackages(this) + PrivateServiceParser.WHOOMING_PACKAGE)
                toast(t("Whooming aggiunta come sorgente", "Whooming added as source")); render()
            },
            btn(t("Scegli app email", "Choose email app")) { chooseImportSource() }
        ))
        sources.forEach { pkg ->
            priv.addView(btn(t("Togli sorgente ", "Remove source ") + appLabelOf(pkg)) {
                Store.savePrivateImportPackages(this, Store.privateImportPackages(this) - pkg); render()
            })
        }
        if (importOn || listenerGranted()) priv.addView(btn(t("Spegni import e revoca accesso", "Turn import off and revoke access")) {
            Store.setPrivateImportEnabled(this, false)
            toast(t("Import spento. Ora revoca Accesso notifiche per Tap Privacy.", "Import off. Now revoke Notification access for Tap Privacy."))
            openListenerSettings(); render()
        })

        val paste = EditText(this).apply {
            hint = t("Oppure incolla qui numero/email del servizio…", "Or paste the service number/email here…")
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2; maxLines = 5
        }
        styleInput(paste)
        priv.addView(paste)
        priv.addView(btn(t("Importa incollato nel Registro", "Import pasted into Log"), primary = true) {
            val raw = paste.text.toString()
            val result = PrivateServiceParser.parse(raw)
            if (result == null) {
                toast(t("Nessun numero trovato nel testo incollato", "No number found in pasted text"))
            } else {
                Store.addLog(this, LogEntry(
                    System.currentTimeMillis(), result.number,
                    if (result.masked) "NUMERO MASCHERATO" else "NUMERO SERVIZIO",
                    t("Fonte: incolla manuale", "Source: manual paste") +
                        (if (result.timeText.isNotEmpty()) " · ${result.timeText}" else ""),
                    "", kind = "private-service", preview = "manuale"))
                Store.savePrivateImportLast(this, result.number + t(" · manuale", " · manual"))
                toast(t("Salvato nel Registro: ", "Saved in Log: ") + result.number)
                render()
            }
        })
        priv.addView(btn(t("Apri servizio esterno (scelta tua)", "Open external service (your choice)")) {
            confirm(t("Aprire Whooming?", "Open Whooming?"),
                t("Esci da Tap Privacy e vai sul sito del servizio esterno. Registrazione, costi e privacy sono tra te e loro.",
                  "You leave Tap Privacy and go to the external service site. Registration, costs and privacy are between you and them."),
                t("Apri", "Open")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.whooming.com"))) }
                catch (e: Exception) { toast("www.whooming.com") }
            }
        })
        body.addView(priv)

        val test = card()
        test.addView(title(t("Prova simulata", "Simulated test"), 17f))
        test.addView(sub(t("Stesse regole vere, senza aspettare una chiamata.", "Same real rules, no waiting for a call.")))
        val input = EditText(this).apply {
            hint = t("Numero da provare (vuoto = privato)", "Number to test (empty = private)")
            inputType = InputType.TYPE_CLASS_PHONE; maxLines = 1
        }
        styleInput(input)
        test.addView(input)
        test.addView(btn(t("Prova", "Test"), primary = true) {
            val raw = input.text.toString()
            val isContact = contactsGranted() && raw.isNotBlank() && lookupContactName(raw) != null
            val d = CallRules.decide(Store.loadCalls(this), raw.ifBlank { null }, isContact, contactsGranted())
            val shown = CallRules.normalize(raw).ifEmpty { t("Numero privato", "Private number") }
            Store.addLog(this, LogEntry(System.currentTimeMillis(), shown, d.action.name, d.reason, "", isTest = true))
            toast("$shown → ${d.action.name}: ${d.reason}")
        })
        test.addView(rowBtns(
            btn(t("Prova privato", "Test private")) {
                val d = CallRules.decide(Store.loadCalls(this), null, false, contactsGranted())
                toast(t("Numero privato → ", "Private number → ") + "${d.action.name}: ${d.reason}")
            },
            btn(t("Prova sconosciuto", "Test unknown")) {
                val d = CallRules.decide(Store.loadCalls(this), "+393339998877", false, true)
                toast("+393339998877 → ${d.action.name}: ${d.reason}")
            }
        ))
        body.addView(test)
    }

    private fun numberListCard(titleS: String, desc: String, entries: List<String>, target: String): LinearLayout {
        val c = card()
        c.addView(title(titleS, 17f)); c.addView(sub(desc))
        if (entries.isEmpty()) c.addView(sub(t("Vuota.", "Empty.")))
        entries.forEachIndexed { entryIndex, entry ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(4), 0, dp(4))
            }
            row.addView(TextView(this).apply {
                text = listOf(CallRules.entryName(entry), CallRules.entryNumber(entry))
                    .filter { it.isNotEmpty() }.joinToString(" · ")
                textSize = 15.5f; setTextColor(ink)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(Button(this).apply {
                text = t("Togli", "Remove"); isAllCaps = false; maxLines = 2; textSize = 14f
                setPadding(dp(12), dp(5), dp(12), dp(5))
                if (Build.VERSION.SDK_INT >= 26)
                    setAutoSizeTextTypeUniformWithConfiguration(11, 14, 1, 2)
                setTextColor(ink)
                background = GradientDrawable().apply {
                    cornerRadius = dp(14).toFloat(); setColor(accentSoft); setStroke(dp(1), line)
                }
                minHeight = dp(48)
                pressFeedback(this)
                setOnClickListener {
                    haptic(this)
                    val cfg = Store.loadCalls(this@MainActivity)
                    Store.saveCalls(this@MainActivity, if (target == "filtered")
                        cfg.copy(filtered = cfg.filtered - entry) else cfg.copy(allowed = cfg.allowed - entry))
                    render()
                }
            })
            c.addView(row)
            animateIn(row, entryIndex)
        }
        val input = EditText(this).apply {
            hint = t("Numero singolo…", "Single number…"); inputType = InputType.TYPE_CLASS_PHONE
            maxLines = 1
        }
        styleInput(input)
        c.addView(input)
        c.addView(rowBtns(
            btn(t("Aggiungi numero", "Add number")) {
                val num = input.text.toString().trim()
                if (CallRules.normalize(num).isEmpty()) { toast(t("Numero non valido", "Invalid number")); return@btn }
                addNumber(target, CallRules.makeEntry("", num))
            },
            btn(t("Da rubrica", "From contacts")) {
                pendingContactTarget = target
                try {
                    startActivityForResult(Intent(Intent.ACTION_PICK,
                        ContactsContract.CommonDataKinds.Phone.CONTENT_URI), 43)
                } catch (e: Exception) { toast(t("Rubrica non apribile", "Cannot open contacts")) }
            }
        ))
        return c
    }

    private fun addNumber(target: String, entry: String) {
        val cfg = Store.loadCalls(this)
        val updated = if (target == "filtered") {
            val (f, a) = CallRules.moveTo(cfg.filtered, cfg.allowed, entry)
            cfg.copy(filtered = f, allowed = a)
        } else {
            val (a, f) = CallRules.moveTo(cfg.allowed, cfg.filtered, entry)
            cfg.copy(allowed = a, filtered = f)
        }
        Store.saveCalls(this, updated); render()
    }

    private fun lookupContactName(number: String): String? = try {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { cur ->
            if (cur.moveToFirst()) cur.getString(0) else null
        }
    } catch (e: Exception) { null }

    // ---- Registro / Impostazioni ----
    private fun renderLog() {
        // Registro prima, compatto: ricerca + pagine da 30, mai lista infinita.
        val c = card()
        c.addView(title(t("Registro", "Log")))
        val allEntries = Store.log(this)
        val search = styleInput(EditText(this).apply {
            hint = t("Cerca nel registro…", "Search log…")
            setText(logSearch); setSelection(text.length); maxLines = 1; isSingleLine = true
            imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        })
        c.addView(search)
        val count = sub("")
        c.addView(count)
        val results = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        c.addView(results)
        var logAnimated = false
        fun refreshLog() {
            val animateRows = !logAnimated; logAnimated = true
            results.removeAllViews()
            val entries = RegisterPolicy.filter(allEntries, logSearch)
            val visible = RegisterPolicy.visibleCount(entries.size, logVisiblePages)
            count.text = t(
                "${entries.size} voci · mostro $visible",
                "${entries.size} entries · showing $visible")
            if (entries.isEmpty()) results.addView(sub(
                if (allEntries.isEmpty()) t("Ancora niente.", "Nothing yet.")
                else t("Nessuna voce trovata.", "No log entries found.")))
            val fmt = SimpleDateFormat("d MMM HH:mm", Locale.forLanguageTag(lang))
            entries.take(visible).forEachIndexed { index, e ->
                val kind = when (e.kind) {
                    "privacy" -> "Tap Privacy"
                    "private-service" -> t("Numero privato servizio", "Private number service")
                    "app-call" -> t("Chiamata app", "App call")
                    else -> t("Chiamata", "Call")
                }
                val row = TextView(this).apply {
                    text = "${fmt.format(Date(e.time))} · $kind · ${e.number}" +
                        (if (e.contactName.isNotEmpty()) " (${e.contactName})" else "") +
                        (if (e.isTest) t(" · prova", " · test") else "") +
                        "\n${e.action} — ${e.reason}"
                    textSize = 14f; setTextColor(ink)
                    background = roundedBg(accentSoft, 14, line)
                    setPadding(dp(11), dp(8), dp(11), dp(8))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = dp(4); bottomMargin = dp(4) }
                    isClickable = true; isFocusable = true; pressFeedback(this)
                    setOnClickListener {
                        haptic(this)
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText(t("Voce registro", "Log entry"), text.toString()))
                        toast(t("Voce copiata ✓", "Entry copied ✓"))
                    }
                }
                results.addView(row)
                if (animateRows) animateIn(row, index)
            }
            if (RegisterPolicy.hasMore(entries.size, logVisiblePages))
                results.addView(btn(t("Mostra altre", "Show more")) {
                    logVisiblePages++; refreshLog()
                })
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                logSearch = s?.toString().orEmpty(); logVisiblePages = 1
                logSearchRunnable?.let { handler.removeCallbacks(it) }
                val runnable = Runnable { refreshLog() }
                logSearchRunnable = runnable
                handler.postDelayed(runnable, RegisterPolicy.SEARCH_DEBOUNCE_MS)
            }
            override fun afterTextChanged(s: Editable?) {}
        })
        search.setOnFocusChangeListener { v, hasFocus ->
            if (hasFocus) v.postDelayed({
                val rect = android.graphics.Rect(); v.getDrawingRect(rect)
                content.offsetDescendantRectToMyCoords(v, rect)
                content.smoothScrollTo(0, maxOf(0, rect.top - dp(90)))
            }, 220)
        }
        refreshLog()
        if (allEntries.isNotEmpty()) c.addView(btn(t("Svuota registro", "Clear log")) {
            confirm(t("Svuotare?", "Clear?"), t("Il registro viene cancellato.", "The log will be deleted."),
                t("Svuota", "Clear")) {
                Store.clearLog(this); logSearch = ""; logVisiblePages = 1; render()
            }
        })
        body.addView(c)

    }


    private fun currentBackupSnapshot(): PrivacySystemSnapshot {
        val config = Store.loadPrivacy(this)
        val existing = Store.privacySystemSnapshot(this)
        return (existing ?: PrivacySystemSnapshot(
            createdAt = System.currentTimeMillis(), complete = false,
            global = Store.privacySystemState(this))).copy(
            backend = config.backend, delaySec = config.delaySec,
            globalCamera = config.globalCamera,
            globalMicrophone = config.globalMicrophone,
            globalLocation = config.globalLocation,
            rules = config.rules, exceptions = config.exceptions)
    }
    private fun exportBackup() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.ITALIAN).format(Date())
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/json"
            putExtra(Intent.EXTRA_TITLE, "TapPrivacy-backup-$stamp.json")
        }
        try { startActivityForResult(intent, 51) }
        catch (e: Exception) { toast(t("Esportazione non apribile", "Export cannot be opened")) }
    }
    private fun importBackup() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/json", "text/plain"))
        }
        try { startActivityForResult(intent, 52) }
        catch (e: Exception) { toast(t("Importazione non apribile", "Import cannot be opened")) }
    }
    private fun readBackup(uri: Uri): PrivacySystemSnapshot {
        val input = contentResolver.openInputStream(uri)
            ?: throw IllegalArgumentException(t("File non leggibile", "File unreadable"))
        input.use { stream ->
            val out = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = stream.read(buffer)
                if (read < 0) break
                total += read
                if (total > PrivacySnapshotCodec.MAX_BYTES)
                    throw IllegalArgumentException(t("Backup troppo grande", "Backup too large"))
                out.write(buffer, 0, read)
            }
            return PrivacySnapshotCodec.decode(out.toString(Charsets.UTF_8.name()))
        }
    }
    private fun applyImportedBackup(snapshot: PrivacySystemSnapshot) {
        if (!Store.savePrivacySystemSnapshot(this, snapshot))
            throw IllegalStateException(t("Snapshot non salvato", "Snapshot not saved"))
        val config = Store.loadPrivacy(this)
        Store.savePrivacy(this, config.copy(
            enabled = false, automationExplicitlyOff = true,
            backend = snapshot.backend, delaySec = snapshot.delaySec,
            confirmed = true, rules = snapshot.rules,
            globalCamera = snapshot.globalCamera,
            globalMicrophone = snapshot.globalMicrophone,
            globalLocation = snapshot.globalLocation,
            globalConfirmed = true, exceptions = snapshot.exceptions))
        expandedChosen.clear(); invalidateAppCatalog()
        PrivacySwitchService.sync(this)
    }


    private fun openEmail(subject: String, bodyText: String) {
        try {
            val intent = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + SupportLinks.EMAIL)).apply {
                putExtra(Intent.EXTRA_SUBJECT, subject)
                putExtra(Intent.EXTRA_TEXT, bodyText)
            }
            startActivity(intent)
        } catch (e: Exception) {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("Tap Privacy supporto", SupportLinks.EMAIL + "\n" + subject + "\n" + bodyText))
            toast(t("Nessuna app email: indirizzo e testo copiati", "No email app: address and text copied"))
        }
    }
    private fun bugReportSheet() {
        var includeDiagnosis = false
        lateinit var dialogRef: Dialog
        showSheet(t("Segnala un bug", "Report a bug"),
            t("Si apre la tua app email verso " + SupportLinks.EMAIL + ". La diagnosi parte solo se accendi tu lo switch: controlla il testo prima di inviare.",
              "Your email app opens to " + SupportLinks.EMAIL + ". The diagnosis is included only if you turn the switch on: check the text before sending."),
            buildContent = { box, dialog ->
                dialogRef = dialog
                box.addView(switchRow(t("Allega diagnosi sensori", "Attach sensor diagnosis"),
                    t("Stato sensori, Shizuku/root, accesso utilizzo", "Sensor state, Shizuku/root, usage access"),
                    false) { includeDiagnosis = it })
            },
            actions = listOf(
                SheetAction(t("Apri email bug report", "Open bug report email"), primary = true) {
                    haptic(root, strong = true); dialogRef.dismiss()
                    if (includeDiagnosis) {
                        work(t("Preparo diagnosi…", "Preparing diagnosis…")) {
                            val diagnosis = PrivacyEngine.diagnosis(this)
                            handler.post {
                                openEmail("Tap Privacy bug report " + BuildInfo.VERSION_LABEL,
                                    SupportLinks.bugBody(BuildInfo.VERSION_LABEL, diagnosis))
                            }
                            t("Email bug report pronta", "Bug report email ready")
                        }
                    } else {
                        openEmail("Tap Privacy bug report " + BuildInfo.VERSION_LABEL,
                            SupportLinks.bugBody(BuildInfo.VERSION_LABEL, null))
                    }
                },
                SheetAction(t("Annulla", "Cancel")) { dialogRef.dismiss() }
            ))
    }

    private fun applyIconMode(mode: String) {
        val normalized = IconPolicy.normalize(mode)
        Store.setIconMode(this, normalized)
        try {
            val pm = packageManager
            listOf(IconPolicy.STATIC, IconPolicy.DYNAMIC).forEach { m ->
                pm.setComponentEnabledSetting(
                    android.content.ComponentName(this, packageName + IconPolicy.aliasFor(m)),
                    if (m == normalized) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                    else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP)
            }
            toast(t("Icona aggiornata: il launcher può metterci qualche secondo",
                    "Icon updated: the launcher may take a few seconds"))
        } catch (e: Exception) {
            toast(t("Icona non cambiata: ", "Icon not changed: ") + (e.message ?: ""))
        }
        render()
    }


    // ---- Aggiornamenti beta interni (come Krylo); stable senza internet ----
    private fun handleUpdateIntent(intent: Intent?) {
        if (intent?.getBooleanExtra("openUpdate", false) != true) return
        intent.removeExtra("openUpdate")
        val pending = Store.pendingUpdate(this) ?: return
        handler.postDelayed({ if (activityResumed) showUpdateSheet(pending) }, 500L)
    }
    private fun maybeAutoCheckUpdate() {
        if (autoUpdateCheckedThisRun || updateChecking) return
        if (!UpdatePolicy.enabled(BuildInfo.STABLE_CHANNEL)) return
        if (!UpdatePolicy.autoCheckDue(Store.updateAuto(this),
                Store.lastUpdateCheck(this), System.currentTimeMillis())) return
        autoUpdateCheckedThisRun = true
        checkUpdate(manual = false)
    }
    private fun checkUpdate(manual: Boolean) {
        if (updateChecking) return
        if (!UpdatePolicy.enabled(BuildInfo.STABLE_CHANNEL)) return
        updateChecking = true
        if (manual) {
            updateStatus = t("Controllo aggiornamenti…", "Checking for updates…")
            if (tab == "more") render()
        }
        thread {
            val result = try { UpdateChecker.check(this) to null }
                catch (e: Throwable) { null to e }
            handler.post {
                updateChecking = false
                val found = result.first; val error = result.second
                when {
                    error != null -> {
                        updateStatus = t("Controllo aggiornamenti non riuscito. Controlla la connessione e riprova.",
                            "Update check failed. Check your connection and try again.")
                        if (manual) toast(updateStatus)
                    }
                    found != null -> {
                        updateStatus = t("Aggiornamento disponibile: ", "Update available: ") +
                            found.versionName + " vc" + found.versionCode
                        UpdateChecker.notifyAvailable(this, found,
                            t("Aggiornamento Tap Privacy", "Tap Privacy update"),
                            updateStatus)
                        if (manual) showUpdateSheet(found)
                    }
                    else -> {
                        updateStatus = t("Sei aggiornato: ", "You are up to date: ") +
                            BuildInfo.VERSION_LABEL
                        if (manual) toast(updateStatus)
                    }
                }
                if (tab == "more") render()
            }
        }
    }
    private fun showUpdateSheet(info: UpdateInfo) {
        lateinit var dialogRef: Dialog
        showSheet(
            t("Aggiornamento disponibile", "Update available"),
            t("Nuova beta ", "New beta ") + info.versionName + " vc" + info.versionCode +
                t(" (hai ", " (you have ") + BuildInfo.VERSION_LABEL + ").\n" +
                t("Scarico da GitHub Orkxrate/TapPrivacy, verifico dimensione, SHA-256, package e versione, poi scegli tu l'installer.",
                  "I download from GitHub Orkxrate/TapPrivacy, verify size, SHA-256, package and version, then you choose the installer."),
            buildContent = { _, dialog -> dialogRef = dialog },
            actions = listOf(
                SheetAction(t("Scarica e installa", "Download and install"), primary = true) {
                    dialogRef.dismiss(); downloadUpdate(info)
                },
                SheetAction(t("Più tardi", "Later")) { dialogRef.dismiss() }
            ))
    }
    private fun downloadUpdate(info: UpdateInfo) {
        if (busy) { toast(t("Aspetta, sto lavorando…", "Wait, working…")); return }
        busy = true
        updateStatus = t("Download aggiornamento…", "Downloading update…")
        if (tab == "more") render()
        thread {
            val result = try {
                UpdateChecker.downloadAndVerify(this, info) { pct ->
                    handler.post {
                        updateStatus = t("Download aggiornamento… ", "Downloading update… ") + pct + "%"
                        if (tab == "more") render()
                    }
                } to null
            } catch (e: Throwable) { null to e }
            handler.post {
                busy = false
                val apk = result.first; val error = result.second
                if (apk == null) {
                    updateStatus = t("Download bloccato: ", "Download blocked: ") +
                        (error?.message ?: "")
                    toast(updateStatus)
                } else {
                    updateStatus = t("Aggiornamento scaricato e verificato: scegli l'installer",
                        "Update downloaded and verified: choose the installer")
                    toast(updateStatus)
                    try { startActivity(UpdateChecker.installIntent(this, apk)) }
                    catch (e: Throwable) {
                        toast(t("Nessun installer disponibile", "No installer available"))
                    }
                }
                if (tab == "more") render()
            }
        }
    }
    private fun updateCard(): LinearLayout {
        val card = card()
        card.addView(title(t("Aggiornamenti", "Updates"), 17f))
        if (!UpdatePolicy.enabled(BuildInfo.STABLE_CHANNEL)) {
            card.addView(sub(t(
                "Versione stable senza permesso internet: aggiornamenti da store o pagina GitHub ufficiale.",
                "Stable version with no internet permission: updates from the store or the official GitHub page.")))
            card.addView(btn(t("Apri GitHub", "Open GitHub")) {
                try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(UpdatePolicy.RELEASES_PAGE))) }
                catch (e: Exception) { toast(t("Nessuna app per aprire il link", "No app to open the link")) }
            })
            return card
        }
        card.addView(sub(t(
            "Beta: internet solo per controllare e scaricare aggiornamenti GitHub Orkxrate/TapPrivacy. Niente tracciamento. La stable non ha internet.",
            "Beta: internet only to check and download GitHub Orkxrate/TapPrivacy updates. No tracking. Stable has no internet.")))
        card.addView(switchRow(t("Controllo automatico aggiornamenti", "Automatic update check"),
            t("Al massimo una volta al giorno, con notifica se c'è una beta nuova.",
              "At most once a day, with a notification if a new beta exists."),
            Store.updateAuto(this)) { on -> Store.setUpdateAuto(this, on) })
        val pending = Store.pendingUpdate(this)
        if (pending != null) {
            card.addView(sub(t("Aggiornamento disponibile: ", "Update available: ") +
                pending.versionName + " vc" + pending.versionCode))
            card.addView(btn(t("Scarica e installa", "Download and install"), primary = true) {
                showUpdateSheet(pending)
            })
        }
        card.addView(btn(t("Controlla aggiornamenti ora", "Check for updates now"),
            primary = pending == null) { checkUpdate(manual = true) })
        if (updateStatus.isNotEmpty()) card.addView(sub(updateStatus))
        return card
    }

    private fun renderMore() {
        val config = Store.loadPrivacy(this)
        val snapshot = Store.privacySystemSnapshot(this)

        val restore = card()
        restore.addView(title(t("Ripristino e backup", "Restore and backup")))
        restore.addView(sub(snapshot?.summary(lang) ?: t(
            "Nessuna copia di sicurezza ancora: nasce da sola prima della prima modifica, oppure creala ora.",
            "No safety copy yet: it is created before the first change, or create it now.")))
        restore.addView(sub(t(
            "App scelte salvate: ${config.rules.size} · Eccezioni: ${config.exceptions.size}. Il backup contiene snapshot e regole; importandolo l'automatizzazione resta spenta finché non la riaccendi tu.",
            "Chosen apps saved: ${config.rules.size} · Exceptions: ${config.exceptions.size}. Backup contains snapshot and rules; after import automation stays off until you turn it on.")))
        restore.addView(btn(t("Ripristina tutto come prima", "Restore everything"), primary = true) {
            confirm(t("Ripristina tutto?", "Restore everything?"),
                t("Automatizzazione spenta, poi rimetto i sensori globali e gli eventuali consensi salvati nella copia e verifico dal sistema.",
                  "Automation off, then I restore the global sensors and any consents saved in the copy, and verify from the system."),
                t("Ripristina", "Restore")) {
                work(t("Ripristino in corso…", "Restoring…")) {
                    val out = PrivacyEngine.restoreAll(this)
                    PrivacySwitchService.sync(this); out.simpleText()
                }
            }
        })
        restore.addView(btn(t("Nuova copia di sicurezza ora", "New safety copy now")) {
            if (snapshot == null) {
                work(t("Creo copia…", "Creating copy…")) { PrivacyEngine.captureSnapshotNow(this) }
            } else {
                confirm(t("Sostituire la copia di sicurezza?", "Replace the safety copy?"),
                    t("La copia attuale viene sostituita dai sensori come sono ora. La copia originale come-prima andrà persa.",
                      "The current copy is replaced by the sensors as they are now. The original as-before copy will be lost."),
                    t("Sostituisci copia", "Replace copy")) {
                    work(t("Creo copia…", "Creating copy…")) { PrivacyEngine.captureSnapshotNow(this) }
                }
            }
        })
        restore.addView(rowBtns(
            btn(t("Esporta backup", "Export backup")) { exportBackup() },
            btn(t("Importa backup", "Import backup")) { importBackup() }
        ))
        restore.addView(btn(t("Reset regole app scelte", "Reset chosen-app rules")) {
            confirm(t("Reset regole?", "Reset rules?"),
                t("Cancello app scelte ed eccezioni e rimetto Telefono solo microfono. Snapshot e sensori non vengono toccati.",
                  "I delete chosen apps and exceptions and restore Phone microphone-only. Snapshot and sensors are untouched."),
                t("Reset regole", "Reset rules")) {
                val c = Store.loadPrivacy(this)
                Store.savePrivacy(this, c.copy(
                    rules = emptyList(), exceptions = emptyList(), phoneAutomation = true))
                expandedChosen.clear(); invalidateAppCatalog()
                PrivacySwitchService.sync(this); render()
                toast(t("Regole resettate ✓ Snapshot intatto", "Rules reset ✓ Snapshot untouched"))
            }
        })
        val restoreResult = Store.privacyRestoreResult(this)
        if (restoreResult.isNotEmpty()) restore.addView(sub(restoreResult))
        body.addView(restore)

        val diag = card()
        diag.addView(title(t("Diagnosi", "Diagnosis"), 17f))
        diag.addView(sub(t(
            "Stato vero sensori, Shizuku/root e accesso utilizzo.",
            "Real sensor, Shizuku/root and usage-access state.")))
        diag.addView(rowBtns(
            btn(t("Copia diagnosi sensori", "Copy sensor diagnosis"), primary = true) {
                work(t("Preparo diagnosi…", "Preparing diagnosis…")) {
                    val text = PrivacyEngine.diagnosis(this)
                    handler.post {
                        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        cm.setPrimaryClip(ClipData.newPlainText("Tap Privacy diagnosi", text))
                    }
                    t("Diagnosi copiata: incollala a Rino", "Diagnosis copied: paste it to Rino")
                }
            }
        ))
        body.addView(diag)

        body.addView(updateCard())

        val support = card()
        support.addView(title(t("Supporto", "Support"), 17f))
        support.addView(sub(
            if (BuildInfo.STABLE_CHANNEL)
                t("Bug report e supporto via email esterna; donate Revolut come Krylo. Stable senza internet.",
                  "Bug reports and support by external email; Revolut donate like Krylo. Stable has no internet.")
            else
                t("Bug report e supporto via email esterna; donate Revolut come Krylo. In beta internet serve solo agli aggiornamenti GitHub qui sopra.",
                  "Bug reports and support by external email; Revolut donate like Krylo. In beta, internet is only for the GitHub updates above.")))
        support.addView(btn(t("Segnala un bug", "Report a bug"), primary = true) { bugReportSheet() })
        support.addView(rowBtns(
            btn(t("Supporto email", "Email support")) {
                openEmail(t("Tap Privacy: supporto", "Tap Privacy: support"),
                    t("Ciao, ho bisogno di aiuto con Tap Privacy " + BuildInfo.VERSION_LABEL + ":\n\n",
                      "Hi, I need help with Tap Privacy " + BuildInfo.VERSION_LABEL + ":\n\n"))
            },
            btn(t("Donate Revolut", "Donate Revolut")) {
                confirm(t("Apri Revolut?", "Open Revolut?"),
                    t("Esci da Tap Privacy e vai alla pagina donate Revolut di Krylo. Donazione libera, nessuna funzione sbloccata.",
                      "You leave Tap Privacy and go to the Krylo Revolut donate page. Free donation, no feature unlocked."),
                    t("Apri", "Open")) {
                    try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(SupportLinks.DONATE_URL))) }
                    catch (e: Exception) { toast(t("Nessuna app per aprire il link", "No app to open the link")) }
                }
            }
        ))
        support.addView(sub(SupportLinks.EMAIL))
        body.addView(support)

        val c = card()
        c.addView(title(t("Impostazioni", "Settings"), 17f))
        c.addView(switchRow(t("Avvisi chiamate filtrate", "Filtered-call alerts"), "",
            Store.notifyBlocked(this)) { on ->
            Store.setNotifyBlocked(this, on)
            if (on && Build.VERSION.SDK_INT >= 33)
                requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 44)
        })
        c.addView(switchRow(
            t("Nascondi notifica attiva", "Hide active notification"),
            t("Servizio resta attivo. Android può mostrarla minimizzata nelle notifiche silenziose.",
              "Service stays active. Android may show it minimized in silent notifications."),
            Store.hideForegroundNotification(this)) { on ->
            Store.setHideForegroundNotification(this, on)
            PrivacySwitchService.sync(this)
        })
        c.addView(sub(t("Tema", "Theme")))
        val currentTheme = Store.theme(this)
        c.addView(rowBtns(
            btn(t("Sistema", "System"), primary = currentTheme == "system") {
                Store.setTheme(this, "system"); refreshTheme(); render()
            },
            btn(t("Chiaro", "Light"), primary = currentTheme == "light") {
                Store.setTheme(this, "light"); refreshTheme(); render()
            },
            btn(t("Scuro", "Dark"), primary = currentTheme == "dark") {
                Store.setTheme(this, "dark"); refreshTheme(); render()
            }
        ))
        c.addView(sub(t("Icona", "Icon")))
        val currentIcon = IconPolicy.normalize(Store.iconMode(this))
        c.addView(rowBtns(
            btn(t("Statica", "Static"), primary = currentIcon == IconPolicy.STATIC) {
                applyIconMode(IconPolicy.STATIC)
            },
            btn(t("Dinamica Monet", "Dynamic Monet"), primary = currentIcon == IconPolicy.DYNAMIC) {
                applyIconMode(IconPolicy.DYNAMIC)
            }
        ))
        c.addView(sub(t(
            "Statica: tre sensori sempre uguali. Dinamica Monet: segue i colori del tema; richiede Icone a tema attive nel launcher, altrimenti resta la versione chiara.",
            "Static: three sensors, always the same. Dynamic Monet: follows theme colours; it needs Themed icons enabled in the launcher, otherwise the light version stays.")))
        c.addView(sub(t("Lingua", "Language")))
        val storedLanguage = Store.language(this)
        c.addView(btn(t("Lingua sistema", "System language"),
            primary = I18n.normalize(storedLanguage) !in I18n.SUPPORTED) {
            Store.setLanguage(this, I18n.AUTO); refreshLanguage(); render()
        })
        c.addView(sub(t(
            "Sistema: segue la lingua del telefono; se non supportata passa a inglese. Oppure scegli tu qui sotto.",
            "System: follows the phone language; if unsupported it falls back to English. Or choose below.")))
        val langNames = listOf("it" to "Italiano", "en" to "English", "es" to "Español",
            "fr" to "Français", "de" to "Deutsch", "pt" to "Português")
        langNames.chunked(3).forEach { chunk ->
            c.addView(rowBtns(*chunk.map { (code, name) ->
                btn(name, primary = I18n.normalize(storedLanguage) == code) {
                    Store.setLanguage(this, code); refreshLanguage(); render()
                }
            }.toTypedArray()))
        }
        c.addView(btn(t("Info app / impostazioni limitate", "App info / restricted settings")) {
            try {
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")))
            } catch (e: Exception) { }
        })
        c.addView(sub(t(
            "Se Android blocca rubrica o ruolo per app installata da file: Impostazioni → App → Tap Privacy → ⋮ → Consenti impostazioni limitate, poi torna qui.",
            "If Android blocks contacts or role for a sideloaded app: Settings → Apps → Tap Privacy → ⋮ → Allow restricted settings, then come back.")))
        c.addView(sub("Tap Privacy " + BuildInfo.VERSION_LABEL +
            if (BuildInfo.STABLE_CHANNEL) t(
                " · solo root/Shizuku, niente internet/account/cloud.",
                " · root/Shizuku only, no internet/account/cloud.")
            else t(
                " · solo root/Shizuku. Beta: internet solo aggiornamenti GitHub, niente account/cloud.",
                " · root/Shizuku only. Beta: internet only for GitHub updates, no account/cloud.")))
        body.addView(c)
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            when (requestCode) {
                43 -> {
                    try {
                        contentResolver.query(uri, arrayOf(
                            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                            ContactsContract.CommonDataKinds.Phone.NUMBER), null, null, null)?.use { cur ->
                            if (cur.moveToFirst()) {
                                val name = cur.getString(0) ?: ""; val num = cur.getString(1) ?: ""
                                if (CallRules.normalize(num).isNotEmpty())
                                    addNumber(pendingContactTarget, CallRules.makeEntry(name, num))
                                else toast(t("Contatto senza numero valido", "Contact without a valid number"))
                            }
                        }
                    } catch (e: Exception) { toast(t("Contatto non leggibile", "Contact unreadable")) }
                }
                51 -> {
                    val text = PrivacySnapshotCodec.encode(currentBackupSnapshot())
                    thread {
                        val out = try {
                            val stream = contentResolver.openOutputStream(uri, "wt")
                                ?: throw IllegalStateException(t("File non scrivibile", "File not writable"))
                            stream.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                            t("Backup esportato ✓ Snapshot e regole app scelte",
                              "Backup exported ✓ Snapshot and chosen-app rules")
                        } catch (e: Throwable) {
                            t("Export non riuscito: ", "Export failed: ") + (e.message ?: "")
                        }
                        handler.post { haptic(root, strong = true); toast(out) }
                    }
                }
                52 -> {
                    thread {
                        val parsed = try { readBackup(uri) to null }
                            catch (e: Throwable) { null to (e.message ?: t("Backup non valido", "Invalid backup")) }
                        handler.post {
                            val snapshot = parsed.first
                            if (snapshot == null) {
                                toast(t("Import non riuscito: ", "Import failed: ") + parsed.second)
                            } else {
                                confirm(t("Importare backup?", "Import backup?"),
                                    snapshot.summary(lang) + "\n" + t(
                                        "Regole app scelte: ${snapshot.rules.size} · Eccezioni: ${snapshot.exceptions.size}. Sostituisco snapshot e regole attuali; automatizzazione resta spenta.",
                                        "Chosen-app rules: ${snapshot.rules.size} · Exceptions: ${snapshot.exceptions.size}. I replace current snapshot and rules; automation stays off."),
                                    t("Importa", "Import")) {
                                    try {
                                        applyImportedBackup(snapshot)
                                        toast(t("Backup importato ✓ Automatizzazione spenta",
                                            "Backup imported ✓ Automation off"))
                                    } catch (e: Throwable) {
                                        toast(t("Import non riuscito: ", "Import failed: ") + (e.message ?: ""))
                                    }
                                    render()
                                }
                            }
                        }
                    }
                }
            }
        }
        if (requestCode != 52) render()
    }
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults); render()
    }
}
