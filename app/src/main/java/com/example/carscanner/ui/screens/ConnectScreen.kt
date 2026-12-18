package com.example.carscanner.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.al0new0lf.obd.simulator.DemoScenario
import com.example.carscanner.obd.DiagnosticsReport
import com.example.carscanner.obd.sessionLogFileName
import com.example.carscanner.ui.BleAdapter
import com.example.carscanner.ui.ConnectionState
import com.example.carscanner.ui.PairedDevice
import com.example.carscanner.ui.UiState
import java.io.File
import java.time.LocalDateTime

@Composable
fun ConnectScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onConnect: (PairedDevice) -> Unit,
    onStartBleScan: () -> Unit,
    onStopBleScan: () -> Unit,
    onConnectBle: (BleAdapter) -> Unit,
    onConnectWifi: (host: String, port: Int) -> Unit,
    onConnectDemo: (DemoScenario) -> Unit,
    onDisconnect: () -> Unit,
    onSaveSessionLog: (Uri) -> Unit,
    onSessionLogMessageShown: () -> Unit,
    onPrepareDiagnosticsLog: () -> Unit,
    onDiagnosticsLogShared: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    // "Report on GitHub" saves the log first, so it can be attached to the form it then opens.
    var reportUrlAfterSave by rememberSaveable { mutableStateOf<String?>(null) }
    val saveLogLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) {
            onSaveSessionLog(uri)
            reportUrlAfterSave?.let { openUrl(context, it) }
        }
        reportUrlAfterSave = null
    }
    var showDiagnosticsDialog by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(state.diagnosticsLog) {
        val log = state.diagnosticsLog ?: return@LaunchedEffect
        state.diagnostics?.let { shareDiagnostics(context, it, log) }
        onDiagnosticsLogShared()
    }
    LaunchedEffect(state.sessionLogMessage) {
        state.sessionLogMessage?.let {
            Toast.makeText(context, it, Toast.LENGTH_LONG).show()
            onSessionLogMessageShown()
        }
    }
    val bluetoothPermissions = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_SCAN)
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { onRefresh() }
    // Asked when the user taps Scan without the scan permission (e.g. granted CONNECT in an older version).
    val scanPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        onRefresh()
        if (granted[Manifest.permission.BLUETOOTH_SCAN] == true) onStartBleScan()
    }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { onRefresh() }

    // Refresh when coming back from the system Bluetooth settings (e.g. after pairing).
    // A scan is only useful while this screen is visible.
    LifecycleResumeEffect(Unit) {
        onRefresh()
        onPauseOrDispose { onStopBleScan() }
    }

    val connecting = state.connection is ConnectionState.Connecting
    val inSession = state.connection is ConnectionState.Connected || state.connection is ConnectionState.Reconnecting

    val report = state.diagnostics
    if (showDiagnosticsDialog && report != null && !connecting) {
        SendDiagnosticsDialog(
            report = report,
            onShare = {
                showDiagnosticsDialog = false
                // With a log, sharing waits for it to be written (state.diagnosticsLog).
                if (report.hasLog) onPrepareDiagnosticsLog() else shareDiagnostics(context, report, log = null)
            },
            onReportOnGitHub = {
                showDiagnosticsDialog = false
                if (report.hasLog) {
                    reportUrlAfterSave = report.issueUrl()
                    saveLogLauncher.launch(sessionLogFileName(LocalDateTime.now()))
                } else {
                    openUrl(context, report.issueUrl())
                }
            },
            onDismiss = { showDiagnosticsDialog = false },
        )
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        item {
            ConnectionStatusCard(
                connection = state.connection,
                canSaveLog = state.sessionLogAvailable,
                canSendDiagnostics = state.diagnostics != null,
                onDisconnect = onDisconnect,
                onSaveLog = { saveLogLauncher.launch(sessionLogFileName(LocalDateTime.now())) },
                onSendDiagnostics = { showDiagnosticsDialog = true },
            )
        }
        if (inSession) return@LazyColumn

        when {
            !state.bluetoothSupported -> item {
                Text("This device has no Bluetooth.", color = MaterialTheme.colorScheme.error)
            }

            !state.permissionGranted -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bluetooth permission is needed to talk to the ELM327 adapter.")
                    Button(onClick = { permissionLauncher.launch(bluetoothPermissions) }) {
                        Text("Grant Bluetooth permission")
                    }
                }
            }

            !state.bluetoothEnabled -> item {
                Button(onClick = {
                    enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }) { Text("Turn on Bluetooth") }
            }

            else -> {
                item { SetupInstructions() }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Paired devices",
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }) { Text("Pair new") }
                    }
                }
                if (state.pairedDevices.isEmpty()) {
                    item { Text("No paired devices yet. Tap \"Pair new\" and pair your adapter (PIN 1234 or 0000).") }
                }
                items(state.pairedDevices, key = { it.address }) { device ->
                    ListItem(
                        supportingContent = {
                            Text(if (device.likelyObd) "${device.address} · likely OBD adapter" else device.address)
                        },
                        modifier = Modifier.clickable(enabled = !connecting) { onConnect(device) },
                    ) {
                        Text(device.name)
                    }
                }
                bleSection(
                    state = state,
                    enabled = !connecting,
                    onScan = {
                        if (state.scanPermissionGranted) onStartBleScan() else scanPermissionLauncher.launch(bluetoothPermissions)
                    },
                    onStopScan = onStopBleScan,
                    onConnect = onConnectBle,
                )
            }
        }

        item {
            WifiSection(
                savedHost = state.wifiHost,
                savedPort = state.wifiPort,
                enabled = !connecting,
                onConnect = onConnectWifi,
            )
        }

        item {
            Text(
                "Demo adapters (no car needed)",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(DemoScenario.entries, key = { it.name }) { scenario ->
            ListItem(
                supportingContent = { Text(scenario.description) },
                modifier = Modifier.clickable(enabled = !connecting) { onConnectDemo(scenario) },
            ) {
                Text(scenario.displayName)
            }
        }
    }
}

/** Bluetooth LE adapters: not paired in the settings, found with a scan instead. */
private fun LazyListScope.bleSection(
    state: UiState,
    enabled: Boolean,
    onScan: () -> Unit,
    onStopScan: () -> Unit,
    onConnect: (BleAdapter) -> Unit,
) {
    item {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 8.dp)) {
            Text(
                "Bluetooth LE adapters",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (state.bleScanning) {
                OutlinedButton(onClick = onStopScan) { Text("Stop") }
            } else {
                OutlinedButton(onClick = onScan, enabled = enabled) { Text("Scan") }
            }
        }
    }
    if (state.bleScanning) {
        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
    state.bleMessage?.let { message -> item { Text(message) } }
    items(state.bleDevices, key = { "ble-${it.address}" }) { device ->
        val details = listOfNotNull(
            device.address,
            "${device.rssi} dBm",
            "likely OBD adapter".takeIf { device.likelyObd },
        ).joinToString(" · ")
        ListItem(
            supportingContent = { Text(details) },
            modifier = Modifier.clickable(enabled = enabled) { onConnect(device) },
        ) {
            Text(device.name)
        }
    }
}

/** Wi-Fi adapters: the phone joins the adapter's own network, then connects over TCP. */
@Composable
private fun WifiSection(
    savedHost: String,
    savedPort: Int,
    enabled: Boolean,
    onConnect: (host: String, port: Int) -> Unit,
) {
    val context = LocalContext.current
    var host by rememberSaveable(savedHost) { mutableStateOf(savedHost) }
    var port by rememberSaveable(savedPort) { mutableStateOf(savedPort.toString()) }
    val portNumber = port.toIntOrNull()?.takeIf { it in 1..65535 }
    val valid = host.isNotBlank() && portNumber != null
    val connect = { if (host.isNotBlank() && portNumber != null) onConnect(host, portNumber) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "Wi-Fi adapters",
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.Panel.ACTION_WIFI))
            }) { Text("Wi-Fi settings") }
        }
        Text(
            "Join the adapter's Wi-Fi network first (often called \"WiFi_OBDII\" or \"V-LINK\"). " +
                "Android may warn that it has no internet: stay connected anyway.",
            style = MaterialTheme.typography.bodySmall,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text("Address") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.weight(2f),
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                label = { Text("Port") },
                singleLine = true,
                isError = port.isNotEmpty() && portNumber == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (enabled) connect() }),
                modifier = Modifier.weight(1f),
            )
        }
        Button(onClick = connect, enabled = enabled && valid) { Text("Connect over Wi-Fi") }
    }
}

@Composable
private fun ConnectionStatusCard(
    connection: ConnectionState,
    canSaveLog: Boolean,
    canSendDiagnostics: Boolean,
    onDisconnect: () -> Unit,
    onSaveLog: () -> Unit,
    onSendDiagnostics: () -> Unit,
) {
    val colors = when (connection) {
        is ConnectionState.Failed -> CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
        is ConnectionState.Connected -> CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        else -> CardDefaults.cardColors()
    }
    Card(colors = colors, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when (connection) {
                ConnectionState.Disconnected -> Text("Not connected", style = MaterialTheme.typography.titleMedium)

                is ConnectionState.Connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Connecting to ${connection.deviceName}", style = MaterialTheme.typography.titleMedium)
                        Text(connection.step, style = MaterialTheme.typography.bodyMedium)
                    }
                }

                is ConnectionState.Reconnecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text("Reconnecting to ${connection.deviceName}", style = MaterialTheme.typography.titleMedium)
                            Text(connection.step, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        "The connection dropped. A trip being recorded continues once the adapter is back.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onDisconnect) { Text("Stop and disconnect") }
                }

                is ConnectionState.Connected -> {
                    val info = connection.info
                    Text("Connected to ${connection.deviceName}", style = MaterialTheme.typography.titleMedium)
                    Text("Adapter: ${info.adapterVersion}")
                    Text("Protocol: ${info.protocol}")
                    Text("Battery (at OBD port): ${info.batteryVoltage?.let { "%.1f V".format(it) } ?: "not reported"}")
                    Text("VIN: ${info.vin ?: "not reported"}")
                    Text("Supported live PIDs: ${info.supportedPids.size}")
                    if (info.ecus.size > 1) Text("ECUs answering: ${info.ecus.joinToString()}")
                    Button(onClick = onDisconnect) { Text("Disconnect") }
                }

                is ConnectionState.Failed -> {
                    Text("Connection failed", style = MaterialTheme.typography.titleMedium)
                    Text(connection.message)
                    if (canSendDiagnostics) {
                        Text(
                            "If your adapter or car should work, send diagnostics so it can be fixed. " +
                                "The VIN is masked.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (connection !is ConnectionState.Connecting && connection !is ConnectionState.Reconnecting &&
                (canSendDiagnostics || canSaveLog)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canSendDiagnostics) OutlinedButton(onClick = onSendDiagnostics) { Text("Send diagnostics") }
                    // Everything the adapter sent and received, also usable as a test recording.
                    if (canSaveLog) OutlinedButton(onClick = onSaveLog) { Text("Save session log") }
                }
            }
        }
    }
}

/** Says what leaves the phone before anything does: the user picks where it goes. */
@Composable
private fun SendDiagnosticsDialog(
    report: DiagnosticsReport,
    onShare: () -> Unit,
    onReportOnGitHub: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Send diagnostics") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Diagnostics help get your adapter and car working. They contain:")
                if (report.hasLog) {
                    Text("• the session log: everything the adapter sent and received, with the VIN masked")
                }
                Text("• the result (${report.result.replaceFirstChar { it.lowercase() }}) and any error")
                Text("• the adapter's name, your phone model, Android and app version")
                Text(
                    "No Bluetooth address, no location. Nothing is sent until you choose where it goes. " +
                        if (report.hasLog) {
                            "\"Report on GitHub\" saves the log, then opens the adapter report form with these " +
                                "details filled in: add your car and attach the log there."
                        } else {
                            "\"Report on GitHub\" opens the adapter report form with these details filled in."
                        },
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onReportOnGitHub) { Text("Report on GitHub") }
                TextButton(onClick = onShare) { Text("Share…") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

/** Opens the share sheet (mail, chat, Drive…) with the report as text and the session log attached. */
private fun shareDiagnostics(context: Context, report: DiagnosticsReport, log: File?) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, report.subject)
        .putExtra(Intent.EXTRA_TEXT, report.text())
    if (log != null) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", log)
        send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(Intent.createChooser(send, "Send diagnostics"))
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, "No browser found to open the report form.", Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SetupInstructions() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Before connecting", style = MaterialTheme.typography.titleMedium)
            Text("1. Plug the ELM327 into the OBD port (under the dashboard, left of the steering column).")
            Text("2. Turn the ignition ON (engine running is fine).")
            Text("3. Pair the adapter in Bluetooth settings. It's usually called \"OBDII\", PIN 1234 or 0000.")
            Text("4. Pick it from the list below.")
            Text(
                "Bluetooth LE adapters (often sold as iPhone-compatible) don't pair: skip step 3 and use " +
                    "\"Scan\" under Bluetooth LE adapters.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
