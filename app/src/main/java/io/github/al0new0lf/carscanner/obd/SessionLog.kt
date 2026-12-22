package io.github.al0new0lf.carscanner.obd

import io.github.al0new0lf.obd.Transcript
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * Keeps this many events of a session's adapter traffic: about 20 minutes of live polling, and
 * always the connection itself, which is what adapter reports and regression tests need.
 */
const val SESSION_LOG_MAX_EVENTS = 50_000

/**
 * Where a session log comes from, written into its header. Deliberately no VIN and no Bluetooth
 * address: the log is meant to be attached to public issues.
 */
data class SessionLogInfo(
    val appVersion: String,
    val phone: String,
    val android: String,
    /** The adapter's Bluetooth name, or the demo scenario's. */
    val adapter: String,
    /** "Bluetooth Classic", "Bluetooth LE" or "Demo". */
    val link: String,
    val date: LocalDate,
)

/** The file a user saves: the transcript with the VIN masked and [info] as metadata. */
fun sessionLogText(transcript: Transcript, info: SessionLogInfo, truncated: Boolean): String {
    val metadata = buildMap {
        put("app", "Car Scanner ${info.appVersion}")
        put("phone", info.phone)
        put("android", info.android)
        put("adapter", info.adapter)
        put("link", info.link)
        put("date", info.date.toString())
        if (truncated) put("truncated", "only the first $SESSION_LOG_MAX_EVENTS events were kept")
    }
    return transcript.copy(metadata = metadata).withVinRedacted().encode()
}

/** Suggested name in the "Save as" dialog, e.g. `obd-session-2026-12-17-1530.txt`. */
fun sessionLogFileName(now: LocalDateTime): String =
    "obd-session-" + now.format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm")) + ".txt"
