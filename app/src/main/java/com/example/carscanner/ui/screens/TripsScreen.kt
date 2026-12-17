package com.example.carscanner.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.carscanner.trip.TripSummary
import com.example.carscanner.ui.RecordingState
import com.example.carscanner.ui.formatDuration
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

@Composable
fun TripsScreen(
    trips: List<TripSummary>,
    recording: RecordingState?,
    message: String?,
    onRefresh: () -> Unit,
    onDelete: (TripSummary) -> Unit,
    onExport: (TripSummary, Uri) -> Unit,
    onMessageShown: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) { onRefresh() }
    LaunchedEffect(message) {
        if (message != null) {
            Toast.makeText(context, message, Toast.LENGTH_LONG).show()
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
                "Recorded trips are CSV files: one row per refresh, one column per value. " +
                    "Open them in Excel, Google Sheets or Python.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (trips.isEmpty()) {
            item { Text("No trips yet. Connect, open the Live tab and tap \"Record trip\".") }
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
            title = { Text("Delete this trip?") },
            text = { Text("${tripTitle(trip)} will be permanently deleted from the phone.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(trip)
                    tripToDelete = null
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { tripToDelete = null }) { Text("Cancel") } },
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
    val context = LocalContext.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, top = 16.dp, end = 8.dp, bottom = 8.dp)) {
            Text(tripTitle(trip), style = MaterialTheme.typography.titleMedium)
            val details = buildList {
                trip.durationSec?.let { add(formatDuration(it)) }
                add("${trip.rows} rows")
                add(Formatter.formatShortFileSize(context, trip.sizeBytes))
            }.joinToString(" · ")
            Text(
                if (isRecording) "Recording… · $details" else details,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!isRecording) {
                Row(horizontalArrangement = Arrangement.End, modifier = Modifier.fillMaxWidth()) {
                    TextButton(onClick = onShare, enabled = trip.rows > 0) { Text("Share") }
                    TextButton(onClick = onSave, enabled = trip.rows > 0) { Text("Save as…") }
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
}

private val TITLE_FORMAT: DateTimeFormatter =
    DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)

private fun tripTitle(trip: TripSummary): String =
    trip.startedAt?.format(TITLE_FORMAT) ?: trip.file.nameWithoutExtension

/** Opens the share sheet (Gmail, Drive, Files…) with the CSV attached. */
private fun shareTrip(context: Context, trip: TripSummary) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", trip.file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("text/csv")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, "Car Scanner trip ${trip.file.nameWithoutExtension}")
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share trip"))
}
