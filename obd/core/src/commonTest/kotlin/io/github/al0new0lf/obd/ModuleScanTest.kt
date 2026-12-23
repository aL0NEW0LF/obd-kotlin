package io.github.al0new0lf.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModuleScanTest {

    private val gearbox = ModuleAddress(0x7E1, 0x7E9)
    private val abs = ModuleAddress(0x760, 0x768)

    /** Engine: OBD-II only, refuses UDS. Gearbox: full UDS. ABS: answers, but no fault codes over UDS. */
    private val car = mapOf(
        "7E0 3E00" to listOf("7F 3E 11"),
        "7E0 22F197" to listOf("7F 22 11"),
        "7E0 22F187" to listOf("7F 22 11"),
        "7E0 22F189" to listOf("7F 22 11"),
        "7E0 22F191" to listOf("7F 22 11"),
        "7E0 22F18C" to listOf("7F 22 11"),
        "7E0 1902FF" to listOf("7F 19 11"),
        "7E1 3E00" to listOf("7E 00"),
        "7E1 22F197" to listOf("62 F1 97 54 43 55"),
        "7E1 1902FF" to listOf("59 02 FF"),
        "760 3E00" to listOf("7E 00"),
        "760 22F197" to listOf("62 F1 97 41 42 53"),
        "760 1902FF" to listOf("7F 19 22"),
    )

    @Test
    fun findsTheModulesThatAnswerEvenWithARefusal() = runTest {
        val progress = mutableListOf<Pair<Int, Int>>()

        val found = ObdClient(ScriptedAdapter(car)).scanModules(ModuleAddress.OBD_ECUS + abs) { checked, total ->
            progress += checked to total
        }

        assertEquals(listOf(ModuleAddress.ENGINE, gearbox, abs), found.map { it.address })
        assertEquals((1..9).map { it to 9 }, progress)
    }

    @Test
    fun readsWhatEachModuleProvides() = runTest {
        val found = ObdClient(ScriptedAdapter(car)).scanModules(listOf(ModuleAddress.ENGINE, gearbox, abs))

        val (engine, tcu, brakes) = found
        assertNull(engine.identification)
        assertNull(engine.faultCodes)
        assertEquals("TCU", tcu.identification?.systemName)
        assertEquals(emptyList(), tcu.faultCodes)
        assertEquals("ABS", brakes.identification?.systemName)
        assertNull(brakes.faultCodes)
    }

    @Test
    fun onlyTheGivenAddressesAreContactedAndOnlyOnce() = runTest {
        val adapter = ScriptedAdapter(car)

        ObdClient(adapter).scanModules(listOf(abs, abs))

        val headers = adapter.sent.filter { it.startsWith("ATSH") }
        assertEquals(listOf("ATSH760"), headers)
        assertTrue(adapter.sent.none { it.startsWith("14") }, "a scan never clears anything")
    }

    @Test
    fun theReportTellsNoDataFromAnAdapterThatDoesNotReply() = runTest {
        val body = ModuleAddress(0x740, 0x748)
        val adapter = ScriptedAdapter(
            car,
            firstReplies = mapOf("740 3E00" to listOf(null, listOf("CAN ERROR"))),
        )

        val report = ObdClient(adapter).scanModulesWithReport(listOf(abs, ModuleAddress(0x7E2, 0x7EA), body))

        assertEquals(listOf(abs), report.found.map { it.address })
        val (absent, unclear) = report.unanswered
        assertEquals(ModuleAddress(0x7E2, 0x7EA), absent.address)
        assertEquals(2, absent.attempts.size)
        assertTrue(absent.attempts.all { it is NoDataException })
        assertEquals(body, unclear.address)
        assertTrue(unclear.attempts[0] is ObdTimeoutException)
        assertEquals("CAN ERROR", (unclear.attempts[1] as AdapterErrorException).reply)
    }

    @Test
    fun aModuleThatMissesTheFirstProbeIsStillFound() = runTest {
        for (miss in listOf(null, listOf("NO DATA"))) {
            val adapter = ScriptedAdapter(car, firstReplies = mapOf("760 3E00" to listOf(miss)))

            val report = ObdClient(adapter).scanModulesWithReport(listOf(abs))

            assertEquals(listOf(abs), report.found.map { it.address })
            assertEquals(emptyList(), report.unanswered)
        }
    }

    @Test
    fun anAdapterThatRefusesTheSetupIsAnErrorNotAnEmptyCar() = runTest {
        val adapter = ScriptedAdapter(car, rejected = setOf("ATCRA7E8"))

        val error = assertFailsWith<AdapterErrorException> { ObdClient(adapter).scanModules() }
        assertEquals("ATCRA7E8", error.command)
    }
}
