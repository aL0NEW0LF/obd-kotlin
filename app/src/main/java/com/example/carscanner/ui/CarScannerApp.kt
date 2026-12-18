package com.example.carscanner.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.carscanner.ui.screens.ConnectScreen
import com.example.carscanner.ui.screens.ConsoleScreen
import com.example.carscanner.ui.screens.DashboardScreen
import com.example.carscanner.ui.screens.DtcScreen
import com.example.carscanner.ui.screens.TripsScreen

private enum class AppTab(val title: String, val needsConnection: Boolean) {
    Connect("Connect", false),
    Live("Live", true),
    Codes("Codes", true),
    Trips("Trips", false),
    Console("Console", true),
}

@Composable
fun CarScannerApp(viewModel: CarScannerViewModel = viewModel()) {
    val scanner = viewModel.scanner
    val state by scanner.state.collectAsStateWithLifecycle()
    val connected = state.connection is ConnectionState.Connected

    var tab by rememberSaveable { mutableStateOf(AppTab.Connect) }
    var wasConnected by rememberSaveable { mutableStateOf(false) }

    // Jump to the dashboard when a connection is established, back to Connect when it drops.
    LaunchedEffect(connected) {
        if (connected != wasConnected) {
            tab = if (connected) AppTab.Live else AppTab.Connect
            wasConnected = connected
        }
    }

    // Keep the display on while watching live data or recording a trip (phone in its car mount).
    val view = LocalView.current
    val keepScreenOn = state.recording != null || (connected && tab == AppTab.Live)
    DisposableEffect(keepScreenOn) {
        view.keepScreenOn = keepScreenOn
        onDispose { view.keepScreenOn = false }
    }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(title = { Text("Car Scanner") })
                PrimaryTabRow(selectedTabIndex = tab.ordinal) {
                    AppTab.entries.forEach { item ->
                        Tab(
                            selected = tab == item,
                            onClick = { tab = item },
                            enabled = connected || !item.needsConnection,
                            text = { Text(item.title) },
                        )
                    }
                }
            }
        },
    ) { innerPadding ->
        val contentModifier = Modifier
            .fillMaxSize()
            .padding(innerPadding)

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
