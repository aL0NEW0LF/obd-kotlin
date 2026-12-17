package io.github.al0new0lf.obd

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * Wraps a transport and records every byte written and read, with timings, into a [Transcript].
 *
 * ```
 * val recorder = RecordingTransport(BluetoothConnector(adapter).connect(address))
 * ObdClient(recorder).use { it.connect() }
 * File("session.txt").writeText(recorder.transcript().withVinRedacted().encode())
 * ```
 *
 * The recording is kept in memory. Continuous polling adds roughly 100 000 events an hour, so for
 * long sessions set [maxEvents]: the start of a session (connection, protocol detection) is usually
 * what matters, and a truncated transcript still replays up to where it stops.
 *
 * @param timeSource clock for the event times; pass a test scheduler's time source in tests.
 * @param maxEvents events after this many are not recorded; see [isTruncated].
 */
public class RecordingTransport(
    private val transport: ObdTransport,
    timeSource: TimeSource = TimeSource.Monotonic,
    private val maxEvents: Int = Int.MAX_VALUE,
) : ObdTransport {

    init {
        require(maxEvents > 0) { "maxEvents must be positive" }
    }

    private val start = timeSource.markNow()
    private val lock = Mutex()
    private val events = mutableListOf<TranscriptEvent>() // guarded by lock

    /** True once [maxEvents] was reached and later traffic went unrecorded. */
    @Volatile
    public var isTruncated: Boolean = false
        private set

    override suspend fun write(bytes: ByteArray) {
        try {
            transport.write(bytes)
        } catch (e: ConnectionLostException) {
            record(TranscriptEvent.Kind.CONNECTION_LOST, "")
            throw e
        }
        if (bytes.isNotEmpty()) record(TranscriptEvent.Kind.SENT, bytes.toByteString(bytes.size))
    }

    override suspend fun read(buffer: ByteArray): Int {
        val count = try {
            transport.read(buffer)
        } catch (e: ConnectionLostException) {
            record(TranscriptEvent.Kind.CONNECTION_LOST, "")
            throw e
        }
        when {
            count > 0 -> record(TranscriptEvent.Kind.RECEIVED, buffer.toByteString(count))
            count < 0 -> record(TranscriptEvent.Kind.CONNECTION_LOST, "")
        }
        return count
    }

    /** Everything recorded so far. Can be called at any time, also while the session goes on. */
    public suspend fun transcript(): Transcript = lock.withLock { Transcript(events.toList()) }

    /** Closes the wrapped transport. */
    override fun close() {
        transport.close()
    }

    private suspend fun record(kind: TranscriptEvent.Kind, data: String) = lock.withLock {
        // Taken under the lock so times never go backwards. Whole milliseconds, as in the file, so a
        // saved and reloaded transcript equals this one.
        if (events.size >= maxEvents) {
            isTruncated = true
            return@withLock
        }
        val at = start.elapsedNow().inWholeMilliseconds.milliseconds
        events += TranscriptEvent(at, kind, data)
    }
}

/** Bytes as a [TranscriptEvent.data] string: one char per byte. */
internal fun ByteArray.toByteString(count: Int): String =
    CharArray(count) { (this[it].toInt() and 0xFF).toChar() }.concatToString()
