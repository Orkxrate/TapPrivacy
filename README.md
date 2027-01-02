# Tap Privacy

Simple Android privacy toggles for camera, microphone and location, with
automation for the apps you choose.

> **Requirement — read this first:** the Privacy side of Tap Privacy
> (camera / microphone / location toggles and per-app automation) works
> **only with root or Shizuku**. Without root or Shizuku the system
> privacy toggles cannot be moved, so that part of the app will not work.
> The call filter and the app-call notification filter work without root
> or Shizuku.

Android already has built-in privacy toggles, but not everyone knows
about them, and turning the microphone back on for every call is
annoying. Tap Privacy makes them clear and automatic:

- **Home:** on/off switches for camera, microphone and location, with
  the real system state shown in real time. Selected = sensor off for
  every app; deselected = sensor back on immediately.
- **Per-app automation, your choice:** only the apps you pick recall
  the sensors you select while they are in the foreground (Phone
  recalls only the microphone by default, with its own switch in
  Apps); when the app closes, the sensor turns off again. "Never
  automatic" exceptions are respected also during calls. Background
  navigation (for example Maps with the screen off) keeps location
  only for a chosen app with location selected, using the ongoing
  navigation notification category as the real signal: this needs
  notification access, and only the category is read, never the
  content. Only Android's native global toggles are moved: app
  permissions are never removed or restored as a mechanism. The
  ongoing notification and Home always show the real system state:
  if Shizuku/root stops, they say so instead of claiming sensors
  are off.
- **Call filter** (not anti-spam): a single number or contact, unknown
  numbers and private/anonymous numbers, with Pass / Silence / Block;
  contacts and emergencies always pass. A private number cannot be
  discovered locally: if you want, the app guides you to an external
  service with carrier call forwarding and shows in the app the number
  that arrives from a notification or email source you choose, or pasted
  by hand. No API, login or scraping.
- **App calls:** for WhatsApp and other apps you choose, Pass / Silence /
  Block the call notification only — messages are never read. A
  silenced or blocked app call never opens the sensors. This is
  not a real phone-call rejection: the call inside the other app can
  continue until the caller hangs up or you answer or decline there.
- **Restore and backup** in Settings: snapshot, "Restore everything as
  before", export/import rule backups, reset rules. The automatic
  safety copy saves the global sensors as they were and is never
  overwritten by itself; replacing it is an explicit choice. After a
  restore, automation stays off until you turn it on again in Apps:
  selecting a sensor by hand does not restart the whole automation.
- **Support:** bug report, email support and donations, like Krylo
  Manager (email `app.krylo@gmail.com`).

Everything is local: no account, no cloud, no tracking. The **beta**
build has the INTERNET permission only for the in-app update channel
(checks GitHub `Orkxrate/TapPrivacy` releases at most once a day if you
leave automatic checks on, notifies you, downloads the APK to private
cache, verifies size/SHA-256/package/version, then you choose the
installer). The **stable** build has no INTERNET permission and no
in-app updater: updates come from the store or the GitHub page.
Full immersive, fluid animations, haptic feedback, Monet light/dark,
static three-sensor icon or dynamic Monet icon, languages
IT/EN/ES/FR/DE/PT (follows the system language, English if unsupported).

On first launch the app detects root/Shizuku and warns once that the
Privacy toggles and automation require root or Shizuku, while the call
and app-call filters work without them. The warning never blocks the
app and never appears again.

## Build

Requirements: JDK 17, Kotlin compiler, Android SDK (build-tools 34,
platform android-34), Python 3.

```sh
export JAVA_HOME=/path/to/jdk-17
export ANDROID_SDK_ROOT=/path/to/android-sdk
export KOTLIN_HOME=/path/to/kotlinc   # or kotlinc on PATH
./build.sh
```

Optional variables: `BUILD_TOOLS_VERSION`, `ANDROID_PLATFORM`,
`VERSION_CODE`, `VERSION_NAME`, `OUT_APK`, and `CHANNEL` (`beta`
default: INTERNET + install permission injected only into the staging
manifest; `stable`: no INTERNET, verified in the final APK).

Signing (optional): without a keystore the build produces an unsigned
APK. To sign, point to your own keystore outside the repository; the
password is passed only through the environment, never written in the
sources:

```sh
export KEYSTORE_PATH=/path/to/your.keystore
export KEY_ALIAS=your-alias
read -s KEYSTORE_PASSWORD && export KEYSTORE_PASSWORD
./build.sh
```

Never commit keys, passwords, tokens or `.env` files to the repository.

## License

GPL-3.0, see [LICENSE](LICENSE). The Shizuku libraries included in
`libs/` are MIT, see `libs/LICENSE-Shizuku-MIT.txt`.
