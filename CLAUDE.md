# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## What this is

An Android OBD-II scanner app (`app/`, Compose + Material 3) and the open-source Kotlin library it
is built on (`obd/`), for ELM327-compatible adapters over Bluetooth Classic and Bluetooth LE. The
library is published as `io.github.al0new0lf.obd` (version in `gradle.properties`, `OBD_VERSION`) to
a Maven repository on GitHub Pages (`https://al0new0lf.github.io/obd-kotlin/maven`, files on the
`maven-repo` branch), not Maven Central: Central's free tier allows too few releases a month, so
only `0.2.0` is there. Its public repo/docs live under the name `obd-kotlin`.

## Commands

The Gradle daemon runs on JDK 25 (auto-provisioned via `gradle/gradle-daemon-jvm.properties`). On
Windows use `gradlew.bat`. Configuration cache is on.

```shell
./gradlew check                 # all unit tests + Android lint + public API check (what CI runs)
./gradlew :app:assembleDebug    # build the app (CI also does this)
./gradlew :app:installDebug     # install on a connected device
./gradlew :dokkaGenerate        # library API docs -> build/dokka/html
./gradlew publishToMavenLocal   # all library artifacts/POMs/javadoc jars into ~/.m2, unsigned
./gradlew publishAllPublicationsToGithubPagesRepository  # the release's repo layout into build/maven-repo
./gradlew updateKotlinAbi       # accept an intended public API change in obd/*/api/*.api
```

Per-module tests (KMP modules only have a JVM target, so their tests run as `jvmTest`):

```shell
./gradlew :obd-core:jvmTest
./gradlew :obd-simulator:jvmTest
./gradlew :obd-signalsets:jvmTest
./gradlew :obd-android:testDebugUnitTest
./gradlew :app:testDebugUnitTest

# single class, or a method with ClassName.methodName (wildcards allowed)
./gradlew :obd-core:jvmTest --tests "io.github.al0new0lf.obd.FrameParserTest"
./gradlew :app:testDebugUnitTest --tests "io.github.al0new0lf.carscanner.trip.TripCsvTest"
```

## Module layout and boundaries

Gradle project paths don't match directories: `:obd-core` → `obd/core`, `:obd-android` →
`obd/android`, `:obd-simulator` → `obd/simulator`, `:obd-signalsets` → `obd/signalsets` (see
`settings.gradle.kts`).

- **`obd/` must never depend on `app/`.** It is designed to be split out with
  `git subtree split --prefix=obd` and keeps its own `LICENSE` and `README.md`.
- **`obd-core`** is Kotlin Multiplatform (JVM target only for now). `commonMain` must not use
  `java.*` or Android APIs; JVM-only code (e.g. `StreamTransport`) goes in `jvmMain`.
- **`obd-android`** is an Android library with `minSdk 23` (the app is `minSdk 31`); don't raise it
  casually. It depends on `obd-core` via `api`.
- **`obd-simulator`** is KMP and exposes `obd-core` via `api`.
- **`obd-signalsets`** is KMP, exposes `obd-core` via `api`, and reads OBDb signal sets (JSON tree
  API of kotlinx-serialization, no compiler plugin). It ships no OBDb data: that data is CC BY-SA
  4.0, and the only copy in the repo is the test excerpt in `src/jvmTest/resources/obdb`, with its
  attribution README.
- All `obd-*` modules use `explicitApi()`, so public declarations need explicit visibility and KDoc.
- Maven coordinates, POM metadata, Dokka and signing for all `obd-*` modules are configured once in
  the root `build.gradle.kts` `subprojects {}` block; each module only sets its `description`.
- AGP 9 with built-in Kotlin (no `kotlin-android` plugin). Because Kotlin's ABI validation and Dokka
  don't see AGP 9's built-in Kotlin compilation yet, `obd/android/build.gradle.kts` wires both up by
  hand (standalone binary-compatibility-validator tasks on release classes; manual Dokka source set).
  Keep the task names (`checkKotlinAbi`, `updateKotlinAbi`) consistent with the KMP modules.

## Library architecture (`obd-core`)

Layers, bottom to top:

1. **`ObdTransport`** — a suspend byte pipe (`write`/`read`/`close`). `read` must be cancellable:
   timeouts are implemented by cancelling it. Implementations: `BluetoothConnector` (SPP),
   `BleConnector` (GATT, with known adapter layouts in `BleProfile.KNOWN`, 20-byte write chunks),
   `StreamTransport` (JVM streams), `SimulatedElm327`.
2. **`Elm327`** — serialises commands with a `Mutex` and runs each exchange in `NonCancellable`, so
   a reply is always read to the `>` prompt even if the caller is cancelled. After a timeout it is
   marked desynchronised and swallows the late reply before the next command. This is what prevents
   the "replies shifted by one" bug — preserve it when touching this code.
3. **`FrameParser`** — headers are on (`ATH1`), so replies are split per ECU address; CAN ISO-TP
   multi-frame reassembly, padding, and `7F xx 78` (response pending) are handled here. Legacy
   protocols (ISO 9141, KWP, J1850) are parsed but untested on real cars.
4. **`ObdClient`** — `connect()` (reset, protocol detection trying CAN 11-bit/500k first, then auto;
   supported PIDs, VIN), `readPid`, `readTroubleCodes`, `readFreezeFrame`, `readReadiness`,
   `clearTroubleCodes`, low-level `request(...)` and raw `sendRaw`. Decoders/tables live in `Pids`,
   `Readiness`, `DtcDescriptions`.

**Write guard:** state-changing services (clear codes, mode 08, UDS writes/routines/resets/security
access) and unsafe AT commands throw `WriteNotAllowedException` unless
`ObdOptions(allowWrites = true)`. `sendRaw` and `client.elm` go through the same guard (an `Elm327`
created without a client has none). Anything new that changes
the car's state must stay behind this guard and must ask the user in the app. Bypasses are treated
as security issues (`SECURITY.md`).

Values are decoded to numbers and formatted locale-independently (always `.` as the decimal
separator).

## App architecture (`app/`)

- **`CarScanner`** (`ui/CarScanner.kt`) is the single state holder: connection, live polling, trip
  recording, diagnostics, console. It exposes one `StateFlow<UiState>`. It is **application-scoped**
  (owned by `CarScannerApplication`), not a ViewModel, so a trip keeps recording after the activity
  finishes. `CarScannerViewModel` is a thin attach/detach shim; when the last UI detaches and no trip
  is recording, the adapter is disconnected.
- The app creates `ObdClient` with `allowWrites = true`; the Codes screen asks for confirmation
  before clearing, and the Console before any command that `ObdClient.isWrite` says changes the car.
- **Polling** runs only while the Live tab is visible *or* a trip is recording. Each round re-reads
  which PIDs to poll (visible ∪ recorded), so hide/show takes effect immediately. `ObdException`
  on a single PID shows a placeholder; `ConnectionLostException` starts an automatic reconnect.
- **Reconnect**: `AdapterLink` (`obd/AdapterLink.kt`, no Android dependencies, unit-tested against
  `SimulatedElm327` and `ReplayTransport`) reopens the same adapter with a fresh `ObdClient` and full
  handshake, backing off per `ReconnectPolicy`. Clients of a dropped connection are cut off so a
  late request can't land in the new handshake. One `RecordingTransport` spans all reconnections,
  so the session log shows the `LOST` and what followed. A recording trip stays open across the gap.
- Candidate dashboard PIDs are in `obd/LivePids.kt` (`DASHBOARD_PIDS`), filtered by what the ECU
  reports supported; user order/visibility persists in `DashboardPrefs` (SharedPreferences).
- **Trips**: `TripRecordingService` is a `connectedDevice` foreground service that only keeps the
  process alive; `CarScanner` does the polling and writes rows through `TripRecorder`/`TripCsv` into
  `filesDir/trips` (`TripStore`). Export uses the system "Save as" dialog.
- **Backup**: `res/xml/data_extraction_rules.xml` keeps all of the app's data out of Android's cloud
  backup, because the README promises that nothing leaves the phone on its own (`BackupRulesTest`). A
  direct copy to a new phone takes everything.
- **Car data** (`obdb/`): OBDb signal sets are downloaded on demand, never bundled (CC BY-SA data;
  the screen shows the credit). `ObdbStore` lists the OBDb organisation's repositories through the
  GitHub API (cached a week) and fetches a car's `signalsets/v3/default.json` from
  raw.githubusercontent.com into `filesDir/obdb`; `readCarData` reads through `obd-signalsets` and
  remembers, per connection, modules that don't answer and requests that were refused. These are
  the app's only network requests besides the adapter's.
- **Settings** (`SettingsScreen`, opened from the top bar, not a tab) persist in `SettingsPrefs` and
  live in `UiState.settings`. The language is not stored there: it is Android's per-app language
  (`LocaleManager`), so the system setting and ours agree. Android 12 doesn't have it: the setting is
  hidden there and the app follows the phone's language. Theme and wallpaper colours are applied
  in `MainActivity`, which also sets the system bar icons to match.
- **Units**: the library and the OBDb decode to metric, and the state (live values, history, trip
  CSV) stays metric. Values are converted only when shown, with `Units` (`ui/Units.kt`, pure and
  unit-tested) read from `LocalUnits`; sentences with a distance take `DistanceUnit.text(km)`, and the
  used-car check is rebuilt when the distance unit changes. Use these for any new value with a unit.
- Screens are in `ui/screens/`, tabs defined by `AppTab` in `CarScannerApp.kt`. Gauges and charts
  keep their math in pure files (`GaugeSpec.kt`, `ChartMath.kt`) that have unit tests.
- Demo adapters on the Connect screen use `SimulatedElm327(DemoScenario...)`, so the whole app works
  without a car.
- **Translations**: English (`values`), French (`values-fr`), Arabic (`values-ar`, right to left).
  Every user-visible string is a resource, in one `strings_<area>.xml` per screen. Placeholders are
  always `%1$s` and arguments are passed as they are, so numbers keep 0-9 digits and `.` decimals.
  Text made outside Compose (`CarScanner`'s messages, used-car findings) is a `UiText` (resource id
  and arguments), put into words when shown; unit tests resolve it from the XML files (`XmlStrings`),
  and `TranslationsTest` checks keys, placeholders and plural forms across languages. The library
  speaks English: monitor names, connection steps and demo scenarios are matched to resources in
  `LibraryText.kt`; DTC descriptions and OBDb names stay English. The session log, the adapter
  report (for the maintainer) and the trip CSV stay English in every language.
- **Releases**: signed APKs on GitHub Releases, built by `.github/workflows/app-release.yml` from a
  tag `app-vX.Y.Z` matching `APP_VERSION` in `gradle.properties` (`versionCode` is derived from it).
  The signing key only comes from secrets / Gradle properties; never commit a keystore. Only the
  release build goes through R8 (rules in `app/src/main/keepRules`), so CI and the release workflow
  start it on Android 12 and 17 emulators (`start-app.yml`, which runs `.github/scripts/start-app.sh`).
  That covers the first screen only: try the rest by hand when a change could break under R8.

## Conventions

- Add tests for behaviour changes. Protocol behaviour can usually be tested against
  `SimulatedElm327`; when fixing a clone-adapter quirk, add a test using the adapter's actual reply.
- Public API changes in `obd/` fail `checkKotlinAbi`. If intended, run `updateKotlinAbi` and commit
  the `.api` file with the change; avoid breaking changes unless agreed. Update `obd/README.md` when
  user-facing library behaviour changes.
- Implement from SAE J1979 / ISO 15031-5 and the ELM327 datasheet, but don't copy text or tables;
  DTC descriptions are written in the project's own words.
- Out of scope: manufacturer-specific modules (ABS, airbag, coding) and writes beyond what the guard
  already allows.
- The VIN is personal data (EU): don't log it or put it in fixtures/screenshots unredacted.
- Comments explain why, not what. Official Kotlin code style.
- Conventional Commits: `type(scope): summary`, types `feat fix docs refactor test build ci chore`,
  scopes `app`, `obd` (several library modules), `obd-core`, `obd-android`, `obd-simulator`,
  `obd-signalsets` (omit for
  repo-wide). Breaking library changes use `!`. Branch per change (`feat/...`, `fix/...`, `docs/...`,
  `ci/...`, `chore/...`) off `main`; merge commits read `merge: <branch> into main`. Don't bump
  versions in feature branches.
- Releasing the library: set `OBD_VERSION` (no `-SNAPSHOT`) and the version in `obd/README.md` on
  `main`, then push an annotated tag `obd-vX.Y.Z`; `.github/workflows/release.yml` verifies the tag
  matches, runs `check`, commits the signed artifacts to the `maven-repo` branch and deploys Pages
  (docs plus that whole branch under `/maven`: a deployment replaces the site, so never deploy Pages
  without it). Released versions are immutable; never edit `maven-repo` by hand. Details in `CONTRIBUTING.md`.
