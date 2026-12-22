package io.github.al0new0lf.carscanner.trip

import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

data class TripSummary(
    val file: File,
    val startedAt: LocalDateTime?,
    /** From the last row's elapsed_s; null for an empty trip. */
    val durationSec: Long?,
    val rows: Int,
    val sizeBytes: Long,
)

/** Trip files in the app's private storage (`files/trips/trip_2026-12-17_14-03-22.csv`). No permission needed. */
class TripStore(private val directory: File) {

    fun newTripFile(now: LocalDateTime = LocalDateTime.now()): File {
        directory.mkdirs()
        val base = "trip_${now.format(FILE_NAME)}"
        var file = File(directory, "$base.csv")
        var suffix = 2
        while (file.exists()) file = File(directory, "${base}_${suffix++}.csv")
        return file
    }

    fun list(): List<TripSummary> =
        directory.listFiles { f -> f.isFile && f.extension == "csv" }.orEmpty()
            .map(::summarize)
            .sortedByDescending { it.file.name }

    /** Only deletes files inside the trips directory. */
    fun delete(file: File): Boolean =
        file.canonicalFile.parentFile == directory.canonicalFile && file.delete()

    private fun summarize(file: File): TripSummary {
        var lines = 0
        var lastLine: String? = null
        file.bufferedReader().useLines { sequence ->
            sequence.forEach {
                lines++
                lastLine = it
            }
        }
        val rows = (lines - 1).coerceAtLeast(0)
        val duration = if (rows > 0) {
            lastLine?.split(',', limit = 3)?.getOrNull(1)?.toDoubleOrNull()?.toLong()
        } else {
            null
        }
        return TripSummary(file, parseStart(file.name), duration, rows, file.length())
    }

    private fun parseStart(name: String): LocalDateTime? {
        val stamp = name.removePrefix("trip_").take(STAMP_LENGTH)
        return try {
            LocalDateTime.parse(stamp, FILE_NAME)
        } catch (e: DateTimeParseException) {
            null
        }
    }

    private companion object {
        val FILE_NAME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")
        const val STAMP_LENGTH = 19
    }
}
