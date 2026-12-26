# Car Scanner

An Android OBD-II scanner app and the open-source Kotlin library it is built on, for cheap
ELM327-compatible adapters (Bluetooth Classic, Bluetooth LE and Wi-Fi).

> Work in progress. Developed against the built-in simulator; real-car testing is next.

## What's in this repository

| Path | What it is |
|---|---|
| [`obd/`](obd/) | The OBD library: `obd-core` (ELM327 driver, client, decoders, Wi-Fi transport; Kotlin Multiplatform), `obd-android` (Bluetooth Classic and LE transports), `obd-simulator` (an in-process ELM327 + engine ECU) and `obd-signalsets` (manufacturer values from OBDb signal sets). See [obd/README.md](obd/README.md). |
| [`app/`](app/) | The Android app (Jetpack Compose, Material 3), a client of the library. |

`obd/` is self-contained: it never depends on `app/`, so it can be split into its own repository
later.

## The app

- **Connect**: paired Bluetooth Classic adapters, a scan for Bluetooth LE adapters, Wi-Fi adapters
  (192.168.0.10:35000 by default, editable), and demo adapters backed by the simulator, so you can
  try everything without a car. Every connection's adapter traffic is recorded. "Send diagnostics"
  shares it (VIN masked) with the result, adapter and phone details, through the share sheet or as
  a pre-filled adapter report on GitHub, also after a failed connection. "Save session log" saves
  just the log, which replays as a test with the library's `ReplayTransport`.
  If the connection drops, the app reconnects by itself, retrying for up to two minutes; a trip
  being recorded continues in the same file.
- **Live**: a dashboard of live values with round gauges and live charts. Choose and reorder the
  tiles.
- **Codes**: stored, pending and permanent fault codes, with descriptions; clearing asks for
  confirmation first.
- **Modules**: scans for the car's modules (engine, gearbox, ABS, airbag…) at the standard OBD
  addresses and any address pairs you add, and shows what each one says about itself and its fault
  codes. Reading only.
- **Check**: a used-car check for buyers: fault codes, self-tests, signs that the codes were cleared
  recently and the other modules' codes, with a verdict and a report to share (VIN left out).
- **Car data**: values beyond the OBD standard (oil temperature, gear, battery state…), read with the
  definitions of the [OBDb](https://github.com/OBDb). Pick your car and its definitions are
  downloaded from GitHub; nothing is bundled with the app. Reading only.
- **Trips**: record a trip in the background (foreground service with a Stop button in the
  notification) and share it as CSV.
- **Console**: send raw ELM327 / OBD requests (e.g. `010C`). One that changes the car, such as `04`,
  asks for confirmation first.
- **Settings** (the gear in the top bar): language (Android 13 or later), theme and wallpaper
  colours, units (km or miles, °C or °F, kPa, bar or psi), keeping the screen on, the downloaded car
  data and the versions. Recorded trips stay in metric units whatever you choose.

The app is in English, French and Arabic. It follows the phone's language; from Android 13 on, the
Settings screen, or Android's per-app language setting, can choose another. Fault code descriptions
and the OBDb's value names are in English for now.

Requirements: Android 12 (API 31) or later and an ELM327-compatible adapter, Bluetooth or Wi-Fi (or
a demo adapter).

### Installing

Download `carscanner-X.Y.Z.apk` from the [latest release](https://github.com/aL0NEW0LF/obd-kotlin/releases/latest)
on the phone and open it; Android asks you to allow installs from your browser or file manager
first. Updates install over the previous version. The release notes give the signing certificate's
SHA-256 digest, so you can check the APK comes from this project (`apksigner verify --print-certs`).
To be notified of new versions, you can follow the repository's releases, or add it to an app such
as Obtainium.

## Building

You need a recent Android Studio. The Gradle daemon runs on JDK 25; Gradle downloads it
automatically if it is missing (`gradle/gradle-daemon-jvm.properties`).

```shell
./gradlew :app:installDebug   # build and install the app on a connected device
./gradlew check               # unit tests, Android lint, public API check of the library
./gradlew :dokkaGenerate      # library API docs, in build/dokka/html
```

The API docs of the latest library release are at <https://al0new0lf.github.io/obd-kotlin/>.

On Windows, use `gradlew.bat`. CI (GitHub Actions) runs `check`, builds the debug APK and the API
docs, and starts the release build on Android 12 and 17 emulators, on every push to `main` and on
every pull request.

## Safety

Use the app while parked, or let a passenger use it. Requests that change the car's state (such as
clearing fault codes) are refused by the library unless explicitly enabled; the app asks before
clearing codes.

## Privacy

Nothing is sent anywhere on its own: the app talks to the adapter, and diagnostics go only where you
send them. The one exception is the Car data tab: when you open the car list, pick a car or update
its definitions, the app downloads them from GitHub (github.com/OBDb), which sees your IP address and
which car you picked. Nothing read from the car is sent.

Android's cloud backup skips the app, so recorded trips and settings stay on the phone. They only move
along when you copy your data directly to a new phone.

The VIN is personal data in the EU, so redact it when you share logs, screenshots or trip files. Session
logs and diagnostics already have it masked (only the manufacturer code is kept); they hold no Bluetooth
address.

## Contributing

Contributions are welcome. Read [CONTRIBUTING.md](CONTRIBUTING.md) first, and see the
[roadmap](ROADMAP.md) for what's planned and where help is most useful. Everyone taking part is
expected to follow the [code of conduct](CODE_OF_CONDUCT.md).

Found a way to bypass the write guard, or another security issue? Report it privately, as
described in [SECURITY.md](SECURITY.md).

## License

[Apache License 2.0](LICENSE), for the app and the library. The library keeps its own copy in
[obd/LICENSE](obd/LICENSE), so it stays licensed if it is moved to its own repository.
