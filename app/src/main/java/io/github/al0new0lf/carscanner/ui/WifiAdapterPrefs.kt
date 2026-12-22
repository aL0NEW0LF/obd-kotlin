package io.github.al0new0lf.carscanner.ui

import android.content.Context
import androidx.core.content.edit
import io.github.al0new0lf.obd.WifiConnector

/** The last Wi-Fi adapter address used, so a non-standard one only has to be typed once. */
class WifiAdapterPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("wifi_adapter", Context.MODE_PRIVATE)

    var host: String
        get() = prefs.getString(KEY_HOST, null) ?: WifiConnector.DEFAULT_HOST
        set(value) = prefs.edit { putString(KEY_HOST, value) }

    var port: Int
        get() = prefs.getInt(KEY_PORT, WifiConnector.DEFAULT_PORT)
        set(value) = prefs.edit { putInt(KEY_PORT, value) }

    private companion object {
        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
    }
}
