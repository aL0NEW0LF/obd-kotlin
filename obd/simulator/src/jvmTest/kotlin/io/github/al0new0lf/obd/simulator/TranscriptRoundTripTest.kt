package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.AdapterInfo
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.ObdTransport
import io.github.al0new0lf.obd.RecordingTransport
import io.github.al0new0lf.obd.ReplayTransport
import io.github.al0new0lf.obd.Transcript
import io.github.al0new0lf.obd.TranscriptMismatchException
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** A recorded session, saved as text and loaded again, replays to the same results without the adapter. */
class TranscriptRoundTripTest {

    /** What an app does in a short session; the results are compared between recording and replay. */
    private suspend fun session(transport: ObdTransport): List<Any?> =
        ObdClient(transport, ObdOptions(allowWrites = true)).use { client ->
            listOf(
                client.connect(),
                client.readPid(0x0C),
                client.readPid(0x05),
                client.readTroubleCodes(),
                client.readReadiness(),
                client.readFreezeFrame(),
                client.sendRaw("ATRV"),
            )
        }

    private fun recorded(): Pair<List<Any?>, Transcript> = runBlocking {
        val recorder = RecordingTransport(SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(7)))
        session(recorder) to recorder.transcript()
    }

    @Test
    fun replayGivesTheRecordedResults() = runBlocking {
        val (live, transcript) = recorded()
        val loaded = Transcript.parse(transcript.encode())
        assertEquals(transcript, loaded)

        val replay = ReplayTransport(loaded)
        assertEquals(live, session(replay))
        assertTrue(replay.isComplete)
    }

    @Test
    fun redactedTranscriptReplaysWithTheVinMasked() = runBlocking {
        val (live, transcript) = recorded()
        val text = transcript.withVinRedacted().encode()

        val replayed = session(ReplayTransport(Transcript.parse(text)))

        assertEquals("DEMXXXXXXXXXXXXXX", (replayed.first() as AdapterInfo).vin)
        assertEquals(live.drop(1), replayed.drop(1))
        // The VIN's last characters ("SIM001"), once frame headers are removed, are gone from the file.
        fun payloadHex(encoded: String) = encoded.replace(Regex("\\\\r7E8\\d\\d"), "")
        assertTrue("53494D303031" in payloadHex(transcript.encode()))
        assertFalse("53494D303031" in payloadHex(text))
    }

    @Test
    fun changedClientBehaviourIsReported(): Unit = runBlocking {
        val (_, transcript) = recorded()
        ObdClient(ReplayTransport(transcript)).use { client ->
            client.connect()
            // The recording read PID 0C next, not 0D.
            assertFailsWith<TranscriptMismatchException> { client.readPid(0x0D) }
        }
    }
}
