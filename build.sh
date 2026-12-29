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
VERSION_CODE="${VERSION_CODE:-21}"
VERSION_NAME="${VERSION_NAME:-0.6.3-beta}"
OUT="${OUT_APK:-$SCRIPT_DIR/TapPrivacy-$VERSION_NAME-vc$VERSION_CODE.apk}"
export PATH="$JAVA_HOME/bin:$PATH"
grep -q 'android.permission.INTERNET' "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" && { echo "INTERNET vietato" >&2; exit 1; } || true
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
assert 'ROW_BUTTON_MIN_HEIGHT_DP' in main and 'ViewGroup.LayoutParams.MATCH_PARENT, 1f' in main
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
print('Layout Home/Altro/tasti + switch manuale + preload App/Registro/lingua + tema immersive OK')
PYEOF
grep -q 'privacy-channel:beta' "$SCRIPT_DIR/app/src/main/java/it/privacy/app/PrivacyRules.kt"
if grep -R -qiE 'canary|DebugLog' "$SCRIPT_DIR/app/src/main/java"; then echo "Log diagnostico/canary vietato in beta" >&2; exit 1; fi
(cd "$SCRIPT_DIR/libs" && sha256sum -c SHA256SUMS)
LIBS_CP="$(ls "$SCRIPT_DIR"/libs/shizuku-*.jar | paste -sd: -)"
LIBS_JARS=($(ls "$SCRIPT_DIR"/libs/shizuku-*.jar))
WORK="$(mktemp -d)"; trap 'rm -rf "$WORK"' EXIT
"$BT/aapt2" compile --dir "$SCRIPT_DIR/app/src/main/res" -o "$WORK/res.zip"
"$BT/aapt2" link -o "$WORK/unsigned.apk" -I "$ANDROID_JAR" --manifest "$SCRIPT_DIR/app/src/main/AndroidManifest.xml" \
  --java "$WORK/gen" --version-code "$VERSION_CODE" --version-name "$VERSION_NAME" \
  --min-sdk-version 29 --target-sdk-version 34 "$WORK/res.zip"
mkdir -p "$WORK/classes" "$WORK/dex"
R_JAVA="$(find "$WORK/gen" -name 'R.java' | head -n1)"
"$JAVAC" -source 17 -target 17 -d "$WORK/classes" "$R_JAVA"
KT=($(find "$SCRIPT_DIR/app/src/main/java" -name '*.kt' | sort))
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
"$BT/aapt2" dump permissions "$OUT"
unzip -p "$OUT" classes.dex > "$WORK/classes.dex"
grep -a -q 'privacy-channel:beta' "$WORK/classes.dex" && echo "Marker beta dex OK"
grep -a -q "$VERSION_NAME vc$VERSION_CODE" "$WORK/classes.dex" && echo "Label dex OK"
sha256sum "$OUT"; ls -l "$OUT"
