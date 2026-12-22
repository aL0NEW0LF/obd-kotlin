package io.github.al0new0lf.carscanner.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.obdb.CarDataValue
import io.github.al0new0lf.carscanner.obdb.OTHER_CATEGORY
import io.github.al0new0lf.carscanner.obdb.ObdbVehicle
import io.github.al0new0lf.carscanner.obdb.matches
import io.github.al0new0lf.carscanner.obdb.pathLabel
import io.github.al0new0lf.carscanner.obdb.readableCategories
import io.github.al0new0lf.carscanner.obdb.readableCommands
import io.github.al0new0lf.carscanner.ui.CarDataState
import io.github.al0new0lf.carscanner.ui.LocalUnits
import io.github.al0new0lf.carscanner.ui.asString
import java.time.Instant
import java.time.Year
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

/** The oldest model year worth typing: OBD-II came in 1996 in the US, later elsewhere. */
private const val FIRST_MODEL_YEAR = 1990

@Composable
fun CarDataScreen(
    carData: CarDataState,
    connected: Boolean,
    onLoadVehicles: (refresh: Boolean) -> Unit,
    onChooseVehicle: (ObdbVehicle) -> Unit,
    onUpdate: () -> Unit,
    onSetModelYear: (Int?) -> Unit,
    onSetIncludeUnverified: (Boolean) -> Unit,
    onSetCategoryIncluded: (String, Boolean) -> Unit,
    onRead: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    var picking by rememberSaveable { mutableStateOf(false) }
    if (picking) {
        VehiclePicker(
            carData = carData,
            onLoad = onLoadVehicles,
            onChoose = {
                onChooseVehicle(it)
                picking = false
            },
            onDismiss = { picking = false },
        )
    }

    val set = carData.signalSet
    val categories = remember(set, carData.modelYear, carData.includeUnverified) {
        set?.let { readableCategories(it, carData.modelYear, carData.includeUnverified) }.orEmpty()
    }
    // Grouped by the OBDb's paths ("Engine › DPF"), in the order they were read within a group.
    val groups = remember(carData.values) { carData.values.groupBy { pathLabel(it.path) }.toSortedMap() }

    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { CarCard(carData, onPick = { picking = true }, onUpdate = onUpdate, onSetModelYear = onSetModelYear) }

        if (set != null) {
            item {
                ReadCard(
                    carData = carData,
                    categories = categories,
                    connected = connected,
                    onSetIncludeUnverified = onSetIncludeUnverified,
                    onSetCategoryIncluded = onSetCategoryIncluded,
                    onRead = onRead,
                    onStop = onStop,
                )
            }
        }
        carData.message?.let { message -> item { Text(message.asString(), style = MaterialTheme.typography.bodyMedium) } }

        groups.forEach { (label, values) ->
            item(key = label) { ValueGroupCard(label, values) }
        }

        item { Credit() }
    }
}

@Composable
private fun CarCard(
    carData: CarDataState,
    onPick: () -> Unit,
    onUpdate: () -> Unit,
    onSetModelYear: (Int?) -> Unit,
) {
    val vehicle = carData.vehicle
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vehicle == null) {
                Text(stringResource(R.string.car_data_your_car), style = MaterialTheme.typography.titleMedium)
                Muted(stringResource(R.string.car_data_intro))
                Button(onClick = onPick) { Text(stringResource(R.string.car_data_choose_car)) }
                return@Column
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(vehicle.label().asString(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onPick) { Text(stringResource(R.string.car_data_change)) }
            }
            if (vehicle.makeWide) {
                Muted(stringResource(R.string.car_data_make_wide_note))
            }
            ModelYearField(carData.modelYear, carData.modelYearFromVin, onSetModelYear)

            val set = carData.signalSet
            when {
                carData.downloading -> Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp), strokeWidth = 2.dp)
                    Text(stringResource(R.string.car_data_downloading))
                }
                set != null -> Row(verticalAlignment = Alignment.CenterVertically) {
                    val count = readableCommands(set, carData.modelYear, includeUnverified = true, categories = null).size
                    val locale = LocalConfiguration.current.locales[0]
                    val downloaded = when (val at = carData.downloadedAt) {
                        null -> pluralStringResource(R.plurals.car_data_downloaded, count, count)
                        else -> pluralStringResource(R.plurals.car_data_downloaded_on, count, formatDate(at, locale), count)
                    }
                    Muted(downloaded, Modifier.weight(1f))
                    TextButton(onClick = onUpdate) { Text(stringResource(R.string.car_data_update)) }
                }
                else -> Button(onClick = onUpdate) { Text(stringResource(R.string.car_data_download)) }
            }
        }
    }
}

@Composable
private fun ModelYearField(year: Int?, fromVin: Boolean, onSet: (Int?) -> Unit) {
    val latest = Year.now().value + 1
    // Keyed on the year, so a year guessed from the VIN after connecting shows up here.
    var text by rememberSaveable(year) { mutableStateOf(year?.toString().orEmpty()) }
    val valid = text.isEmpty() || text.toIntOrNull()?.let { it in FIRST_MODEL_YEAR..latest } == true
    OutlinedTextField(
        value = text,
        onValueChange = { typed ->
            val digits = typed.filter { it.isDigit() }.take(4)
            text = digits
            when {
                digits.isEmpty() -> onSet(null)
                digits.length == 4 && digits.toInt() in FIRST_MODEL_YEAR..latest -> onSet(digits.toInt())
            }
        },
        label = { Text(stringResource(R.string.car_data_model_year)) },
        singleLine = true,
        isError = !valid,
        supportingText = {
            Text(
                when {
                    !valid -> stringResource(R.string.car_data_year_range, FIRST_MODEL_YEAR, latest)
                    fromVin -> stringResource(R.string.car_data_year_from_vin)
                    year == null -> stringResource(R.string.car_data_year_missing)
                    else -> stringResource(R.string.car_data_year_note)
                },
            )
        },
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Composable
private fun ReadCard(
    carData: CarDataState,
    categories: Map<String, Int>,
    connected: Boolean,
    onSetIncludeUnverified: (Boolean) -> Unit,
    onSetCategoryIncluded: (String, Boolean) -> Unit,
    onRead: () -> Unit,
    onStop: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.car_data_read_values), style = MaterialTheme.typography.titleMedium)
            if (categories.isEmpty()) {
                Muted(
                    stringResource(
                        if (carData.includeUnverified) R.string.car_data_no_values else R.string.car_data_no_verified_values,
                    ),
                )
            } else {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    categories.forEach { (category, count) ->
                        val included = category !in carData.excludedCategories
                        FilterChip(
                            selected = included,
                            onClick = { onSetCategoryIncluded(category, !included) },
                            label = { Text(stringResource(R.string.car_data_category_chip, categoryName(category), count)) },
                            enabled = !carData.reading,
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.car_data_include_unverified), style = MaterialTheme.typography.bodyMedium)
                    Muted(stringResource(R.string.car_data_unverified_note))
                }
                Switch(
                    checked = carData.includeUnverified,
                    onCheckedChange = onSetIncludeUnverified,
                    enabled = !carData.reading,
                )
            }
            HorizontalDivider()
            if (carData.reading) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.car_data_progress, carData.done.coerceAtLeast(1), carData.total),
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = onStop) { Text(stringResource(R.string.car_data_stop)) }
                }
                LinearProgressIndicator(
                    progress = { if (carData.total == 0) 0f else carData.done.toFloat() / carData.total },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                val anySelected = categories.keys.any { it !in carData.excludedCategories }
                Button(onClick = onRead, enabled = connected && anySelected) { Text(stringResource(R.string.car_data_read)) }
                Muted(
                    stringResource(if (connected) R.string.car_data_read_note else R.string.car_data_connect_to_read),
                )
            }
        }
    }
}

@Composable
private fun ValueGroupCard(label: String, values: List<CarDataValue>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(categoryName(label), style = MaterialTheme.typography.titleSmall)
            values.forEach { value ->
                Row(verticalAlignment = Alignment.Top) {
                    Column(Modifier.weight(1f)) {
                        Text(value.name, style = MaterialTheme.typography.bodyMedium)
                        if (value.unverified) Muted(stringResource(R.string.car_data_unverified))
                    }
                    Spacer(Modifier.width(12.dp))
                    val text = value.text
                    if (text == null) {
                        Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    } else {
                        val (shown, unit) = LocalUnits.current.show(text, value.unit)
                        Text(
                            if (unit.isEmpty()) shown else "$shown $unit",
                            style = MaterialTheme.typography.bodyLarge,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VehiclePicker(
    carData: CarDataState,
    onLoad: (refresh: Boolean) -> Unit,
    onChoose: (ObdbVehicle) -> Unit,
    onDismiss: () -> Unit,
) {
    LaunchedEffect(Unit) { onLoad(false) }
    var query by rememberSaveable { mutableStateOf("") }
    val vehicles = carData.vehicles
    val shown = remember(vehicles, query) { vehicles?.filter { it.matches(query) }.orEmpty() }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.car_data_choose_car),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDismiss) { Text(stringResource(R.string.car_data_close)) }
                }
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text(stringResource(R.string.car_data_search_label)) },
                    placeholder = { Text(stringResource(R.string.car_data_search_example)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    modifier = Modifier.fillMaxWidth(),
                )
                when {
                    carData.loadingVehicles -> Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp), strokeWidth = 2.dp)
                        Text(stringResource(R.string.car_data_loading_vehicles))
                    }
                    vehicles == null -> {
                        carData.vehiclesMessage?.let { Text(it.asString()) }
                        Button(onClick = { onLoad(false) }) { Text(stringResource(R.string.car_data_retry)) }
                    }
                    else -> Muted(
                        pluralStringResource(R.plurals.car_data_vehicle_count, vehicles.size, shown.size, vehicles.size),
                    )
                }
                LazyColumn(Modifier.weight(1f)) {
                    items(shown, key = { it.repo }) { vehicle ->
                        ListItem(
                            headlineContent = { Text(vehicle.label().asString()) },
                            supportingContent = if (vehicle.makeWide) {
                                { Text(stringResource(R.string.car_data_make_wide_supporting)) }
                            } else {
                                null
                            },
                            modifier = Modifier.clickable { onChoose(vehicle) },
                        )
                    }
                }
                if (vehicles != null && !carData.loadingVehicles) {
                    carData.vehiclesMessage?.let { Muted(it.asString()) }
                    TextButton(onClick = { onLoad(true) }) { Text(stringResource(R.string.car_data_reload_list)) }
                }
            }
        }
    }
}

/** The OBDb's own words, except its catch-all category, which is ours. */
@Composable
private fun categoryName(category: String): String =
    if (category == OTHER_CATEGORY) stringResource(R.string.car_data_other_category) else category

/** Link texts are names, the same in every language; the sentence around them is translated. */
private val CREDIT_LINKS = listOf(
    "OBDb" to "https://github.com/OBDb",
    "CC BY-SA 4.0" to "https://creativecommons.org/licenses/by-sa/4.0/",
)

private val PLACEHOLDER = Regex("%(\\d+)\\\$s")

/** The OBDb's data is CC BY-SA 4.0: shown wherever it is used, with where it comes from. */
@Composable
private fun Credit() {
    val linkStyle = TextLinkStyles(SpanStyle(color = MaterialTheme.colorScheme.primary, textDecoration = TextDecoration.Underline))
    // Unformatted: each %N$s marks where link N goes, wherever the translation puts it.
    val template = stringResource(R.string.car_data_credit)
    val text = buildAnnotatedString {
        var from = 0
        PLACEHOLDER.findAll(template).forEach { match ->
            append(template.substring(from, match.range.first))
            val (label, url) = CREDIT_LINKS[match.groupValues[1].toInt() - 1]
            withLink(LinkAnnotation.Url(url, linkStyle)) { append(label) }
            from = match.range.last + 1
        }
        append(template.substring(from))
    }
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// Month names in the user's language; java.time keeps 0-9 digits.
private fun formatDate(epochMs: Long, locale: Locale): String =
    DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
        .format(Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()))

@Composable
private fun Muted(text: String, modifier: Modifier = Modifier) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = modifier)
}
