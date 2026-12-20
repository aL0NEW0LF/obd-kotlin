package com.example.carscanner.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.carscanner.ui.ModulesState
import com.example.carscanner.ui.dtcStatusLabels
import com.example.carscanner.ui.formatModuleAddress
import com.example.carscanner.ui.parseModuleAddress
import io.github.al0new0lf.obd.DtcDescriptions
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.UdsTroubleCode

@Composable
fun ModulesScreen(
    modules: ModulesState,
    connected: Boolean,
    onScan: () -> Unit,
    onStop: () -> Unit,
    onAddAddress: (ModuleAddress) -> Unit,
    onRemoveAddress: (ModuleAddress) -> Unit,
    modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            if (modules.scanning) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "Checking address ${modules.checked.coerceAtLeast(1)} of ${modules.total}…",
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = onStop) { Text("Stop") }
                    }
                    LinearProgressIndicator(
                        progress = { if (modules.total == 0) 0f else modules.checked.toFloat() / modules.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Button(onClick = onScan, enabled = connected) { Text("Scan for modules") }
            }
        }
        item {
            val demo = if (modules.demoAddresses.isNotEmpty()) " For the demo car, its ${modules.demoAddresses.size} modules are included." else ""
            Muted(
                "Looks for modules at the standard OBD addresses (7E0 to 7E7) and the ones you add below, then " +
                    "reads what each one says about itself and its fault codes. Reading only: nothing is changed " +
                    "or cleared.$demo",
            )
        }
        modules.message?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium) } }

        modules.results?.let { results ->
            if (results.isNotEmpty()) {
                item { Text("${results.size} module${if (results.size == 1) "" else "s"} found", style = MaterialTheme.typography.titleMedium) }
            }
            items(results, key = { formatModuleAddress(it.address) }) { ModuleCard(it) }
        }

        item { AddressesCard(modules.userAddresses, onAddAddress, onRemoveAddress) }
    }
}

@Composable
private fun ModuleCard(module: ModuleScanResult) {
    // Local copies: properties from another module (the OBD library) can't be smart-cast.
    val identification = module.identification
    val codes = module.faultCodes
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    identification?.systemName ?: "Unnamed module",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(formatModuleAddress(module.address), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium)
            }
            if (identification == null) {
                Muted("Didn't say what it is.")
            } else {
                identification.partNumber?.let { Detail("Part number", it) }
                identification.softwareVersion?.let { Detail("Software", it) }
                identification.hardwareNumber?.let { Detail("Hardware", it) }
                identification.serialNumber?.let { Detail("Serial number", it) }
            }
            HorizontalDivider()
            when {
                codes == null -> Muted(
                    "Doesn't report fault codes this way. For the engine's OBD-II codes, see the Codes tab.",
                )
                codes.isEmpty() -> Text("No fault codes", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    Text("Fault codes (${codes.size})", style = MaterialTheme.typography.titleSmall)
                    codes.forEach { ModuleCodeRow(it) }
                }
            }
        }
    }
}

@Composable
private fun ModuleCodeRow(code: UdsTroubleCode) {
    val info = DtcDescriptions.describe(code.code)
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(code.code, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
        Text(
            info.description ?: if (info.manufacturerSpecific) {
                "Manufacturer-specific code: its meaning depends on the car maker."
            } else {
                "No description in the offline list."
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        val labels = dtcStatusLabels(code.status)
        Muted((listOf(info.system) + labels).joinToString(" · "))
    }
}

@Composable
private fun AddressesCard(
    addresses: List<ModuleAddress>,
    onAdd: (ModuleAddress) -> Unit,
    onRemove: (ModuleAddress) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf("") }
    var invalid by rememberSaveable { mutableStateOf(false) }
    fun submit() {
        val address = parseModuleAddress(text)
        if (address == null) {
            invalid = true
        } else {
            onAdd(address)
            text = ""
            invalid = false
        }
    }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("More addresses", style = MaterialTheme.typography.titleMedium)
            Muted(
                "Other modules use addresses chosen by the car maker. Add a pair (request / reply, e.g. 760/768) " +
                    "only if you know it belongs to this car, from its documentation or OBDb: the scan sends " +
                    "requests to it.",
            )
            addresses.forEach { address ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(formatModuleAddress(address), fontFamily = FontFamily.Monospace, modifier = Modifier.weight(1f))
                    TextButton(onClick = { onRemove(address) }) { Text("Remove") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        invalid = false
                    },
                    label = { Text("Address pair") },
                    placeholder = { Text("760/768") },
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text("Two different 3-digit hex IDs up to 7FF, request first and not 7DF (that one reaches every ECU), e.g. 760/768") }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { submit() }, enabled = text.isNotBlank()) { Text("Add") }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1.5f))
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}
