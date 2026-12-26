package io.github.al0new0lf.carscanner.ui.screens

import android.app.LocaleConfig
import android.app.LocaleManager
import android.content.Context
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import io.github.al0new0lf.carscanner.BuildConfig
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.AppSettings
import io.github.al0new0lf.carscanner.ui.DistanceUnit
import io.github.al0new0lf.carscanner.ui.PressureUnit
import io.github.al0new0lf.carscanner.ui.TemperatureUnit
import io.github.al0new0lf.carscanner.ui.ThemeMode
import io.github.al0new0lf.carscanner.ui.asString
import io.github.al0new0lf.carscanner.ui.fileSize
import io.github.al0new0lf.carscanner.ui.languageName
import java.util.Locale

private const val SOURCE_URL = "https://github.com/aL0NEW0LF/obd-kotlin"
private const val OBDB_URL = "https://github.com/OBDb"

@Composable
fun SettingsScreen(
    settings: AppSettings,
    roundGauges: Boolean,
    downloadedCarDataBytes: Long?,
    /** The car data is being downloaded or read: it can't be deleted now. */
    carDataBusy: Boolean,
    onChange: (AppSettings) -> Unit,
    onSetRoundGauges: (Boolean) -> Unit,
    onRefreshStorage: () -> Unit,
    onDeleteCarData: () -> Unit,
    modifier: Modifier = Modifier,
) {
    LaunchedEffect(Unit) { onRefreshStorage() }
    val uriHandler = LocalUriHandler.current
    var confirmingDelete by rememberSaveable { mutableStateOf(false) }

    LazyColumn(modifier, contentPadding = PaddingValues(bottom = 16.dp)) {
        // Android 12 has no per-app language: there, the app follows the phone's.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            item { SectionHeader(R.string.settings_section_language) }
            item { LanguageSetting() }
        }

        item { SectionHeader(R.string.settings_section_appearance) }
        item {
            ChoiceRow(
                title = stringResource(R.string.settings_theme),
                options = ThemeMode.entries,
                selected = settings.theme,
                label = {
                    stringResource(
                        when (it) {
                            ThemeMode.System -> R.string.settings_theme_system
                            ThemeMode.Light -> R.string.settings_theme_light
                            ThemeMode.Dark -> R.string.settings_theme_dark
                        },
                    )
                },
                onSelect = { onChange(settings.copy(theme = it)) },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.settings_dynamic_color),
                detail = stringResource(R.string.settings_dynamic_color_detail),
                checked = settings.dynamicColor,
                onCheckedChange = { onChange(settings.copy(dynamicColor = it)) },
            )
        }

        item { SectionHeader(R.string.settings_section_units) }
        item {
            ChoiceRow(
                title = stringResource(R.string.settings_units_distance),
                options = DistanceUnit.entries,
                selected = settings.units.distance,
                label = { "${it.distance}, ${it.speed}" },
                onSelect = { onChange(settings.copy(units = settings.units.copy(distance = it))) },
            )
        }
        item {
            ChoiceRow(
                title = stringResource(R.string.settings_units_temperature),
                options = TemperatureUnit.entries,
                selected = settings.units.temperature,
                label = { it.symbol },
                onSelect = { onChange(settings.copy(units = settings.units.copy(temperature = it))) },
            )
        }
        item {
            ChoiceRow(
                title = stringResource(R.string.settings_units_pressure),
                options = PressureUnit.entries,
                selected = settings.units.pressure,
                label = { it.symbol },
                onSelect = { onChange(settings.copy(units = settings.units.copy(pressure = it))) },
            )
        }
        item { Note(stringResource(R.string.settings_units_note)) }

        item { SectionHeader(R.string.settings_section_display) }
        item {
            SwitchRow(
                title = stringResource(R.string.settings_keep_screen_on),
                detail = stringResource(R.string.settings_keep_screen_on_detail),
                checked = settings.keepScreenOn,
                onCheckedChange = { onChange(settings.copy(keepScreenOn = it)) },
            )
        }
        item {
            SwitchRow(
                title = stringResource(R.string.live_round_gauges),
                detail = null,
                checked = roundGauges,
                onCheckedChange = onSetRoundGauges,
            )
        }

        item { SectionHeader(R.string.settings_section_storage) }
        item {
            ListItem(
                supportingContent = {
                    Column {
                        Text(stringResource(R.string.settings_car_data_detail))
                        Text(stringResource(R.string.settings_car_data_size, downloadedCarDataBytes?.let { fileSize(it).asString() } ?: "…"))
                    }
                },
                trailingContent = {
                    TextButton(
                        onClick = { confirmingDelete = true },
                        enabled = !carDataBusy && (downloadedCarDataBytes ?: 0) > 0,
                    ) { Text(stringResource(R.string.settings_delete)) }
                },
            ) { Text(stringResource(R.string.settings_car_data)) }
        }

        item { SectionHeader(R.string.settings_section_about) }
        item {
            ListItem(
                supportingContent = { Text(BuildConfig.VERSION_NAME) },
            ) { Text(stringResource(R.string.settings_app_version)) }
        }
        item {
            ListItem(
                supportingContent = { Text(BuildConfig.OBD_VERSION) },
            ) { Text(stringResource(R.string.settings_library_version)) }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_source_code_detail)) },
                modifier = Modifier.clickable { uriHandler.openUri(SOURCE_URL) },
            ) { Text(stringResource(R.string.settings_source_code)) }
        }
        item {
            ListItem(
                supportingContent = { Text(stringResource(R.string.settings_obdb_detail)) },
                modifier = Modifier.clickable { uriHandler.openUri(OBDB_URL) },
            ) { Text(stringResource(R.string.settings_obdb)) }
        }
    }

    if (confirmingDelete) {
        AlertDialog(
            onDismissRequest = { confirmingDelete = false },
            title = { Text(stringResource(R.string.settings_delete_car_data_title)) },
            text = { Text(stringResource(R.string.settings_delete_car_data_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmingDelete = false
                    onDeleteCarData()
                }) { Text(stringResource(R.string.settings_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmingDelete = false }) { Text(stringResource(R.string.settings_cancel)) }
            },
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
private fun LanguageSetting() {
    val context = LocalContext.current
    val languages = remember { supportedLanguages(context) }
    var choosing by rememberSaveable { mutableStateOf(false) }
    // Android keeps the choice (per-app language), so it is read from there, not from our settings.
    val current = appLanguage(context, languages)
    ListItem(
        supportingContent = {
            Text(current?.let { languageName(it, languages) } ?: stringResource(R.string.settings_language_system))
        },
        modifier = Modifier.clickable(enabled = languages.isNotEmpty()) { choosing = true },
    ) { Text(stringResource(R.string.settings_language)) }

    if (choosing) {
        LanguageDialog(
            languages = languages,
            current = current,
            onChoose = { locale ->
                choosing = false
                // The activity is recreated in the new language; the Settings screen stays open.
                setAppLanguage(context, locale)
            },
            onDismiss = { choosing = false },
        )
    }
}

@Composable
private fun LanguageDialog(
    languages: List<Locale>,
    current: Locale?,
    onChoose: (Locale?) -> Unit,
    onDismiss: () -> Unit,
) {
    // System default first, then each language by its own name.
    val options = listOf<Locale?>(null) + languages.sortedBy { languageName(it, languages).lowercase(it) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.settings_language)) },
        text = {
            Column(
                Modifier
                    .selectableGroup()
                    .verticalScroll(rememberScrollState()),
            ) {
                for (option in options) {
                    val selected = option == current
                    ListItem(
                        leadingContent = { RadioButton(selected = selected, onClick = null) },
                        modifier = Modifier.selectable(selected = selected, role = Role.RadioButton) { onChoose(option) },
                    ) { Text(option?.let { languageName(it, languages) } ?: stringResource(R.string.settings_language_system)) }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.settings_cancel)) } },
    )
}

/** The languages the app is translated into, from the locale config Gradle generates from res/values-*. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun supportedLanguages(context: Context): List<Locale> {
    val list = LocaleConfig(context).supportedLocales ?: return emptyList()
    return (0 until list.size()).map { list[it] }
}

/** The language picked for this app, matched to one of [languages]; null to follow the system. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun appLanguage(context: Context, languages: List<Locale>): Locale? {
    val chosen = context.getSystemService(LocaleManager::class.java).applicationLocales
    if (chosen.isEmpty) return null
    val locale = chosen[0]
    return languages.firstOrNull { it.toLanguageTag() == locale.toLanguageTag() }
        ?: languages.firstOrNull { it.language == locale.language }
        ?: locale
}

/** Also what Android's own per-app language setting changes, so the two always agree. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun setAppLanguage(context: Context, locale: Locale?) {
    context.getSystemService(LocaleManager::class.java).applicationLocales =
        locale?.let { LocaleList(it) } ?: LocaleList.getEmptyLocaleList()
}

@Composable
private fun SectionHeader(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = 4.dp),
    )
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
private fun SwitchRow(title: String, detail: String?, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    ListItem(
        supportingContent = detail?.let { { Text(it) } },
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange),
    ) { Text(title) }
}

/** A few short choices side by side: the theme, a unit. */
@Composable
private fun <T> ChoiceRow(
    title: String,
    options: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
) {
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        SingleChoiceSegmentedButtonRow(
            Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
        ) {
            options.forEachIndexed { index, option ->
                SegmentedButton(
                    selected = option == selected,
                    onClick = { onSelect(option) },
                    shape = SegmentedButtonDefaults.itemShape(index, options.size),
                ) { Text(label(option), maxLines = 1) }
            }
        }
    }
}
