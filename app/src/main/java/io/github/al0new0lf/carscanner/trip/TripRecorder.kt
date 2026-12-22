package io.github.al0new0lf.carscanner.trip

import java.io.BufferedWriter
import java.io.Closeable
import java.io.File
import java.io.Writer
import java.time.OffsetDateTime

/**
 * Streams a trip to CSV as it is recorded: nothing is kept in memory, and every row is flushed
 * so a crash or a dead battery loses at most the current row.
 *
 * Thread-safe: rows come from the polling coroutine while stop can come from the UI.
 * The constructor writes the header, so create it off the main thread.
 */
class TripRecorder(writer: Writer, private val columns: List<TripColumn>) : Closeable {

    constructor(file: File, columns: List<TripColumn>) : this(file.bufferedWriter(), columns)

    private val out: BufferedWriter = writer as? BufferedWriter ?: BufferedWriter(writer)
    private var closed = false

    @Volatile
    var rows: Int = 0
        private set

    init {
        out.write(TripCsv.headerLine(columns))
        out.write(LINE_END)
        out.flush()
    }

    @Synchronized
    fun writeRow(timestamp: OffsetDateTime, elapsedMs: Long, values: Map<Int, String?>) {
        if (closed) return
        out.write(TripCsv.rowLine(timestamp, elapsedMs, columns, values))
        out.write(LINE_END)
        out.flush()
        rows++
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        runCatching { out.close() }
    }

    private companion object {
        const val LINE_END = "\r\n"
    }
}
