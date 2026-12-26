# OBD library for ELM327 adapters (Kotlin)

> Work in progress, `0.5.0` (see [Installation](#installation)). Tested against the built-in simulator;
> real-car testing is next. Maven group and package: `io.github.al0new0lf.obd`.

A Kotlin library for talking to cars through ELM327-compatible OBD-II adapters (Bluetooth, Wi-Fi,
USB), built for coroutines and for the quirks of cheap clone adapters.

| Module | What it contains |
|---|---|
| `obd-core` | ELM327 driver, `ObdClient`, reply parser, PID / fault code / readiness / freeze frame decoding, session recording and replay, `WifiConnector` (Wi-Fi adapters, JVM). Kotlin Multiplatform (JVM target today; no `java.*` in common code). |
| `obd-android` | Android transports: `BluetoothConnector` (Bluetooth Classic, SPP) and `BleConnector` + `BleScanner` (Bluetooth LE). |
| `obd-simulator` | `SimulatedElm327`: an in-process ELM327 + petrol engine ECU, to develop and test without a car. Gearbox, ABS, airbag, body and instrument cluster modules answer UDS read requests (session, tester present, identification, fault codes) and clearing, once addressed with `AT SH` (and `AT CRA` outside 7E8-7EF); `DemoScenario.moduleAddresses` lists them. |
| `obd-signalsets` | Reads manufacturer-specific values (odometer, oil temperature, gearbox data…) described by [OBDb](https://github.com/OBDb) signal sets: parses the files, picks the commands for a model year, sends them to the right module and decodes the replies. Contains no OBDb data. |

## Installation

Releases are published to a Maven repository on GitHub Pages, not to Maven Central (only `0.2.0` is
on Central). Add the repository, restricted to the library's group so Gradle doesn't look there for
anything else:

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://al0new0lf.github.io/obd-kotlin/maven") {
            content { includeGroup("io.github.al0new0lf.obd") }
        }
    }
}
```

```kotlin
// build.gradle.kts
dependencies {
    implementation("io.github.al0new0lf.obd:obd-core:0.5.0")
    implementation("io.github.al0new0lf.obd:obd-android:0.5.0")     // Android Bluetooth transports
    implementation("io.github.al0new0lf.obd:obd-signalsets:0.5.0")  // OBDb signal sets
    testImplementation("io.github.al0new0lf.obd:obd-simulator:0.5.0")
}
```

The artifacts are signed with the maintainer's GPG key (`.asc` files next to each artifact).

## Quick start

```kotlin
val transport = BluetoothConnector(bluetoothAdapter).connect("00:1D:A5:68:98:8B")
// or, Wi-Fi:         val transport = WifiConnector().connect()  // 192.168.0.10:35000
// or, without a car: val transport = SimulatedElm327(DemoScenario.IBIZA_RUNNING)

ObdClient(transport).use { client ->
    val info = client.connect { step -> println(step) }  // "Resetting adapter…", …
    println("${info.adapterVersion}, ${info.protocol}, VIN ${info.vin}")

    val rpm = client.readPid(0x0C)                        // PidValue(name = "Engine speed", text = "812", unit = "rpm")
    val live = client.readPids(listOf(0x0C, 0x0D, 0x05)) // one request on CAN (up to 6 PIDs): much faster
    val codes = client.readTroubleCodes()                 // stored, pending, permanent
    val readiness = client.readReadiness()                // emissions monitors, MIL
    val frame = client.readFreezeFrame()                  // engine values when the fault was set
    val volts = client.readBatteryVoltage()               // 14.1, measured by the adapter (also works before connect())
    codes.stored.forEach { println(DtcDescriptions.describe(it)) }
}
```

### Wi-Fi adapters

Wi-Fi ELM327 adapters create their own access point and listen on TCP, nearly always at
`192.168.0.10:35000` (the defaults of `connect()`). Join the adapter's network, then:

```kotlin
val transport = WifiConnector().connect()                  // or connect("192.168.1.10", 23)
ObdClient(transport).use { client -> /* same as above */ }
```

`WifiConnector` is in `obd-core` (JVM), so it also works on desktop, e.g. against an ELM327
emulator. On Android the app needs the `INTERNET` permission. The adapter's network has no internet
access, so Android may route the connection over mobile data instead: bind it to the Wi-Fi network
with `WifiConnector(socketFactory = network.socketFactory)`, where `network` comes from a
`NetworkRequest` with `TRANSPORT_WIFI`.

### Bluetooth LE adapters

Some adapters (Vgate iCar Pro BLE, Veepeak BLE+, OBDLink CX, many "BLE 4.0" clones) don't use
Bluetooth Classic and aren't paired in Android settings. Find them with a scan, then connect:

```kotlin
// Needs BLUETOOTH_SCAN for scanning and BLUETOOTH_CONNECT for connecting (Android 12+).
val device = BleScanner(context).scan()
    .first { it.name?.contains("OBD", ignoreCase = true) == true }
val transport = BleConnector(context).connect(device.address)
ObdClient(transport).use { client -> /* same as above */ }
```

`BleConnector` knows the GATT layouts used by common adapters (`BleProfile.KNOWN`: FFF0, FFE0 /
HM-10, the Vgate/OBDLink 128-bit service, 18F0). For anything else it picks a characteristic that
can notify and write. Pass your own `BleProfile` list for adapters it doesn't recognise. Writes are
sent in 20-byte chunks, so the default ATT MTU is enough.

### Other modules (UDS)

Beyond the OBD-II engine data, a car's other modules (gearbox, ABS, airbag, body…) can be read
with UDS (ISO 14229-1) on 11-bit CAN, if you know their addresses:

```kotlin
val abs = client.module(ModuleAddress(0x760, 0x768))   // request ID / reply ID
val id = abs.readIdentification()      // system name, part number, software and hardware numbers, serial
val codes = abs.readFaultCodes()       // UdsTroubleCode("C0035", failureType = 0, status = DtcStatus(0x28))
abs.startSession(UdsSession.EXTENDED)  // keep it there with abs.testerPresent()
val raw = abs.readIdentifier(0xF187)   // any data identifier; abs.request(...) for anything else
abs.clearFaultCodes()                  // needs ObdOptions(allowWrites = true)
```

To find out which modules answer, scan a list of address pairs. By default only the 8 pairs ISO
15765-4 reserves for emission-related ECUs (7E0 / 7E8 to 7E7 / 7EF) are tried; other modules need
their manufacturer's addresses. Only the given addresses are contacted, and the scan only reads:

```kotlin
val found = client.scanModules(ModuleAddress.OBD_ECUS + ModuleAddress(0x760, 0x768)) { checked, total -> }
found.forEach { println("${it.address} ${it.identification?.systemName}: ${it.faultCodes?.map { c -> c.code }}") }
```

An address that doesn't answer is asked twice. To know why it was left out, use
`scanModulesWithReport`: its `unanswered` list has the error of each attempt, so `NO DATA` (nothing
replied) can be told from a timeout (the adapter didn't finish its reply) or a bus error. `NO DATA`
doesn't prove the module is missing: it may use another address or sit behind a gateway.

In the same way, when `connect()` gets no answer from the car, `EcuNotRespondingException.attempts`
lists each protocol tried and its error, such as `BUS INIT: ...ERROR`.

Module requests can run while live data is polled: the client points the adapter at the module
(`AT SH`, `AT CRA`, and custom flow control for address pairs that aren't 8 apart) and back at all
ECUs (7DF) for OBD-II requests, holding the adapter until each request is answered. Module addresses
are manufacturer-specific; `ModuleAddress.ENGINE` (7E0 / 7E8) is the only standard one.
`readIdentification` leaves out the VIN on purpose. Adapters older than ELM327 v2.1 don't wait for
modules that answer "response pending", so slow modules may give `NO DATA` on them.

### Manufacturer data (OBDb signal sets)

Beyond standard OBD-II, the [OBDb](https://github.com/OBDb) documents what each make and model's
modules report: the real odometer, oil temperature, gearbox values and more. Each car has a
repository whose `signalsets/v3/default.json` (and files for particular model years) lists the
requests and how to decode their replies. `obd-signalsets` reads those files; it doesn't ship or
download any, so where an app gets them from is up to it:

```kotlin
val signalSet = SignalSet.parse(json)            // e.g. OBDb/Seat-Ibiza signalsets/v3/default.json
for (command in signalSet.commandsFor(modelYear = 2012)) {
    if (command.address == null) continue        // 29-bit, extended addressing or K-line: not supported yet
    val values = client.readSignals(command)     // module request, e.g. 714 / 77E 22 22 03
    values.forEach { println("${it.signal.name}: ${it.text} ${it.signal.unitSymbol}") }  // "Odometer: 15501 km"
}
```

Decoding follows the OBDb's rules (bit offset and length, byte order, sign, scaling, limits, values
marked unavailable, named states) and is checked against replies recorded by OBDb contributors. Only
read services are sent (01, 21 and 22); a command that needs a diagnostic session gets it first, and
the client's write guard still refuses the programming session. The VIN identifier (22 F190) is never
read this way. `SignalCommand.refreshSeconds` says how often a value is worth reading again, and
`SignalCommand.debug` marks values the OBDb contributors are still verifying.

OBDb data is licensed [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/) by the OBDb
contributors. An app that uses it must credit the OBDb, for example on its licenses screen
("Vehicle signal definitions from the OBDb (https://github.com/OBDb), by OBDb contributors, licensed
under CC BY-SA 4.0"), and the OBDb maintainers ask to be told before a product using their data
launches: see https://github.com/OBDb.

### Recording and replaying sessions

`RecordingTransport` wraps any transport and logs every byte sent and received, with timings.
The resulting `Transcript` saves as readable text. Attach it to an adapter report, or replay it with
`ReplayTransport` to turn a real-car session into a test that needs no car:

```kotlin
val recorder = RecordingTransport(transport)
ObdClient(recorder).use { client -> client.connect(); client.readTroubleCodes() }
File("ibiza-2012.txt").writeText(recorder.transcript().withVinRedacted().encode())

// Later, in a test:
val replay = ReplayTransport(Transcript.parse(File("ibiza-2012.txt").readText()))
ObdClient(replay).use { client ->
    assertEquals("ISO 15765-4 (CAN 11/500)", client.connect().protocol)
    assertEquals(listOf("P0301"), client.readTroubleCodes().stored)
}
```

```text
obd-transcript 1
# TX: sent to the adapter. RX: received from it. Times in ms from the start.
  0 TX "ATZ\r"
602 RX "ATZ\r\rELM327 v2.1\r\r>"
609 TX "ATE0\r"
621 RX "ATE0\rOK\r\r>"
```

Replay is strict: the client must send exactly the recorded requests in order, or it throws
`TranscriptMismatchException` (not an `ObdException`, so no fallback hides it). A replay can stop
early: replaying only `connect()` from a longer session is fine. Each reply is readable as soon as
the request before it is written. Pass `useRecordedTiming = true` to keep the recorded delays, e.g. to
reproduce a timeout; in `runTest` they run in virtual time.

## What it does differently

- **Cancellation-safe.** Once a request is on the wire, its reply is always read to the `>` prompt,
  even if the caller is cancelled (e.g. a screen closes). Otherwise every later reply is shifted by
  one: the classic "my RPM shows the coolant temperature" bug.
- **Several ECUs.** Headers are on (`ATH1`), so replies from the engine, gearbox, ABS… are kept apart
  per ECU address, and CAN multi-frame (ISO-TP) messages are reassembled per ECU. Padding bytes and
  "response pending" (`7F xx 78`) replies are handled.
- **Clone-friendly.** Tolerates adapters that reject AT commands, send NUL bytes, split replies
  across packets or ignore `ATH1`. Tries CAN 11-bit / 500 kbps first (most cars from about 2008),
  then the automatic search.
- **Locale-independent.** Values are decoded to numbers (`PidValue.value`) and formatted with a `.`
  separator, whatever the phone's language.
- **Read-only by default.** Requests that change the car's state (clearing codes, mode 08, UDS
  writes, routines, resets, security access) throw `WriteNotAllowedException` unless
  `ObdOptions(allowWrites = true)`. The raw console (`sendRaw`) and the adapter driver (`client.elm`)
  are guarded the same way, and `client.isWrite("04")` tells an app that allows writes when to ask the
  user first. Only an `Elm327` you create yourself, without a client, has no guard.
- **Low-level access** when you need it: `client.request(0x22, 0xF1, 0x90)` returns each ECU's
  positive reply; `client.elm.send("ATRV")` returns the adapter's raw lines, and also takes settings
  that `sendRaw` refuses because the client relies on them, such as `ATZ`. `client.request` and
  requests sent with `sendRaw` go to all ECUs (7DF) after a module request; a header set with
  `sendRaw("ATSH…")` stays in effect until a module request or a reconnect.

## Protocol support

| Protocol | Status |
|---|---|
| ISO 15765-4 CAN (11 / 29 bit, 250 / 500 kbps) | Implemented and tested with the simulator |
| ISO 9141-2, ISO 14230-4 KWP, SAE J1850 | Parser implemented and unit-tested; not yet tested on a real car |

## Building

| Command | What it does |
|---|---|
| `./gradlew check` | Unit tests, Android lint, and the public API check of the `obd-*` modules |
| `./gradlew :dokkaGenerate` | API docs for the four modules, in `build/dokka/html` (the latest release's are at <https://al0new0lf.github.io/obd-kotlin/>) |
| `./gradlew publishToMavenLocal` | All artifacts, POMs and javadoc jars, into `~/.m2` |
| `./gradlew publishAllPublicationsToGithubPagesRepository` | The release's Maven repository layout, unsigned, into `build/maven-repo` |
| `./gradlew updateKotlinAbi` | Accepts a public API change (rewrites `obd/*/api/*.api`) |

### Public API check

Each module's public API is recorded in `obd/<module>/api/<module>.api`. `checkKotlinAbi` (run by
`check`) fails when the compiled API no longer matches that file. A removed or changed declaration
breaks users of the library. If the change is intended, run `updateKotlinAbi` and commit the updated
`.api` file with the change; the diff makes API changes visible in review.

`obd-core`, `obd-simulator` and `obd-signalsets` use Kotlin's built-in ABI validation. `obd-android` uses the
standalone binary-compatibility-validator tasks on its release classes, because Kotlin's validation
doesn't see AGP 9's built-in Kotlin compilation yet. Both produce the same file format.

GitHub Actions (`.github/workflows/ci.yml`) runs `check`, builds the sample app and the API docs,
and publishes the library to a local Maven repository, on every push to `main` and on pull requests. The docs and the debug APK are uploaded as artifacts.
Pushing a tag `obd-vX.Y.Z` publishes the four modules to the Maven repository and the API docs on
GitHub Pages (`.github/workflows/release.yml`; see "Releasing" in [CONTRIBUTING.md](../CONTRIBUTING.md)).

## Privacy

The library never sends anything anywhere. Be careful with logs: the VIN is personal data in the EU.
When reporting adapter problems, please redact your VIN. `Transcript.withVinRedacted()` does this for
transcripts: it finds the VIN the car reported (mode 09, UDS identifier F190 or KWP2000
identification 90) and masks it everywhere except the manufacturer code (`VSSXXXXXXXXXXXXXX`),
keeping the transcript replayable.

## Standards

Formulas and encodings follow SAE J1979 / ISO 15031-5 and the ELM327 datasheet. No text or tables
from those documents are copied; fault code descriptions are written in this library's own words.

## License

[Apache License 2.0](LICENSE). The OBDb test data in `signalsets/src/jvmTest/resources/obdb` is
CC BY-SA 4.0 (see the README there).
