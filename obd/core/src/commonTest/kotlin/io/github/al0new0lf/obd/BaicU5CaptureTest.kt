package io.github.al0new0lf.obd

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Replies captured from a 2026 BAIC U5 Plus through an ELM327 v2.1 clone, contributed by the Ecuvo
 * team for use under this project's license (obd-kotlin issue #1). 7E8 is the engine, 7E9 the gearbox.
 *
 * The capture was made by another client, so the replies are real, except where noted, but they are
 * arranged in the order this client asks for them. The VIN was masked with zeros by the contributor.
 */
@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler.timeSource
class BaicU5CaptureTest {

    /** What [ObdClient.connect] exchanges with this car. */
    private val handshake = listOf(
        "ATZ" to "ELM327 v2.1",
        "ATE0" to "OK",
        "ATL0" to "OK",
        "ATS0" to "OK",
        "ATAT1" to "OK",
        "ATH1" to "OK",
        "ATSP6" to "OK",
        "0100" to "7E8064100BE3EB813\r7E9064100D8188013",
        "ATDPN" to "6",
        "0120" to "7E80641208005A011\r7E90641208001A001",
        "0140" to "7E8064140FED00401\r7E9064140C08C0000",
        "0160" to "7E806416002000001",
        // The next two replies are not in the capture: the other client didn't ask.
        "0180" to "NO DATA",
        "ATDP" to "ISO 15765-4 (CAN 11/500)",
        "ATRV" to "13.2V",
        "0902" to "7E81014490201000000\r7E82100000000000000\r7E82200000000000000",
    )

    /** Complete replies, 100 ms each: about the pace of the capture. */
    private fun transcript(exchanges: List<Pair<String, String>>) = Transcript(
        exchanges.flatMapIndexed { i, (command, reply) ->
            listOf(
                TranscriptEvent((i * 100).milliseconds, TranscriptEvent.Kind.SENT, "$command\r"),
                TranscriptEvent((i * 100 + 100).milliseconds, TranscriptEvent.Kind.RECEIVED, "$reply\r\r>"),
            )
        },
    )

    private fun TestScope.replay(transcript: Transcript) =
        ReplayTransport(transcript, useRecordedTiming = true, timeSource = testScheduler.timeSource)

    /** Both ECUs answered a speed request with the coolant temperature read just before it. */
    @Test
    fun aRepeatedCoolantReplyIsNotTakenAsTheSpeed() = runTest {
        val transport = replay(
            transcript(
                handshake + listOf(
                    "0105" to "7E803410580\r7E903410580",
                    "010D" to "7E803410580\r7E903410580", // 128 km/h if decoded blindly
                    "010C" to "7E804410C150C\r7E904410C1504",
                    "010D" to "7E803410D1E\r7E903410D1E",
                ),
            ),
        )
        val client = ObdClient(transport)
        client.connect()

        assertEquals("88", client.readPid(0x05).text)
        val error = assertFailsWith<AdapterErrorException> { client.readPid(0x0D) }
        assertEquals("010D", error.command)

        // The replies after it are matched to the right requests.
        assertEquals("1347", client.readPid(0x0C).text)
        assertEquals("30", client.readPid(0x0D).text)
        assertTrue(transport.isComplete)
    }

    /** The engine refuses mode 01 at its own address, but answers it at the functional one. */
    @Test
    fun aModeRefusedAtThePhysicalAddressStillWorksAtTheFunctionalOne() = runTest {
        val transport = replay(
            transcript(
                handshake + listOf(
                    "ATSH7E0" to "OK",
                    "ATCRA7E8" to "OK",
                    "010D" to "7E8037F0111",
                    "ATSH7DF" to "OK",
                    "ATAR" to "OK", // the other client sent ATCRA without an address
                    "010D" to "7E803410D00\r7E903410D00",
                ),
            ),
        )
        val client = ObdClient(transport)
        client.connect()

        val refusal = assertFailsWith<NegativeResponseException> {
            client.module(ModuleAddress(0x7E0, 0x7E8)).request(0x01, 0x0D)
        }
        assertEquals(0x01, refusal.service)
        assertEquals(0x11, refusal.code)

        assertEquals("0", client.readPid(0x0D).text)
        assertTrue(transport.isComplete)
    }

    /**
     * The car goes silent while the adapter still answers; then the adapter stops halfway through a
     * reply, and the link drops. Each stage is a different error.
     */
    @Test
    fun aSilentCarAStuckAdapterAndALostLinkAreToldApart() = runTest {
        val silent = transcript(
            handshake + listOf(
                "010D" to "NO DATA",
                "ATRV" to "12.4V",
                "010C" to "NO DATA",
                "ATRV" to "12.1V",
            ),
        )
        val end = silent.events.last().at
        val session = Transcript(
            silent.events + listOf(
                TranscriptEvent(end, TranscriptEvent.Kind.SENT, "010C\r"),
                TranscriptEvent(end + 100.milliseconds, TranscriptEvent.Kind.RECEIVED, "NO DATA\r"), // no prompt
                TranscriptEvent(end + 9967.milliseconds, TranscriptEvent.Kind.CONNECTION_LOST),
            ),
        )
        val client = ObdClient(replay(session))
        assertNull(client.connect().vin) // masked: zeros aren't a VIN

        assertFailsWith<NoDataException> { client.readPid(0x0D) }
        assertEquals(12.4, client.readBatteryVoltage())
        assertFailsWith<NoDataException> { client.readPid(0x0C) }
        assertEquals(12.1, client.readBatteryVoltage())

        assertFailsWith<ObdTimeoutException> { client.readPid(0x0C) }
        assertFailsWith<ConnectionLostException> { client.readPid(0x0D) }
    }
}
