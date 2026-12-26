package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleIdentification
import io.github.al0new0lf.obd.NegativeResponseException
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.UdsSession
import io.github.al0new0lf.obd.WriteNotAllowedException
import io.github.al0new0lf.obd.scanModules
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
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

    private val engine = ModuleAddress.ENGINE
    private val abs = ModuleAddress(0x760, 0x768)
    private val body = ModuleAddress(0x750, 0x758)

    @Test
    fun clientReadsModuleFaultCodesThroughResponsePending() = runBlocking {
        val codes = connected().module(abs).readFaultCodes()

        assertEquals(listOf("C0035"), codes.map { it.code })
        assertTrue(codes.single().status.confirmed)
        assertFalse(codes.single().status.testFailed)
    }

    @Test
    fun clientReadsModuleIdentification() = runBlocking {
        val id = connected().module(engine).readIdentification()

        assertEquals(ModuleIdentification("ENGINE", "SIM0ENG0001", "0410", null, "SIM000100042"), id)
    }

    @Test
    fun engineFaultCodesAgreeBetweenObdAndUds() = runBlocking {
        val client = connected()
        val obd = client.readTroubleCodes()

        val uds = client.module(engine).readFaultCodes()

        assertEquals(obd.stored, uds.filter { it.status.confirmed }.map { it.code })
        assertEquals(obd.pending, uds.filter { it.status.pending }.map { it.code })
    }

    @Test
    fun clearingThroughUdsClearsObdCodesToo() = runBlocking {
        val client = connected()
        client.module(engine).clearFaultCodes()

        // Back to all ECUs without any manual AT command.
        assertTrue(client.readTroubleCodes().stored.isEmpty())
    }

    @Test
    fun clearingModuleCodesNeedsWritesAllowed() = runBlocking {
        val client = connected(allowWrites = false)

        assertFailsWith<WriteNotAllowedException> { client.module(body).clearFaultCodes() }
        assertEquals(listOf("U0100"), client.module(body).readFaultCodes().map { it.code })
    }

    @Test
    fun sessionsAndRefusals() = runBlocking {
        val airbag = connected().module(ModuleAddress(0x770, 0x778))
        airbag.startSession(UdsSession.EXTENDED)
        airbag.testerPresent()

        val refused = assertFailsWith<NegativeResponseException> { airbag.readIdentifier(0x1234) }
        assertEquals(0x31, refused.code)
    }

    @Test
    fun aMissingModuleIsNoData() = runBlocking {
        assertFailsWith<NoDataException> { connected().module(ModuleAddress(0x7A0, 0x7A8)).testerPresent() }
        Unit
    }

    @Test
    fun scanOfTheStandardAddressesFindsEngineAndGearbox() = runBlocking {
        val found = connected().scanModules()

        assertEquals(listOf("ENGINE", "GEARBOX"), found.map { it.identification?.systemName })
        assertEquals(listOf("P0301", "P0171", "P0420"), found[0].faultCodes?.map { it.code })
        assertEquals(emptyList(), found[1].faultCodes)
    }

    @Test
    fun scanWithTheCarsAddressesFindsEveryModule() = runBlocking {
        val found = connected().scanModules(ModuleAddress.OBD_ECUS + DemoScenario.IBIZA_RUNNING.moduleAddresses)

        assertEquals(
            listOf("ENGINE", "GEARBOX", "ABS ESP", "AIRBAG", "BODY", "CLUSTER"),
            found.map { it.identification?.systemName },
        )
        assertEquals(listOf("C0035"), found.single { it.address == abs }.faultCodes?.map { it.code })
    }

    @Test
    fun consoleRequestsReachTheEngineAfterAScan() = runBlocking {
        val client = connected()
        client.scanModules(DemoScenario.IBIZA_RUNNING.moduleAddresses)
        assertEquals("7E803410D", client.sendRaw("010D").take(9))

        client.scanModules(DemoScenario.IBIZA_RUNNING.moduleAddresses)
        client.sendRaw("ATSH7E0")
        assertEquals("7E803410D", client.sendRaw("010D").take(9), "with a header typed after the scan")
    }

    @Test
    fun liveDataAndModuleRequestsDoNotMix() = runBlocking {
        val client = connected()
        // Live data polled while modules are read, as when the dashboard is open during a scan.
        val polling = async(Dispatchers.Default) {
            repeat(15) { assertEquals("Vehicle speed", client.readPid(0x0D).name) }
        }
        repeat(5) {
            assertEquals("ABS ESP", client.module(abs).readIdentification().systemName)
            assertEquals("BODY", client.module(body).readIdentification().systemName)
        }
        polling.await()
    }
}
