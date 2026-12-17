package com.example.carscanner.ui.screens

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.al0new0lf.obd.simulator.DemoScenario
import com.example.carscanner.ui.ConnectionState
import com.example.carscanner.ui.PairedDevice
import com.example.carscanner.ui.UiState

@Composable
fun ConnectScreen(
    state: UiState,
    onRefresh: () -> Unit,
    onConnect: (PairedDevice) -> Unit,
    onConnectDemo: (DemoScenario) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { onRefresh() }
    val enableBluetoothLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { onRefresh() }

    // Refresh when coming back from the system Bluetooth settings (e.g. after pairing).
    LifecycleResumeEffect(Unit) {
        onRefresh()
        onPauseOrDispose { }
    }

    val connecting = state.connection is ConnectionState.Connecting
    val connected = state.connection is ConnectionState.Connected

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(16.dp),
    ) {
        item { ConnectionStatusCard(state.connection, onDisconnect) }
        if (connected) return@LazyColumn

        when {
            !state.bluetoothSupported -> item {
                Text("This device has no Bluetooth.", color = MaterialTheme.colorScheme.error)
            }

            !state.permissionGranted -> item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Bluetooth permission is needed to talk to the ELM327 adapter.")
                    Button(onClick = { permissionLauncher.launch(Manifest.permission.BLUETOOTH_CONNECT) }) {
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
            }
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

@Composable
private fun ConnectionStatusCard(connection: ConnectionState, onDisconnect: () -> Unit) {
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
                }
            }
        }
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
        }
    }
}
