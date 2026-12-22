package io.github.al0new0lf.carscanner.ui

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.screens.CarDataScreen
import io.github.al0new0lf.carscanner.ui.screens.CheckScreen
import io.github.al0new0lf.carscanner.ui.screens.ConnectScreen
import io.github.al0new0lf.carscanner.ui.screens.ConsoleScreen
import io.github.al0new0lf.carscanner.ui.screens.DashboardScreen
import io.github.al0new0lf.carscanner.ui.screens.DtcScreen
import io.github.al0new0lf.carscanner.ui.screens.ModulesScreen
import io.github.al0new0lf.carscanner.ui.screens.SettingsScreen
import io.github.al0new0lf.carscanner.ui.screens.TripsScreen

private enum class AppTab(@param:StringRes val title: Int, val needsConnection: Boolean) {
    Connect(R.string.app_tab_connect, false),
    Live(R.string.app_tab_live, true),
    Codes(R.string.app_tab_codes, true),
    Modules(R.string.app_tab_modules, true),
    Check(R.string.app_tab_check, true),
    // Picking the car and downloading its definitions works without an adapter.
    CarData(R.string.app_tab_car_data, false),
    Trips(R.string.app_tab_trips, false),
    Console(R.string.app_tab_console, true),
}

@Composable
fun CarScannerApp(viewModel: CarScannerViewModel = viewModel()) {
    val scanner = viewModel.scanner
    val state by scanner.state.collectAsStateWithLifecycle()
    val reconnecting = state.connection as? ConnectionState.Reconnecting
    // While reconnecting, the user stays where they are: the dashboard comes back by itself.
    val inSession = state.connection is ConnectionState.Connected || reconnecting != null

    var tab by rememberSaveable { mutableStateOf(AppTab.Connect) }
    var wasInSession by rememberSaveable { mutableStateOf(false) }
    // Over the tabs rather than one of them: it is visited rarely, and eight tabs already scroll.
    var showSettings by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = showSettings) { showSettings = false }

    // Jump to the dashboard when a connection is established, back to Connect when it ends.
    LaunchedEffect(inSession) {
        if (inSession != wasInSession) {
            tab = if (inSession) AppTab.Live else AppTab.Connect
            wasInSession = inSession
        }
    }

    // Keep the display on while watching live data or recording a trip (phone in its car mount).
    val view = LocalView.current
    val keepScreenOn = state.settings.keepScreenOn &&
        (state.recording != null || (inSession && tab == AppTab.Live && !showSettings))
    DisposableEffect(keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    CompositionLocalProvider(LocalUnits provides state.settings.units) {
        Scaffold(
            topBar = {
                if (showSettings) {
                    TopAppBar(
                        title = { Text(stringResource(R.string.settings_title)) },
                        navigationIcon = {
                            IconButton(onClick = { showSettings = false }) {
                                Icon(painterResource(R.drawable.ic_arrow_back), contentDescription = stringResource(R.string.settings_back))
                            }
                        },
                    )
                    return@Scaffold
                }
                Column {
                    TopAppBar(
                        title = { Text(stringResource(R.string.app_title)) },
                        actions = {
                            IconButton(onClick = { showSettings = true }) {
                                Icon(painterResource(R.drawable.ic_settings), contentDescription = stringResource(R.string.settings_title))
                            }
                        },
                    )
                    // Scrollable: eight tabs don't fit a phone's width with readable labels.
                    PrimaryScrollableTabRow(selectedTabIndex = tab.ordinal, edgePadding = 0.dp) {
                        AppTab.entries.forEach { item ->
                            Tab(
                                selected = tab == item,
                                onClick = { tab = item },
                                enabled = inSession || !item.needsConnection,
                                text = { Text(stringResource(item.title)) },
                            )
                        }
                    }
                    // The Connect tab shows this in its status card.
                    if (reconnecting != null && tab != AppTab.Connect) {
                        ReconnectingBanner(reconnecting, onStop = scanner::disconnect)
                    }
                }
            },
        ) { innerPadding ->
            val contentModifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)

            if (showSettings) {
                SettingsScreen(
                    settings = state.settings,
                    roundGauges = state.roundGauges,
                    downloadedCarDataBytes = state.downloadedCarDataBytes,
                    carDataBusy = state.carData.let { it.downloading || it.reading || it.loadingVehicles },
                    onChange = scanner::updateSettings,
                    onSetRoundGauges = scanner::setRoundGauges,
                    onRefreshStorage = scanner::refreshStorage,
                    onDeleteCarData = scanner::deleteDownloadedCarData,
                    modifier = contentModifier,
                )
                return@Scaffold
            }

            when (tab) {
                AppTab.Connect -> ConnectScreen(
                    state = state,
                    onRefresh = scanner::refreshBluetooth,
                    onConnect = scanner::connectBluetooth,
                    onStartBleScan = scanner::startBleScan,
                    onStopBleScan = scanner::stopBleScan,
                    onConnectBle = scanner::connectBle,
                    onConnectWifi = scanner::connectWifi,
                    onConnectDemo = scanner::connectDemo,
                    onDisconnect = scanner::disconnect,
                    onSaveSessionLog = scanner::exportSessionLog,
                    onSessionLogMessageShown = scanner::consumeSessionLogMessage,
                    onPrepareDiagnosticsLog = scanner::prepareDiagnosticsLog,
                    onDiagnosticsLogShared = scanner::consumeDiagnosticsLog,
                    modifier = contentModifier,
                )
                AppTab.Live -> DashboardScreen(
                    state = state,
                    onStartPolling = scanner::startPolling,
                    onStopPolling = scanner::stopPolling,
                    onStartRecording = scanner::startRecording,
                    onStopRecording = scanner::stopRecording,
                    onSetPidVisible = scanner::setPidVisible,
                    onShowAllPids = scanner::showAllPids,
                    onSetRoundGauges = scanner::setRoundGauges,
                    onMovePid = scanner::movePid,
                    modifier = contentModifier,
                )
                AppTab.Codes -> DtcScreen(
                    dtc = state.dtc,
                    onRead = scanner::readTroubleCodes,
                    onClear = scanner::clearTroubleCodes,
                    modifier = contentModifier,
                )
                AppTab.Modules -> ModulesScreen(
                    modules = state.modules,
                    connected = state.connection is ConnectionState.Connected,
                    onScan = scanner::scanModules,
                    onStop = scanner::stopModuleScan,
                    onAddAddress = scanner::addModuleAddress,
                    onRemoveAddress = scanner::removeModuleAddress,
                    modifier = contentModifier,
                )
                AppTab.Check -> CheckScreen(
                    check = state.check,
                    connected = state.connection is ConnectionState.Connected,
                    vin = (state.connection as? ConnectionState.Connected)?.info?.vin,
                    onRun = scanner::runUsedCarCheck,
                    onStop = scanner::stopUsedCarCheck,
                    report = scanner::usedCarReport,
                    modifier = contentModifier,
                )
                AppTab.CarData -> CarDataScreen(
                    carData = state.carData,
                    connected = state.connection is ConnectionState.Connected,
                    onLoadVehicles = scanner::loadVehicles,
                    onChooseVehicle = scanner::chooseVehicle,
                    onUpdate = scanner::updateSignalSet,
                    onSetModelYear = scanner::setModelYear,
                    onSetIncludeUnverified = scanner::setIncludeUnverified,
                    onSetCategoryIncluded = scanner::setCategoryIncluded,
                    onRead = scanner::readCarValues,
                    onStop = scanner::stopCarData,
                    modifier = contentModifier,
                )
                AppTab.Trips -> TripsScreen(
                    trips = state.trips,
                    recording = state.recording,
                    message = state.tripMessage,
                    onRefresh = scanner::refreshTrips,
                    onDelete = scanner::deleteTrip,
                    onExport = scanner::exportTrip,
                    onMessageShown = scanner::consumeTripMessage,
                    modifier = contentModifier,
                )
                AppTab.Console -> ConsoleScreen(
                    lines = state.console,
                    busy = state.consoleBusy,
                    onSend = scanner::sendRaw,
                    modifier = contentModifier,
                )
            }
        }
    }
}

@Composable
private fun ReconnectingBanner(state: ConnectionState.Reconnecting, onStop: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        contentColor = MaterialTheme.colorScheme.onErrorContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onErrorContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.app_reconnecting_to, state.deviceName), style = MaterialTheme.typography.titleSmall)
                Text(state.step.asString(), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onStop) { Text(stringResource(R.string.app_stop)) }
        }
    }
}
