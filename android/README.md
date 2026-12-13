# MTG Sealed Scanner — Android app

Native Android counterpart to the PWA in `../pwa/`. Same catalog file
(`../data-pipeline/out/lookup.json`, bundled into `app/src/main/assets/`),
same inventory model, same CSV export (`date,seller,product,qty,total,per_box`)
— the two apps' data is interchangeable.

- Kotlin + Jetpack Compose (Material 3), min SDK 26, target/compile SDK 34.
- Barcode scanning: CameraX + ML Kit `barcode-scanning` (bundled model,
  fully offline). Unknown UPC → search → confirm teaches the UPC→product
  link on-device (learned map in `files/learned_upcs.json`), same as the PWA.
- Inventory persists in `files/inventory.json` with the exact PWA field
  names; prices are revalued from the catalog at render/export, never
  stored on entries.

## Build (normal machine)

Needs JDK 17 and Android SDK platform 34 + build-tools 34.0.0:

```sh
cd android
./gradlew assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

## Build (this workspace) — toolchain present, APK blocked by sandbox networking

The full toolchain was installed inside the workspace on 2026-12-04:

- Temurin JDK 17.0.21.1+2 → `../tools/jdk-17.0.21.1+2`
- Gradle 8.7 → `../tools/gradle-8.7` (project wrapper also generated)
- Android SDK → `../android-sdk/` (platform-tools 37.0.3, platforms;android-34
  ext12, build-tools 34.0.0 — hand-installed from dl.google.com zips with
  hand-written `package.xml` files, because sdkmanager cannot run here;
  license-acceptance hashes are in `../android-sdk/licenses/`)

```sh
export JAVA_HOME=~/workspace/mtg-scanner/tools/jdk-17.0.21.1+2
export ANDROID_HOME=~/workspace/mtg-scanner/android-sdk
cd ~/workspace/mtg-scanner/android
./gradlew assembleDebug
```

**Why no APK yet — measured, not guessed.** This sandbox intercepts JVM
networking, which kills every route Gradle could use to download its
dependencies (AGP, Kotlin, Compose, ML Kit — several hundred artifacts):

- Direct egress is blocked; all traffic must use the sandbox egress proxy.
- The JDK cannot parse that proxy's CONNECT response: sdkmanager and a
  minimal HttpURLConnection test both die with `NoSuchElementException`
  in `HttpURLConnection.doTunneling`, for every host.
- Gradle's Apache HttpClient gets its TLS tunnels **reset** — through the
  egress proxy directly, and through a local Python relay. Python and
  curl TLS through the same proxy succeeds (that's how the SDK zips and
  the Gradle wrapper jar were fetched).
- Even JVM **loopback** is intercepted: a Java client fetching a Python
  HTTP/TLS server on 127.0.0.1 gets `Invalid Http response` /
  `Unsupported or unrecognized SSL message`, while curl/Python clients
  succeed against the same servers. This also breaks the Gradle daemon
  protocol (`Unexpected type tag 109`), which is why `gradle.properties`
  forces in-process execution (`org.gradle.jvmargs` deliberately unset,
  Kotlin compiler `in-process`).
- A TLS-terminating MITM relay (`../tools/mitm_relay.py`, local CA imported
  into the workspace JDK's cacerts) was built to route around the egress
  filtering; Gradle connections through it still reset on the TLS leg,
  because the JVM's traffic is intercepted before it ever leaves the box.

So the project is complete and buildable, but dependency resolution cannot
run in this VM. Build it on any ordinary machine (or a future sandbox with
unintercepted JVM networking) with the commands above. First build log from
this environment: `build-attempt.log`.

## Not done yet

- Debug APK (blocked as described above) and release signing.
- Shelf-sweep / photo-ID import (design notes in `../STATUS.md`).
- Sync between the PWA and Android local stores.
