package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.obd.DtcStatus
import io.github.al0new0lf.obd.ModuleAddress
import java.util.Locale

/** Two 11-bit CAN IDs, request then reply: `760/768`, `760 768`, `0x760, 0x768`… */
private val ADDRESS_PAIR = Regex("""\s*(?:0[xX])?([0-9a-fA-F]{3})\s*[/,\s-]\s*(?:0[xX])?([0-9a-fA-F]{3})\s*""")

/**
 * The module address pair typed by the user, or null if it isn't one: two 3-digit hex CAN IDs up to
 * 7FF, request first, not the functional 7DF, and not the same ID twice.
 */
fun parseModuleAddress(text: String): ModuleAddress? {
    val match = ADDRESS_PAIR.matchEntire(text) ?: return null
    val request = match.groupValues[1].toInt(16)
    val response = match.groupValues[2].toInt(16)
    if (request == response) return null
    return try {
        ModuleAddress(request, response)
    } catch (_: IllegalArgumentException) {
        null
    }
}

/** `760/768`: the form [parseModuleAddress] reads back, used for display and storage. */
fun formatModuleAddress(address: ModuleAddress): String =
    String.format(Locale.ROOT, "%03X/%03X", address.request, address.response)

/** Short labels (string resources) for a module fault code's status, most important first. */
fun dtcStatusLabels(status: DtcStatus): List<Int> = buildList {
    when {
        status.testFailed -> add(R.string.dtc_status_failing_now)
        status.confirmed -> add(R.string.dtc_status_not_failing_now)
    }
    if (status.confirmed) add(R.string.dtc_status_stored)
    if (status.pending) add(R.string.dtc_status_pending)
    if (status.warningIndicator) add(R.string.dtc_status_warning_light)
}
