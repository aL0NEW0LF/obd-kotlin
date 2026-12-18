package com.example.carscanner.obd

import io.github.al0new0lf.obd.AdapterInfo
import io.github.al0new0lf.obd.PidValue
import io.github.al0new0lf.obd.Pids
import java.util.Locale

/**
 * Key of the battery voltage on the dashboard. The adapter measures it (ATRV) rather than the ECU,
 * so it has no PID; mode 01 PIDs are 00–FF, so this can't clash with one.
 */
const val BATTERY_VOLTAGE = 0x1000

/**
 * A value shown on the dashboard: a standard mode 01 PID, or [BATTERY_VOLTAGE]. [pid] is the key for
 * the live value, its history, the user's layout and the trip CSV column.
 */
class LivePid(val pid: Int, val label: String) {
    /** Read from the adapter with ATRV rather than asked from the ECU. */
    val fromAdapter: Boolean get() = pid == BATTERY_VOLTAGE

    /** Unit from the OBD library's decoder table, e.g. "°C". */
    val unit: String get() = if (fromAdapter) "V" else Pids[pid]?.unit.orEmpty()
}

/**
 * Candidate dashboard values, in default display order. Only the ones this car and adapter provide are
 * polled (see [availableDashboardPids]). On CAN, PIDs are read 6 per request (roughly 50–150 ms each
 * with an ELM327 clone); on K-line every PID is its own request, so each one slows the refresh rate.
 */
val DASHBOARD_PIDS: List<LivePid> = listOf(
    LivePid(0x0C, "Engine speed"),
    LivePid(0x0D, "Vehicle speed"),
    LivePid(0x05, "Coolant temp"),
    LivePid(0x04, "Engine load"),
    LivePid(0x11, "Throttle"),
    LivePid(0x0B, "Intake pressure"),
    LivePid(0x0F, "Intake air temp"),
    LivePid(0x10, "Air flow (MAF)"),
    LivePid(0x0E, "Timing advance"),
    LivePid(0x06, "Short fuel trim B1"),
    LivePid(0x07, "Long fuel trim B1"),
    LivePid(BATTERY_VOLTAGE, "Battery voltage"),
    LivePid(0x42, "ECU voltage"),
    LivePid(0x46, "Ambient temp"),
    LivePid(0x33, "Barometric pressure"),
    LivePid(0x2F, "Fuel level"),
    LivePid(0x5C, "Oil temp"),
    LivePid(0x1F, "Time since start"),
)

/** The dashboard values this connection can show: PIDs the ECU supports, and the battery if the adapter reported it. */
fun availableDashboardPids(info: AdapterInfo): List<LivePid> = DASHBOARD_PIDS.filter {
    if (it.fromAdapter) info.batteryVoltage != null else it.pid in info.supportedPids
}

/** The adapter's battery reading as a dashboard value: one decimal, the resolution adapters report. */
fun batteryVoltageValue(volts: Double): PidValue =
    PidValue(BATTERY_VOLTAGE, "Battery voltage", volts, String.format(Locale.ROOT, "%.1f", volts), "V")
