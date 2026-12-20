package com.example.carscanner.ui.screens

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.example.carscanner.check.CHECK_LIMITS
import com.example.carscanner.check.Finding
import com.example.carscanner.check.Severity
import com.example.carscanner.check.UsedCarCheck
import com.example.carscanner.check.Verdict
import com.example.carscanner.ui.CheckState
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun CheckScreen(
    check: CheckState,
    connected: Boolean,
    vin: String?,
    onRun: () -> Unit,
    onStop: () -> Unit,
    report: () -> String?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            if (check.running) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(check.step ?: "Checking…", modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = onStop) { Text("Stop") }
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRun, enabled = connected) {
                        Text(if (check.result == null) "Check this car" else "Check again")
                    }
                    if (check.result != null) {
                        OutlinedButton(onClick = { report()?.let { shareReport(context, it) } }) { Text("Share report") }
                    }
                }
            }
        }
        item {
            Muted(
                "For buying a used car: reads the engine's fault codes and self-tests, looks for signs that the " +
                    "codes were cleared recently, and checks the other modules (ABS, airbag…). Reading only: " +
                    "nothing is changed or cleared. Run it with the engine running or the ignition on.",
            )
        }
        check.message?.let { message -> item { Text(message, style = MaterialTheme.typography.bodyMedium) } }

        check.result?.let { result ->
            item { VerdictCard(result) }
            items(result.findings) { FindingRow(it) }
            if (vin != null) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text("VIN reported by the engine", style = MaterialTheme.typography.titleSmall)
                            Text(vin, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                            Muted(
                                "Compare it with the registration papers and the plate on the car. It is left out " +
                                    "of the shared report.",
                            )
                        }
                    }
                }
            }
            item { Muted(CHECK_LIMITS) }
        }
    }
}

@Composable
private fun VerdictCard(check: UsedCarCheck) {
    val problems = check.verdict == Verdict.ProblemsFound
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (problems) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.surfaceContainerHighest,
            contentColor = if (problems) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSurface,
        ),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(check.verdict.headline, style = MaterialTheme.typography.titleLarge)
            Text(
                "Checked at ${check.takenAt.format(TIME)}",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}

@Composable
private fun FindingRow(finding: Finding) {
    Row(verticalAlignment = Alignment.Top) {
        // Symbol and words carry the meaning; the colour only reinforces it.
        Text(
            finding.severity.symbol,
            style = MaterialTheme.typography.titleMedium,
            fontFamily = FontFamily.Monospace,
            color = severityColor(finding.severity),
            modifier = Modifier.width(28.dp),
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(finding.title, style = MaterialTheme.typography.titleMedium)
            Text(finding.detail, style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Composable
private fun severityColor(severity: Severity): Color = when (severity) {
    Severity.Problem -> MaterialTheme.colorScheme.error
    Severity.Caution -> MaterialTheme.colorScheme.tertiary
    Severity.Info -> MaterialTheme.colorScheme.onSurfaceVariant
    Severity.Good -> MaterialTheme.colorScheme.primary
}

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

private fun shareReport(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_SUBJECT, "Used-car check")
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share report"))
}

private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
