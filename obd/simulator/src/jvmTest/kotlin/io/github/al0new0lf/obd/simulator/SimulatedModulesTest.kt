package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.NegativeResponseException
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.WriteNotAllowedException
import io.github.al0new0lf.obd.encodeDtc
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** The simulated car's modules behind the ELM327: headers, receive filter and UDS services. */
class SimulatedModulesTest {

    // ---- What a terminal app would see ----

    private fun elm(scenario: DemoScenario = DemoScenario.IBIZA_RUNNING) =
        SimulatedElm327(scenario, Random(1)).apply {
            send("ATE0")
            send("ATSP6")
        }

    /** Sends a command and returns the reply lines before the '>' prompt. */
    private fun SimulatedElm327.send(command: String): List<String> = runBlocking {
        write("$command\r".encodeToByteArray())
        val reply = StringBuilder()
        val buffer = ByteArray(64)
        while ('>' !in reply) {
            val count = read(buffer)
            reply.append(buffer.decodeToString(0, count))
        }
        reply.toString().substringBefore('>').split('\r').filter { it.isNotBlank() }
    }

    @Test
    fun physicalRequestReachesTheModuleAtThatHeader() {
        val elm = elm()
        elm.send("ATH1")
        assertEquals(listOf("OK"), elm.send("ATSH7E1"))
        assertEquals(
            listOf("7E9 10 0A 62 F1 97 47 45 41", "7E9 21 52 42 4F 58 00 00 00"),
            elm.send("22F197"),
        )
    }

    @Test
    fun modulesOutsideTheObdRangeNeedAReceiveFilter() {
        val elm = elm()
        elm.send("ATH1")
        elm.send("ATSH760")
        assertEquals(listOf("NO DATA"), elm.send("3E00"))

        assertEquals(listOf("OK"), elm.send("ATCRA768"))
        assertEquals(listOf("768 02 7E 00"), elm.send("3E00"))

        elm.send("ATCRA76X")
        assertEquals(listOf("768 02 7E 00"), elm.send("3E00"))

        elm.send("ATAR")
        assertEquals(listOf("NO DATA"), elm.send("3E00"))
    }

    @Test
    fun noModuleAtTheHeaderMeansNoData() {
        val elm = elm()
        elm.send("ATSH7A0")
        elm.send("ATCRA7XX")
        assertEquals(listOf("NO DATA"), elm.send("3E00"))
    }

    @Test
    fun busyModuleAnswersResponsePendingFirst() {
        val elm = elm()
        elm.send("ATH1")
        elm.send("ATSH760")
        elm.send("ATCRA768")
        assertEquals(listOf("768 03 7F 19 78", "768 07 59 02 FF 40 35 00 28"), elm.send("1902FF"))
    }

    @Test
    fun sessionAndTesterPresent() {
        val elm = elm()
        elm.send("ATSH7E1")
        assertEquals(listOf("50 03 00 32 01 F4"), elm.send("1003"))
        assertEquals(listOf("7F 10 12"), elm.send("1002"))
        assertEquals(listOf("7E 00"), elm.send("3E00"))
        assertEquals(listOf("NO DATA"), elm.send("3E80"))
    }

    @Test
    fun unknownIdentifiersAndServicesAreRefused() {
        val elm = elm()
        elm.send("ATSH7E1")
        assertEquals(listOf("7F 22 31"), elm.send("221234"))
        assertEquals(listOf("7F 01 11"), elm.send("0100"))
        assertEquals(listOf("7F 31 11"), elm.send("3101FF00"))
    }

    @Test
    fun functionalRequestsStillReachOnlyTheEngine() {
        val elm = elm()
        elm.send("ATH1")
        assertEquals(1, elm.send("0100").size)
        assertTrue(elm.send("0100").single().startsWith("7E8 06 41 00"))
    }

    @Test
    fun defaultsRestoreTheFunctionalHeaderAndFilter() {
        val elm = elm()
        elm.send("ATSH760")
        elm.send("ATCRA768")
        elm.send("ATD")
        elm.send("ATE0")
        elm.send("ATSP6")
        assertTrue(elm.send("010D").single().startsWith("41 0D"))
    }

    @Test
    fun customFlowControlNeedsHeaderAndDataFirst() {
        val elm = elm()
        assertEquals(listOf("?"), elm.send("ATFCSM1"))
        assertEquals(listOf("OK"), elm.send("ATFCSH760"))
        assertEquals(listOf("OK"), elm.send("ATFCSD300000"))
        assertEquals(listOf("OK"), elm.send("ATFCSM1"))
        assertEquals(listOf("OK"), elm.send("ATFCSM0"))
    }

    // ---- What ObdClient gets out of it ----

    private fun connected(allowWrites: Boolean = true) = runBlocking {
        ObdClient(SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(42)), ObdOptions(allowWrites = allowWrites))
            .also { it.connect() }
    }

    private suspend fun ObdClient.talkTo(request: String, response: String) {
        sendRaw("ATSH$request")
        sendRaw("ATCRA$response")
    }

    @Test
    fun clientReadsModuleFaultCodesThroughResponsePending() = runBlocking {
        val client = connected()
        client.talkTo("760", "768")

        val reply = client.request(0x19, 0x02, 0xFF).single()

        assertEquals("768", reply.ecu)
        assertEquals(listOf(0x59, 0x02, 0xFF) + encodeDtc("C0035") + listOf(0x00, 0x28), reply.data)
    }

    @Test
    fun clientReadsMultiFrameIdentification() = runBlocking {
        val client = connected()
        client.talkTo("7E0", "7E8")

        val reply = client.request(0x22, 0xF1, 0x87).single()

        assertEquals("SIM0ENG0001", reply.data.drop(3).map { it.toChar() }.joinToString(""))
    }

    @Test
    fun engineFaultCodesAgreeBetweenObdAndUds() = runBlocking {
        val client = connected()
        val obd = client.readTroubleCodes()
        client.talkTo("7E0", "7E8")

        val uds = client.request(0x19, 0x02, 0xFF).single().data.drop(3).chunked(4)
        val confirmed = uds.filter { it[3] and 0x08 != 0 }.map { it.take(2) }
        val pending = uds.filter { it[3] and 0x04 != 0 }.map { it.take(2) }

        assertEquals(obd.stored.map(::encodeDtc), confirmed)
        assertEquals(obd.pending.map(::encodeDtc), pending)
    }

    @Test
    fun clearingThroughUdsClearsObdCodesToo() = runBlocking {
        val client = connected()
        client.talkTo("7E0", "7E8")
        client.request(0x14, 0xFF, 0xFF, 0xFF)
        client.sendRaw("ATSH7DF")
        client.sendRaw("ATAR")

        assertTrue(client.readTroubleCodes().stored.isEmpty())
    }

    @Test
    fun clearingModuleCodesNeedsWritesAllowed() = runBlocking {
        val client = connected(allowWrites = false)
        client.talkTo("750", "758")

        assertFailsWith<WriteNotAllowedException> { client.request(0x14, 0xFF, 0xFF, 0xFF) }
        assertEquals(listOf(0x59, 0x02, 0xFF) + encodeDtc("U0100") + listOf(0x00, 0x08), client.request(0x19, 0x02, 0xFF).single().data)
    }

    @Test
    fun clientSeesRefusalsAndSilence() = runBlocking {
        val client = connected()
        client.talkTo("770", "778")
        val refused = assertFailsWith<NegativeResponseException> { client.request(0x22, 0x12, 0x34) }
        assertEquals(0x31, refused.code)

        client.talkTo("7A0", "7A8")
        assertFailsWith<NoDataException> { client.request(0x3E, 0x00) }
        Unit
    }
}
