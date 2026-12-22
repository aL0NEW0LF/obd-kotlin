package io.github.al0new0lf.carscanner.trip

import io.github.al0new0lf.carscanner.obd.LivePid
import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One CSV column = one live value. [header] includes the unit, e.g. "Coolant temp (degC)". */
data class TripColumn(val pid: Int, val header: String)

/**
 * Trip CSV format (RFC 4180): comma separator, CRLF line ends, '.' decimals, ASCII header.
 *
 * ```
 * timestamp,elapsed_s,Engine speed (RPM),Vehicle speed (km/h),...
 * 2026-12-17T14:03:22.512+01:00,0.0,782,0,...
 * ```
 * One row per polling round. An empty field means the ECU didn't answer for that value.
 */
object TripCsv {

    private val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSSXXX")

    fun columnsFor(pids: List<LivePid>): List<TripColumn> =
        pids.map { TripColumn(it.pid, header(it.name, it.unit)) }

    fun header(label: String, unit: String): String {
        val asciiUnit = unit.trim()
            .replace("°", "deg")
            .replace("Km/h", "km/h")
        return if (asciiUnit.isEmpty()) label else "$label ($asciiUnit)"
    }

    fun headerLine(columns: List<TripColumn>): String =
        (listOf("timestamp", "elapsed_s") + columns.map { it.header }).joinToString(",") { escape(it) }

    /** [values]: raw value per PID as shown on the dashboard, null when unavailable. */
    fun rowLine(
        timestamp: OffsetDateTime,
        elapsedMs: Long,
        columns: List<TripColumn>,
        values: Map<Int, String?>,
    ): String {
        val fields = listOf(
            TIMESTAMP.format(timestamp),
            "%.1f".format(Locale.US, elapsedMs / 1000.0),
        ) + columns.map { normalize(values[it.pid]) }
        return fields.joinToString(",") { escape(it) }
    }

    /** "45,3" (French-locale library output) -> "45.3"; non-numeric values like "00:12:04" stay as-is. */
    fun normalize(value: String?): String {
        val trimmed = value?.trim().orEmpty()
        val dotted = trimmed.replace(',', '.')
        return if (dotted.toDoubleOrNull() != null) dotted else trimmed
    }

    fun escape(field: String): String =
        if (field.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + field.replace("\"", "\"\"") + "\""
        } else {
            field
        }
}
