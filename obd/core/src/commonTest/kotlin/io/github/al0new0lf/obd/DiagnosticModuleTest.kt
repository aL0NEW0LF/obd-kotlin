package io.github.al0new0lf.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * An ELM327 with headers off (the client's state before connect) that answers AT commands with OK,
 * except those in [rejected], and requests from [replies]; anything else gets NO DATA.
 */
private class ScriptedAdapter(
    private val replies: Map<String, List<String>> = emptyMap(),
    private val rejected: Set<String> = emptySet(),
) : ObdTransport {
    val sent = mutableListOf<String>()
    private val pending = ArrayDeque<Byte>()

    override suspend fun write(bytes: ByteArray) {
        val command = bytes.decodeToString().trimEnd('\r')
        sent += command
        val lines = when {
            command in rejected -> listOf("?")
            command.startsWith("AT") -> listOf("OK")
            else -> replies[command] ?: listOf("NO DATA")
        }
        (lines.joinToString("") { "$it\r" } + "\r>").encodeToByteArray().forEach { pending.addLast(it) }
    }

    override suspend fun read(buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size && pending.isNotEmpty()) buffer[n++] = pending.removeFirst()
        return n
    }

    override fun close() = Unit
}

class DiagnosticModuleTest {

    private val abs = ModuleAddress(0x760, 0x768)

    /** A pair that isn't 8 apart, as some manufacturers use. */
    private val cluster = ModuleAddress(0x714, 0x77E)

    private val replies = mapOf(
        "3E00" to listOf("7E 00"),
        "010D" to listOf("41 0D 00"),
        "1902FF" to listOf("00B", "0: 59 02 FF 40 35 00", "1: 28 C1 23 45 09 00 00"),
        "22F187" to listOf("00E", "0: 62 F1 87 53 49 4D", "1: 30 41 42 53 30 30 30", "2: 31 00 00 00 00 00 00"),
        "22F197" to listOf("7F 22 31"),
        "22F189" to listOf("62 F1 89 01 02 0A"),
        "22F191" to listOf("62 F1 91 20 20"),
        "22F18C" to listOf("7F 22 31"),
    )

    @Test
    fun moduleRequestsPointTheAdapterAtTheModuleAndBack() = runTest {
        val adapter = ScriptedAdapter(replies)
        val client = ObdClient(adapter)

        client.module(abs).testerPresent()
        client.module(abs).testerPresent()
        client.request(0x01, 0x0D)

        assertEquals(listOf("ATSH760", "ATCRA768", "3E00", "3E00", "ATSH7DF", "ATAR", "010D"), adapter.sent)
    }

    @Test
    fun pairsThatAreNotEightApartGetTheirOwnFlowControl() = runTest {
        val adapter = ScriptedAdapter(replies)
        val client = ObdClient(adapter)

        client.module(cluster).testerPresent()
        client.module(abs).testerPresent()
        client.request(0x01, 0x0D)

        assertEquals(
            listOf(
                "ATSH714", "ATCRA77E", "ATFCSH714", "ATFCSD300000", "ATFCSM1", "3E00",
                "ATSH760", "ATCRA768", "ATFCSM0", "3E00",
                "ATSH7DF", "ATAR", "010D",
            ),
            adapter.sent,
        )
    }

    @Test
    fun adaptersWithoutFlowControlCommandsStillWork() = runTest {
        val adapter = ScriptedAdapter(replies, rejected = setOf("ATFCSH714", "ATFCSD300000", "ATFCSM1"))

        ObdClient(adapter).module(cluster).testerPresent()

        assertEquals("3E00", adapter.sent.last())
    }

    @Test
    fun aRejectedSetupFailsAndIsRetriedNextTime() = runTest {
        val adapter = ScriptedAdapter(replies, rejected = setOf("ATCRA768"))
        val client = ObdClient(adapter)

        val error = assertFailsWith<AdapterErrorException> { client.module(abs).testerPresent() }
        assertEquals("ATCRA768", error.command)
        assertFalse("3E00" in adapter.sent)

        // The adapter may still have the module's header: OBD requests set everything back.
        client.request(0x01, 0x0D)
        assertEquals(listOf("ATSH760", "ATCRA768", "ATSH7DF", "ATAR", "ATFCSM0", "010D"), adapter.sent)
    }

    @Test
    fun aHeaderSetFromTheConsoleIsLeftAloneByObdRequests() = runTest {
        val adapter = ScriptedAdapter(mapOf("010D" to listOf("41 0D 00")))
        val client = ObdClient(adapter)

        client.sendRaw("AT SH 7E0")
        client.request(0x01, 0x0D)

        assertEquals(listOf("ATSH7E0", "010D"), adapter.sent)
    }

    @Test
    fun clearingNeedsWritesAllowed() = runTest {
        val adapter = ScriptedAdapter(replies)

        assertFailsWith<WriteNotAllowedException> { ObdClient(adapter).module(abs).clearFaultCodes() }
        assertTrue(adapter.sent.isEmpty())
    }

    @Test
    fun readsFaultCodesWithTheirStatus() = runTest {
        val codes = ObdClient(ScriptedAdapter(replies)).module(abs).readFaultCodes()

        assertEquals(listOf("C0035", "U0123"), codes.map { it.code })
        assertTrue(codes[0].status.confirmed && codes[0].status.testFailedSinceClear && !codes[0].status.testFailed)
        assertEquals(0x45, codes[1].failureType)
        assertTrue(codes[1].status.testFailed && codes[1].status.confirmed)
    }

    @Test
    fun readsIdentificationOneIdentifierAtATime() = runTest {
        val id = ObdClient(ScriptedAdapter(replies)).module(abs).readIdentification()

        assertEquals("SIM0ABS0001", id.partNumber)
        assertNull(id.systemName) // refused
        assertEquals("01020A", id.softwareVersion) // not text
        assertNull(id.hardwareNumber) // only padding
        assertNull(id.serialNumber)
    }

    @Test
    fun aModuleThatDoesNotAnswerIsNoData() = runTest {
        assertFailsWith<NoDataException> { ObdClient(ScriptedAdapter()).module(abs).readIdentification() }
    }

    @Test
    fun replyToAnotherSubFunctionIsNotTakenAsTheAnswer() = runTest {
        val adapter = ScriptedAdapter(mapOf("1902FF" to listOf("59 01 FF 00 00 02")))
        assertFailsWith<AdapterErrorException> { ObdClient(adapter).module(abs).readFaultCodes() }
    }

    @Test
    fun addressesAreElevenBitAndNotFunctional() {
        assertFailsWith<IllegalArgumentException> { ModuleAddress(0x800, 0x808) }
        assertFailsWith<IllegalArgumentException> { ModuleAddress(0x7DF, 0x7E8) }
        assertEquals("760/768", abs.toString())
    }

    @Test
    fun parsesFaultCodeReplies() {
        assertEquals(
            listOf(UdsTroubleCode("P0301", 0x00, DtcStatus(0x2F))),
            parseUdsFaultCodes(listOf(0x59, 0x02, 0xFF, 0x03, 0x01, 0x00, 0x2F, 0x00, 0x00, 0x00, 0x00, 0x12)),
        )
        assertEquals(emptyList(), parseUdsFaultCodes(listOf(0x59, 0x02, 0xFF)))
    }

    @Test
    fun decodesIdentifierText() {
        assertEquals("ABS ESP", decodeIdentifierText("ABS ESP".map { it.code } + listOf(0x20, 0x00, 0xFF)))
        assertEquals("01020A", decodeIdentifierText(listOf(0x01, 0x02, 0x0A)))
        assertNull(decodeIdentifierText(listOf(0xFF, 0xFF)))
        assertNull(decodeIdentifierText(emptyList()))
    }
}
