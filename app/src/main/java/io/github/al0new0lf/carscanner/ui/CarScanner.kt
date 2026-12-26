package io.github.al0new0lf.carscanner.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.bluetooth.BluetoothManager
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.content.res.Resources
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.check.UsedCarCheck
import io.github.al0new0lf.carscanner.check.UsedCarReadings
import io.github.al0new0lf.carscanner.check.usedCarReportText
import io.github.al0new0lf.carscanner.obd.AdapterLink
import io.github.al0new0lf.carscanner.obd.BATTERY_VOLTAGE
import io.github.al0new0lf.carscanner.obd.DASHBOARD_PIDS
import io.github.al0new0lf.carscanner.obd.LinkSession
import io.github.al0new0lf.carscanner.obd.LivePid
import io.github.al0new0lf.carscanner.obd.availableDashboardPids
import io.github.al0new0lf.carscanner.obd.batteryVoltageValue
import io.github.al0new0lf.carscanner.obd.NoWifiNetworkException
import io.github.al0new0lf.carscanner.obd.ReconnectFailedException
import io.github.al0new0lf.carscanner.obd.ReconnectPolicy
import io.github.al0new0lf.carscanner.obd.ReconnectProgress
import io.github.al0new0lf.carscanner.obd.DiagnosticsReport
import io.github.al0new0lf.carscanner.obd.SESSION_LOG_MAX_EVENTS
import io.github.al0new0lf.carscanner.obd.SessionLogInfo
import io.github.al0new0lf.carscanner.obd.SessionOutcome
import io.github.al0new0lf.carscanner.obd.WifiAdapterUnreachableException
import io.github.al0new0lf.carscanner.obd.connectWifiAdapter
import io.github.al0new0lf.carscanner.obd.errorDetail
import io.github.al0new0lf.carscanner.obd.sessionLogFileName
import io.github.al0new0lf.carscanner.obd.sessionLogText
import io.github.al0new0lf.carscanner.obdb.CarDataMemory
import io.github.al0new0lf.carscanner.obdb.CarDataSummary
import io.github.al0new0lf.carscanner.obdb.CarDataValue
import io.github.al0new0lf.carscanner.obdb.HttpStatusException
import io.github.al0new0lf.carscanner.obdb.ObdbStore
import io.github.al0new0lf.carscanner.obdb.ObdbVehicle
import io.github.al0new0lf.carscanner.obdb.modelYearFromVin
import io.github.al0new0lf.carscanner.obdb.readCarData
import io.github.al0new0lf.carscanner.obdb.readableCategories
import io.github.al0new0lf.carscanner.obdb.readableCommands
import io.github.al0new0lf.carscanner.trip.TripCsv
import io.github.al0new0lf.carscanner.trip.TripRecorder
import io.github.al0new0lf.carscanner.trip.TripRecordingService
import io.github.al0new0lf.carscanner.trip.TripStore
import io.github.al0new0lf.carscanner.trip.TripSummary
import io.github.al0new0lf.carscanner.ui.chart.Sample
import io.github.al0new0lf.obd.AdapterInfo
import io.github.al0new0lf.obd.ConnectionLostException
import io.github.al0new0lf.obd.EcuNotRespondingException
import io.github.al0new0lf.obd.FreezeFrame
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdException
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.ObdTransport
import io.github.al0new0lf.obd.PidValue
import io.github.al0new0lf.obd.Readiness
import io.github.al0new0lf.obd.RecordingTransport
import io.github.al0new0lf.obd.TroubleCodes
import io.github.al0new0lf.obd.UnansweredModule
import io.github.al0new0lf.obd.scanModulesWithReport
import io.github.al0new0lf.obd.android.BleConnector
import io.github.al0new0lf.obd.android.BleScanner
import io.github.al0new0lf.obd.android.BluetoothConnector
import io.github.al0new0lf.obd.signalsets.SignalSet
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.Year
import java.time.OffsetDateTime
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** How much live history is kept per value (the longest chart window). */
const val HISTORY_WINDOW_MS = 120_000L

/**
 * PIDs read together while polling: one request on CAN (its limit is 6). The dashboard updates after
 * each group, so on K-line, where each PID is its own request, values still appear as they come.
 */
private const val PIDS_PER_READ = 6

/** PID 1F, run time since engine start: shown as hh:mm:ss, recorded in seconds. */
private const val RUN_TIME_PID = 0x1F

/** PID 21 (distance with the check-engine light on) and 4E (engine time since codes cleared). */
private const val KM_WITH_MIL_ON_PID = 0x21
private const val MINUTES_SINCE_CLEAR_PID = 0x4E
private val CLEAR_COUNTER_PIDS = listOf(KM_WITH_MIL_ON_PID, MINUTES_SINCE_CLEAR_PID)

/** When to try again after the adapter connection drops. */
private val RECONNECT_POLICY = ReconnectPolicy()

/** How long a Bluetooth LE scan runs before stopping by itself. */
private val BLE_SCAN_DURATION = 15.seconds

private val OBD_NAME_HINTS = listOf("OBD", "ELM", "V-LINK", "VLINK", "VGATE", "ICAR", "VEEPEAK", "KONNWEI")

/** Heuristic so the adapter shows first in device lists. */
private fun looksLikeObdAdapter(name: String): Boolean = OBD_NAME_HINTS.any { name.contains(it, ignoreCase = true) }

/** A Bluetooth Classic device paired in the system settings. */
data class PairedDevice(val name: String, val address: String) {
    val likelyObd: Boolean get() = looksLikeObdAdapter(name)
}

/** A Bluetooth LE device found by a scan (BLE adapters aren't paired in the settings). */
data class BleAdapter(val name: String, val address: String, val rssi: Int) {
    val likelyObd: Boolean get() = looksLikeObdAdapter(name)
}

/** A BLE connection attempt failed; the cause's message says at which step. */
private class BleConnectException(cause: IOException) : IOException(cause.message, cause)

sealed interface ConnectionState {
    data object Disconnected : ConnectionState
    data class Connecting(val deviceName: String, val step: UiText) : ConnectionState
    data class Connected(val deviceName: String, val info: AdapterInfo) : ConnectionState
    /** The connection dropped and is being restored; a trip being recorded stays open meanwhile. */
    data class Reconnecting(val deviceName: String, val step: UiText) : ConnectionState
    data class Failed(val message: UiText) : ConnectionState
}

data class LiveReading(val value: String, val unit: String, val available: Boolean = true)

data class DtcState(
    val loading: Boolean = false,
    val report: TroubleCodes? = null,
    /** Null if the ECU doesn't support mode 02. */
    val freezeFrame: FreezeFrame? = null,
    /** Null if the ECU didn't answer PID 01. */
    val readiness: Readiness? = null,
    val message: UiText? = null,
)

data class ModulesState(
    val scanning: Boolean = false,
    /** Addresses checked so far in the running scan, and how many there are. */
    val checked: Int = 0,
    val total: Int = 0,
    /** The modules that answered the last scan of this connection; null before one completes. */
    val results: List<ModuleScanResult>? = null,
    /** The addresses of that scan where nothing answered, and why. */
    val unanswered: List<UnansweredModule> = emptyList(),
    val message: UiText? = null,
    /** Address pairs the user added (persisted). */
    val userAddresses: List<ModuleAddress> = emptyList(),
    /** The simulated car's modules, when connected to a demo adapter. */
    val demoAddresses: List<ModuleAddress> = emptyList(),
) {
    /** What a scan tries: the standard OBD addresses, then the demo car's and the user's. */
    val candidates: List<ModuleAddress>
        get() = (ModuleAddress.OBD_ECUS + demoAddresses + userAddresses).distinct()
}

data class CarDataState(
    /** Every car in the OBDb, once the car picker asked for them. */
    val vehicles: List<ObdbVehicle>? = null,
    val loadingVehicles: Boolean = false,
    /** Why the car list couldn't be loaded. */
    val vehiclesMessage: UiText? = null,
    /** The car the user picked (persisted). */
    val vehicle: ObdbVehicle? = null,
    /** Its model year (persisted); some definitions only apply to some years. */
    val modelYear: Int? = null,
    /** [modelYear] was guessed from the VIN, for the user to check. */
    val modelYearFromVin: Boolean = false,
    /** Also read definitions the OBDb marks as unverified (persisted). */
    val includeUnverified: Boolean = false,
    /** Categories ("Engine", "Battery"…) the user doesn't want to read now. */
    val excludedCategories: Set<String> = emptySet(),
    /** [vehicle]'s definitions, once downloaded. */
    val signalSet: SignalSet? = null,
    /** When they were downloaded (epoch ms). */
    val downloadedAt: Long? = null,
    val downloading: Boolean = false,
    val reading: Boolean = false,
    /** Requests sent so far in the running read, and how many there are. */
    val done: Int = 0,
    val total: Int = 0,
    /** Values of the last read of this connection, in the order they came. */
    val values: List<CarDataValue> = emptyList(),
    val message: UiText? = null,
)

data class CheckState(
    val running: Boolean = false,
    /** What the running check is doing, for its progress line. */
    val step: UiText? = null,
    /** The last check of this connection; null before one completes. */
    val result: UsedCarCheck? = null,
    val message: UiText? = null,
)

data class ConsoleLine(val text: UiText, val kind: Kind) {
    enum class Kind { Sent, Reply, Error }
}

data class UiState(
    val bluetoothSupported: Boolean = true,
    val bluetoothEnabled: Boolean = false,
    val permissionGranted: Boolean = false,
    val pairedDevices: List<PairedDevice> = emptyList(),
    /** BLUETOOTH_SCAN, needed only to find Bluetooth LE adapters. */
    val scanPermissionGranted: Boolean = false,
    val bleScanning: Boolean = false,
    /** Named BLE devices from the last scan, likely adapters first, then nearest first. */
    val bleDevices: List<BleAdapter> = emptyList(),
    /** Outcome of the last scan when there is nothing to list (no device found, scan failed). */
    val bleMessage: UiText? = null,
    /** Address of the Wi-Fi adapter, last used or the usual default (persisted). */
    val wifiHost: String = "",
    val wifiPort: Int = 0,
    val connection: ConnectionState = ConnectionState.Disconnected,
    /** Supported dashboard PIDs in the user's order. */
    val dashboardPids: List<LivePid> = emptyList(),
    val live: Map<Int, LiveReading> = emptyMap(),
    /** Last [HISTORY_WINDOW_MS] of numeric readings per PID, oldest first. */
    val history: Map<Int, List<Sample>> = emptyMap(),
    val dtc: DtcState = DtcState(),
    val modules: ModulesState = ModulesState(),
    val carData: CarDataState = CarDataState(),
    val check: CheckState = CheckState(),
    val console: List<ConsoleLine> = emptyList(),
    val consoleBusy: Boolean = false,
    /** Non-null while a trip is being recorded. */
    val recording: RecordingState? = null,
    val trips: List<TripSummary> = emptyList(),
    /** One-shot message for the Trips screen (export done/failed…). */
    val tripMessage: UiText? = null,
    /** Dashboard PIDs the user switched off (persisted). */
    val hiddenPids: Set<Int> = emptySet(),
    /** Show RPM and speed as round gauges instead of tiles (persisted). */
    val roundGauges: Boolean = true,
    /** How long the last polling round took, i.e. how often each value refreshes. */
    val roundMs: Long? = null,
    /** The adapter traffic of the current or last connection can be saved (see [CarScanner.exportSessionLog]). */
    val sessionLogAvailable: Boolean = false,
    /** One-shot message for the Connect screen (session log saved/failed). */
    val sessionLogMessage: UiText? = null,
    /** What "Send diagnostics" reports about the current or last connection attempt; null before any. */
    val diagnostics: DiagnosticsReport? = null,
    /** One-shot: the session log, VIN masked, ready to attach to the diagnostics share. */
    val diagnosticsLog: File? = null,
    /** The Settings screen's choices (persisted). */
    val settings: AppSettings = AppSettings(),
    /** Space taken by the downloaded OBDb data; null until the Settings screen asks for it. */
    val downloadedCarDataBytes: Long? = null,
) {
    /** Supported dashboard PIDs the user chose to show, in display order. */
    val visiblePids: List<LivePid>
        get() = dashboardPids.filter { it.pid !in hiddenPids }
}

data class RecordingState(val fileName: String, val startedAtElapsedMs: Long, val rows: Int)

/**
 * The adapter connection, live polling, trip recording and diagnostics.
 *
 * Application-scoped (see [io.github.al0new0lf.carscanner.CarScannerApplication]) rather than a ViewModel,
 * so a trip keeps recording when the activity goes away. [CarScannerViewModel] attaches the UI.
 */
class CarScanner(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val bluetoothAdapter = app.getSystemService(BluetoothManager::class.java)?.adapter
    private val bluetooth = bluetoothAdapter?.let { BluetoothConnector(it) }
    private val bleScanner = BleScanner(app)
    private val bleConnector = BleConnector(app)
    private var scanJob: Job? = null

    /** Set from the start of a connection until it is closed, also while reconnecting. */
    private var link: AdapterLink? = null
    private var session: ObdClient? = null
    private var deviceName = ""
    private var reconnectJob: Job? = null

    /** The current or last connection attempt; kept after a failure, for adapter reports. */
    private var attempt: ConnectionAttempt? = null

    private class ConnectionAttempt(val adapter: String, val link: String, val date: LocalDate) {
        /** The adapter traffic; null while (or if) the link to the adapter can't be opened. */
        var recorder: RecordingTransport? = null
        var outcome: SessionOutcome = SessionOutcome.Unfinished
    }
    private var connectJob: Job? = null
    private var pollJob: Job? = null
    private var moduleScanJob: Job? = null
    private var carDataJob: Job? = null
    private var downloadJob: Job? = null

    /** What the car showed it doesn't have; reset for each connection, since it may be another car. */
    private var carDataMemory = CarDataMemory()
    private var checkJob: Job? = null

    /** Set by [connectDemo]: the simulated car's module addresses, for the module scan. */
    private var demoModules: List<ModuleAddress> = emptyList()

    /** Polling runs while the Live tab is visible OR a trip is being recorded. */
    private var dashboardVisible = false
    /** Number of attached UIs (activities); when 0 and not recording, the adapter is released. */
    private var attachedUis = 0
    private val tripStore = TripStore(File(app.filesDir, "trips"))
    private var recorder: TripRecorder? = null
    /** PIDs written to the trip being recorded; polled even when hidden or off-screen. */
    private var recordedPids: Set<Int> = emptySet()
    private val prefs = DashboardPrefs(app)
    private val wifiPrefs = WifiAdapterPrefs(app)
    private val modulePrefs = ModulePrefs(app)
    private val carDataPrefs = CarDataPrefs(app)
    private val settingsPrefs = SettingsPrefs(app)
    private val obdb = ObdbStore(File(app.filesDir, "obdb"))

    /** Adapter reports go to the maintainer in English, whatever the app's language. */
    private val englishStrings: StringSource by lazy { ResourceStrings(englishResources()) }

    // English is the default resources, always in the APK; lint warns about app bundles, which can
    // leave languages out.
    @SuppressLint("AppBundleLocaleChanges")
    private fun englishResources(): Resources {
        val config = Configuration(app.resources.configuration).apply { setLocale(Locale.ENGLISH) }
        return app.createConfigurationContext(config).resources
    }

    private val _state = MutableStateFlow(
        UiState(
            bluetoothSupported = bluetoothAdapter != null,
            hiddenPids = prefs.hiddenPids,
            roundGauges = prefs.roundGauges,
            settings = settingsPrefs.settings,
            wifiHost = wifiPrefs.host,
            wifiPort = wifiPrefs.port,
            modules = ModulesState(userAddresses = modulePrefs.addresses),
            carData = CarDataState(
                vehicle = carDataPrefs.vehicle,
                modelYear = carDataPrefs.modelYear,
                includeUnverified = carDataPrefs.includeUnverified,
            ),
        ),
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refreshTrips()
        carDataPrefs.vehicle?.let(::loadCachedSignalSet)
    }

    // ---- UI attachment ----

    fun onUiAttached() {
        attachedUis++
    }

    /** The activity is finishing (e.g. swiped away). A recording trip keeps the connection alive. */
    fun onUiDetached() {
        attachedUis = (attachedUis - 1).coerceAtLeast(0)
        if (attachedUis == 0) stopBleScan()
        if (attachedUis == 0 && recorder == null) disconnect()
    }

    // ---- Connection ----

    private fun hasConnectPermission(): Boolean = hasPermission(Manifest.permission.BLUETOOTH_CONNECT)

    private fun hasScanPermission(): Boolean = hasPermission(Manifest.permission.BLUETOOTH_SCAN)

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(app, permission) == PackageManager.PERMISSION_GRANTED

    /** Re-reads permission, adapter on/off state and the list of paired devices. */
    @SuppressLint("MissingPermission") // checked via hasConnectPermission()
    fun refreshBluetooth() {
        val adapter = bluetoothAdapter ?: return
        val granted = hasConnectPermission()
        val enabled = adapter.isEnabled
        val devices = if (granted && enabled) {
            adapter.bondedDevices.orEmpty()
                .map { PairedDevice(name = it.name ?: it.address, address = it.address) }
                .sortedWith(compareByDescending<PairedDevice> { it.likelyObd }.thenBy { it.name })
        } else {
            emptyList()
        }
        _state.update {
            it.copy(
                bluetoothEnabled = enabled,
                permissionGranted = granted,
                pairedDevices = devices,
                scanPermissionGranted = hasScanPermission(),
            )
        }
    }

    /** Looks for Bluetooth LE adapters for [BLE_SCAN_DURATION]; results go to [UiState.bleDevices]. */
    @SuppressLint("MissingPermission") // checked via hasScanPermission()
    fun startBleScan() {
        if (!hasScanPermission() || scanJob?.isActive == true) return
        _state.update { it.copy(bleScanning = true, bleDevices = emptyList(), bleMessage = null) }
        scanJob = scope.launch {
            val found = LinkedHashMap<String, BleAdapter>()
            try {
                withTimeoutOrNull(BLE_SCAN_DURATION) {
                    bleScanner.scan().collect { device ->
                        // Nameless advertisers are beacons, headphones' second radio, etc.
                        val name = device.name ?: return@collect
                        found[device.address] = BleAdapter(name, device.address, device.rssi)
                        val sorted = found.values.sortedWith(
                            compareByDescending<BleAdapter> { it.likelyObd }.thenByDescending { it.rssi },
                        )
                        _state.update { it.copy(bleDevices = sorted) }
                    }
                }
                if (found.isEmpty()) {
                    _state.update {
                        it.copy(bleMessage = uiText(R.string.msg_ble_none_found))
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(bleMessage = uiText(R.string.msg_ble_scan_failed, e.message ?: e.javaClass.simpleName)) }
            } finally {
                _state.update { it.copy(bleScanning = false) }
            }
        }
    }

    fun stopBleScan() {
        scanJob?.cancel()
    }

    @SuppressLint("MissingPermission") // checked via hasConnectPermission()
    fun connectBluetooth(device: PairedDevice) {
        val bluetooth = bluetooth ?: return
        if (!hasConnectPermission()) return
        connect(device.name, link = "Bluetooth Classic") { bluetooth.connect(device.address) }
    }

    @SuppressLint("MissingPermission") // checked via hasConnectPermission()
    fun connectBle(device: BleAdapter) {
        if (!hasConnectPermission()) return
        // A running scan slows the connection down on many phones.
        stopBleScan()
        connect(device.name, link = "Bluetooth LE") {
            try {
                bleConnector.connect(device.address)
            } catch (e: IOException) {
                throw BleConnectException(e)
            }
        }
    }

    /** Connects to a Wi-Fi adapter; the phone must already be on the adapter's Wi-Fi network. */
    fun connectWifi(host: String, port: Int) {
        val address = host.trim()
        if (address.isEmpty() || port !in 1..65535) return
        wifiPrefs.host = address
        wifiPrefs.port = port
        _state.update { it.copy(wifiHost = address, wifiPort = port) }
        connect("Wi-Fi $address:$port", link = "Wi-Fi") { connectWifiAdapter(app, address, port) }
    }

    /** Connects to the built-in ELM327 simulator: no car, adapter or Bluetooth needed. */
    fun connectDemo(scenario: DemoScenario) {
        connect(demoName(scenario).resolve(app.resources), link = "Demo", modules = scenario.moduleAddresses) { SimulatedElm327(scenario) }
    }

    private fun connect(
        name: String,
        link: String,
        modules: List<ModuleAddress> = emptyList(),
        open: suspend () -> ObdTransport,
    ) {
        if (connectJob?.isActive == true || this.link != null) return
        demoModules = modules

        val attempt = ConnectionAttempt(adapter = name, link = link, date = LocalDate.now())
        this.attempt = attempt
        publishAttempt()
        // Changing the car is allowed: the Codes tab and the Console ask for confirmation first.
        val newLink = AdapterLink(ObdOptions(allowWrites = true), maxLogEvents = SESSION_LOG_MAX_EVENTS, open = open)
        this.link = newLink
        deviceName = name
        connectJob = scope.launch {
            try {
                val connected = newLink.connect { step -> setConnection(ConnectionState.Connecting(name, connectStepText(step))) }
                keepSessionLog(attempt, newLink)
                session = connected.client
                carDataMemory = CarDataMemory()
                attempt.outcome = SessionOutcome.Connected(connected.info.adapterVersion, connected.info.protocol)
                publishAttempt()
                _state.update {
                    it.copy(
                        connection = ConnectionState.Connected(name, connected.info),
                        dashboardPids = supportedDashboardPids(connected),
                        live = emptyMap(),
                        history = emptyMap(),
                        roundMs = null,
                        dtc = DtcState(),
                        modules = it.modules.copy(
                            checked = 0,
                            total = 0,
                            results = null,
                            unanswered = emptyList(),
                            message = null,
                            demoAddresses = demoModules,
                        ),
                        carData = it.carData.withYearFromVin(connected.info.vin).copy(values = emptyList(), message = null),
                        check = CheckState(),
                        console = emptyList(),
                    )
                }
            } catch (e: CancellationException) {
                closeLink(newLink)
                throw e
            } catch (e: Exception) {
                keepSessionLog(attempt, newLink)
                closeLink(newLink)
                val message = connectErrorMessage(name, e)
                attempt.outcome = SessionOutcome.Failed(problem = message.resolve(englishStrings), error = errorDetail(e))
                publishAttempt()
                setConnection(ConnectionState.Failed(message))
            }
        }
    }

    /**
     * The adapter's traffic is worth saving once the link was opened, also if the handshake failed. The
     * recorder spans reconnections, so the log also shows a drop and what followed. Callers publish.
     */
    private fun keepSessionLog(attempt: ConnectionAttempt, link: AdapterLink) {
        if (link.wasOpened) attempt.recorder = link.recorder
    }

    private fun supportedDashboardPids(connected: LinkSession): List<LivePid> =
        inUserOrder(availableDashboardPids(connected.info))

    fun disconnect() {
        connectJob?.cancel()
        reconnectJob?.cancel()
        moduleScanJob?.cancel()
        carDataJob?.cancel()
        checkJob?.cancel()
        finishRecording()
        cancelPolling()
        session = null
        closeLink()
        setConnection(ConnectionState.Disconnected)
    }

    // ---- Settings ----

    fun updateSettings(settings: AppSettings) {
        settingsPrefs.settings = settings
        _state.update { state ->
            // The check's findings are sentences with the distances in them: write them again.
            val check = state.check.result
                ?.takeIf { it.distanceUnit != settings.units.distance }
                ?.let { state.check.copy(result = it.copy(distanceUnit = settings.units.distance)) }
            state.copy(settings = settings, check = check ?: state.check)
        }
    }

    /** Measures the downloaded OBDb data, for the Settings screen. */
    fun refreshStorage() {
        scope.launch {
            val bytes = withContext(Dispatchers.IO) { obdb.sizeBytes() }
            _state.update { it.copy(downloadedCarDataBytes = bytes) }
        }
    }

    /**
     * Deletes the downloaded OBDb data (the list of cars and the definitions). The chosen car stays
     * chosen: its definitions are downloaded again with Update on the Car data tab.
     */
    fun deleteDownloadedCarData() {
        val carData = _state.value.carData
        if (carData.downloading || carData.reading || carData.loadingVehicles) return
        scope.launch {
            try {
                withContext(Dispatchers.IO) { obdb.deleteAll() }
            } catch (_: IOException) {
                // Whatever is left is measured below and stays usable.
            }
            updateCarData { copy(vehicles = null, signalSet = null, downloadedAt = null, values = emptyList(), message = null) }
            refreshStorage()
        }
    }

    // ---- Live data ----

    /** Called by the Live screen when it is visible and the app is in the foreground. */
    fun startPolling() {
        dashboardVisible = true
        ensurePolling()
    }

    /** Called when the Live screen leaves or the app goes to the background; a recording keeps polling. */
    fun stopPolling() {
        dashboardVisible = false
        if (recorder == null) cancelPolling()
    }

    // ---- Dashboard layout ----

    fun setPidVisible(pid: Int, visible: Boolean) {
        val hidden = if (visible) _state.value.hiddenPids - pid else _state.value.hiddenPids + pid
        prefs.hiddenPids = hidden
        _state.update {
            it.copy(
                hiddenPids = hidden,
                // Drop the last reading so a value shown again doesn't display a stale number.
                live = if (visible || pid in recordedPids) it.live else it.live - pid,
            )
        }
    }

    fun showAllPids() {
        prefs.hiddenPids = emptySet()
        _state.update { it.copy(hiddenPids = emptySet()) }
    }

    fun setRoundGauges(enabled: Boolean) {
        prefs.roundGauges = enabled
        _state.update { it.copy(roundGauges = enabled) }
    }

    /** Drag-to-reorder: puts [fromPid] where [toPid] is. Persisted, also used as poll/CSV order. */
    fun movePid(fromPid: Int, toPid: Int) {
        val pids = _state.value.dashboardPids
        val from = pids.indexOfFirst { it.pid == fromPid }
        val to = pids.indexOfFirst { it.pid == toPid }
        if (from < 0 || to < 0 || from == to) return
        val reordered = pids.toMutableList().apply { add(to, removeAt(from)) }
        // Keep the position of PIDs this car doesn't support (another car may), after the known ones.
        val others = prefs.pidOrder.filter { saved -> reordered.none { it.pid == saved } }
        prefs.pidOrder = reordered.map { it.pid } + others
        _state.update { it.copy(dashboardPids = reordered) }
    }

    /** Sorts by the saved order; PIDs never arranged keep their default position, at the end. */
    private fun inUserOrder(pids: List<LivePid>): List<LivePid> {
        val order = prefs.pidOrder
        return pids.sortedBy { pid -> order.indexOf(pid.pid).takeIf { it >= 0 } ?: (order.size + DASHBOARD_PIDS.indexOf(pid)) }
    }

    /** Visible values while the Live tab is open, plus whatever the current trip records. */
    private fun pidsToPoll(): List<LivePid> = _state.value.dashboardPids.filter { shouldPoll(it.pid) }

    private fun shouldPoll(pid: Int): Boolean =
        (dashboardVisible && pid !in _state.value.hiddenPids) || pid in recordedPids

    private fun ensurePolling() {
        val session = session ?: return
        if (pollJob?.isActive == true) return
        if (_state.value.dashboardPids.isEmpty()) return

        pollJob = scope.launch {
            try {
                while (isActive) {
                    // Re-read every round so showing/hiding a value takes effect immediately.
                    val pids = pidsToPoll()
                    if (pids.isEmpty()) {
                        delay(250.milliseconds)
                        continue
                    }
                    val roundStart = SystemClock.elapsedRealtime()
                    val round = HashMap<Int, String?>(pids.size)
                    // The battery voltage is an AT command answered by the adapter: it doesn't take a
                    // place in a CAN request, so it is read on its own.
                    val (fromAdapter, fromEcu) = pids.partition { it.fromAdapter }
                    for (group in fromEcu.chunked(PIDS_PER_READ) + listOf(fromAdapter).filter { it.isNotEmpty() }) {
                        // The user may hide a value while a round is running.
                        val wanted = group.filter { shouldPoll(it.pid) }
                        if (wanted.isEmpty()) continue
                        // A value missing from the result got NO DATA or a garbled reply: show a placeholder.
                        val values: Map<Int, PidValue> = if (wanted.first().fromAdapter) {
                            readBatteryVoltage(session)
                        } else {
                            session.readPids(wanted.map { it.pid })
                        }
                        val now = SystemClock.elapsedRealtime()
                        // …or during the read itself (both run on the main thread, so this check is reliable).
                        val shown = wanted.filter { shouldPoll(it.pid) }
                        _state.update { state ->
                            var live = state.live
                            var history = state.history
                            for (pid in shown) {
                                val value = values[pid.pid]
                                live = live + (pid.pid to (value?.let(::liveReading) ?: LiveReading("—", "", available = false)))
                                value?.value?.let { history = history.withSample(pid.pid, Sample(now, it.toFloat())) }
                            }
                            state.copy(live = live, history = history)
                        }
                        // The CSV gets the plain number (seconds for the run time, not hh:mm:ss).
                        for (pid in shown) round[pid.pid] = values[pid.pid]?.text
                    }
                    recordRound(round)
                    val roundMs = SystemClock.elapsedRealtime() - roundStart
                    _state.update { it.copy(roundMs = roundMs) }
                }
            } catch (_: ConnectionLostException) {
                onConnectionLost(session)
            }
        }
    }

    /** Empty if the adapter didn't give a voltage this time; only a lost connection is thrown. */
    private suspend fun readBatteryVoltage(session: ObdClient): Map<Int, PidValue> {
        val volts = try {
            session.readBatteryVoltage()
        } catch (e: ConnectionLostException) {
            throw e
        } catch (_: ObdException) {
            null
        }
        return volts?.let { mapOf(BATTERY_VOLTAGE to batteryVoltageValue(it)) }.orEmpty()
    }

    private fun cancelPolling() {
        pollJob?.cancel()
        pollJob = null
    }

    // ---- Trip recording ----

    private var recordingStartedAt = 0L
    private var startingRecording = false

    /** Call from a user action (the foreground service can only be started from the foreground). */
    fun startRecording() {
        if (session == null || recorder != null || startingRecording) return
        // The trip records what is on screen when it starts.
        val pids = _state.value.visiblePids
        if (pids.isEmpty()) return
        startingRecording = true

        scope.launch {
            try {
                val file = withContext(Dispatchers.IO) { tripStore.newTripFile() }
                val newRecorder = withContext(Dispatchers.IO) { TripRecorder(file, TripCsv.columnsFor(pids)) }
                if (session == null) { // disconnected meanwhile
                    newRecorder.close()
                    return@launch
                }
                recorder = newRecorder
                recordedPids = pids.map { it.pid }.toSet()
                recordingStartedAt = SystemClock.elapsedRealtime()
                _state.update {
                    it.copy(recording = RecordingState(file.name, recordingStartedAt, rows = 0))
                }
                // Keeps recording with the screen off or another app in front.
                TripRecordingService.start(app)
                ensurePolling()
            } catch (e: IOException) {
                _state.update { it.copy(tripMessage = uiText(R.string.msg_trip_start_failed, e.message.orEmpty())) }
            } finally {
                startingRecording = false
            }
        }
    }

    fun stopRecording() {
        finishRecording()
        if (!dashboardVisible) cancelPolling()
    }

    private suspend fun recordRound(values: Map<Int, String?>) {
        val active = recorder ?: return
        val elapsed = SystemClock.elapsedRealtime() - recordingStartedAt
        try {
            withContext(Dispatchers.IO) { active.writeRow(OffsetDateTime.now(), elapsed, values) }
        } catch (e: IOException) {
            finishRecording(problem = uiText(R.string.msg_trip_write_failed, e.message.orEmpty()))
            return
        }
        _state.update { state -> state.copy(recording = state.recording?.copy(rows = active.rows)) }
    }

    /** [problem] is set when the recording ended on its own; the driver gets a notification. */
    private fun finishRecording(problem: UiText? = null) {
        val active = recorder ?: return
        recorder = null
        recordedPids = emptySet()
        active.close()
        TripRecordingService.stop(app)
        if (problem != null) {
            val text = UiText.Joined(listOf(problem, uiPlural(R.plurals.msg_trip_rows_saved, active.rows)))
            TripRecordingService.notifyStopped(app, text.resolve(app.resources))
        }
        _state.update { it.copy(recording = null, tripMessage = problem ?: it.tripMessage) }
        refreshTrips()
        // Recording was the only reason to stay connected (the app was closed meanwhile).
        if (attachedUis == 0) disconnect()
    }

    // ---- Saved trips ----

    fun refreshTrips() {
        scope.launch {
            val trips = withContext(Dispatchers.IO) { tripStore.list() }
            _state.update { it.copy(trips = trips) }
        }
    }

    fun deleteTrip(trip: TripSummary) {
        scope.launch {
            withContext(Dispatchers.IO) { tripStore.delete(trip.file) }
            refreshTrips()
        }
    }

    /** Copies a trip to a document the user picked with the system "Save as" dialog. */
    fun exportTrip(trip: TripSummary, destination: Uri) {
        scope.launch {
            val message = try {
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(destination)?.use { out ->
                        trip.file.inputStream().use { it.copyTo(out) }
                    } ?: throw IOException("Destination not writable")
                }
                uiText(R.string.msg_trip_saved)
            } catch (e: IOException) {
                uiText(R.string.msg_trip_save_failed, e.message.orEmpty())
            }
            _state.update { it.copy(tripMessage = message) }
        }
    }

    fun consumeTripMessage() {
        _state.update { it.copy(tripMessage = null) }
    }

    // ---- Session log (adapter traffic) and diagnostics ----

    /** Saves the current or last connection's adapter traffic, VIN masked, to a document the user picked. */
    fun exportSessionLog(destination: Uri) {
        val attempt = attempt ?: return
        val recorder = attempt.recorder ?: return
        scope.launch {
            val message = try {
                val text = maskedSessionLog(attempt, recorder)
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(destination)?.use { it.write(text.toByteArray()) }
                        ?: throw IOException("Destination not writable")
                }
                uiText(R.string.msg_session_log_saved)
            } catch (e: IOException) {
                uiText(R.string.msg_session_log_save_failed, e.message.orEmpty())
            }
            _state.update { it.copy(sessionLogMessage = message) }
        }
    }

    /** Writes the session log, VIN masked, where the share sheet can read it; see [UiState.diagnosticsLog]. */
    fun prepareDiagnosticsLog() {
        val attempt = attempt ?: return
        val recorder = attempt.recorder ?: return
        scope.launch {
            try {
                val text = maskedSessionLog(attempt, recorder)
                val file = withContext(Dispatchers.IO) {
                    // Only the latest one: it is only needed until the receiving app has read it.
                    val dir = File(app.cacheDir, "diagnostics")
                    dir.deleteRecursively()
                    if (!dir.mkdirs()) throw IOException("Can't create $dir")
                    File(dir, sessionLogFileName(LocalDateTime.now())).apply { writeText(text) }
                }
                _state.update { it.copy(diagnosticsLog = file) }
            } catch (e: IOException) {
                _state.update { it.copy(sessionLogMessage = uiText(R.string.msg_session_log_prepare_failed, e.message.orEmpty())) }
            }
        }
    }

    fun consumeDiagnosticsLog() {
        _state.update { it.copy(diagnosticsLog = null) }
    }

    fun consumeSessionLogMessage() {
        _state.update { it.copy(sessionLogMessage = null) }
    }

    private suspend fun maskedSessionLog(attempt: ConnectionAttempt, recorder: RecordingTransport): String {
        val transcript = recorder.transcript()
        // Masking the VIN scans every reply: up to a few MB of text.
        return withContext(Dispatchers.Default) { sessionLogText(transcript, sessionLogInfo(attempt), recorder.isTruncated) }
    }

    private fun sessionLogInfo(attempt: ConnectionAttempt) = SessionLogInfo(
        appVersion = appVersion(),
        phone = "${Build.MANUFACTURER} ${Build.MODEL}",
        android = Build.VERSION.RELEASE,
        adapter = attempt.adapter,
        link = attempt.link,
        date = attempt.date,
    )

    /** Refreshes what the Connect screen offers to save and report after [attempt] changed. */
    private fun publishAttempt() {
        val attempt = attempt
        _state.update {
            it.copy(
                sessionLogAvailable = attempt?.recorder != null,
                diagnostics = attempt?.let { a -> DiagnosticsReport(sessionLogInfo(a), a.outcome, hasLog = a.recorder != null) },
            )
        }
    }

    private fun appVersion(): String = app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "unknown"

    // ---- Diagnostics: fault codes, freeze frame, readiness ----

    fun readTroubleCodes() = launchDtcAction { session ->
        readDiagnostics(session, message = null)
    }

    fun clearTroubleCodes() = launchDtcAction { session ->
        session.clearTroubleCodes()
        readDiagnostics(session, message = uiText(R.string.msg_codes_cleared))
    }

    private suspend fun readDiagnostics(session: ObdClient, message: UiText?) = DtcState(
        report = session.readTroubleCodes(),
        freezeFrame = session.readFreezeFrame(),
        readiness = session.readReadiness(),
        message = message,
    )

    private fun launchDtcAction(action: suspend (ObdClient) -> DtcState) {
        val session = session ?: return
        if (_state.value.dtc.loading) return
        scope.launch {
            _state.update { it.copy(dtc = it.dtc.copy(loading = true, message = null)) }
            val result = try {
                action(session)
            } catch (e: CancellationException) {
                throw e
            } catch (_: ConnectionLostException) {
                onConnectionLost(session)
                DtcState(message = uiText(R.string.msg_connection_lost))
            } catch (e: ObdException) {
                _state.value.dtc.copy(loading = false, message = uiText(R.string.msg_car_refused_the_request, e.message.orEmpty()))
            }
            _state.update { it.copy(dtc = result) }
        }
    }

    // ---- Modules ----

    /** Looks for the car's modules at [ModulesState.candidates] and reads each one. Reading only. */
    fun scanModules() {
        val session = session ?: return
        if (moduleScanJob?.isActive == true) return
        val candidates = _state.value.modules.candidates
        moduleScanJob = scope.launch {
            updateModules {
                copy(
                    scanning = true,
                    checked = 0,
                    total = candidates.size,
                    results = null,
                    unanswered = emptyList(),
                    message = null,
                )
            }
            try {
                val report = session.scanModulesWithReport(candidates) { checked, total ->
                    updateModules { copy(checked = checked, total = total) }
                }
                updateModules {
                    copy(results = report.found, unanswered = report.unanswered, message = moduleScanMessage(report))
                }
            } catch (e: CancellationException) {
                updateModules { copy(message = uiText(R.string.msg_scan_stopped)) }
                throw e
            } catch (_: ConnectionLostException) {
                onConnectionLost(session)
                updateModules { copy(message = uiText(R.string.msg_connection_lost)) }
            } catch (_: IllegalStateException) {
                // ObdClient.module needs 11-bit CAN.
                updateModules {
                    copy(message = uiText(R.string.msg_module_scan_needs_can))
                }
            } catch (e: ObdException) {
                updateModules {
                    copy(message = uiText(R.string.msg_adapter_refused_module_command, e.message.orEmpty()))
                }
            } finally {
                updateModules { copy(scanning = false) }
            }
        }
    }

    fun stopModuleScan() {
        moduleScanJob?.cancel()
    }

    fun addModuleAddress(address: ModuleAddress) {
        val addresses = _state.value.modules.userAddresses
        if (address in addresses) return
        modulePrefs.addresses = addresses + address
        updateModules { copy(userAddresses = addresses + address) }
    }

    fun removeModuleAddress(address: ModuleAddress) {
        val addresses = _state.value.modules.userAddresses - address
        modulePrefs.addresses = addresses
        updateModules { copy(userAddresses = addresses) }
    }

    private fun updateModules(change: ModulesState.() -> ModulesState) {
        _state.update { it.copy(modules = it.modules.change()) }
    }

    // ---- Car data (OBDb signal sets, downloaded on demand) ----

    /** Loads the list of OBDb cars for the car picker: from storage when recent, else from GitHub. */
    fun loadVehicles(refresh: Boolean = false) {
        val current = _state.value.carData
        if (current.loadingVehicles || (current.vehicles != null && !refresh)) return
        updateCarData { copy(loadingVehicles = true, vehiclesMessage = null) }
        scope.launch {
            try {
                val vehicles = withContext(Dispatchers.IO) { obdb.vehicles(refresh) }
                updateCarData { copy(vehicles = vehicles) }
            } catch (e: IOException) {
                updateCarData { copy(vehiclesMessage = downloadErrorMessage(e, vehicle = null)) }
            } finally {
                updateCarData { copy(loadingVehicles = false) }
            }
        }
    }

    /** The user picked their car: its definitions are downloaded now, unless they already were. */
    fun chooseVehicle(vehicle: ObdbVehicle) {
        if (vehicle == _state.value.carData.vehicle) return
        carDataJob?.cancel()
        downloadJob?.cancel()
        carDataPrefs.vehicle = vehicle
        updateCarData { copy(vehicle = vehicle, signalSet = null, downloadedAt = null, values = emptyList(), message = null) }
        loadCachedSignalSet(vehicle, downloadIfMissing = true)
    }

    /** Downloads the chosen car's definitions again, for corrections and new values in the OBDb. */
    fun updateSignalSet() {
        val vehicle = _state.value.carData.vehicle ?: return
        downloadSignalSet(vehicle)
    }

    fun setModelYear(year: Int?) {
        carDataPrefs.modelYear = year
        updateCarData { copy(modelYear = year, modelYearFromVin = false) }
    }

    fun setIncludeUnverified(include: Boolean) {
        carDataPrefs.includeUnverified = include
        updateCarData { copy(includeUnverified = include) }
    }

    private fun loadCachedSignalSet(vehicle: ObdbVehicle, downloadIfMissing: Boolean = false) {
        scope.launch {
            val cached = try {
                withContext(Dispatchers.IO) {
                    obdb.cachedSignalSet(vehicle)?.let { SignalSet.parse(it) to obdb.downloadedAt(vehicle) }
                }
            } catch (_: IllegalArgumentException) {
                null // written by an older version that read it differently: download it again
            } catch (_: IOException) {
                null
            }
            if (_state.value.carData.vehicle != vehicle) return@launch
            when {
                cached != null -> updateCarData { copy(signalSet = cached.first, downloadedAt = cached.second) }
                downloadIfMissing -> downloadSignalSet(vehicle)
            }
        }
    }

    private fun downloadSignalSet(vehicle: ObdbVehicle) {
        if (downloadJob?.isActive == true) return
        downloadJob = scope.launch {
            updateCarData { copy(downloading = true, message = null) }
            try {
                val (_, set) = withContext(Dispatchers.IO) { obdb.downloadSignalSet(vehicle) }
                val downloadedAt = withContext(Dispatchers.IO) { obdb.downloadedAt(vehicle) }
                if (_state.value.carData.vehicle == vehicle) {
                    updateCarData { copy(signalSet = set, downloadedAt = downloadedAt) }
                }
            } catch (e: IOException) {
                updateCarData { copy(message = downloadErrorMessage(e, vehicle)) }
            } catch (e: IllegalArgumentException) {
                updateCarData {
                    copy(message = uiText(R.string.msg_obdb_file_unreadable, vehicle.label(), e.message.orEmpty()))
                }
            } finally {
                updateCarData { copy(downloading = false) }
            }
        }
    }

    /** [vehicle] is the car whose definitions failed to download; null for the list of cars. */
    private fun downloadErrorMessage(e: IOException, vehicle: ObdbVehicle?): UiText = when {
        e is HttpStatusException && e.rateLimited -> uiText(R.string.msg_github_rate_limited)
        e is HttpStatusException && e.code == 404 -> uiText(R.string.msg_obdb_no_definitions)
        vehicle == null -> uiText(R.string.msg_vehicles_download_failed)
        else -> uiText(R.string.msg_definitions_download_failed, vehicle.label())
    }

    fun setCategoryIncluded(category: String, included: Boolean) {
        updateCarData {
            copy(excludedCategories = if (included) excludedCategories - category else excludedCategories + category)
        }
    }

    /** Reads every value the chosen car's definitions describe, in the categories not excluded. Reading only. */
    fun readCarValues() {
        val session = session ?: return
        val current = _state.value.carData
        val set = current.signalSet ?: return
        if (carDataJob?.isActive == true) return
        val categories = readableCategories(set, current.modelYear, current.includeUnverified).keys - current.excludedCategories
        val commands = readableCommands(set, current.modelYear, current.includeUnverified, categories)
        if (commands.isEmpty()) return
        val memory = carDataMemory
        carDataJob = scope.launch {
            updateCarData { copy(reading = true, done = 0, total = commands.size, values = emptyList(), message = null) }
            try {
                val summary = readCarData(
                    session,
                    commands,
                    memory,
                    onProgress = { done, total -> updateCarData { copy(done = done, total = total) } },
                    onValues = { read -> updateCarData { copy(values = values + read) } },
                )
                updateCarData { copy(message = carDataSummaryText(summary, values.size)) }
            } catch (e: CancellationException) {
                updateCarData { copy(message = uiText(R.string.msg_reading_stopped)) }
                throw e
            } catch (_: ConnectionLostException) {
                onConnectionLost(session)
                updateCarData { copy(message = uiText(R.string.msg_connection_lost)) }
            } catch (_: IllegalStateException) {
                updateCarData {
                    copy(message = uiText(R.string.msg_definitions_need_can))
                }
            } catch (e: ObdException) {
                updateCarData {
                    copy(message = uiText(R.string.msg_adapter_refused_module_command, e.message.orEmpty()))
                }
            } finally {
                updateCarData { copy(reading = false) }
            }
        }
    }

    fun stopCarData() {
        carDataJob?.cancel()
    }

    private fun updateCarData(change: CarDataState.() -> CarDataState) {
        _state.update { it.copy(carData = it.carData.change()) }
    }

    // ---- Used-car check ----

    /**
     * Reads what a buyer should know (fault codes, self-tests, when the codes were cleared, the other
     * modules) and assesses it. Reading only: nothing is cleared.
     */
    fun runUsedCarCheck() {
        val session = session ?: return
        if (checkJob?.isActive == true) return
        val candidates = _state.value.modules.candidates
        checkJob = scope.launch {
            updateCheck { CheckState(running = true, step = uiText(R.string.msg_check_step_codes)) }
            try {
                val codes = session.readTroubleCodes()
                updateCheck { copy(step = uiText(R.string.msg_check_step_self_tests)) }
                val readiness = session.readReadiness()
                val counters = session.readPids(CLEAR_COUNTER_PIDS.filter { it in session.supportedPids })
                var moduleScanProblem: UiText? = null
                val moduleScan = try {
                    session.scanModulesWithReport(candidates) { checked, total ->
                        updateCheck { copy(step = uiText(R.string.msg_check_step_modules, checked.coerceAtLeast(1), total)) }
                    }
                } catch (_: IllegalStateException) {
                    moduleScanProblem = uiText(R.string.msg_check_module_scan_needs_can)
                    null
                } catch (e: ObdException) {
                    if (e is ConnectionLostException) throw e
                    moduleScanProblem = uiText(R.string.msg_check_adapter_refused_module_command, e.message.orEmpty())
                    null
                }
                val readings = UsedCarReadings(
                    codes = codes,
                    readiness = readiness,
                    kmWithMilOn = counters[KM_WITH_MIL_ON_PID]?.value?.toInt(),
                    minutesSinceClear = counters[MINUTES_SINCE_CLEAR_PID]?.value?.toInt(),
                    modules = moduleScan?.found,
                    uncheckedModules = moduleScan?.unanswered.orEmpty().filter { it.notChecked },
                    moduleScanProblem = moduleScanProblem,
                )
                val distanceUnit = _state.value.settings.units.distance
                updateCheck { copy(result = UsedCarCheck(readings, LocalDateTime.now(), distanceUnit)) }
            } catch (e: CancellationException) {
                updateCheck { copy(message = uiText(R.string.msg_check_stopped)) }
                throw e
            } catch (_: ConnectionLostException) {
                onConnectionLost(session)
                updateCheck { copy(message = uiText(R.string.msg_connection_lost)) }
            } catch (e: ObdException) {
                updateCheck { copy(message = uiText(R.string.msg_car_refused_a_request, e.message.orEmpty())) }
            } finally {
                updateCheck { copy(running = false, step = null) }
            }
        }
    }

    fun stopUsedCarCheck() {
        checkJob?.cancel()
    }

    /** The finished check as text for the share sheet, in the app's language; null if there is none. */
    fun usedCarReport(): String? =
        _state.value.check.result?.let { usedCarReportText(it, appVersion(), ResourceStrings(app.resources)) }

    private fun updateCheck(change: CheckState.() -> CheckState) {
        _state.update { it.copy(check = it.check.change()) }
    }

    // ---- Console ----

    /**
     * Sends a command typed on the Console tab. One that changes the car (`04` clears the fault codes)
     * is only sent once the user [confirmed] it: until then, returns false.
     */
    fun sendRaw(text: String, confirmed: Boolean): Boolean {
        val session = session ?: return true
        val command = text.trim().uppercase()
        if (command.isEmpty() || _state.value.consoleBusy) return true
        if (!confirmed && session.isWrite(command)) return false

        scope.launch {
            appendConsole(ConsoleLine(rawText("> $command"), ConsoleLine.Kind.Sent), busy = true)
            val line = try {
                val reply = session.sendRaw(command)
                ConsoleLine(if (reply.isBlank()) uiText(R.string.msg_console_empty_reply) else rawText(reply), ConsoleLine.Kind.Reply)
            } catch (e: ConnectionLostException) {
                onConnectionLost(session)
                ConsoleLine(uiText(R.string.msg_console_connection_lost, e.message.orEmpty()), ConsoleLine.Kind.Error)
            } catch (e: ObdException) {
                ConsoleLine(rawText(e.message ?: e.toString()), ConsoleLine.Kind.Error)
            } catch (e: IllegalArgumentException) {
                ConsoleLine(rawText(e.message ?: e.toString()), ConsoleLine.Kind.Error)
            }
            appendConsole(line, busy = false)
        }
        return true
    }

    private fun appendConsole(line: ConsoleLine, busy: Boolean) {
        _state.update { it.copy(console = (it.console + line).takeLast(500), consoleBusy = busy) }
    }

    // ---- Helpers ----

    /**
     * [lost] failed with [ConnectionLostException]: tries to get the connection back. Polling resumes
     * afterwards and a trip being recorded continues in the same file; rows are missing for the gap.
     */
    private fun onConnectionLost(lost: ObdClient) {
        // Several requests may fail at once, and one from before a reconnection may fail late.
        if (lost !== session) return
        val link = link ?: return
        val name = deviceName
        attempt?.let { a ->
            (a.outcome as? SessionOutcome.Connected)?.let { a.outcome = it.copy(lost = true) }
        }
        publishAttempt()
        session = null
        cancelPolling()
        _state.update { state ->
            state.copy(
                connection = ConnectionState.Reconnecting(name, uiText(R.string.msg_connection_lost)),
                // Values from before the drop would look current.
                live = state.live.mapValues { LiveReading("—", "", available = false) },
                roundMs = null,
            )
        }
        reconnectJob = scope.launch {
            try {
                val restored = link.reconnect(RECONNECT_POLICY) { progress ->
                    setConnection(ConnectionState.Reconnecting(name, reconnectStep(progress)))
                }
                session = restored.client
                // A report describes the connection in use; the drop stays visible in the session log.
                attempt?.outcome = SessionOutcome.Connected(restored.info.adapterVersion, restored.info.protocol)
                publishAttempt()
                _state.update {
                    it.copy(
                        connection = ConnectionState.Connected(name, restored.info),
                        dashboardPids = supportedDashboardPids(restored),
                    )
                }
                if (dashboardVisible || recorder != null) ensurePolling()
            } catch (e: ReconnectFailedException) {
                closeLink(link)
                setConnection(ConnectionState.Failed(reconnectFailedMessage(name, e)))
                finishRecording(problem = uiText(R.string.msg_trip_connection_not_restored))
            }
        }
    }

    private fun reconnectStep(progress: ReconnectProgress): UiText = when (progress) {
        is ReconnectProgress.Waiting -> {
            val seconds = progress.delay.inWholeSeconds.coerceAtLeast(1)
            val previous = progress.lastError?.let {
                uiText(R.string.msg_reconnect_attempt_failed, progress.attempt - 1, shortReason(it))
            }
            UiText.Joined(listOf(previous ?: uiText(R.string.msg_connection_lost), uiText(R.string.msg_reconnect_waiting, seconds)))
        }
        is ReconnectProgress.Trying -> uiText(R.string.msg_reconnect_trying, progress.attempt, connectStepText(progress.step))
    }

    private fun reconnectFailedMessage(deviceName: String, e: ReconnectFailedException): UiText = UiText.Joined(
        listOfNotNull(
            uiPlural(R.plurals.msg_reconnect_failed, e.attempts, deviceName, e.attempts),
            (e.cause as? Exception)?.let { uiText(R.string.msg_reconnect_last_error, shortReason(it)) },
            uiText(R.string.msg_reconnect_failed_hint),
        ),
    )

    private fun shortReason(e: Exception): UiText = when (e) {
        is EcuNotRespondingException -> carNotReachedReason(e)
        is ConnectionLostException -> uiText(R.string.msg_reason_dropped_again)
        else -> rawText(e.message ?: e.javaClass.simpleName)
    }

    private fun Map<Int, List<Sample>>.withSample(pid: Int, sample: Sample): Map<Int, List<Sample>> {
        val cutoff = sample.timeMs - HISTORY_WINDOW_MS
        val samples = (this[pid].orEmpty() + sample).dropWhile { it.timeMs < cutoff }
        return this + (pid to samples)
    }

    /** Closes [which]; a cancelled attempt passes its own, so it can't close a newer connection. */
    private fun closeLink(which: AdapterLink? = link) {
        which?.close()
        if (link === which) link = null
    }

    private fun setConnection(connection: ConnectionState) {
        _state.update { it.copy(connection = connection) }
    }

    private fun connectErrorMessage(deviceName: String, e: Exception): UiText = when (e) {
        is EcuNotRespondingException -> carNotReachedMessage(e)
        is BleConnectException -> uiText(R.string.msg_connect_ble_failed, deviceName, e.message.orEmpty())
        is NoWifiNetworkException -> uiText(R.string.msg_connect_no_wifi)
        is WifiAdapterUnreachableException -> uiText(R.string.msg_connect_wifi_unreachable, "${e.host}:${e.port}")
        is IOException, is ConnectionLostException -> uiText(R.string.msg_connect_failed_device, deviceName)
        else -> uiText(R.string.msg_connect_failed, e.message ?: e.javaClass.simpleName)
    }
}

/** The model year guessed from [vin] when the user hasn't given one; the VIN itself is not kept. */
private fun CarDataState.withYearFromVin(vin: String?): CarDataState {
    if (modelYear != null) return this
    val year = modelYearFromVin(vin, latest = Year.now().value + 1) ?: return this
    return copy(modelYear = year, modelYearFromVin = true)
}

/** "24 values from 9 requests. 3 requests refused by the car…" after a read. */
internal fun carDataSummaryText(summary: CarDataSummary, values: Int): UiText = UiText.Joined(
    buildList {
        if (summary.answered == 0) {
            add(uiText(R.string.msg_car_data_no_values))
        } else {
            add(
                uiText(
                    R.string.msg_car_data_values_from,
                    uiPlural(R.plurals.msg_car_data_values, values),
                    uiPlural(R.plurals.msg_car_data_requests, summary.answered),
                ),
            )
        }
        if (summary.refused > 0) add(uiPlural(R.plurals.msg_car_data_refused, summary.refused))
        if (summary.noAnswer > 0) add(uiPlural(R.plurals.msg_car_data_no_answer, summary.noAnswer))
        if (summary.skipped > 0) add(uiPlural(R.plurals.msg_car_data_skipped, summary.skipped))
    },
)

/** Display text: the library's value, except the run time shown as hh:mm:ss. */
internal fun liveReading(value: PidValue): LiveReading {
    if (value.pid != RUN_TIME_PID) return LiveReading(value.text, value.unit)
    val seconds = value.value?.toLong() ?: 0L
    val text = String.format(Locale.ROOT, "%02d:%02d:%02d", seconds / 3600, seconds % 3600 / 60, seconds % 60)
    return LiveReading(text, "")
}
