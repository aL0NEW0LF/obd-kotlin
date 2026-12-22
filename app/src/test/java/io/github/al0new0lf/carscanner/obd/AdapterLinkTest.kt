package io.github.al0new0lf.carscanner.obd

import io.github.al0new0lf.obd.ConnectionLostException
import io.github.al0new0lf.obd.EcuNotRespondingException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.ObdTransport
import io.github.al0new0lf.obd.RecordingTransport
import io.github.al0new0lf.obd.ReplayTransport
import io.github.al0new0lf.obd.Transcript
import io.github.al0new0lf.obd.TranscriptEvent
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** Dropped connections, simulated by closing the simulator or replaying a recording that ends in `LOST`. */
class AdapterLinkTest {

    private val policy = ReconnectPolicy(firstDelay = 1.seconds, maxDelay = 8.seconds, giveUpAfter = 30.seconds)

    /** Opens whatever [adapters] says for each call, counting the calls; runs on the test's virtual clock. */
    private class Opener(private val scope: TestScope, private val adapters: (call: Int) -> ObdTransport?) {
        var calls = 0
        val opened = mutableListOf<ObdTransport>()

        suspend fun open(): ObdTransport {
            val adapter = adapters(++calls) ?: throw IOException("read failed, socket might closed or timeout")
            opened += adapter
            return adapter
        }

        fun simulator(scenario: DemoScenario = DemoScenario.IBIZA_RUNNING) =
            SimulatedElm327(scenario, Random(calls), clock = { scope.testScheduler.currentTime })
    }

    private fun TestScope.link(opener: Opener) =
        AdapterLink(ObdOptions(), timeSource = testScheduler.timeSource) { opener.open() }

    @Test
    fun delayDoublesUpToTheMaximum() {
        assertEquals(listOf(1, 2, 4, 8, 8, 8).map { it.seconds }, (1..6).map(policy::delayBefore))
    }

    @Test
    fun reconnectsAfterTheAdapterDrops() = runTest {
        lateinit var opener: Opener
        opener = Opener(this) { opener.simulator() }
        val link = link(opener)
        val first = link.connect()
        assertNotNull(first.client.readPid(0x0C).value)

        opener.opened.single().close() // the Bluetooth link drops
        assertConnectionLost { first.client.readPid(0x0C) }

        val progress = mutableListOf<ReconnectProgress>()
        val second = link.reconnect(policy) { progress += it }

        assertEquals(2, opener.calls)
        assertEquals(first.info.supportedPids, second.info.supportedPids)
        assertNotNull(second.client.readPid(0x0C).value)
        assertEquals(ReconnectProgress.Waiting(1, 1.seconds, lastError = null), progress.first())
        assertTrue(progress.drop(1).all { it is ReconnectProgress.Trying && it.attempt == 1 })
        assertTrue(ReconnectProgress.Trying(1, "Resetting adapter…") in progress)
    }

    @Test
    fun keepsTryingUntilTheAdapterIsBack() = runTest {
        lateinit var opener: Opener
        // Connects, then the adapter is unreachable twice (e.g. powering up while the engine cranks).
        opener = Opener(this) { call -> if (call in 2..3) null else opener.simulator() }
        val link = link(opener)
        link.connect()
        opener.opened.single().close()

        val waits = mutableListOf<ReconnectProgress.Waiting>()
        val lostAt = testScheduler.currentTime
        link.reconnect(policy) { if (it is ReconnectProgress.Waiting) waits += it }

        assertEquals(4, opener.calls)
        assertEquals(listOf(1, 2, 4).map { it.seconds }, waits.map { it.delay })
        assertEquals(listOf(1, 2, 3), waits.map { it.attempt })
        assertTrue(waits[1].lastError is IOException)
        // Failed opens take no time here: the third attempt starts 1 + 2 + 4 s after the drop.
        assertTrue(testScheduler.currentTime - lostAt >= 7_000)
    }

    @Test
    fun ignitionOffIsRetriedToo() = runTest {
        lateinit var opener: Opener
        // The adapter is back but the car isn't answering yet, then it is.
        opener = Opener(this) { call ->
            opener.simulator(if (call == 2) DemoScenario.IGNITION_OFF else DemoScenario.IBIZA_RUNNING)
        }
        val link = link(opener)
        link.connect()
        opener.opened.single().close()

        val waits = mutableListOf<ReconnectProgress.Waiting>()
        val session = link.reconnect(policy) { if (it is ReconnectProgress.Waiting) waits += it }

        assertEquals(3, opener.calls)
        assertTrue(waits[1].lastError is EcuNotRespondingException)
        assertNotNull(session.client.readPid(0x0C).value)
    }

    @Test
    fun givesUpOnceTheTimeIsOver() = runTest {
        lateinit var opener: Opener
        opener = Opener(this) { call -> if (call == 1) opener.simulator() else null }
        val link = link(opener)
        link.connect()
        opener.opened.single().close()

        val lostAt = testScheduler.currentTime
        val error = runCatching { link.reconnect(policy) }.exceptionOrNull()

        // Attempts start 1, 3, 7, 15 and 23 s after the drop; the next would start after 30 s.
        assertTrue(error is ReconnectFailedException)
        assertEquals(5, (error as ReconnectFailedException).attempts)
        assertTrue(error.cause is IOException)
        assertEquals(6, opener.calls)
        assertEquals(23_000L, testScheduler.currentTime - lostAt)
    }

    @Test
    fun cancellingStopsTheAttempts() = runTest {
        lateinit var opener: Opener
        opener = Opener(this) { opener.simulator() }
        val link = link(opener)
        link.connect()
        opener.opened.single().close()

        val job = launch { link.reconnect(policy) }
        advanceTimeBy(500.milliseconds)
        job.cancel() // the user tapped "Stop"
        advanceTimeBy(60.seconds)
        runCurrent()

        assertEquals(1, opener.calls)
    }

    @Test
    fun clientOfTheDroppedConnectionCannotReachTheNewAdapter() = runTest {
        lateinit var opener: Opener
        opener = Opener(this) { opener.simulator() }
        val link = link(opener)
        val first = link.connect()
        opener.opened.single().close()
        val second = link.reconnect(policy)

        // A request still queued on the old client must not land in the new connection.
        assertConnectionLost { first.client.readPid(0x0C) }
        assertNotNull(second.client.readPid(0x0C).value)
    }

    @Test
    fun sessionLogShowsTheDropAndTheReconnection() = runTest {
        lateinit var opener: Opener
        opener = Opener(this) { opener.simulator() }
        val link = link(opener)
        val first = link.connect()
        first.client.readPid(0x0C)
        opener.opened.single().close()
        runCatching { first.client.readPid(0x0C) }
        link.reconnect(policy).client.readPid(0x0C)

        val transcript = link.recorder.transcript()
        val kinds = transcript.events.map { it.kind }
        val lost = kinds.indexOf(TranscriptEvent.Kind.CONNECTION_LOST)
        val resets = transcript.events.withIndex().filter { it.value.data == "ATZ\r" }.map { it.index }
        assertTrue(lost > 0)
        assertEquals(2, resets.size)
        assertTrue(resets[0] < lost && lost < resets[1])
        // Saved as a session log and read back unchanged.
        assertEquals(transcript, Transcript.parse(transcript.encode()))
    }

    @Test
    fun recordedDropOnARealLinkIsFollowedByAReconnection() = runTest {
        // A recording that ends with the link failing, like a session log saved after a drop in the
        // car. The first connection replays it; the reconnection gets a simulator.
        val recording = recordedSessionEndingInDrop()
        lateinit var opener: Opener
        opener = Opener(this) { call -> if (call == 1) ReplayTransport(recording) else opener.simulator() }
        val link = link(opener)

        val first = link.connect()
        assertEquals("ISO 15765-4 (CAN 11/500)", first.info.protocol)
        assertNotNull(first.client.readPid(0x0C).value)
        assertConnectionLost { first.client.readPid(0x0C) }

        val second = link.reconnect(policy)
        assertEquals(first.info.supportedPids, second.info.supportedPids)
        assertNotNull(second.client.readPid(0x0C).value)
    }

    private suspend fun assertConnectionLost(block: suspend () -> Unit) {
        val error = runCatching { block() }.exceptionOrNull()
        assertTrue("Expected ConnectionLostException, got $error", error is ConnectionLostException)
    }

    /** A demo connection and one RPM read, then `LOST`. */
    private suspend fun TestScope.recordedSessionEndingInDrop(): Transcript {
        val recorder = RecordingTransport(
            SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(7), clock = { testScheduler.currentTime }),
            testScheduler.timeSource,
        )
        val client = ObdClient(recorder)
        client.connect()
        client.readPid(0x0C)
        val events = recorder.transcript().events
        return Transcript(events + TranscriptEvent(events.last().at + 10.milliseconds, TranscriptEvent.Kind.CONNECTION_LOST, ""))
    }
}
