package it.privacy.app
fun check(cond: Boolean, msg: String) { if (!cond) throw AssertionError(msg) }
fun main() {
    var n = 0
    fun eq(a: Any?, b: Any?, msg: String) { check(a == b, "$msg: $a != $b"); n++ }
    // chiamate semplici
    eq(CallRules.normalize("333 123 4567"), "+393331234567", "nazionale")
    eq(CallRules.normalize("0039 3331234567"), "+393331234567", "0039")
    eq(CallRules.normalize("private"), "", "privato")
    eq(CallRules.normalize(null), "", "null privato")
    val cfg = CallConfig(filtered = listOf("Mario|+393331111111"), allowed = listOf("+393332222222"))
    eq(CallRules.decide(cfg, "112", false, true).action, CallAction.PASS, "emergenza")
    eq(CallRules.decide(cfg, "+393331111111", true, true).action, CallAction.BLOCK, "singolo filtrato vince contatto")
    eq(CallRules.decide(cfg, "3332222222", false, true).action, CallAction.PASS, "eccezione")
    eq(CallRules.decide(cfg, null, false, true).action, CallAction.BLOCK, "privato blocca")
    eq(CallRules.decide(cfg.copy(privateAction = CallAction.SILENCE), "anonymous", false, true).action, CallAction.SILENCE, "privato silenzia")
    eq(CallRules.decide(cfg, "+393339998877", false, true).action, CallAction.SILENCE, "sconosciuto")
    eq(CallRules.decide(cfg, "+393339998877", true, true).action, CallAction.PASS, "contatto")
    eq(CallRules.decide(cfg, "+393339998877", false, false).action, CallAction.PASS, "rubrica ignota non filtra")
    eq(CallRules.decide(cfg.copy(enabled = false), null, false, true).action, CallAction.PASS, "spento")
    check(CallRules.PRIVATE_HONEST.contains("non rivelano"), "onestà privato"); n++
    val (f, a) = CallRules.moveTo(cfg.filtered, cfg.allowed, "+393332222222")
    check(f.any { CallRules.normalize(CallRules.entryNumber(it)) == "+393332222222" } && a.isEmpty(), "move liste"); n++
    // privacy setup/toggle/snapshot base
    eq(PrivacySetup.state(PrivBackend.AUTO, true, true, true, false, null), PrivacySetupState.READY_SHIZUKU, "shizuku pronto")
    eq(PrivacySetup.state(PrivBackend.AUTO, true, false, false, false, null), PrivacySetupState.SHIZUKU_NOT_RUNNING, "shizuku fermo")
    eq(PrivacySetup.state(PrivBackend.ROOT, false, false, false, true, null), PrivacySetupState.ROOT_NOT_VERIFIED, "root da verificare")
    eq(PrivacySetup.state(PrivBackend.ROOT, false, false, false, true, true), PrivacySetupState.READY_ROOT, "root pronto")
    check(PrivacyRules.isCommandable("com.example.app"), "pkg ok"); n++
    check(!PrivacyRules.isCommandable("it.privacy.app"), "noi protetti"); n++
    check(PrivacyRules.commandFor("com.example.app", PrivPerm.CAMERA, false) != null, "cmd whitelist"); n++
    check(PrivacyRules.commandFor("it.privacy.app", PrivPerm.CAMERA, false) == null, "cmd protetto null"); n++
    // parser servizio numero privato
    eq(PrivateServiceParser.parse("Whooming: chiamata anonima da +39 333 123 4567 il 29/12/2026 alle 17:40")?.number,
        "+393331234567", "parser whooming")
    eq(PrivateServiceParser.parse("Whooming: chiamata anonima da +39 333 123 4567 il 29/12/2026 alle 17:40")?.timeText,
        "29/12/2026 alle 17:40", "parser orario")
    eq(PrivateServiceParser.parse("Numero chiamante: 3331234567")?.number, "+393331234567", "parser nazionale")
    eq(PrivateServiceParser.parse("Deviazione su occupato **67*0694802015# attiva")?.number, null, "parser esclude servizio")
    eq(PrivateServiceParser.parse("Chiamata anonima: +39333123XXXX")?.masked, true, "parser mascherato")
    eq(PrivateServiceParser.parse("Riunione domani alle 10:30, porta 12")?.number, null, "parser niente falsi")
    check(PrivateServiceParser.looksLikeServiceResult("Whooming numero privato", false), "looks whooming"); n++
    check(!PrivateServiceParser.looksLikeServiceResult("La tua spedizione arriva domani", false), "looks altra posta no"); n++
    check(PrivateServiceParser.looksLikeServiceResult("qualsiasi", true), "looks app whooming"); n++
    eq(BuildInfo.CHANNEL_MARKER, "privacy-channel:beta", "marker")
    eq(BuildInfo.VERSION_LABEL, "0.7.1-beta vc33", "label vc33 beta")
    check(!ThemeChromePolicy.resolveDark("light", true), "tema chiaro vince sistema scuro"); n++
    check(ThemeChromePolicy.resolveDark("dark", false), "tema scuro vince sistema chiaro"); n++
    check(ThemeChromePolicy.resolveDark("system", true), "tema sistema segue notte"); n++
    check(!ThemeChromePolicy.resolveDark("system", false), "tema sistema segue giorno"); n++
    check(ThemeChromePolicy.darkIconsOn(0xFFF7FAF8.toInt()), "icone scure su bg chiaro Monet"); n++
    check(!ThemeChromePolicy.darkIconsOn(0xFF121615.toInt()), "icone chiare su bg scuro Monet"); n++
    check(ThemeChromePolicy.darkIconsOn(0xFFFFFFFF.toInt()), "icone scure su surface chiara sheet"); n++
    check(!ThemeChromePolicy.darkIconsOn(0xFF222826.toInt()), "icone chiare su surface scura sheet"); n++
    check(ThemeChromePolicy.lightBars(false) && !ThemeChromePolicy.lightBars(true), "light bars solo tema chiaro"); n++
    check(!ChosenAppsPolicy.START_EXPANDED && ChosenAppsPolicy.MAX_VISIBLE == 40, "app scelte compatte richiuse"); n++
    eq(PrivacyRules.filterChosenRules(listOf(
        PrivacyRule("com.example.maps", "Maps", location = true),
        PrivacyRule("com.example.cam", "Foto", camera = true)), "maps").map { it.pkg },
        listOf("com.example.maps"), "cerca app scelte nome")
    eq(PrivacyRules.filterChosenRules(listOf(
        PrivacyRule("com.example.maps", "Maps", location = true)), "posizione").size,
        1, "cerca app scelte sensore")
    check(UiSheetPolicy.CUSTOM_BOTTOM_SHEET, "dialoghi bottom sheet custom"); n++
    check(UiLayoutPolicy.BUTTON_MIN_HEIGHT_DP >= 48 && UiLayoutPolicy.ROW_BUTTON_MIN_HEIGHT_DP >= 52, "tasti interi non tagliati touch sicuro"); n++
    check(UiLayoutPolicy.HOME_ESSENTIAL_ONLY && UiLayoutPolicy.RESTORE_DIAGNOSIS_ONLY_IN_MORE, "Home essenziale ripristino solo Altro"); n++
    eq(UiSheetPolicy.CORNER_RADIUS_DP, 28, "sheet rounded")
    eq(UiSheetPolicy.ACTION_MIN_HEIGHT_DP, 54, "tasti sheet testo intero vc22")
    eq(MotionPolicy.durationMs(220, 1f), 220L, "motion normale")
    eq(MotionPolicy.durationMs(220, 0f), 0L, "riduci movimento durata")
    eq(MotionPolicy.translationDp(18, 0f), 0, "riduci movimento spostamento")
    eq(MotionPolicy.staggerMs(3, 1f), 84L, "stagger liste")
    eq(MotionPolicy.staggerMs(99, 1f), 140L, "stagger limitato")
    check(MotionPolicy.hapticAllowed(true) && !MotionPolicy.hapticAllowed(false), "haptic sistema"); n++
    check(!SensorSwitchPolicy.requiresConfirmation(fullRestore = false), "switch sensore diretto senza conferma"); n++
    check(SensorSwitchPolicy.requiresConfirmation(fullRestore = true), "conferma solo ripristino completo"); n++
    check(!SensorSwitchPolicy.showCancelDialog(error = false, fullRestore = false), "niente annulla switch riuscito"); n++
    check(SensorSwitchPolicy.showCancelDialog(error = true, fullRestore = false), "annulla su errore switch"); n++
    check(SensorSwitchPolicy.showCancelDialog(error = false, fullRestore = true), "annulla ripristino completo"); n++
    check(!SensorSwitchPolicy.targetOpen(selected = true), "switch selezionato spegne sensore"); n++
    check(SensorSwitchPolicy.targetOpen(selected = false), "switch deselezionato riaccende sensore"); n++
    eq(SensorSwitchPolicy.MANUAL_DELAY_MS, 0L, "manuale senza ritardo")
    eq(SensorSwitchPolicy.pendingKey(true), "turning_off", "ottimistico spengo")
    eq(SensorSwitchPolicy.pendingKey(false), "turning_on", "ottimistico accendo")
    eq(PrivacyRules.globalCommands(PrivPerm.LOCATION, true, 0),
        listOf("cmd location set-location-enabled true --user 0"), "posizione OFF riaccende")
    eq(PrivacyRules.globalCommands(PrivPerm.LOCATION, false, 0),
        listOf("cmd location set-location-enabled false --user 0"), "posizione ON spegne")
    eq(SensorStateDisplay.key(false), "off_verified", "stato spento verificato")
    eq(SensorStateDisplay.key(true), "on", "stato acceso")
    eq(SensorStateDisplay.key(null), "unknown", "stato non leggibile")
    eq(SensorStateDisplay.icon(false), "✓", "icona spento verificato")
    eq(SensorStateDisplay.icon(true), "●", "icona acceso")
    eq(SensorStateDisplay.icon(null), "?", "icona non leggibile")
    val choices = PrivacyRules.prepareAppChoices(listOf(
        PrivacyAppChoice("com.example.user", "Foto Mia"),
        PrivacyAppChoice("com.android.settings", "Impostazioni", system = true),
        PrivacyAppChoice("com.google.android.gms", "Servizi Google", system = true)
    ), setOf("com.example.user"))
    eq(choices.size, 3, "mostra anche sistema protette")
    check(choices.first { it.pkg == "com.android.settings" }.system, "flag sistema"); n++
    eq(PrivacyRules.filterAppChoices(choices, "settings").map { it.pkg }, listOf("com.android.settings"), "cerca package")
    eq(PrivacyRules.filterAppChoices(choices, "foto").map { it.pkg }, listOf("com.example.user"), "cerca nome")
    eq(PrivacyRules.filterAppChoices(choices, "sistema").size, 2, "cerca sistema")
    // parser dumpsys varianti Pixel/POCO/ROM
    val human = "Sensor Privacy Service:\n All sensor privacy: false\n User 0:\n  Individual sensor privacy:\n   Sensor: 1, enabled: false\n   Sensor: 2, enabled: true"
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, human), true, "human mic aperto")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, human), false, "human camera spenta")
    val proto = "SENSOR PRIVACY MANAGER STATE (dumpsys sensor_privacy) { is_enabled=false individual_enabled_sensor={ sensor=1 is_enabled=true } }"
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, proto), false, "proto mic spento")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, proto), true, "proto camera aperta assente")
    val camel = "User: 0\n sensor: MICROPHONE, isEnabled: 1\n sensor: CAMERA, state: DISABLED"
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, camel), false, "camel mic")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, camel), true, "state disabled camera aperta")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, "garbage"), null, "garbage ignoto")
    eq(PrivacyRules.parseGlobalOpen(PrivPerm.MICROPHONE, "true"), false, "is-enabled true spento")
    eq(PrivacyRules.parseGlobalOpen(PrivPerm.CAMERA, "0"), true, "is-enabled 0 aperto")
    check(PrivacyRules.globalQueryCommands(PrivPerm.CAMERA, 0).size == 3, "query varianti camera senza numeriche"); n++
    check(PrivacyRules.globalCommands(PrivPerm.CAMERA, false, 0) == listOf("cmd sensor_privacy enable 0 camera"), "comando camera solo nome"); n++
    check(PrivacyRules.globalCommands(PrivPerm.MICROPHONE, true, 0) == listOf("cmd sensor_privacy disable 0 microphone"), "comando mic solo nome"); n++
    // Campione reale log Stefano SDK37: entry sensor=1/2 con state_type.
    val stefanoClosed = "SENSOR PRIVACY MANAGER STATE (dumpsys sensor_privacy)\nstorage_implementation=com.android.server.sensorprivacy.SensorPrivacyStateControllerImpl\nusers={\nuser_id=0\nsensors=[\nsensor=1\ntoggles=[\ntoggle_type=1\nstate_type=1\nlast_change=123\n]\nsensor=2\ntoggles=[\ntoggle_type=1\nstate_type=1\nlast_change=124\n]\n]\n}"
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, stefanoClosed), false, "Stefano state_type1 mic spento")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, stefanoClosed), false, "Stefano state_type1 camera spenta")
    val stefanoOpen = stefanoClosed.replace("state_type=1", "state_type=2")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, stefanoOpen), true, "Stefano state_type2 mic aperto")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, stefanoOpen), true, "Stefano state_type2 camera aperta")
    val stefanoTruncated = "SENSOR PRIVACY MANAGER STATE (dumpsys sensor_privacy)\nstorage_implementation=com.android.server.sensorprivacy.SensorPrivacyStateControllerImpl\nusers={\nuser_id=0\nsensors=[\nsensor=1\nsensor=2"
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.MICROPHONE, stefanoTruncated), null, "presenza senza state ignoto mic")
    eq(PrivacyRules.parseSensorPrivacyDump(PrivPerm.CAMERA, stefanoTruncated), null, "presenza senza state ignoto camera")
    check(PrivacyRules.sanitizeDiagnosis(stefanoClosed).contains("state_type=1"), "diagnosi include state_type"); n++
    check(!PrivacyRules.sanitizeDiagnosis("Sensor: 2 enabled: true\nuser@example.com").contains("@"), "diagnosi sanitizzata"); n++
    val globalCfg = PrivacyConfig(enabled = true, confirmed = true, globalConfirmed = true)
    val phoneDesired = PrivacyRules.globalDesired(globalCfg,
        mapOf("com.google.android.dialer" to setOf(PrivPerm.CAMERA, PrivPerm.MICROPHONE, PrivPerm.LOCATION)),
        "com.google.android.dialer", false, null, emptySet(),
        setOf("com.google.android.dialer"), emptySet())
    check(phoneDesired.grants.isEmpty(), "mai grant per-app Telefono"); n++
    eq(phoneDesired.sensors.keys, setOf(PrivPerm.MICROPHONE), "Telefono default solo microfono")
    val unchosen = PrivacyRules.globalDesired(globalCfg,
        mapOf("com.example.app" to setOf(PrivPerm.CAMERA, PrivPerm.MICROPHONE, PrivPerm.LOCATION)),
        "com.example.app", false, null, emptySet(), emptySet(), emptySet())
    check(unchosen.sensors.isEmpty(), "app non scelta non richiama"); n++
    val chosenCfg = globalCfg.copy(rules = listOf(
        PrivacyRule("com.example.app", "App", camera = true, location = true)))
    val chosenDesired = PrivacyRules.globalDesired(chosenCfg,
        mapOf("com.example.app" to setOf(PrivPerm.CAMERA, PrivPerm.MICROPHONE, PrivPerm.LOCATION)),
        "com.example.app", false, null, emptySet(), emptySet(), emptySet())
    eq(chosenDesired.sensors.keys, setOf(PrivPerm.CAMERA, PrivPerm.LOCATION), "app scelta sensori utente")
    val excCfg = chosenCfg.copy(exceptions = listOf(PrivacyRule("com.example.app", "App", camera = true)))
    val excDesired = PrivacyRules.globalDesired(excCfg,
        mapOf("com.example.app" to setOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA, PrivPerm.LOCATION)),
        "com.example.app", false, null, emptySet(), emptySet(), emptySet())
    check(PrivPerm.CAMERA !in excDesired.sensors && PrivPerm.LOCATION in excDesired.sensors, "eccezione solo toggle"); n++
    val callDesired = PrivacyRules.globalDesired(globalCfg, emptyMap(), null, true,
        "com.google.android.dialer", emptySet(), setOf("com.google.android.dialer"), emptySet())
    eq(callDesired.sensors.keys, setOf(PrivPerm.MICROPHONE), "chiamata priorita solo microfono")
    eq(AutomationPolicy.openingOrder(setOf(PrivPerm.LOCATION, PrivPerm.CAMERA, PrivPerm.MICROPHONE)),
        listOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA, PrivPerm.LOCATION), "ordine apertura mic prima")
    check(AutomationPolicy.SERVICE_TICK_MS == 250L && AutomationPolicy.HOME_LIVE_REFRESH_MS == 350L, "tempi vc9 rapidi/live"); n++
    check(PrivacyRules.sanitizeRule(PrivacyRule("com.google.android.dialer", "Telefono", microphone = true)) != null, "Telefono non protetta esclusa"); n++
    val backup = PrivacySystemSnapshot(
        createdAt = 123L, complete = true,
        global = mapOf(PrivPerm.CAMERA to false, PrivPerm.MICROPHONE to false, PrivPerm.LOCATION to true),
        entries = listOf(PrivacySnapshotEntry("com.example.app", "App", PrivPerm.CAMERA,
            "perm:android.permission.CAMERA=1;op:CAMERA=0")),
        rules = listOf(PrivacyRule("com.example.maps", "Maps", location = true)))
    val encodedBackup = PrivacySnapshotCodec.encode(backup, 456L)
    check(encodedBackup.contains("\"app\":\"TapPrivacy\""), "backup app TapPrivacy"); n++
    eq(PrivacySnapshotCodec.decode(encodedBackup).rules.map { it.pkg },
        listOf("com.example.maps"), "backup snapshot roundtrip regole")
    eq(PrivacySnapshotCodec.decode(encodedBackup.replace("\"app\":\"TapPrivacy\"", "\"app\":\"Privacy\"")).entries.size,
        backup.entries.size, "backup legacy Privacy accettato")
    eq(PrivacySnapshotCodec.decode(encodedBackup.replace("\"app\":\"TapPrivacy\"", "\"app\":\"FiltroSpam\"")).entries.size,
        1, "backup legacy accettato")
    check(try {
        PrivacySnapshotCodec.decode(encodedBackup.replace("Maps", "Haxx")); false
    } catch (e: IllegalArgumentException) { true }, "backup checksum manomissione"); n++
    eq(I18n.resolve("es", "it"), "es", "lingua salvata")
    eq(I18n.resolve("auto", "de"), "de", "lingua sistema")
    eq(I18n.resolve("auto", "ja"), "en", "fallback lingua")
    eq(I18n.text("fr", "Sensori", "Sensors"), "Capteurs", "i18n fr")
    eq(I18n.text("pt", "Sensori", "Sensors"), "Sensores", "i18n pt")
    eq(I18n.text("de", "X", "Frase non tradotta"), "Frase non tradotta", "i18n fallback en")
    eq(SupportLinks.EMAIL, "app.krylo@gmail.com", "supporto email")
    check(SupportLinks.DONATE_URL.startsWith("https://revolut.me/"), "donate revolut"); n++
    check(!SupportLinks.bugBody("vc18", null).contains("Diagnosi"), "bug senza diagnosi"); n++
    check(SupportLinks.bugBody("vc18", "diag").contains("diag"), "bug con consenso"); n++
    eq(IconPolicy.normalize("dynamic"), "dynamic", "icona dinamica")
    eq(IconPolicy.normalize("boh"), "static", "icona fallback statica")
    eq(IconPolicy.aliasFor("dynamic"), ".IconDynamic", "alias dinamica")
    check(UiLayoutPolicy.BUTTON_MIN_HEIGHT_DP in 52..60, "tasti testo intero touch sicuro vc22"); n++
    check(UiLayoutPolicy.ROW_BUTTON_MIN_HEIGHT_DP in 56..60, "pills affiancate testo intero non cicciolone"); n++
    check(UiLayoutPolicy.NAV_MIN_HEIGHT_DP == 46 && UiLayoutPolicy.INPUT_MIN_HEIGHT_DP >= 48,
        "nav/input touch sicuro"); n++
    check(AppCatalogPolicy.PRELOAD_ON_START && AppCatalogPolicy.PAGE_SIZE == 40, "catalogo preload pagina limitata"); n++
    eq(AppCatalogPolicy.pageCount(81), 3, "catalogo pagine")
    eq(RegisterPolicy.visibleCount(95, 1), 30, "registro prima pagina")
    eq(RegisterPolicy.visibleCount(95, 2), 60, "registro seconda pagina")
    check(RegisterPolicy.hasMore(95, 3) && !RegisterPolicy.hasMore(95, 4), "registro mostra altre"); n++
    eq(RegisterPolicy.filter(listOf(
        LogEntry(1, "+393331111111", "BLOCK", "singolo", "Mario"),
        LogEntry(2, "+393332222222", "PASS", "contatto", "Luca")), "mario").size,
        1, "registro cerca contatto")
    eq(RegisterPolicy.filter(listOf(
        LogEntry(1, "privato", "BLOCK", "privato", "", isTest = true)), "prova").size,
        1, "registro cerca prova")
    check(MotionPolicy.animateListItem(0) && MotionPolicy.animateListItem(11) &&
        !MotionPolicy.animateListItem(12), "animazioni lista limitate anti-jank"); n++
    eq(I18n.resolve("auto", listOf("ja-JP", "fr-FR")), "fr", "lingua sistema prima supportata")
    eq(I18n.resolve("auto", listOf("ja", "ko")), "en", "lingua sistema non supportata inglese")
    eq(I18n.resolve("auto", "pt-BR"), "pt", "lingua sistema variante regione")
    eq(I18n.resolve("de-DE", "it"), "de", "lingua manuale normalizzata")
    eq(I18n.text("es", "Lingua sistema", "System language"), "Idioma del sistema", "i18n lingua sistema es")
    eq(I18n.text("de", "Mostra altre", "Show more"), "Mehr anzeigen", "i18n mostra altre de")

    // Chiamate app: gate metadati, niente messaggi, contatti/eccezioni.
    check(AppCallRules.metadataLooksLikeCall("call", false, "messages"), "appcall categoria call"); n++
    check(AppCallRules.metadataLooksLikeCall("msg", true, "messages"), "appcall fullscreen"); n++
    check(AppCallRules.metadataLooksLikeCall("msg", false, "voip_incoming"), "appcall canale voip"); n++
    check(!AppCallRules.metadataLooksLikeCall("msg", false, "messages"), "appcall messaggio ignorato metadati"); n++
    check(AppCallRules.isIncomingCallText("Mario", "Chiamata vocale in arrivo"), "appcall incoming it"); n++
    check(AppCallRules.isIncomingCallText("Mario", "Incoming video call"), "appcall incoming en"); n++
    check(!AppCallRules.isIncomingCallText("Mario", "Chiamata persa"), "appcall missed esclusa"); n++
    check(!AppCallRules.isIncomingCallText("Mario", "Chiamata in corso"), "appcall ongoing esclusa"); n++
    val waRule = AppCallRule("com.whatsapp", "WhatsApp", CallAction.BLOCK, contactsPass = true)
    val waCfg = AppCallConfig(enabled = true, rules = listOf(waRule))
    eq(AppCallRules.decide(waCfg, waRule, "Mario Rossi", true, emptyList(), emptyList()).action,
        CallAction.PASS, "appcall contatto passa")
    eq(AppCallRules.decide(waCfg, waRule, "Mario Rossi", true, listOf("Mario Rossi"), emptyList()).action,
        CallAction.BLOCK, "appcall filtrato vince contatto")
    eq(AppCallRules.decide(waCfg, waRule, "Sconosciuto", false, emptyList(), listOf("Sconosciuto")).action,
        CallAction.PASS, "appcall eccezione passa")
    eq(AppCallRules.decide(waCfg, waRule, "+393331234567", false, emptyList(), emptyList()).action,
        CallAction.BLOCK, "appcall sconosciuto blocca notifica")
    eq(AppCallRules.decide(waCfg.copy(enabled = false), waRule, "X", false, emptyList(), emptyList()).action,
        CallAction.PASS, "appcall spento passa")
    check(AppCallRules.HONEST_LIMIT.contains("non è un rifiuto telefonico vero"), "appcall limite onesto"); n++
    eq(AppCallRules.dedupe(listOf(waRule, waRule,
        AppCallRule("it.privacy.app", "Tap Privacy"))).size, 1, "appcall dedupe/no self")
    eq(I18n.text("es", "Chiamate app", "App calls"), "Llamadas de apps", "i18n chiamate app es")
    check(FirstRunPolicy.shouldShow(seen = false) && !FirstRunPolicy.shouldShow(seen = true),
        "prima apertura avviso una volta"); n++
    check(!FirstRunPolicy.shouldShow(seen = false, freshInstall = false),
        "aggiornamento warn mai"); n++
    check(FirstRunPolicy.privacyNeedsRootOrShizuku() && !FirstRunPolicy.callsNeedRootOrShizuku(),
        "privacy root/shizuku chiamate senza"); n++
    check(!FirstRunPolicy.blocksApp(), "prima apertura non blocca app"); n++
    eq(I18n.text("es", "Continua senza", "Continue without"), "Continuar sin", "i18n continua senza es")

    // Aggiornamenti beta interni: solo beta, mai downgrade, verifica download.
    check(UpdatePolicy.enabled(stableChannel = false), "update attivo beta"); n++
    check(!UpdatePolicy.enabled(stableChannel = true), "update spento stable"); n++
    check(UpdatePolicy.internetOnlyInBeta(false) && !UpdatePolicy.internetOnlyInBeta(true),
        "internet solo beta"); n++
    check(UpdatePolicy.autoCheckDue(true, 0L, 1000L), "auto check mai fatto"); n++
    check(!UpdatePolicy.autoCheckDue(true, 1000L, 2000L), "auto check non ogni apertura"); n++
    check(UpdatePolicy.autoCheckDue(true, 0L, UpdatePolicy.AUTO_CHECK_INTERVAL_MS + 1),
        "auto check dopo un giorno"); n++
    check(!UpdatePolicy.autoCheckDue(false, 0L, Long.MAX_VALUE / 2), "auto check disattivabile"); n++
    val releasesJson = """[
      {"tag_name":"v0.6.3-beta","prerelease":true,"draft":false,
       "html_url":"https://github.com/Orkxrate/TapPrivacy/releases/tag/v0.6.3-beta",
       "body":"SHA-256: 3c8e29afbe2bd849226f0c6e2e1eaa317593049e135ee691ebb1c090c803d822",
       "assets":[{"name":"TapPrivacy-beta-0.6.3-vc21.apk","size":1910902,
         "browser_download_url":"https://github.com/Orkxrate/TapPrivacy/releases/download/v0.6.3-beta/TapPrivacy-beta-0.6.3-vc21.apk"}]},
      {"tag_name":"v0.7.0-beta","prerelease":true,"draft":false,
       "html_url":"https://github.com/Orkxrate/TapPrivacy/releases/tag/v0.7.0-beta","body":"",
       "assets":[{"name":"TapPrivacy-beta-0.7.0-vc30.apk","size":2000000,
         "digest":"sha256:aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",
         "browser_download_url":"https://github.com/Orkxrate/TapPrivacy/releases/download/v0.7.0-beta/TapPrivacy-beta-0.7.0-vc30.apk"},
        {"name":"TapPrivacy-0.7.0-vc31.apk","size":2000000,
         "browser_download_url":"https://github.com/Orkxrate/TapPrivacy/releases/download/v0.7.0-beta/TapPrivacy-0.7.0-vc31.apk"}]},
      {"tag_name":"v9.9.9","prerelease":false,"draft":false,"body":"",
       "assets":[{"name":"TapPrivacy-beta-9.9.9-vc99.apk","size":10,
         "browser_download_url":"https://github.com/Orkxrate/TapPrivacy/releases/download/v9.9.9/TapPrivacy-beta-9.9.9-vc99.apk"}]}
    ]"""
    val picked = UpdatePolicy.pickRelease(releasesJson, 22)
    eq(picked?.versionCode, 30, "update sceglie beta piu nuova")
    eq(picked?.versionName, "0.7.0-beta", "update nome versione")
    eq(picked?.sha256, "aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa", "update sha digest")
    eq(UpdatePolicy.pickRelease(releasesJson, 30), null, "update mai downgrade/uguale")
    eq(UpdatePolicy.pickRelease("non json", 22), null, "update json rotto null")
    check(UpdatePolicy.verifyDownload(100, 100, "abc", "ABC"), "verify download ok"); n++
    check(!UpdatePolicy.verifyDownload(100, 99, "", ""), "verify dimensione no"); n++
    check(!UpdatePolicy.verifyDownload(100, 100, "abc", "def"), "verify sha no"); n++
    check(UpdatePolicy.verifyApk("it.privacy.app", 30, 30, 22), "verify apk ok"); n++
    check(!UpdatePolicy.verifyApk("altro.pkg", 30, 30, 22), "verify apk package no"); n++
    check(!UpdatePolicy.verifyApk("it.privacy.app", 22, 22, 22), "verify apk downgrade no"); n++
    check(UiLayoutPolicy.BUTTON_MIN_HEIGHT_DP >= 54 &&
        UiLayoutPolicy.ROW_BUTTON_MIN_HEIGHT_DP >= 58 &&
        UiLayoutPolicy.NAV_MIN_HEIGHT_DP == 46 &&
        UiLayoutPolicy.WHOLE_TEXT_NO_CLIP, "tasti testo intero vc22"); n++
    eq(I18n.text("es", "Aggiornamenti", "Updates"), "Actualizaciones", "i18n aggiornamenti es")
    check(UiLayoutPolicy.NAV_PRESS_ANCHORED_BOTTOM && UiLayoutPolicy.NAV_NO_STATE_ELEVATION,
        "pills nav premute non tagliate vc24"); n++
    eq(I18n.text("it", "Sensori spenti · solo app scelte da te", "Sensors off · only your chosen apps"),
        "Sensori spenti · solo app scelte da te", "notifica essenziale solo app scelte")
    check(!I18n.text("it", "Sensori spenti · solo app scelte da te", "Sensors off · only your chosen apps").contains("Telefono"),
        "notifica senza Telefono"); n++
    eq(ForegroundNotificationPolicy.channelId(true), "privacy_switch_hidden", "notifica nascosta canale minimo")
    eq(ForegroundNotificationPolicy.importance(true), 1, "notifica nascosta importance min")
    check(!ForegroundNotificationPolicy.showBadge(true) &&
        ForegroundNotificationPolicy.keepsServiceForeground(true),
        "notifica nascosta servizio foreground vivo"); n++
    check(AutomationPolicy.auditDue(0L, 1000L) && !AutomationPolicy.auditDue(1000L, 2000L) &&
        AutomationPolicy.auditDue(1000L, 1000L + AutomationPolicy.RECONCILIATION_AUDIT_MS),
        "audit reconciliation periodico vc27"); n++
    check(AutomationPolicy.externalReopen(false, true, false, null) &&
        !AutomationPolicy.externalReopen(false, true, true, null) &&
        !AutomationPolicy.externalReopen(false, true, false, 123L) &&
        !AutomationPolicy.externalReopen(true, true, false, null),
        "riapertura esterna richiusura immediata vc27"); n++
    check(AutomationPolicy.tickStale(1000L, 1000L + AutomationPolicy.TICK_STALE_MS) &&
        !AutomationPolicy.tickStale(1000L, 2000L), "tick bloccato watchdog vc27"); n++
    // Vc28 chiamata in arrivo + vocale WhatsApp: fg per activity, squillo, retry.
    val fgT = ForegroundTracker()
    fgT.onResumed("com.whatsapp", "HomeActivity", 1000)
    fgT.onResumed("com.whatsapp", "Conversation", 2000)
    fgT.onPaused("com.whatsapp", "HomeActivity", 2100)
    eq(fgT.currentAt(2200), "com.whatsapp", "whatsapp transizione interna fg resta")
    fgT.onResumed("com.google.android.dialer", "InCallActivity", 3000)
    fgT.onPaused("com.google.android.dialer", "InCallActivity", 4000)
    eq(fgT.currentAt(4100), "com.whatsapp", "fg fallback app ancora resumed")
    fgT.onPaused("com.whatsapp", "Conversation", 5000)
    eq(fgT.currentAt(5600), "com.whatsapp", "fg grazia transizione")
    eq(fgT.currentAt(7000), null, "fg grazia scaduta null")
    check(AutomationPolicy.callAudioActive(1) && AutomationPolicy.callAudioActive(2) &&
        !AutomationPolicy.callAudioActive(3) && !AutomationPolicy.callAudioActive(0),
        "squillo e in-call contano, communication da solo no vc28"); n++
    check(AutomationPolicy.openBackoffMs(1) == 1000L && AutomationPolicy.openBackoffMs(9) == 5000L &&
        AutomationPolicy.openRetryDue(1000L, 1500L, true) &&
        !AutomationPolicy.openRetryDue(1000L, 1500L, false) &&
        AutomationPolicy.openRetryDue(1000L, 3000L, false),
        "retry apertura sensore rapido vc28"); n++
    // Vc30 squillo schermo bloccato: hold evento, non solo polling.
    check(AutomationPolicy.ringHoldActive(AutomationPolicy.ringHoldUntil(1000L), 1000L) &&
        !AutomationPolicy.ringHoldActive(AutomationPolicy.ringHoldUntil(1000L),
            1000L + AutomationPolicy.RING_HOLD_MS),
        "ring hold attivo poi scade vc30"); n++
    check(AutomationPolicy.callDesired(false, AutomationPolicy.ringHoldUntil(1000L), 2000L) &&
        !AutomationPolicy.callDesired(false, 0L, 2000L) &&
        AutomationPolicy.callDesired(true, 0L, 2000L),
        "chiamata desiderata da hold anche senza segnale audio vc30"); n++
    check(AutomationPolicy.dialerCallNotification(
            "com.google.android.dialer", "call", false, "com.google.android.dialer") &&
        AutomationPolicy.dialerCallNotification(
            "com.android.server.telecom", null, true, null) &&
        !AutomationPolicy.dialerCallNotification(
            "com.whatsapp", "msg", false, "com.google.android.dialer") &&
        !AutomationPolicy.dialerCallNotification(
            "com.google.android.dialer", "msg", false, "com.google.android.dialer"),
        "notifica chiamata Telefono solo metadati vc30"); n++
    check(AutomationPolicy.activeHoldSensors(
            AutomationPolicy.ringHoldUntil(1000L), 2000L,
            setOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA, PrivPerm.LOCATION)) ==
            setOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA, PrivPerm.LOCATION) &&
        AutomationPolicy.activeHoldSensors(1000L, 2000L,
            setOf(PrivPerm.CAMERA)).isEmpty(),
        "hold app scelta mic camera posizione lockscreen vc30"); n++

    // --- Audit 2 gennaio 2027: 7 P1 ---
    // P1-1 notifica/stato veri, mai falso "sensori spenti".
    val managedAll = setOf(PrivPerm.CAMERA, PrivPerm.MICROPHONE, PrivPerm.LOCATION)
    val allOff = mapOf(PrivPerm.CAMERA to false, PrivPerm.MICROPHONE to false, PrivPerm.LOCATION to false)
    eq(ForegroundNotificationPolicy.statusKey(true, true, managedAll, allOff, false),
        "all_off", "P1-1 tutti spenti veri")
    eq(ForegroundNotificationPolicy.statusKey(true, true, managedAll,
        allOff + (PrivPerm.MICROPHONE to true), false),
        "some_open", "P1-1 microfono aperto non dice spenti")
    eq(ForegroundNotificationPolicy.statusKey(true, false, managedAll, allOff, false),
        "helper_not_ready", "P1-1 Shizuku morto visibile")
    eq(ForegroundNotificationPolicy.statusKey(true, true, managedAll,
        allOff + (PrivPerm.CAMERA to null), false),
        "unknown", "P1-1 stato non leggibile")
    eq(ForegroundNotificationPolicy.statusKey(true, true, managedAll, allOff, true),
        "check_problem", "P1-1 problema aperto visibile")
    eq(ForegroundNotificationPolicy.statusKey(false, true, managedAll, allOff, false),
        "automation_off", "P1-1 automatizzazione spenta")
    eq(ForegroundNotificationPolicy.openSensors(managedAll,
        allOff + (PrivPerm.MICROPHONE to true)), listOf(PrivPerm.MICROPHONE),
        "P1-1 elenco sensori aperti veri")
    // P1-2 chiamata app da bloccare/silenziare non apre sensori.
    check(AppCallRules.opensSensors(CallAction.PASS) &&
        !AppCallRules.opensSensors(CallAction.SILENCE) &&
        !AppCallRules.opensSensors(CallAction.BLOCK), "P1-2 solo PASS apre sensori"); n++
    check(AppCallRules.suppressionActive(2000L, 1000L) &&
        !AppCallRules.suppressionActive(1000L, 1000L), "P1-2 soppressione segnale audio"); n++
    eq(AppCallRules.callTextKind("Mario", "Chiamata vocale in arrivo"),
        AppCallRules.CallTextKind.INCOMING, "P1-2 incoming")
    eq(AppCallRules.callTextKind("Mario", "Chiamata in corso"),
        AppCallRules.CallTextKind.ONGOING, "P1-2 ongoing dopo risposta")
    eq(AppCallRules.callTextKind("Mario", "Chiamata persa"),
        AppCallRules.CallTextKind.MISSED, "P1-2 missed non apre")
    // P1-3 eccezione mai-automatico anche in chiamata + phoneAutomation.
    val excCallCfg = globalCfg.copy(
        rules = listOf(PrivacyRule("com.whatsapp", "WhatsApp", camera = true, microphone = true)),
        exceptions = listOf(PrivacyRule("com.whatsapp", "WhatsApp", microphone = true)))
    val excCall = PrivacyRules.globalDesired(excCallCfg, emptyMap(), null, true,
        "com.whatsapp", emptySet(), emptySet(), emptySet())
    check(PrivPerm.MICROPHONE !in excCall.sensors && PrivPerm.CAMERA in excCall.sensors,
        "P1-3 eccezione microfono rispettata in chiamata"); n++
    val phoneOffCfg = globalCfg.copy(phoneAutomation = false)
    val phoneOff = PrivacyRules.globalDesired(phoneOffCfg, emptyMap(), null, true,
        "com.google.android.dialer", emptySet(),
        setOf("com.google.android.dialer"), emptySet())
    check(phoneOff.sensors.isEmpty(), "P1-3 phoneAutomation off niente microfono Telefono"); n++
    val waNoMicCfg = globalCfg.copy(
        rules = listOf(PrivacyRule("com.whatsapp", "WhatsApp", camera = true)))
    val waNoMic = PrivacyRules.globalDesired(waNoMicCfg, emptyMap(), null, true,
        "com.whatsapp", emptySet(), emptySet(), emptySet())
    check(PrivPerm.MICROPHONE !in waNoMic.sensors && PrivPerm.CAMERA in waNoMic.sensors,
        "P1-3 phoneAutomation non apre microfono app senza regola mic"); n++
    eq(PrivacyRules.callSensorsAllowed(excCallCfg, "com.whatsapp",
        setOf(PrivPerm.MICROPHONE, PrivPerm.CAMERA)), setOf(PrivPerm.CAMERA),
        "P1-3 squillo filtrato da eccezione")
    val dialerExcCfg = globalCfg.copy(exceptions = listOf(
        PrivacyRule("com.google.android.dialer", "Telefono", microphone = true)))
    check(PrivacyRules.callSensorsAllowed(dialerExcCfg, null,
        setOf(PrivPerm.MICROPHONE)).isEmpty(),
        "P1-3 eccezione Telefono con package non risolto"); n++
    // P1-4 snapshot originale mai sovrascritto in automatico, testo vero.
    check(SnapshotPolicy.shouldAutoCapture(false) &&
        !SnapshotPolicy.shouldAutoCapture(true), "P1-4 cattura auto solo prima volta"); n++
    check(!SnapshotPolicy.shouldReplace(true, false) &&
        SnapshotPolicy.shouldReplace(true, true) &&
        SnapshotPolicy.shouldReplace(false, false), "P1-4 sostituzione solo esplicita"); n++
    val snapNoConsents = PrivacySystemSnapshot(createdAt = 123L, complete = true,
        global = mapOf(PrivPerm.CAMERA to true, PrivPerm.MICROPHONE to true,
            PrivPerm.LOCATION to true), entries = emptyList())
    check(snapNoConsents.summary("it").contains("Nessun consenso app salvato") &&
        !snapNoConsents.summary("it").contains("consensi di 0 app"),
        "P1-4 testo consensi vero zero"); n++
    check(snapNoConsents.summary("en").contains("No app consents saved") &&
        snapNoConsents.summary("de").contains("Keine App-Zustimmungen"),
        "P1-4 summary localizzata"); n++
    check(!PrivacyRestoreOutcome(0, listOf("x"), false).simpleText()
        .contains("Rimetti consensi"), "P1-4 niente bulk senza UI nel testo"); n++
    // P1-5 dopo Ripristina selezionare un sensore non riaccende automatizzazione.
    check(!SensorSwitchPolicy.automationAfterManual(true, false) &&
        SensorSwitchPolicy.automationAfterManual(false, false) &&
        !SensorSwitchPolicy.automationAfterManual(false, true),
        "P1-5 switch manuale dopo ripristina"); n++
    check(SensorSwitchPolicy.canEnableAutomation(false) &&
        !SensorSwitchPolicy.canEnableAutomation(true),
        "P1-5 automatizzazione richiede sensore selezionato"); n++
    // P1-6 navigazione background da notifica ongoing vera.
    check(NavigationPolicy.isNavigation("navigation", true) &&
        NavigationPolicy.isNavigation("transport", true) &&
        !NavigationPolicy.isNavigation("navigation", false) &&
        !NavigationPolicy.isNavigation("msg", true),
        "P1-6 segnale navigazione ongoing"); n++
    check(NavigationPolicy.active(1000L, 2000L) &&
        !NavigationPolicy.active(0L, 2000L) &&
        !NavigationPolicy.active(1000L, 1000L + NavigationPolicy.MAX_AGE_MS + 1),
        "P1-6 navigazione scaduta non tiene posizione"); n++
    val navCfg = globalCfg.copy(rules = listOf(
        PrivacyRule("com.google.android.apps.maps", "Maps", location = true)))
    val navDesired = PrivacyRules.globalDesired(navCfg, emptyMap(), null, false,
        null, setOf("com.google.android.apps.maps"), emptySet(), emptySet())
    eq(navDesired.sensors.keys, setOf(PrivPerm.LOCATION),
        "P1-6 Maps background tiene posizione")
    // P1-7 updater riconosce nome APK da build.sh e nome pubblicato.
    check(UpdatePolicy.isBetaAsset("TapPrivacy-0.7.1-beta-vc33.apk") &&
        UpdatePolicy.isBetaAsset("TapPrivacy-beta-0.7.1-vc33.apk") &&
        !UpdatePolicy.isBetaAsset("TapPrivacy-1.0.3-vc32.apk"),
        "P1-7 nomi asset beta build.sh/pubblicato, stable escluso"); n++
    eq(UpdatePolicy.betaVersionName("TapPrivacy-0.7.1-beta-vc33.apk"),
        "0.7.1-beta", "P1-7 versione da nome build.sh")
    eq(UpdatePolicy.betaVersionName("TapPrivacy-beta-0.7.1-vc33.apk"),
        "0.7.1-beta", "P1-7 versione da nome pubblicato")
    val buildNameJson = """[{"tag_name":"v0.7.1-beta","prerelease":true,"draft":false,
      "html_url":"https://github.com/Orkxrate/TapPrivacy/releases/tag/v0.7.1-beta","body":"",
      "assets":[{"name":"TapPrivacy-0.7.1-beta-vc33.apk","size":2000000,
        "browser_download_url":"https://github.com/Orkxrate/TapPrivacy/releases/download/v0.7.1-beta/TapPrivacy-0.7.1-beta-vc33.apk"}]}]"""
    eq(UpdatePolicy.pickRelease(buildNameJson, 32)?.versionCode, 33,
        "P1-7 pickRelease nome build.sh")
    // Nuove stringhe tradotte in tutte le lingue spedite.
    listOf("es", "fr", "de", "pt").forEach { lang ->
        check(I18n.text(lang, "X", "Phone: microphone on calls") !=
            "Phone: microphone on calls", "i18n phone switch $lang"); n++
        check(I18n.text(lang, "X", "Chosen-app automation") !=
            "Chosen-app automation", "i18n automation switch $lang"); n++
        check(I18n.text(lang, "X", "Shizuku/root not ready · sensors may stay as they are") !=
            "Shizuku/root not ready · sensors may stay as they are",
            "i18n notifica aiuto morto $lang"); n++
    }
    println("TEST OK $n")
}
