package io.github.al0new0lf.carscanner.ui

import android.content.Context
import androidx.core.content.edit
import io.github.al0new0lf.obd.ModuleAddress

/** Module address pairs the user added to the module scan, kept across launches. */
class ModulePrefs(context: Context) {

    private val prefs = context.getSharedPreferences("modules", Context.MODE_PRIVATE)

    var addresses: List<ModuleAddress>
        get() = prefs.getString(KEY_ADDRESSES, null).orEmpty()
            .split(',')
            .mapNotNull(::parseModuleAddress)
        set(value) = prefs.edit { putString(KEY_ADDRESSES, value.joinToString(",") { formatModuleAddress(it) }) }

    private companion object {
        const val KEY_ADDRESSES = "addresses"
    }
}
