package com.example.carscanner.ui.screens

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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.obd.DtcDescriptions
import io.github.al0new0lf.obd.DtcInfo
import io.github.al0new0lf.obd.FreezeFrame
import io.github.al0new0lf.obd.MonitorStatus
import io.github.al0new0lf.obd.Readiness
import androidx.compose.material3.CardDefaults
import androidx.compose.ui.text.style.TextAlign
import com.example.carscanner.ui.DtcState
import com.example.carscanner.ui.liveReading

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
                Button(onClick = onRead, enabled = !dtc.loading) { Text("Read") }
                OutlinedButton(onClick = { confirmClear = true }, enabled = !dtc.loading) { Text("Clear codes") }
                if (dtc.loading) CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 3.dp)
            }
        }
        item {
            Text(
                "Reads fault codes, the freeze frame and the readiness monitors of the engine ECU (standard " +
                    "OBD-II). For other modules (gearbox, ABS, airbag…), see the Modules tab.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        dtc.message?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium) } }

        dtc.report?.let { report ->
            item { CodeSection("Stored (confirmed)", report.stored) }
            item { CodeSection("Pending", report.pending) }
            item {
                val permanent = report.permanent
                if (permanent != null) {
                    CodeSection("Permanent", permanent)
                } else {
                    Text(
                        "Permanent codes: not supported by this ECU",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            item { FreezeFrameCard(dtc.freezeFrame) }
            item {
                dtc.readiness?.let { ReadinessCard(it) } ?: Text(
                    "Readiness monitors: the ECU didn't answer.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("Clear fault codes?") },
            text = {
                Text(
                    "Engine OFF, ignition ON. This also erases freeze-frame data and resets the readiness " +
                        "monitors. You'll have to drive the car before an emissions test (contrôle technique). " +
                        "If the fault is still there, the code will come back.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmClear = false
                    onClear()
                }) { Text("Clear") }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun CodeSection(title: String, codes: List<String>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("$title (${codes.size})", style = MaterialTheme.typography.titleMedium)
            if (codes.isEmpty()) {
                Text("No codes", color = MaterialTheme.colorScheme.onSurfaceVariant)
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
            Text("Freeze frame", style = MaterialTheme.typography.titleMedium)
            // A local copy: properties from another module (the OBD library) can't be smart-cast.
            val dtc = freezeFrame?.dtc
            when {
                freezeFrame == null -> Muted("Not available from this ECU.")
                dtc == null -> Muted(
                    "None stored. The ECU saves one when it confirms a fault code.",
                )
                else -> {
                    Text(
                        "Engine conditions saved when $dtc was set",
                        style = MaterialTheme.typography.bodyLarge,
                    )
                    DtcDescriptions.describe(dtc).description?.let { Muted("$dtc: $it") }
                    Muted("Shows whether the fault appeared cold or hot, at idle or under load, at what speed…")
                    if (freezeFrame.values.isEmpty()) {
                        Muted("The ECU didn't return any values for it.")
                    }
                    freezeFrame.values.forEach { value ->
                        val reading = liveReading(value)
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
            "Check-engine light ON (${readiness.storedCodeCount} stored code${if (readiness.storedCodeCount == 1) "" else "s"})",
            "A lit check-engine light fails an emissions inspection. Fix the fault first.",
        )
        incomplete.isNotEmpty() -> Verdict(
            "!",
            "Not ready: ${incomplete.size} of ${supported.size} monitors incomplete",
            "Drive more before the contrôle technique (see below).",
        )
        else -> Verdict(
            "✓",
            "Ready: all ${supported.size} supported monitors complete",
            "Check-engine light off.",
        )
    }
    val failing = readiness.milOn

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Readiness monitors", style = MaterialTheme.typography.titleMedium)
            Muted("The engine ECU's emissions self-tests. Inspection stations read them over OBD.")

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
                readiness.kmSinceClear?.let { "$it km" },
                readiness.warmUpsSinceClear?.let { "$it warm-ups" },
            )
            if (sinceClear.isNotEmpty()) Muted("Since codes were last cleared: ${sinceClear.joinToString(" · ")}")

            supported.forEach { monitor ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(monitor.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    val done = monitor.status == MonitorStatus.Complete
                    Text(
                        if (done) "✓ Complete" else "… Incomplete",
                        style = MaterialTheme.typography.labelLarge,
                        color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    )
                }
            }
            val notFitted = readiness.monitors.filter { it.status == MonitorStatus.NotSupported }
            if (notFitted.isNotEmpty()) {
                Muted("Not fitted on this engine: ${notFitted.joinToString { it.name }}")
            }
            if (incomplete.isNotEmpty()) {
                Text(
                    "Monitors reset when codes are cleared or the battery is disconnected. To complete them, " +
                        "start from cold and drive 20–30 min mixing town driving, a steady 80–100 km/h stretch and " +
                        "some idling, then read again. EVAP often needs a cold start with a part-full tank and " +
                        "can take several days.",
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
                info.manufacturerSpecific -> "Manufacturer-specific code: its meaning depends on the car maker (SEAT/VW)."
                else -> "No description in the offline list."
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
