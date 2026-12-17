package com.example.carscanner.obd

import io.github.al0new0lf.obd.Pids

/** A standard mode 01 PID shown on the dashboard. [pid] is used to filter against what the ECU supports. */
class LivePid(val pid: Int, val label: String) {
    /** Unit from the OBD library's decoder table, e.g. "°C". */
    val unit: String get() = Pids[pid]?.unit.orEmpty()
}

/**
 * Candidate dashboard PIDs, in default display order. Only the ones the ECU reports as supported are
 * polled. On CAN they are read 6 per request (roughly 50–150 ms each with an ELM327 clone); on K-line
 * every PID is its own request, so each one slows the refresh rate.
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
    LivePid(0x42, "ECU voltage"),
    LivePid(0x46, "Ambient temp"),
    LivePid(0x33, "Barometric pressure"),
    LivePid(0x2F, "Fuel level"),
    LivePid(0x5C, "Oil temp"),
    LivePid(0x1F, "Time since start"),
)
