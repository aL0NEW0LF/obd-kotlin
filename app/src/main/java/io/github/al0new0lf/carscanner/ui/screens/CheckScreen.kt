package io.github.al0new0lf.carscanner.ui.screens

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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.check.Finding
import io.github.al0new0lf.carscanner.check.Severity
import io.github.al0new0lf.carscanner.check.UsedCarCheck
import io.github.al0new0lf.carscanner.check.Verdict
import io.github.al0new0lf.carscanner.ui.CheckState
import io.github.al0new0lf.carscanner.ui.asString
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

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
                        Text(check.step?.asString() ?: stringResource(R.string.check_screen_checking), modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = onStop) { Text(stringResource(R.string.check_screen_stop)) }
                    }
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = onRun, enabled = connected) {
                        Text(
                            stringResource(
                                if (check.result == null) R.string.check_screen_run else R.string.check_screen_run_again,
                            ),
                        )
                    }
                    if (check.result != null) {
                        OutlinedButton(onClick = { report()?.let { shareReport(context, it) } }) {
                            Text(stringResource(R.string.check_screen_share_report))
                        }
                    }
                }
            }
        }
        item {
            Muted(stringResource(R.string.check_screen_intro))
        }
        check.message?.let { message -> item { Text(message.asString(), style = MaterialTheme.typography.bodyMedium) } }

        check.result?.let { result ->
            item { VerdictCard(result) }
            items(result.findings) { FindingRow(it) }
            if (vin != null) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(stringResource(R.string.check_screen_vin_title), style = MaterialTheme.typography.titleSmall)
                            Text(
                                vin,
                                fontFamily = FontFamily.Monospace,
                                style = MaterialTheme.typography.titleMedium.copy(textDirection = TextDirection.Ltr),
                            )
                            Muted(stringResource(R.string.check_screen_vin_note))
                        }
                    }
                }
            }
            item { Muted(stringResource(R.string.check_limits)) }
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
            Text(stringResource(check.verdict.headline), style = MaterialTheme.typography.titleLarge)
            val locale = LocalConfiguration.current.locales[0]
            Text(
                stringResource(R.string.check_screen_checked_at, check.takenAt.format(TIME.withLocale(locale))),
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
            Text(finding.title.asString(), style = MaterialTheme.typography.titleMedium)
            Text(finding.detail.asString(), style = MaterialTheme.typography.bodyMedium)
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
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.check_screen_share_subject))
        .putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.check_screen_share_report)))
}

// In the user's language (12 or 24 hours, its own words); java.time keeps 0-9 digits.
private val TIME: DateTimeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT)
