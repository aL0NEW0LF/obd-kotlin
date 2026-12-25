package io.github.al0new0lf.carscanner.ui.screens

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
import androidx.compose.material3.LocalTextStyle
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.ModulesState
import io.github.al0new0lf.carscanner.ui.UnansweredGroup
import io.github.al0new0lf.carscanner.ui.asString
import io.github.al0new0lf.carscanner.ui.dtcStatusLabels
import io.github.al0new0lf.carscanner.ui.formatModuleAddress
import io.github.al0new0lf.carscanner.ui.groupByReason
import io.github.al0new0lf.carscanner.ui.parseModuleAddress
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
                            stringResource(R.string.modules_checking, modules.checked.coerceAtLeast(1), modules.total),
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(onClick = onStop) { Text(stringResource(R.string.modules_stop)) }
                    }
                    LinearProgressIndicator(
                        progress = { if (modules.total == 0) 0f else modules.checked.toFloat() / modules.total },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            } else {
                Button(onClick = onScan, enabled = connected) { Text(stringResource(R.string.modules_scan)) }
            }
        }
        item {
            val intro = stringResource(R.string.modules_intro)
            val demoCount = modules.demoAddresses.size
            Muted(
                if (demoCount == 0) {
                    intro
                } else {
                    // Two whole sentences in a row, not pieces of one.
                    intro + " " + pluralStringResource(R.plurals.modules_intro_demo, demoCount, demoCount)
                },
            )
        }
        modules.message?.let { message -> item { Text(message.asString(), style = MaterialTheme.typography.bodyMedium) } }

        modules.results?.let { results ->
            if (results.isNotEmpty()) {
                item {
                    Text(
                        pluralStringResource(R.plurals.modules_found, results.size, results.size),
                        style = MaterialTheme.typography.titleMedium,
                    )
                }
            }
            items(results, key = { formatModuleAddress(it.address) }) { ModuleCard(it) }
        }

        if (modules.unanswered.isNotEmpty()) {
            item { UnansweredCard(groupByReason(modules.unanswered)) }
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
                val systemName = identification?.systemName
                Text(
                    systemName ?: stringResource(R.string.modules_unnamed),
                    // The car's own name for the module, in Latin script.
                    style = if (systemName != null) MaterialTheme.typography.titleMedium.ltr() else MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
                Text(formatModuleAddress(module.address), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium.ltr())
            }
            if (identification == null) {
                Muted(stringResource(R.string.modules_no_identification))
            } else {
                identification.partNumber?.let { Detail(stringResource(R.string.modules_part_number), it) }
                identification.softwareVersion?.let { Detail(stringResource(R.string.modules_software), it) }
                identification.hardwareNumber?.let { Detail(stringResource(R.string.modules_hardware), it) }
                identification.serialNumber?.let { Detail(stringResource(R.string.modules_serial_number), it) }
            }
            HorizontalDivider()
            when {
                codes == null -> Muted(stringResource(R.string.modules_no_uds_codes))
                codes.isEmpty() -> Text(stringResource(R.string.modules_no_fault_codes), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else -> {
                    Text(stringResource(R.string.modules_fault_codes_title, codes.size), style = MaterialTheme.typography.titleSmall)
                    codes.forEach { ModuleCodeRow(it) }
                }
            }
        }
    }
}

@Composable
private fun UnansweredCard(groups: List<UnansweredGroup>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.modules_unanswered_title), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(R.string.modules_unanswered_help))
            groups.forEach { group ->
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.modules_unanswered_reason, group.reason.asString()), style = MaterialTheme.typography.bodyMedium)
                    Text(
                        group.addresses.joinToString("  ") { formatModuleAddress(it) },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium.ltr(),
                    )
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
                stringResource(R.string.modules_manufacturer_specific)
            } else {
                stringResource(R.string.modules_no_description)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        val labels = dtcStatusLabels(code.status).map { stringResource(it) }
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
            Text(stringResource(R.string.modules_more_addresses), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(R.string.modules_more_addresses_help))
            addresses.forEach { address ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        formatModuleAddress(address),
                        fontFamily = FontFamily.Monospace,
                        style = LocalTextStyle.current.ltr(),
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { onRemove(address) }) { Text(stringResource(R.string.modules_remove)) }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = text,
                    onValueChange = {
                        text = it
                        invalid = false
                    },
                    label = { Text(stringResource(R.string.modules_address_pair)) },
                    placeholder = { Text(stringResource(R.string.modules_address_placeholder), style = LocalTextStyle.current.ltr()) },
                    textStyle = LocalTextStyle.current.ltr(),
                    singleLine = true,
                    isError = invalid,
                    supportingText = if (invalid) {
                        { Text(stringResource(R.string.modules_address_invalid)) }
                    } else {
                        null
                    },
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = { submit() }, enabled = text.isNotBlank()) { Text(stringResource(R.string.modules_add)) }
            }
        }
    }
}

@Composable
private fun Detail(label: String, value: String) {
    Row {
        Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodyMedium.ltr(), modifier = Modifier.weight(1.5f))
    }
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// Addresses, part numbers and the car's own names read left to right, also in Arabic.
private fun TextStyle.ltr(): TextStyle = copy(textDirection = TextDirection.Ltr)
