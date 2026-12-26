package io.github.al0new0lf.carscanner.ui.screens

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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.obd.DiagnosticsReport
import io.github.al0new0lf.carscanner.obd.SessionOutcome
import io.github.al0new0lf.carscanner.obd.sessionLogFileName
import io.github.al0new0lf.carscanner.ui.BleAdapter
import io.github.al0new0lf.carscanner.ui.ConnectionState
import io.github.al0new0lf.carscanner.ui.PairedDevice
import io.github.al0new0lf.carscanner.ui.UiState
import io.github.al0new0lf.carscanner.ui.asString
import io.github.al0new0lf.carscanner.ui.demoDescription
import io.github.al0new0lf.carscanner.ui.demoName
import io.github.al0new0lf.carscanner.ui.resolve
import java.io.File
import java.time.LocalDateTime
import java.util.Locale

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
    val resources = LocalResources.current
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
            Toast.makeText(context, it.resolve(resources), Toast.LENGTH_LONG).show()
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
                Text(stringResource(R.string.connect_no_bluetooth), color = MaterialTheme.colorScheme.error)
            }

            !state.permissionGranted -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.connect_permission_needed))
                    Button(onClick = { permissionLauncher.launch(bluetoothPermissions) }) {
                        Text(stringResource(R.string.connect_grant_permission))
                    }
                }
            }

            !state.bluetoothEnabled -> item {
                Button(onClick = {
                    enableBluetoothLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                }) { Text(stringResource(R.string.connect_turn_on_bluetooth)) }
            }

            else -> {
                item { SetupInstructions() }
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            stringResource(R.string.connect_paired_devices),
                            style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                        }) { Text(stringResource(R.string.connect_pair_new)) }
                    }
                }
                if (state.pairedDevices.isEmpty()) {
                    item { Text(stringResource(R.string.connect_no_paired_devices)) }
                }
                items(state.pairedDevices, key = { it.address }) { device ->
                    ListItem(
                        supportingContent = {
                            Text(
                                if (device.likelyObd) {
                                    stringResource(R.string.connect_paired_likely_obd, ltr(device.address))
                                } else {
                                    ltr(device.address)
                                },
                            )
                        },
                        modifier = Modifier.clickable(enabled = !connecting) { onConnect(device) },
                    ) {
                        Text(isolated(device.name))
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
                stringResource(R.string.connect_demo_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        items(DemoScenario.entries, key = { it.name }) { scenario ->
            ListItem(
                supportingContent = { Text(demoDescription(scenario).asString()) },
                modifier = Modifier.clickable(enabled = !connecting) { onConnectDemo(scenario) },
            ) {
                Text(demoName(scenario).asString())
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
                stringResource(R.string.connect_ble_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            if (state.bleScanning) {
                OutlinedButton(onClick = onStopScan) { Text(stringResource(R.string.connect_ble_stop)) }
            } else {
                OutlinedButton(onClick = onScan, enabled = enabled) { Text(stringResource(R.string.connect_ble_scan)) }
            }
        }
    }
    if (state.bleScanning) {
        item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
    }
    state.bleMessage?.let { message -> item { Text(message.asString()) } }
    items(state.bleDevices, key = { "ble-${it.address}" }) { device ->
        val details = stringResource(
            if (device.likelyObd) R.string.connect_ble_details_likely_obd else R.string.connect_ble_details,
            ltr(device.address),
            ltr(device.rssi.toString()),
        )
        ListItem(
            supportingContent = { Text(details) },
            modifier = Modifier.clickable(enabled = enabled) { onConnect(device) },
        ) {
            Text(isolated(device.name))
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
                stringResource(R.string.connect_wifi_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
            OutlinedButton(onClick = {
                context.startActivity(Intent(Settings.Panel.ACTION_WIFI))
            }) { Text(stringResource(R.string.connect_wifi_settings)) }
        }
        Text(
            stringResource(R.string.connect_wifi_hint),
            style = MaterialTheme.typography.bodySmall,
        )
        // An address and port read left to right in every language.
        val technical = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = host,
                onValueChange = { host = it.trim() },
                label = { Text(stringResource(R.string.connect_wifi_address)) },
                textStyle = technical,
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                modifier = Modifier.weight(2f),
            )
            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit).take(5) },
                label = { Text(stringResource(R.string.connect_wifi_port)) },
                textStyle = technical,
                singleLine = true,
                isError = port.isNotEmpty() && portNumber == null,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go),
                keyboardActions = KeyboardActions(onGo = { if (enabled) connect() }),
                modifier = Modifier.weight(1f),
            )
        }
        Button(onClick = connect, enabled = enabled && valid) { Text(stringResource(R.string.connect_wifi_connect)) }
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
                ConnectionState.Disconnected -> Text(stringResource(R.string.connect_not_connected), style = MaterialTheme.typography.titleMedium)

                is ConnectionState.Connecting -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            stringResource(R.string.connect_connecting_to, isolated(connection.deviceName)),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(connection.step.asString(), style = MaterialTheme.typography.bodyMedium)
                    }
                }

                is ConnectionState.Reconnecting -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
                        Spacer(Modifier.width(12.dp))
                        Column {
                            Text(
                                stringResource(R.string.connect_reconnecting_to, isolated(connection.deviceName)),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(connection.step.asString(), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                    Text(
                        stringResource(R.string.connect_connection_dropped),
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(onClick = onDisconnect) { Text(stringResource(R.string.connect_stop_and_disconnect)) }
                }

                is ConnectionState.Connected -> {
                    val info = connection.info
                    val notReported = stringResource(R.string.connect_not_reported)
                    Text(
                        stringResource(R.string.connect_connected_to, isolated(connection.deviceName)),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(stringResource(R.string.connect_adapter_version, ltr(info.adapterVersion)))
                    Text(stringResource(R.string.connect_protocol, ltr(info.protocol)))
                    val battery = info.batteryVoltage?.let { ltr(String.format(Locale.ROOT, "%.1f V", it)) }
                    Text(stringResource(R.string.connect_battery, battery ?: notReported))
                    Text(stringResource(R.string.connect_vin, info.vin?.let(::ltr) ?: notReported))
                    Text(stringResource(R.string.connect_supported_pids, info.supportedPids.size.toString()))
                    if (info.ecus.size > 1) {
                        Text(stringResource(R.string.connect_ecus_answering, ltr(info.ecus.joinToString())))
                    }
                    Button(onClick = onDisconnect) { Text(stringResource(R.string.connect_disconnect)) }
                }

                is ConnectionState.Failed -> {
                    Text(stringResource(R.string.connect_failed), style = MaterialTheme.typography.titleMedium)
                    Text(connection.message.asString())
                    if (canSendDiagnostics) {
                        Text(
                            stringResource(R.string.connect_send_diagnostics_hint),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            if (connection !is ConnectionState.Connecting && connection !is ConnectionState.Reconnecting &&
                (canSendDiagnostics || canSaveLog)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (canSendDiagnostics) {
                        OutlinedButton(onClick = onSendDiagnostics) {
                            Text(stringResource(R.string.connect_send_diagnostics))
                        }
                    }
                    // Everything the adapter sent and received, also usable as a test recording.
                    if (canSaveLog) {
                        OutlinedButton(onClick = onSaveLog) { Text(stringResource(R.string.connect_save_session_log)) }
                    }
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
        title = { Text(stringResource(R.string.connect_send_diagnostics)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.connect_diagnostics_intro))
                if (report.hasLog) {
                    Text(stringResource(R.string.connect_diagnostics_item_log))
                }
                Text(stringResource(R.string.connect_diagnostics_item_result, outcomeLabel(report.outcome)))
                Text(stringResource(R.string.connect_diagnostics_item_device))
                Text(
                    stringResource(
                        if (report.hasLog) {
                            R.string.connect_diagnostics_privacy_with_log
                        } else {
                            R.string.connect_diagnostics_privacy_no_log
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = {
            Row {
                TextButton(onClick = onReportOnGitHub) { Text(stringResource(R.string.connect_report_on_github)) }
                TextButton(onClick = onShare) { Text(stringResource(R.string.connect_share)) }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.connect_cancel)) } },
    )
}

/** The result as the dialog lists it; the report itself keeps [DiagnosticsReport.result] in English. */
@Composable
private fun outcomeLabel(outcome: SessionOutcome): String = stringResource(
    when (outcome) {
        SessionOutcome.Unfinished -> R.string.connect_result_unfinished
        is SessionOutcome.Connected ->
            if (outcome.lost) R.string.connect_result_connected_lost else R.string.connect_result_connected
        is SessionOutcome.Failed -> R.string.connect_result_failed
    },
)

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
    context.startActivity(Intent.createChooser(send, context.getString(R.string.connect_send_diagnostics)))
}

private fun openUrl(context: Context, url: String) {
    try {
        context.startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(context, context.getString(R.string.connect_no_browser), Toast.LENGTH_LONG).show()
    }
}

@Composable
private fun SetupInstructions() {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.connect_setup_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.connect_setup_step_plug))
            Text(stringResource(R.string.connect_setup_step_ignition))
            Text(stringResource(R.string.connect_setup_step_pair))
            Text(stringResource(R.string.connect_setup_step_pick))
            Text(
                stringResource(R.string.connect_setup_ble_note),
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

// Bidi isolates: an address, version or protocol keeps its left-to-right order inside an Arabic
// sentence without changing the direction of the sentence around it.
internal fun ltr(text: String): String = "\u2066$text\u2069"

// A device name takes its direction from its own letters, isolated from the sentence around it.
private fun isolated(text: String): String = "\u2068$text\u2069"
