package io.github.al0new0lf.obd

import io.github.al0new0lf.obd.TranscriptEvent.Kind.CONNECTION_LOST
import io.github.al0new0lf.obd.TranscriptEvent.Kind.RECEIVED
import io.github.al0new0lf.obd.TranscriptEvent.Kind.SENT
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler.timeSource
class ReplayTransportTest {

    private fun event(ms: Int, kind: TranscriptEvent.Kind, data: String = "") = TranscriptEvent(ms.milliseconds, kind, data)

    /**
     * A session as Elm327 produces it: each request is written as soon as the previous prompt
     * arrived. 010C times out (its reply comes 5.5 s later) and the link drops after 010D.
     */
    private val session = Transcript(
        listOf(
            event(0, SENT, "ATZ\r"),
            event(600, RECEIVED, "\r\rELM327 v1.5\r\r>"),
            event(600, SENT, "0100\r"),
            event(650, RECEIVED, "41 00 BE 3F"),
            event(700, RECEIVED, " A8 13\r\r>"),
            event(700, SENT, "010C\r"),
            event(6200, RECEIVED, "41 0C 0C 80\r\r>"),
            event(6200, SENT, "010D\r"),
            event(6250, CONNECTION_LOST),
        ),
    )

    @Test
    fun repliesToTheRecordedRequests() = runTest {
        val elm = Elm327(ReplayTransport(session))
        assertEquals(listOf("ELM327 v1.5"), elm.send("ATZ"))
        assertEquals(listOf("41 00 BE 3F A8 13"), elm.send("0100"))
    }

    @Test
    fun recordingAReplayGivesTheSameTranscript() = runTest {
        val recorder = RecordingTransport(
            ReplayTransport(session, useRecordedTiming = true, timeSource = testScheduler.timeSource),
            testScheduler.timeSource,
        )
        val elm = Elm327(recorder)

        elm.send("ATZ")
        elm.send("0100")
        // With recorded timing the timeout happens again, and the late reply is swallowed.
        assertFailsWith<ObdTimeoutException> { elm.send("010C") }
        assertFailsWith<ConnectionLostException> { elm.send("010D") }

        assertEquals(session, recorder.transcript())
    }

    @Test
    fun recordingStopsAtMaxEvents() = runTest {
        val recorder = RecordingTransport(
            ReplayTransport(session, useRecordedTiming = true, timeSource = testScheduler.timeSource),
            testScheduler.timeSource,
            maxEvents = 3,
        )
        val elm = Elm327(recorder)

        elm.send("ATZ")
        assertFalse(recorder.isTruncated)
        assertEquals(listOf("41 00 BE 3F A8 13"), elm.send("0100")) // the session goes on regardless

        assertTrue(recorder.isTruncated)
        assertEquals(session.events.take(3), recorder.transcript().events)
    }

    @Test
    fun withoutRecordedTimingTheLateReplyIsImmediate() = runTest {
        val elm = Elm327(ReplayTransport(session))
        elm.send("ATZ")
        elm.send("0100")
        assertEquals(listOf("41 0C 0C 80"), elm.send("010C"))
    }

    @Test
    fun aDifferentRequestIsAMismatch() = runTest {
        val elm = Elm327(ReplayTransport(session))
        elm.send("ATZ")

        val error = assertFailsWith<TranscriptMismatchException> { elm.send("0101") }

        assertEquals(
            "The client sent \"0101\\r\", but event 3 at 600ms expected \"0100\\r\", byte 4 differs",
            error.message,
        )
    }

    @Test
    fun requestsPastTheEndAreAMismatch() = runTest {
        val transport = ReplayTransport(Transcript(listOf(event(0, SENT, "ATI\r"), event(5, RECEIVED, "ELM327 v2.1\r\r>"))))
        val elm = Elm327(transport)
        assertFalse(transport.isComplete)
        elm.send("ATI")
        assertTrue(transport.isComplete)

        val error = assertFailsWith<TranscriptMismatchException> { elm.send("ATRV") }
        assertTrue("no more requests" in error.message!!, error.message)
    }

    @Test
    fun writesAreMatchedAsAByteStream() = runTest {
        // Recorded in two writes, replayed in one (and the other way round).
        val transcript = Transcript(
            listOf(event(0, SENT, "01"), event(1, SENT, "0C\r"), event(30, RECEIVED, "410C1AF8\r\r>"), event(31, SENT, "010D\r")),
        )
        val transport = ReplayTransport(transcript)
        assertEquals(listOf("410C1AF8"), Elm327(transport).send("010C"))
        transport.write("01".encodeToByteArray())
        transport.write("0D\r".encodeToByteArray())
        assertTrue(transport.isComplete)
    }

    @Test
    fun longRepliesAreSplitToFitTheBuffer() = runTest {
        val transport = ReplayTransport(Transcript(listOf(event(0, SENT, "A\r"), event(1, RECEIVED, "123456"))))
        transport.write("A\r".encodeToByteArray())
        val buffer = ByteArray(4)

        assertEquals(4, transport.read(buffer))
        assertEquals("1234", buffer.decodeToString())
        assertEquals(2, transport.read(buffer))
        assertEquals("56", buffer.decodeToString(0, 2))
    }

    @Test
    fun repliesWaitForTheRequestBeforeThem() = runTest {
        val transport = ReplayTransport(Transcript(listOf(event(0, SENT, "ATI\r"), event(5, RECEIVED, "OK"))))
        val read = async { transport.read(ByteArray(8)) }
        runCurrent()
        assertFalse(read.isCompleted)

        transport.write("ATI\r".encodeToByteArray())

        assertEquals(2, read.await())
    }

    @Test
    fun closingWakesAWaitingRead() = runTest {
        val transport = ReplayTransport(Transcript(listOf(event(0, RECEIVED, "x"))))
        transport.read(ByteArray(8)) // past the end now: the adapter is silent
        val read = async { runCatching { transport.read(ByteArray(8)) } }
        runCurrent()

        transport.close()

        assertTrue(read.await().exceptionOrNull() is ConnectionLostException)
    }
}
