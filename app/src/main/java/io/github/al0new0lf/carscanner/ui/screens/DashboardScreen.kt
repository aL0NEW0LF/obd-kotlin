package io.github.al0new0lf.carscanner.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import io.github.al0new0lf.carscanner.ui.LiveReading
import io.github.al0new0lf.carscanner.ui.LocalUnits
import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.obd.LivePid
import io.github.al0new0lf.carscanner.ui.gauge.GaugeSpec
import io.github.al0new0lf.carscanner.ui.gauge.RoundGaugeCard
import io.github.al0new0lf.carscanner.ui.RecordingState
import io.github.al0new0lf.carscanner.ui.formatDuration
import kotlinx.coroutines.delay
import java.util.Locale
import io.github.al0new0lf.carscanner.ui.UiState
import io.github.al0new0lf.carscanner.ui.chart.LiveChartCard
import io.github.al0new0lf.carscanner.ui.chart.Sample
import io.github.al0new0lf.carscanner.ui.chart.Sparkline

private const val SPARKLINE_WINDOW_MS = 60_000L

@Composable
fun DashboardScreen(
    state: UiState,
    onStartPolling: () -> Unit,
    onStopPolling: () -> Unit,
    onStartRecording: () -> Unit,
    onStopRecording: () -> Unit,
    onSetPidVisible: (pid: Int, visible: Boolean) -> Unit,
    onShowAllPids: () -> Unit,
    onSetRoundGauges: (Boolean) -> Unit,
    onMovePid: (fromPid: Int, toPid: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Poll while this screen is visible and the app is in the foreground. A recording trip keeps
    // polling on its own (in the background too).
    LifecycleStartEffect(Unit) {
        onStartPolling()
        onStopOrDispose { onStopPolling() }
    }

    if (state.dashboardPids.isEmpty()) {
        Text(
            stringResource(R.string.live_no_supported_pids),
            modifier = modifier.padding(16.dp),
        )
        return
    }

    var selectedPid by rememberSaveable { mutableStateOf<Int?>(null) }
    var choosingValues by rememberSaveable { mutableStateOf(false) }

    val units = LocalUnits.current
    val visible = state.visiblePids
    val gauges = if (state.roundGauges) {
        visible.mapNotNull { pid -> GaugeSpec.forPid(pid.pid, units)?.let { pid to it } }
    } else {
        emptyList()
    }
    val tiles = visible.filter { pid -> gauges.none { it.first == pid } }
    val selected = visible.firstOrNull { it.pid == selectedPid }
    val toggleChart = { pid: Int -> selectedPid = if (selectedPid == pid) null else pid }

    val haptics = LocalHapticFeedback.current
    val gridState = rememberLazyGridState()
    val reorderState = rememberReorderableLazyGridState(gridState) { from, to ->
        // Only tiles (Int keys) are reorderable; headers, gauges and the chart use String keys.
        val fromPid = from.key as? Int
        val toPid = to.key as? Int
        if (fromPid != null && toPid != null) {
            onMovePid(fromPid, toPid)
            haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
        }
    }

    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 160.dp),
        state = gridState,
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item(key = "recording", span = { GridItemSpan(maxLineSpan) }) {
            RecordingBar(state.recording, canRecord = visible.isNotEmpty(), onStartRecording, onStopRecording)
        }
        item(key = "header", span = { GridItemSpan(maxLineSpan) }) {
            DashboardHeader(
                shown = visible.size,
                total = state.dashboardPids.size,
                roundMs = state.roundMs,
                onChooseValues = { choosingValues = true },
            )
        }
        if (visible.isEmpty()) {
            item(key = "empty", span = { GridItemSpan(maxLineSpan) }) {
                Text(
                    stringResource(R.string.live_no_values_selected),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }
        if (gauges.isNotEmpty()) {
            item(key = "gauges", span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
                ) {
                    for ((pid, spec) in gauges) {
                        RoundGaugeCard(
                            label = stringResource(pid.label),
                            spec = spec,
                            reading = state.live[pid.pid]?.let(units::show),
                            selected = pid.pid == selectedPid,
                            onClick = { toggleChart(pid.pid) },
                            modifier = Modifier
                                .weight(1f)
                                .widthIn(max = 320.dp),
                        )
                    }
                    // A lone gauge stays half-width instead of filling the row.
                    if (gauges.size == 1) Spacer(Modifier.weight(1f).widthIn(max = 320.dp))
                }
            }
        }
        if (selected != null) {
            item(key = "chart", span = { GridItemSpan(maxLineSpan) }) {
                // History is kept in the car's units, so it stays right when the user changes theirs.
                val samples = state.history[selected.pid].orEmpty()
                val shownSamples = remember(samples, units) {
                    samples.map { it.copy(value = units.convert(it.value.toDouble(), selected.unit).toFloat()) }
                }
                LiveChartCard(
                    label = stringResource(selected.label),
                    unit = units.symbol(state.live[selected.pid]?.unit.orEmpty()),
                    samples = shownSamples,
                    onClose = { selectedPid = null },
                )
            }
        }
        items(tiles, key = { it.pid }) { pid ->
            ReorderableItem(reorderState, key = pid.pid) { dragging ->
                GaugeCard(
                    label = stringResource(pid.label),
                    reading = state.live[pid.pid]?.let(units::show),
                    // Not converted: the sparkline scales to its own range, so its shape is the same in any unit.
                    samples = state.history[pid.pid].orEmpty(),
                    selected = pid.pid == selectedPid,
                    dragging = dragging,
                    onClick = { toggleChart(pid.pid) },
                    // Long-press then drag to move a tile; a short tap still opens its chart.
                    modifier = Modifier.longPressDraggableHandle(
                        onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.LongPress) },
                    ),
                )
            }
        }
    }

    if (choosingValues) {
        ChooseValuesDialog(
            pids = state.dashboardPids,
            hiddenPids = state.hiddenPids,
            live = state.live,
            roundGauges = state.roundGauges,
            recording = state.recording != null,
            onSetPidVisible = onSetPidVisible,
            onShowAll = onShowAllPids,
            onSetRoundGauges = onSetRoundGauges,
            onDismiss = { choosingValues = false },
        )
    }
}

@Composable
private fun DashboardHeader(shown: Int, total: Int, roundMs: Long?, onChooseValues: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val text = if (roundMs == null) {
            pluralStringResource(R.plurals.live_header, total, shown, total)
        } else {
            val seconds = String.format(Locale.ROOT, "%.1f", roundMs / 1000f)
            pluralStringResource(R.plurals.live_header_with_refresh, total, shown, total, seconds)
        }
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(onClick = onChooseValues) { Text(stringResource(R.string.live_choose_values)) }
    }
}

@Composable
private fun ChooseValuesDialog(
    pids: List<LivePid>,
    hiddenPids: Set<Int>,
    live: Map<Int, LiveReading>,
    roundGauges: Boolean,
    recording: Boolean,
    onSetPidVisible: (Int, Boolean) -> Unit,
    onShowAll: () -> Unit,
    onSetRoundGauges: (Boolean) -> Unit,
    onDismiss: () -> Unit,
) {
    val units = LocalUnits.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.live_choose_values)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(
                    stringResource(
                        if (recording) R.string.live_choose_values_hint_recording else R.string.live_choose_values_hint,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
                if (pids.any { it.pid in GaugeSpec.BY_PID }) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(value = roundGauges, role = Role.Switch, onValueChange = onSetRoundGauges)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(stringResource(R.string.live_round_gauges), Modifier.weight(1f))
                        Switch(checked = roundGauges, onCheckedChange = null)
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
                for (pid in pids) {
                    val checked = pid.pid !in hiddenPids
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .toggleable(
                                value = checked,
                                role = Role.Checkbox,
                                onValueChange = { onSetPidVisible(pid.pid, it) },
                            )
                            .padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = checked, onCheckedChange = null, modifier = Modifier.padding(12.dp))
                        Text(stringResource(pid.label), Modifier.weight(1f))
                        live[pid.pid]?.takeIf { it.available }?.let(units::show)?.let { reading ->
                            Text(
                                "${reading.value} ${reading.unit}".trim(),
                                // A value with its unit reads "12.5 %" in every language, like the gauges.
                                style = MaterialTheme.typography.bodySmall.copy(textDirection = TextDirection.Ltr),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.live_done)) } },
        dismissButton = {
            TextButton(onClick = onShowAll, enabled = hiddenPids.isNotEmpty()) { Text(stringResource(R.string.live_show_all)) }
        },
    )
}

@Composable
private fun RecordingBar(
    recording: RecordingState?,
    canRecord: Boolean,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    if (recording == null) {
        val context = LocalContext.current
        // The recording notification (with its Stop button) needs this; recording works either way.
        val askNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            onStart()
        }
        OutlinedButton(
            onClick = {
                // Android 12 has no such permission: a request for it is dropped without calling back,
                // so with notifications turned off the recording would never start.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    askNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    onStart()
                }
            },
            enabled = canRecord,
        ) { Text(stringResource(R.string.live_record_trip)) }
        return
    }

    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(recording.startedAtElapsedMs) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(1_000)
        }
    }
    val elapsed = formatDuration((now - recording.startedAtElapsedMs) / 1000)

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(12.dp)
                    .background(MaterialTheme.colorScheme.error, CircleShape),
            )
            Text(
                pluralStringResource(R.plurals.live_recording_status, recording.rows, elapsed, recording.rows),
                style = MaterialTheme.typography.titleSmall,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp),
            )
            Button(onClick = onStop) { Text(stringResource(R.string.live_stop)) }
        }
    }
}

@Composable
private fun GaugeCard(
    label: String,
    reading: LiveReading?,
    samples: List<Sample>,
    selected: Boolean,
    dragging: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = if (selected) {
        MaterialTheme.colorScheme.secondaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest
    }
    Card(
        onClick = onClick,
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = containerColor),
        // Lift the tile while it is being dragged.
        elevation = CardDefaults.cardElevation(defaultElevation = if (dragging) 8.dp else 0.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            // Value then unit, left to right in every language, like the gauges.
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(
                        reading?.value ?: "…",
                        style = MaterialTheme.typography.headlineMedium,
                        color = if (reading?.available == false) {
                            MaterialTheme.colorScheme.outline
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                    if (!reading?.unit.isNullOrBlank()) {
                        Text(
                            " ${reading.unit}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(bottom = 4.dp),
                        )
                    }
                }
            }
            Sparkline(
                samples = samples,
                windowMs = SPARKLINE_WINDOW_MS,
                ringColor = containerColor,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(32.dp)
                    .padding(top = 4.dp),
            )
        }
    }
}
