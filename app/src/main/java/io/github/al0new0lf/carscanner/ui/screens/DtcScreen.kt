package io.github.al0new0lf.carscanner.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.obd.DtcDescriptions
import io.github.al0new0lf.obd.DtcInfo
import io.github.al0new0lf.obd.FreezeFrame
import io.github.al0new0lf.obd.MonitorStatus
import io.github.al0new0lf.obd.Readiness
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.text.style.TextAlign
import io.github.al0new0lf.carscanner.ui.DtcState
import io.github.al0new0lf.carscanner.ui.LocalUnits
import io.github.al0new0lf.carscanner.ui.asString
import io.github.al0new0lf.carscanner.ui.liveReading
import io.github.al0new0lf.carscanner.ui.monitorLabel
import io.github.al0new0lf.carscanner.ui.text

@Composable
fun DtcScreen(
    dtc: DtcState,
    onRead: () -> Unit,
    onClear: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var confirmClear by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(onClick = onRead, enabled = !dtc.loading) { Text(stringResource(R.string.codes_read)) }
                OutlinedButton(onClick = { confirmClear = true }, enabled = !dtc.loading) { Text(stringResource(R.string.codes_clear)) }
                if (dtc.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            }
        }
        item {
            Text(
                stringResource(R.string.codes_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        dtc.message?.let { message -> item { Text(message.asString(), style = MaterialTheme.typography.bodyMedium) } }

        dtc.report?.let { report ->
            item { CodeSection(stringResource(R.string.codes_section_stored), report.stored) }
            item { CodeSection(stringResource(R.string.codes_section_pending), report.pending) }
            item {
                val permanent = report.permanent
                if (permanent != null) {
                    CodeSection(stringResource(R.string.codes_section_permanent), permanent)
                } else {
                    Text(
                        stringResource(R.string.codes_permanent_unsupported),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { FreezeFrameCard(dtc.freezeFrame) }
            item {
                dtc.readiness?.let { ReadinessCard(it) } ?: Text(
                    stringResource(R.string.codes_readiness_no_answer),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.codes_clear_confirm_title)) },
            text = {
                Text(stringResource(R.string.codes_clear_confirm_text))
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text(stringResource(R.string.codes_clear_confirm)) }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.codes_cancel)) } },
        )
    }
}

@Composable
private fun CodeSection(title: String, codes: List<String>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.codes_section_title, title, codes.size), style = MaterialTheme.typography.titleMedium)
            if (codes.isEmpty()) {
                Text(stringResource(R.string.codes_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
            } else {
                codes.forEach { code -> CodeRow(DtcDescriptions.describe(code)) }
            }
        }
    }
}

@Composable
private fun FreezeFrameCard(freezeFrame: FreezeFrame?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.codes_freeze_frame_title), style = MaterialTheme.typography.titleMedium)
            // A local copy: properties from another module (the OBD library) can't be smart-cast.
            val dtc = freezeFrame?.dtc
            when {
                freezeFrame == null -> Muted(stringResource(R.string.codes_freeze_frame_unavailable))
                dtc == null -> Muted(stringResource(R.string.codes_freeze_frame_none))
                else -> {
                    Text(
                        stringResource(R.string.codes_freeze_frame_heading, dtc),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    DtcDescriptions.describe(dtc).description?.let { Muted("$dtc: $it") }
                    Muted(stringResource(R.string.codes_freeze_frame_hint))
                    if (freezeFrame.values.isEmpty()) {
                        Muted(stringResource(R.string.codes_freeze_frame_no_values))
                    }
                    val units = LocalUnits.current
                    freezeFrame.values.forEach { value ->
                        val reading = units.show(liveReading(value))
                        Row(verticalAlignment = Alignment.Top) {
                            Text(
                                value.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${reading.value} ${reading.unit}".trim(),
                                style = MaterialTheme.typography.bodyMedium,
                                textAlign = TextAlign.End,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ReadinessCard(readiness: Readiness) {
    val supported = readiness.supported
    val incomplete = readiness.incomplete
    val verdict = when {
        readiness.milOn -> Verdict(
            "✕",
            pluralStringResource(R.plurals.codes_mil_on, readiness.storedCodeCount, readiness.storedCodeCount),
            stringResource(R.string.codes_mil_on_detail),
        )
        incomplete.isNotEmpty() -> Verdict(
            "!",
            pluralStringResource(R.plurals.codes_not_ready, supported.size, incomplete.size, supported.size),
            stringResource(R.string.codes_not_ready_detail),
        )
        else -> Verdict(
            "✓",
            pluralStringResource(R.plurals.codes_ready, supported.size, supported.size),
            stringResource(R.string.codes_ready_detail),
        )
    }
    val failing = readiness.milOn

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.codes_readiness_title), style = MaterialTheme.typography.titleMedium)
            Muted(stringResource(R.string.codes_readiness_intro))

            // Verdict: symbol + words, colour only reinforces it.
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = if (failing) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = if (failing) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(verdict.symbol, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(end = 12.dp))
                    Column {
                        Text(verdict.headline, style = MaterialTheme.typography.titleSmall)
                        Text(verdict.detail, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            val sinceClear = listOfNotNull(
                readiness.kmSinceClear?.let { LocalUnits.current.distance.text(it).asString() },
                readiness.warmUpsSinceClear?.let { pluralStringResource(R.plurals.codes_warm_ups, it, it) },
            )
            if (sinceClear.isNotEmpty()) {
                Muted(stringResource(R.string.codes_since_clear, sinceClear.joinToString(" · ")))
            }

            supported.forEach { monitor ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(monitorLabel(monitor.name).asString(), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    val done = monitor.status == MonitorStatus.Complete
                    Text(
                        stringResource(if (done) R.string.codes_monitor_complete else R.string.codes_monitor_incomplete),
                        style = MaterialTheme.typography.labelLarge,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
            val notFitted = readiness.monitors.filter { it.status == MonitorStatus.NotSupported }
            if (notFitted.isNotEmpty()) {
                val names = notFitted.map { monitorLabel(it.name).asString() }
                Muted(stringResource(R.string.codes_not_fitted, names.joinToString(stringResource(R.string.codes_list_separator))))
            }
            if (incomplete.isNotEmpty()) {
                Text(
                    stringResource(R.string.codes_drive_hint),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}

private class Verdict(val symbol: String, val headline: String, val detail: String)

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun CodeRow(info: DtcInfo) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(info.code, style = MaterialTheme.typography.titleLarge, fontFamily = FontFamily.Monospace)
        Text(
            text = info.description ?: when {
                info.manufacturerSpecific -> stringResource(R.string.codes_manufacturer_specific)
                else -> stringResource(R.string.codes_no_description)
            },
            style = MaterialTheme.typography.bodyLarge,
        )
        Text(
            info.system,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
