#!/usr/bin/env bash
# Tap Privacy - build generica per repo pubblico.
# Requisiti: JDK 17 (JAVA_HOME), Android SDK (ANDROID_SDK_ROOT o ANDROID_HOME),
# kotlinc (KOTLIN_HOME o nel PATH), Python 3.
# Firma opzionale: KEYSTORE_PATH + KEY_ALIAS + KEYSTORE_PASSWORD (solo da
# ambiente, mai nei sorgenti). Senza keystore produce APK non firmato.
# Mai committare chiavi, password, token o .env.
set -euo pipefail
SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
: "${JAVA_HOME:?Imposta JAVA_HOME (JDK 17)}"
SDK_ROOT="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?Imposta ANDROID_SDK_ROOT}}"
BT="$SDK_ROOT/build-tools/${BUILD_TOOLS_VERSION:-34.0.0}"
ANDROID_JAR="$SDK_ROOT/platforms/${ANDROID_PLATFORM:-android-34}/android.jar"
JAVAC="$JAVA_HOME/bin/javac"; JAR="$JAVA_HOME/bin/jar"
KOTLINC="${KOTLINC:-${KOTLIN_HOME:+$KOTLIN_HOME/bin/kotlinc}}"
KOTLINC="${KOTLINC:-$(command -v kotlinc || true)}"
[ -n "$KOTLINC" ] || { echo "kotlinc non trovato: imposta KOTLIN_HOME" >&2; exit 1; }
CHANNEL="${CHANNEL:-beta}"
case "$CHANNEL" in beta|stable) ;; *) echo "CHANNEL deve essere beta o stable" >&2; exit 1;; esac
if [ "$CHANNEL" = stable ]; then
  VERSION_CODE="${VERSION_CODE:-32}"
  VERSION_NAME="${VERSION_NAME:-1.0.3}"
else
  VERSION_CODE="${VERSION_CODE:-33}"
  VERSION_NAME="${VERSION_NAME:-0.7.1-beta}"
fi
if [ "$CHANNEL" = beta ]; then
  OUT="${OUT_APK:-$SCRIPT_DIR/TapPrivacy-beta-${VERSION_NAME%-beta}-vc$VERSION_CODE.apk}"
else
  OUT="${OUT_APK:-$SCRIPT_DIR/TapPrivacy-$VERSION_NAME-vc$VERSION_CODE.apk}"
fi
export PATH="$JAVA_HOME/bin:$PATH"
# INTERNET mai nei sorgenti: beta la inietta solo nel manifest di staging,
# stable resta senza (verificato nell'APK finale).
grep -q 'android.permission.INTERNET' "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" && { echo "INTERNET vietato nei sorgenti" >&2; exit 1; } || true
grep -q 'REQUEST_INSTALL_PACKAGES' "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" && { echo "REQUEST_INSTALL_PACKAGES vietato nei sorgenti" >&2; exit 1; } || true
grep -R -q 'AlertDialog' "$SCRIPT_DIR/app/src/main/java" && { echo "AlertDialog vietato: usare bottom sheet Tap Privacy" >&2; exit 1; } || true
SCRIPT_DIR="$SCRIPT_DIR" python3 - <<'PYEOF'
from pathlib import Path
import os
main=(Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/MainActivity.kt').read_text()
home=main[main.index('private fun renderHome()'):main.index('private fun sensorSwitch')]
for forbidden in ('Copia diagnosi sensori','log diagnostico','canary','Torna come prima','Ripristina tutto come prima','Nuova copia di sicurezza ora'):
    assert forbidden not in home, f'Home ripete {forbidden}'
more=main[main.index('private fun renderMore()'):main.index('override fun onActivityResult')]
for required in ('Ripristina tutto come prima','Copia diagnosi sensori'):
    assert required in more, f'Altro manca {required}'
apps=main[main.index('private fun renderApps()'):main.index('private fun appOptions')]
assert 'phoneCard' not in apps and 'Automatizzazione Telefono' not in apps
assert apps.index('App scelte da te') < apps.index('Aggiungi app')
assert apps.index('body.addView(pick)') < apps.index('body.addView(exc)')
assert 'ROW_BUTTON_MIN_HEIGHT_DP' in main and 'ViewGroup.LayoutParams.WRAP_CONTENT, 1f' in main
manual=main[main.index('private fun sensorSwitch'):main.index('private fun openShizuku')]
assert 'manualSensor' in manual and 'restoreSensor' not in manual and 'postDelayed' not in manual
engine=(Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyEngine.kt').read_text()
manual_engine=engine[engine.index('fun manualSensor'):engine.index('/** Compatibilità chiamate vecchie')]
assert 'targetOpen(selected)' in manual_engine and 'snapshot.global[perm]' not in manual_engine
assert 'snapshot.entries' not in manual_engine and 'delaySec' not in manual_engine
assert 'preloadApps()' in main and 'getInstalledApplications' not in main[main.index('private fun renderApps()'):main.index('private fun appOptions')]
assert 'object RegisterPolicy' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text()
assert 'takeLast(120)' not in main and 'entries.take(100)' not in main
assert 'Lingua sistema' in main and 'systemLanguages()' in main
assert 'maybeShowFirstRunWarn()' in main and 'Continua senza' in main and 'Come fare' in main
assert 'firstRunWarnSeen' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/Store.kt').read_text()
assert 'refreshTheme(); render()' in main and 'palette(); render()' not in main
assert 'applyWindowChrome(it, bg, surface)' in main
assert 'ThemeChromePolicy.darkIconsOn' in main
styles=(Path(os.environ['SCRIPT_DIR'])/'app/src/main/res/values/styles.xml').read_text()
assert 'windowLightStatusBar' not in styles and 'windowLightNavigationBar' not in styles
assert 'showStartupFallback' not in main and 'Avvio protetto' not in main
assert 'decor.post { applyBars() }' in main and 'isAttachedToWindow' in main
assert 'includeFontPadding = false' not in main
assert 'dp(UiLayoutPolicy.NAV_MIN_HEIGHT_DP), 1f' in main and 'NAV_MIN_HEIGHT_DP = 46' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text()
assert 'updateCard()' in main and 'maybeAutoCheckUpdate()' in main
assert 'navBar.removeAllViews()' not in main and 'buildNavIfNeeded()' in main
assert 'Sensori spenti · solo app scelte da te' in engine and 'Telefono e app scelte' not in engine
assert 'hideForegroundNotification' in engine and 'IMPORTANCE_MIN' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text()
assert 'stopForeground' not in engine
assert 'RECONCILIATION_AUDIT_MS' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text() and 'externalReopen' in engine and 'clearDumpCache' in engine
assert 'stateListAnimator = null' in main and 'anchorBottom = true' in main
assert 'ForegroundTracker' in engine and 'callAudioActive' in engine and 'openRetryDue' in engine
assert 'onIncomingRing' in engine and 'ringHoldActive' in engine and 'RING_HOLD_MS' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text()
assert 'onIncomingRing' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/ScreeningService.kt').read_text()
assert 'WAKE_LOCK' in (Path(os.environ['SCRIPT_DIR'])/'app/src/main/AndroidManifest.xml').read_text()
rules=(Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivacyRules.kt').read_text()
assert 'fun statusKey' in rules and 'helper_not_ready' in rules and 'ignoreException' not in rules
assert 'NavigationPolicy' in rules and 'SnapshotPolicy' in rules
assert 'updateForegroundNotification' in engine and 'bulkGrantConsents' not in engine
listener=(Path(os.environ['SCRIPT_DIR'])/'app/src/main/java/it/privacy/app/PrivateNotificationListener.kt').read_text()
assert listener.index('handleAppCall(sbn, pkg)') < listener.index('handleRingTrigger(sbn, pkg')
assert 'handleNavigation' in listener and 'setNavActive' in listener
assert 'phoneAutomation) { on ->' in main and 'Chosen-app automation' in main
print('Layout Home/Altro/tasti + switch manuale + preload App/Registro/lingua + tema immersive + insets attach + update beta OK')
PYEOF
grep -q 'privacy-channel:beta' "$SCRIPT_DIR/app/src/main/java/it/privacy/app/PrivacyRules.kt"
if grep -R -qiE 'canary|DebugLog' "$SCRIPT_DIR/app/src/main/java"; then echo "Log diagnostico/canary vietato in beta" >&2; exit 1; fi
(cd "$SCRIPT_DIR/libs" && sha256sum -c SHA256SUMS)
LIBS_CP="$(ls "$SCRIPT_DIR"/libs/shizuku-*.jar | paste -sd: -)"
LIBS_JARS=($(ls "$SCRIPT_DIR"/libs/shizuku-*.jar))
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
mkdir -p "$WORK/staging"
cp -R "$SCRIPT_DIR/app/src/main/java" "$WORK/staging/java"
cp "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" "$WORK/staging/AndroidManifest.xml"
if [ "$CHANNEL" = beta ]; then
  python3 - "$WORK/staging/AndroidManifest.xml" <<'PYEOF'
import pathlib, sys
p = pathlib.Path(sys.argv[1]); s = p.read_text()
inject = ('    <uses-permission android:name="android.permission.INTERNET" />\n'
          '    <uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />\n')
s = s.replace('    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />\n',
              '    <uses-permission android:name="android.permission.POST_NOTIFICATIONS" />\n' + inject, 1)
assert 'android.permission.INTERNET' in s
p.write_text(s)
PYEOF
else
  # Stable: canale ribaltato in staging, marker/label stable nel dex.
  python3 - "$WORK/staging/java/it/privacy/app/PrivacyRules.kt" "$VERSION_NAME" "$VERSION_CODE" <<'PYEOF'
import pathlib, sys
p = pathlib.Path(sys.argv[1]); s = p.read_text()
s = s.replace('const val STABLE_CHANNEL = false', 'const val STABLE_CHANNEL = true')
s = s.replace('const val CHANNEL = "beta"', 'const val CHANNEL = "stable"')
s = s.replace('const val CHANNEL_MARKER = "privacy-channel:beta"',
              'const val CHANNEL_MARKER = "privacy-channel:stable"')
import re
s = re.sub(r'const val VERSION_CODE = \d+',
           f'const val VERSION_CODE = {sys.argv[3]}', s)
s = re.sub(r'const val VERSION_LABEL = "[^"]+"',
           f'const val VERSION_LABEL = "{sys.argv[2]} vc{sys.argv[3]}"', s)
assert 'privacy-channel:stable' in s and 'STABLE_CHANNEL = true' in s
assert f'const val VERSION_CODE = {sys.argv[3]}' in s
assert 'privacy-channel:beta' not in s and '-beta vc' not in s
p.write_text(s)
PYEOF
fi
"$BT/aapt2" compile --dir "$SCRIPT_DIR/app/src/main/res" -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$WORK/staging/AndroidManifest.xml" \
  --java "$WORK/gen" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --min-sdk-version 29 --target-sdk-version 34 "$WORK/res.zip"
mkdir -p "$WORK/classes" "$WORK/dex"
R_JAVA="$(find "$WORK/gen" -name 'R.java' | head -n1)"
"$JAVAC" -source 17 -target 17 -d "$WORK/classes" "$R_JAVA"
KT=($(find "$WORK/staging/java" -name '*.kt' | sort))
"$KOTLINC" "${KT[@]}" -cp "$ANDROID_JAR:$WORK/classes:$LIBS_CP" -jvm-target 17 -include-runtime -d "$WORK/app.jar"
"$JAR" cf "$WORK/r.jar" -C "$WORK/classes" .
"$BT/d8" --lib "$ANDROID_JAR" --min-api 29 --output "$WORK/dex" "$WORK/app.jar" "$WORK/r.jar" "${LIBS_JARS[@]}"
cd "$WORK/dex" && "$JAR" uf "$WORK/unsigned.apk" classes.dex
"$BT/zipalign" -f 4 "$WORK/unsigned.apk" "$WORK/aligned.apk"
if [ -n "${KEYSTORE_PATH:-}" ]; then
  : "${KEY_ALIAS:?Imposta KEY_ALIAS}"
  : "${KEYSTORE_PASSWORD:?Imposta KEYSTORE_PASSWORD solo da ambiente}"
  export KEYSTORE_PASSWORD
  "$BT/apksigner" sign --ks "$KEYSTORE_PATH" --ks-key-alias "$KEY_ALIAS" \
    --ks-pass env:KEYSTORE_PASSWORD --key-pass env:KEYSTORE_PASSWORD \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true \
    --out "$OUT" "$WORK/aligned.apk"
  "$BT/apksigner" verify --verbose --print-certs "$OUT"
else
  echo "KEYSTORE_PATH non impostato: APK non firmato" >&2
  cp "$WORK/aligned.apk" "$OUT"
fi
"$BT/aapt2" dump badging "$OUT" | head -20
PERMS="$("$BT/aapt2" dump permissions "$OUT")"; echo "$PERMS"
if [ "$CHANNEL" = beta ]; then
  echo "$PERMS" | grep -q 'android.permission.INTERNET' || { echo "Beta senza INTERNET: canale aggiornamenti rotto" >&2; exit 1; }
  echo "$PERMS" | grep -q 'REQUEST_INSTALL_PACKAGES' || { echo "Beta senza REQUEST_INSTALL_PACKAGES" >&2; exit 1; }
else
  if echo "$PERMS" | grep -qE 'android.permission.INTERNET|REQUEST_INSTALL_PACKAGES'; then
    echo "Stable con INTERNET/install: vietato" >&2; exit 1; fi
  echo "Stable senza INTERNET OK"
fi
unzip -p "$OUT" classes.dex > "$WORK/classes.dex"
grep -a -q "privacy-channel:$CHANNEL" "$WORK/classes.dex" && echo "Marker $CHANNEL dex OK"
grep -a -q "$VERSION_NAME vc$VERSION_CODE" "$WORK/classes.dex" && echo "Label dex OK"
if [ "$CHANNEL" = stable ]; then
  if grep -a -q 'privacy-channel:beta' "$WORK/classes.dex"; then
    echo "Stable con marker beta nel dex: vietato" >&2; exit 1; fi
  echo "Stable senza marker beta OK"
fi
sha256sum "$OUT"; ls -l "$OUT"
