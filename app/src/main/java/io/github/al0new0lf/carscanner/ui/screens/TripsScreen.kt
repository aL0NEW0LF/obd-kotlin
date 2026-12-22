package io.github.al0new0lf.carscanner.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.trip.TripSummary
import io.github.al0new0lf.carscanner.ui.RecordingState
import io.github.al0new0lf.carscanner.ui.UiText
import io.github.al0new0lf.carscanner.ui.formatDuration
import io.github.al0new0lf.carscanner.ui.resolve
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

@Composable
fun TripsScreen(
    trips: List<TripSummary>,
    recording: RecordingState?,
    message: UiText?,
    onRefresh: () -> Unit,
    onDelete: (TripSummary) -> Unit,
    onExport: (TripSummary, Uri) -> Unit,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    LaunchedEffect(Unit) { onRefresh() }
    LaunchedEffect(message) {
        if (message != null) {
            Toast.makeText(context, message.resolve(resources), Toast.LENGTH_LONG).show()
            onMessageShown()
        }
    }

    // "Save as…": remember which trip by path so it survives process death while the picker is open.
    var pendingSavePath by rememberSaveable { mutableStateOf<String?>(null) }
    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        val trip = trips.firstOrNull { it.file.path == pendingSavePath }
        pendingSavePath = null
        if (uri != null && trip != null) onExport(trip, uri)
    }
    var tripToDelete by remember { mutableStateOf<TripSummary?>(null) }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                stringResource(R.string.trips_intro),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trips.isEmpty()) {
            item { Text(stringResource(R.string.trips_empty)) }
        }
        items(trips, key = { it.file.path }) { trip ->
            TripCard(
                trip = trip,
                isRecording = trip.file.name == recording?.fileName,
                onShare = { shareTrip(context, trip) },
                onSave = {
                    pendingSavePath = trip.file.path
                    saveLauncher.launch(trip.file.name)
                },
                onDelete = { tripToDelete = trip },
            )
        }
    }

    tripToDelete?.let { trip ->
        AlertDialog(
            onDismissRequest = { tripToDelete = null },
            title = { Text(stringResource(R.string.trips_delete_title)) },
            text = { Text(stringResource(R.string.trips_delete_message, tripTitle(trip))) },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(trip)
                    tripToDelete = null
                }) { Text(stringResource(R.string.trips_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { tripToDelete = null }) { Text(stringResource(R.string.trips_cancel)) }
            },
        )
    }
}

@Composable
private fun TripCard(
    trip: TripSummary,
    isRecording: Boolean,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onDelete: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Text(tripTitle(trip), style = MaterialTheme.typography.titleMedium)
            val rows = pluralStringResource(R.plurals.trips_rows, trip.rows, trip.rows)
            val details = buildList {
                trip.durationSec?.let { add(formatDuration(it)) }
                add(rows)
                add(formatFileSize(trip.sizeBytes))
            }.joinToString(" · ")
            Text(
                if (isRecording) stringResource(R.string.trips_recording_details, details) else details,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isRecording) {
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onShare, enabled = trip.rows > 0) { Text(stringResource(R.string.trips_share)) }
                    TextButton(onClick = onSave, enabled = trip.rows > 0) { Text(stringResource(R.string.trips_save_as)) }
                    TextButton(onClick = onDelete) {
                        Text(stringResource(R.string.trips_delete), color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

private val TITLE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

// In the app's language even when it differs from the phone's (a formatter keeps the locale it was made with).
@Composable
private fun tripTitle(trip: TripSummary): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { TITLE_FORMAT.withLocale(locale) }
    return trip.startedAt?.format(format) ?: trip.file.nameWithoutExtension
}

// Not Formatter.formatShortFileSize: in Arabic it would switch to Arabic-Indic digits, and values
// keep 0-9 digits and "." decimals in every language, like the gauges.
private fun formatFileSize(bytes: Long): String {
    fun scaled(value: Double, unit: String) =
        String.format(Locale.ROOT, if (value < 10) "%.1f %s" else "%.0f %s", value, unit)
    return when {
        bytes < 1_000 -> "$bytes B"
        bytes < 1_000_000 -> scaled(bytes / 1e3, "kB")
        bytes < 1_000_000_000 -> scaled(bytes / 1e6, "MB")
        else -> scaled(bytes / 1e9, "GB")
    }
}

/** Opens the share sheet (Gmail, Drive, Files…) with the CSV attached. */
private fun shareTrip(context: Context, trip: TripSummary) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", trip.file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, context.getString(R.string.trips_share_subject, trip.file.nameWithoutExtension))
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, context.getString(R.string.trips_share_chooser)))
}
