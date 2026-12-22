package io.github.al0new0lf.carscanner.ui

import android.content.Context
import androidx.core.content.edit

/**
 * Dashboard layout choices, kept across launches. Stores the *hidden* PIDs, so a value the ECU
 * starts reporting later (or a newly added dashboard PID) shows up by default.
 */
class DashboardPrefs(context: Context) {

    private val prefs = context.getSharedPreferences("dashboard", Context.MODE_PRIVATE)

    var hiddenPids: Set<Int>
        get() = prefs.getStringSet(KEY_HIDDEN, emptySet()).orEmpty()
            .mapNotNull { it.toIntOrNull(16) }
            .toSet()
        set(value) = prefs.edit { putStringSet(KEY_HIDDEN, value.map { it.toString(16) }.toSet()) }

    var roundGauges: Boolean
        get() = prefs.getBoolean(KEY_ROUND_GAUGES, true)
        set(value) = prefs.edit { putBoolean(KEY_ROUND_GAUGES, value) }

    /** PIDs in the order the user arranged them (empty = default order). */
    var pidOrder: List<Int>
        get() = prefs.getString(KEY_ORDER, null).orEmpty()
            .split(',')
            .mapNotNull { it.toIntOrNull(16) }
        set(value) = prefs.edit { putString(KEY_ORDER, value.joinToString(",") { it.toString(16) }) }

    private companion object {
        const val KEY_HIDDEN = "hidden_pids"
        const val KEY_ROUND_GAUGES = "round_gauges"
        const val KEY_ORDER = "pid_order"
    }
}
