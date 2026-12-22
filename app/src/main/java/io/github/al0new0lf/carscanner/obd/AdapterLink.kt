package io.github.al0new0lf.carscanner.obd

import io.github.al0new0lf.obd.AdapterInfo
import io.github.al0new0lf.obd.ConnectionLostException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.ObdTransport
import io.github.al0new0lf.obd.RecordingTransport
import kotlinx.coroutines.delay
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * When to try again after the link to the adapter dropped.
 *
 * The defaults are a first guess, to be checked against real drops: a Bluetooth hiccup usually heals
 * within seconds, an adapter that lost power (cranking the engine) needs a few more.
 */
data class ReconnectPolicy(
    /** Wait before the first attempt: the phone or the adapter may still be tearing the old link down. */
    val firstDelay: Duration = 1.seconds,
    /** The wait doubles after each failed attempt, up to this. */
    val maxDelay: Duration = 8.seconds,
    /** No new attempt starts once this much time has passed since the link dropped. */
    val giveUpAfter: Duration = 2.minutes,
) {
    init {
        require(firstDelay.isPositive()) { "firstDelay must be positive: $firstDelay" }
        require(maxDelay >= firstDelay) { "maxDelay ($maxDelay) must not be below firstDelay ($firstDelay)" }
        require(giveUpAfter >= firstDelay) { "giveUpAfter ($giveUpAfter) leaves no time for an attempt" }
    }

    /** How long to wait before attempt [attempt], counted from 1. */
    fun delayBefore(attempt: Int): Duration {
        require(attempt >= 1) { "attempt counts from 1: $attempt" }
        var wait = firstDelay
        repeat(attempt - 1) {
            if (wait >= maxDelay) return maxDelay
            wait *= 2
        }
        return minOf(wait, maxDelay)
    }
}

/** What [AdapterLink.reconnect] is doing, for the UI. */
sealed interface ReconnectProgress {
    /** Counted from 1. */
    val attempt: Int

    /** Waiting [delay] before [attempt]. [lastError] is why the previous attempt failed; null before the first. */
    data class Waiting(override val attempt: Int, val delay: Duration, val lastError: Exception?) : ReconnectProgress

    /** [attempt] is at [step]: opening the link, then the steps of [ObdClient.connect]. */
    data class Trying(override val attempt: Int, val step: String) : ReconnectProgress
}

/** [AdapterLink.reconnect] stopped trying: [ReconnectPolicy.giveUpAfter] is over. */
class ReconnectFailedException(val attempts: Int, cause: Exception?) :
    IOException("Couldn't reconnect to the adapter after $attempts attempts", cause)

/** A working connection: the client and what its handshake found. */
class LinkSession(val client: ObdClient, val info: AdapterInfo)

/**
 * The connection to one adapter, able to get it back after it drops.
 *
 * [open] is called for the first connection and again for each attempt to reconnect. Every
 * connection gets a fresh [ObdClient] that redoes the whole handshake: a dropped adapter may also
 * have lost power, and with it its settings.
 *
 * [recorder] spans all connections, so a session log shows the drop (a `LOST` event) and the
 * reconnection after it.
 *
 * @param timeSource clock for [ReconnectPolicy.giveUpAfter]; pass a test scheduler's time source in tests.
 */
class AdapterLink(
    private val options: ObdOptions,
    maxLogEvents: Int = Int.MAX_VALUE,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val open: suspend () -> ObdTransport,
) : AutoCloseable {

    /** The adapter currently attached; null between connections. */
    @Volatile
    private var current: ObdTransport? = null

    /** Bumped whenever [current] changes, so a client of an earlier connection can't reach a later one. */
    @Volatile
    private var generation = 0

    /** True once [open] has returned a transport, i.e. there is adapter traffic worth saving. */
    @Volatile
    var wasOpened: Boolean = false
        private set

    /** Every byte exchanged with the adapter, across reconnections. */
    val recorder: RecordingTransport = RecordingTransport(Relay(), timeSource, maxLogEvents)

    /**
     * Opens the link and runs the handshake. On failure the link is closed and the exception thrown
     * as is: [ObdClient.connect]'s, or [open]'s.
     */
    suspend fun connect(onStep: (String) -> Unit = {}): LinkSession {
        onStep("Opening connection…")
        attach(open())
        wasOpened = true
        val client = ObdClient(Leg(generation), options)
        return try {
            LinkSession(client, client.connect(onStep))
        } catch (e: Throwable) {
            detach()
            throw e
        }
    }

    /**
     * Closes the dropped link and connects again, waiting between attempts as [policy] says, until an
     * attempt works or [ReconnectPolicy.giveUpAfter] has passed. Clients of earlier connections stop
     * working: they throw [ConnectionLostException].
     *
     * @throws ReconnectFailedException when it gives up; its cause is the last attempt's error.
     */
    suspend fun reconnect(policy: ReconnectPolicy, onProgress: (ReconnectProgress) -> Unit = {}): LinkSession {
        detach()
        val lostAt = timeSource.markNow()
        var lastError: Exception? = null
        var attempt = 0
        while (true) {
            val wait = policy.delayBefore(attempt + 1)
            if (lostAt.elapsedNow() + wait > policy.giveUpAfter) throw ReconnectFailedException(attempt, lastError)
            attempt++
            onProgress(ReconnectProgress.Waiting(attempt, wait, lastError))
            delay(wait)
            val tried = attempt
            try {
                return connect { step -> onProgress(ReconnectProgress.Trying(tried, step)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Bluetooth still off, adapter still powering up, ignition off: worth another try.
                lastError = e
            }
        }
    }

    /** Releases the adapter; the link can't be used afterwards. */
    override fun close() {
        detach()
    }

    private fun attach(transport: ObdTransport) {
        current?.close()
        current = transport
        generation++
    }

    private fun detach() {
        current?.close()
        current = null
        generation++
    }

    /** What [recorder] records: whichever adapter is attached. */
    private inner class Relay : ObdTransport {
        override suspend fun write(bytes: ByteArray) = attached().write(bytes)

        override suspend fun read(buffer: ByteArray): Int = attached().read(buffer)

        override fun close() = detach()

        private fun attached() = current ?: throw ConnectionLostException("Not connected to the adapter")
    }

    /**
     * One connection's way to the adapter. Once the link has changed it fails, so a request still
     * queued on a dropped connection's client is never sent in the middle of the next handshake.
     */
    private inner class Leg(private val generation: Int) : ObdTransport {
        override suspend fun write(bytes: ByteArray) {
            checkCurrent()
            recorder.write(bytes)
        }

        override suspend fun read(buffer: ByteArray): Int {
            checkCurrent()
            return recorder.read(buffer)
        }

        override fun close() {
            if (generation == this@AdapterLink.generation) detach()
        }

        private fun checkCurrent() {
            if (generation != this@AdapterLink.generation) throw ConnectionLostException("Replaced by a new connection")
        }
    }
}
