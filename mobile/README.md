# Squirrel phone app

Kotlin Multiplatform: one Compose UI and one backup engine for Android and iOS.

- `shared/`: the generated API client, sign-in and token refresh, the SQLite upload queue, hashing and
  the sync engine, plus the platform parts (MediaStore and WorkManager on Android; PhotoKit, the
  background URLSession and BGTaskScheduler on iOS, written in Kotlin/Native).
- `theme/`: the design system, generated from `web/src/lib/styles/tokens.css` (`MASTER.md` governs it).
- `ui/`: the shared screens, and the `SquirrelKit` framework the iOS app links.
- `androidApp/`: the Android app. `iosApp/`: the Xcode project, a thin Swift host for the Compose UI.

Design and decisions: `docs/plans/2026-11-16-phase-6-kmp-app.md`.

## Prerequisites

- **JDK 21.** Gradle's toolchain is pinned to 21 (`gradle/libs.versions.toml`, `jvm-toolchain`) and
  never downloads one (`org.gradle.java.installations.auto-download=false`): install a JDK 21
  (Temurin, for example) and let Gradle find it, or point `JAVA_HOME` at it.
- **Gradle** comes with the wrapper (`./gradlew`, Gradle 9.7.1). Kotlin 2.4.21, AGP 9.3.3,
  Compose Multiplatform 1.12.2.
- **Android SDK** with platform 37 (`compileSdk`; the app targets 36, minimum 29). Set `sdk.dir`
  in `mobile/local.properties` or `ANDROID_HOME`.
- **iOS only:** a Mac with Xcode. Kotlin 2.4.21 officially supports Xcode 26.4; the app is
  developed and tested with Xcode 27 on the iPhone 17 simulator.

Run every Gradle command from `mobile/`.

## Send with Squirrel (system share sheet)

Any file shared to "Squirrel" from another app goes into a folder of one's own (Files › Sent,
created when missing, or a folder picked on the screen), then is shared read-only with one person:
a friend in one tap, or a username. Android: `ShareActivity` (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`,
any type). iOS: the `SquirrelShare` Share extension, which shows the same Compose screen
(`ui/.../send/`).

The extension signs in as the app does through the App Group `group.app.squirrel.ios`: the refresh
token lives in it (Keychain access group) and so does the database (an older install's database and
token move into it on the first launch). A device build needs a team that has this App Group (Xcode's
automatic signing registers it); the simulator needs nothing.

## Build and test

    ./gradlew build                          # every JVM/Android build and test
    ./gradlew :shared:checkApiClient         # the generated client still matches openapi.json
    ./gradlew :androidApp:testDebugUnitTest :androidApp:lintDebug
    ./gradlew :androidApp:assembleDebug      # androidApp/build/outputs/apk/debug/androidApp-debug.apk

The iOS targets are configured but built only when asked, so Android builds stay fast:

    ./gradlew -Psquirrel.ios=true :shared:iosSimulatorArm64Test :ui:iosSimulatorArm64Test

The native theme is generated from the web tokens; after changing `tokens.css`, run
`pnpm gen:native-tokens` in `web/` (CI runs `pnpm check:native-tokens` and fails on drift).

## LS-DO: drive the debug app from a script or an agent

LS-DO is the [lsdo](https://github.com/axellaffite/lsdo) library (Maven Central,
`io.github.axellaffite.lsdo`, version in `gradle/libs.versions.toml`). Debug builds serve the screens on show on the phone's loopback (port 8765): each one lists its
state and the actions available now (ls), and runs one (do) through the same ViewModel calls as
the UI. `scripts/lsdo` forwards the port over adb:

    scripts/lsdo ls                                   # every screen: state + actions with JSON schemas
    scripts/lsdo do files enter '{"id":"<folder id>"}'
    scripts/lsdo do files create_folder '{"name":"Taxes"}'
    scripts/lsdo do files up                          # refused at the top: the answer says why
    scripts/lsdo do app go_to '{"tab":"files"}'       # the bottom bar, anywhere once signed in
    scripts/lsdo do files top                         # back to the top level of the browser

`scripts/lsdo ui` prints what is rendered, one element per line (`button "Add to Documents"
[click]`, `tab "Files" {selected}`, `textfield "Password" = "••••" {password}`); `ui bounds` adds
positions, `ui json` the tree. It is Compose's semantics tree on Android (every window: dialogs and
popups too) and the UIKit accessibility elements Compose builds on iOS (positions in points). It
shows no colors, images, truncation or overlap: those need a screenshot.

`scripts/lsdo catalog` lists every LS-DO screen, shown or not (name, what it is and how to reach
it, its actions); `catalog <screen>` gives one in full (each action's meaning, when it applies, its
parameters, and the state's shape). Without a device: `mobile/lsdo-catalog/` (`index.json`, then one file per screen),
generated from `ui/.../LsDoScreens.kt` by `./gradlew :ui:lsdoCatalog`; `jvmTest` fails when it is
stale. A screen added to LS-DO is added to `LsDoScreens`.

With `LSDO_TRACE=<dir>`, each do also saves `step-N.json` (intent, answer, the UI after it) and
`step-N.png`. The `lsdo-verifier` agent (`.claude/agents/`) reads such a trace and reports, step by
step, whether the UI matches the state and the action, and which steps need a screenshot (it opens
those itself).

A do answers once the screen is idle, with every screen's new state. Each screen lists the
actions available now, and under `unavailable` those that exist but make no sense in this state. Every request needs an
`X-LsDo` header (the script sends it), so a web page on the phone cannot drive the app. To add a screen: make its
state `@Serializable`, give it a `@Serializable` sealed intent type (`@SerialName` = action name,
`@Doc` = description), implement `LsDoScreen` in its ViewModel and call `RegisterLsDo(name, vm)`
in its composable (`ui/files/FilesLsDo.kt` is the example). `lsdo-compose` (the contract) ships
everywhere; `lsdo-runtime-compose` (registry, server, UI capture) is `debugImplementation` only, and
`:androidApp:checkReleaseHasNoLsDo` (part of `check`) fails if it reaches the release build.

iOS: Kotlin/Native has no debug source sets, so `ui/build.gradle.kts` decides when Gradle
configures. Xcode's Debug configuration (or `-Psquirrel.lsdo=true`) builds `src/iosLsDo`, which
starts the server, and adds the runtime; anything else builds the empty `src/iosNoLsDo`. A release
link fails if the runtime got into the binary anyway, and `-Psquirrel.lsdo=true` with
`CONFIGURATION=Release` fails at once. The simulator shares the Mac's loopback, so no forwarding:

    LSDO_URL=http://127.0.0.1:8765 scripts/lsdo ls

A real iPhone needs the port forwarded over USB first (`iproxy 8765 8765`, from libimobiledevice).

## Android: install the debug app

With a phone in developer mode (Settings › About phone, tap the build number seven times):

- **USB:** enable USB debugging, plug the phone in and accept the prompt, then

      ./gradlew :androidApp:installDebug
      # or: adb install -r androidApp/build/outputs/apk/debug/androidApp-debug.apk

- **Wi-Fi (Android 11+):** in Developer options › Wireless debugging, choose "Pair device with
  pairing code", then on the computer (same network):

      adb pair <phone-ip>:<pairing-port>     # enter the six-digit code
      adb connect <phone-ip>:<port>          # the port shown on the Wireless debugging screen
      ./gradlew :androidApp:installDebug

`adb devices` lists what is connected. The app is `app.squirrel.android`.

### Which address to type in the app

- **Emulator:** the emulator cannot reach the host through `10.0.2.2` behind a proxy; forward the
  port instead and use `http://localhost:<port>`:

      adb reverse tcp:8080 tcp:8080

- **Phone:** the computer's LAN address, e.g. `http://192.168.1.10:8080`. Plain HTTP is accepted only
  for home and VPN addresses (private ranges, Tailscale, `.local`/`.lan`/`.home.arpa`, loopback); any
  other server needs HTTPS. The server must listen on that interface (`SQUIRREL_BIND=0.0.0.0:8080`).

## Music and Android Auto (Android)

The Music tab plays through `SquirrelMusicService` (media3 `MediaLibraryService`); the app, the
media notification and Android Auto are controllers of the same session, so they share one queue.
Streams use the device token (own server only) and a 512 MB cache keyed by the track's content
version; albums and playlists downloaded for offline listening live in a separate, never-evicted
cache (`filesDir/music-downloads`), Wi-Fi only per download if chosen. Everything goes at sign-out.

**Android Auto with a sideloaded build.** Android Auto lists only apps from Play until told
otherwise (its log says `CAR.VALIDATOR: Package DENIED; failed all other checks [app.squirrel.android]`):

1. On the phone, open Android Auto's settings (search "Android Auto" in Settings; on a Samsung:
   Settings › Connected devices › Android Auto), scroll to "Version" and tap it ten times:
   developer mode is on.
2. In the menu (⋮) › Developer settings, enable **Unknown sources**.
3. Restart Android Auto (force-stop it, or reconnect to the car): it reads its app list, and
   remembers a media app that failed to connect, until it starts again.
4. Sign in to Squirrel; it then shows in the car's media apps.

**What the car shows.** Home: the playlists last played on this phone (the app or the car;
recorded on the phone, `music_recent_playlist`, at most 20 kept and 5 shown), the albums added
last, then Favourites when there are some, each section as a grid row. A playlist opens on Play
(in order) and Shuffle (from a random track) rows, drawn by `CarIcons` as round buttons in the
dark scheme's accent and tint, then its tracks. The player has Shuffle and Repeat (off → all →
this track) buttons (`PlayerButtons`): media3 hands the car only buttons allowed in the overflow
slot. Covers are cropped to a centred square with rounded corners (`CarArt`), since many files
carry wide artwork between coloured bands.

**Testing without a car: the Desktop Head Unit (DHU).** Install it from the SDK Manager (SDK Tools ›
"Android Auto Desktop Head Unit Emulator"), then:

    # phone: Android Auto › ⋮ › Start head unit server (developer mode, above)
    adb forward tcp:5277 tcp:5277
    $ANDROID_HOME/extras/google/auto/desktop-head-unit

Check: Squirrel in the media apps; Home (Recently played, Recently added), Playlists (Play and
Shuffle on top of each), Library (Artists → albums → tracks; Albums) and
Downloaded browse, albums as a grid and tracks as a list, with covers; search (the magnifier) finds
artists, albums and tracks; a track plays its album from it; the DHU's voice ("play Discovery on
Squirrel", type `mic play Discovery` in the DHU console) plays it; with the server out of reach
(Tailscale off) the pages show what is downloaded. Covers come from
`content://app.squirrel.android.artwork/<track id>?look=square` (the car caches covers by address,
so a new look gets a new `look`) and the Play and Shuffle buttons from `…/artwork/icon/<name>`;
both answer only this app and the media controllers connected to the session (the car app, the
system). After the app is reinstalled, Android Auto may keep showing "Squirrel isn't working"
until it restarts.

## iOS: run on the simulator

    open iosApp/iosApp.xcodeproj           # scheme iosApp, any iPhone simulator, Run

or from the command line:

    xcodebuild -project iosApp/iosApp.xcodeproj -scheme iosApp \
      -destination 'platform=iOS Simulator,name=iPhone 17' build
    xcrun simctl install booted <DerivedData>/Build/Products/Debug-iphonesimulator/iosApp.app
    xcrun simctl launch booted app.squirrel.ios

The "Compile Kotlin" build phase runs `:ui:embedAndSignAppleFrameworkForXcode -Psquirrel.ios=true`
before Swift compiles, so Xcode always links a fresh `SquirrelKit`. The simulator reaches a server on
the Mac as `http://localhost:<port>`. Test photos: `xcrun simctl addmedia booted <files>`; photo
access without the prompt: `xcrun simctl privacy booted grant photos app.squirrel.ios`.

XCTests (the Keychain store, PhotoKit, the background transport, end to end):

    xcodebuild test -project iosApp/iosApp.xcodeproj -scheme iosApp \
      -destination 'platform=iOS Simulator,name=iPhone 17'

`xcodebuild test` prints "Test Suite 'All tests' passed" and may linger for minutes afterwards;
the results are final at that line.

### A real iPhone

The project has no team set, so it runs only on the simulator until you sign it:

1. Xcode › Settings › Accounts: add your Apple Account (a free account works; apps then expire after
   7 days).
2. Target iosApp › Signing & Capabilities: keep "Automatically manage signing", choose your team,
   and change the bundle identifier if `app.squirrel.ios` is taken (it must be unique to the team).
3. On the iPhone: enable Developer Mode (Settings › Privacy & Security), connect it, select it as
   the run destination, Run. The first time, trust your developer certificate in
   Settings › General › VPN & Device Management.

Background backups need the "Background Modes" capability (fetch, processing) that the project
already declares in `Info.plist`; nothing else is needed for a development build.

## End-to-end tests against a throwaway server

`scripts/mobile-e2e-server.sh` starts a Squirrel on port 8188 with its own database on the dev
Postgres (localhost:55432, database `squirrel_mobile_e2e…`), its own data directory and one user:

    docker compose -f ../deploy/docker-compose.dev.yml up -d --wait
    scripts/mobile-e2e-server.sh start     # prints the address, user and password
    scripts/mobile-e2e-server.sh stop      # stops it and drops everything

`SQUIRREL_MOBILE_E2E_PORT`, `SQUIRREL_MOBILE_E2E_DB` (must start with `squirrel_mobile_e2e`) and
`SQUIRREL_MOBILE_E2E_STATE` override the defaults. Then:

- **Android** (emulator or phone, after `adb reverse tcp:8188 tcp:8188`):

      ./gradlew :androidApp:connectedDebugAndroidTest \
        -Pandroid.testInstrumentationRunnerArguments.squirrelServer=http://localhost:8188

- **iOS** (photos added and access granted as above):

      TEST_RUNNER_SQUIRREL_SERVER=http://localhost:8188 xcodebuild test \
        -project iosApp/iosApp.xcodeproj -scheme iosApp \
        -destination 'platform=iOS Simulator,name=iPhone 17'

Both tests skip without a server.

## Where the app keeps things

- **Refresh token:** Android, encrypted with an Android Keystore key in the app's database; iOS, the
  Keychain (`AfterFirstUnlockThisDeviceOnly`, never synchronised). The access token stays in memory.
- **Queue and settings:** the app's SQLite database (SQLDelight), forgotten at sign-out except the
  server address and backup preferences.
- **Caches:** thumbnails, and originals downloaded to open or share, are cleared at sign-out (iOS
  also clears opened files at launch).
