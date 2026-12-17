package io.github.al0new0lf.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/**
 * An ELM327 with headers off (the client's state before connect: CAN 11-bit) in front of an engine
 * ECU that answers mode 01 from [values]. [answer] picks which requested PIDs go in a reply.
 */
private class FakeEcu(
    private val values: Map<Int, List<Int>>,
    private val answer: (requestNumber: Int, pids: List<Int>) -> List<Int> = { _, pids -> pids },
) : ObdTransport {
    val sent = mutableListOf<String>()
    private val pending = ArrayDeque<Byte>()

    override suspend fun write(bytes: ByteArray) {
        val command = bytes.decodeToString().trimEnd('\r')
        sent += command
        val pids = command.drop(2).chunked(2).map { it.toInt(16) }
        val data = answer(sent.size, pids).filter { it in values }.flatMap { listOf(it) + values.getValue(it) }
        val lines = if (data.isEmpty()) listOf("NO DATA") else format(listOf(0x41) + data)
        (lines.joinToString("") { "$it\r" } + "\r>").encodeToByteArray().forEach { pending.addLast(it) }
    }

    override suspend fun read(buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size && pending.isNotEmpty()) buffer[n++] = pending.removeFirst()
        return n
    }

    override fun close() = Unit

    /** ELM327 layout with headers off: one line, or `013` / `0: …` / `1: …` for multi-frame replies. */
    private fun format(bytes: List<Int>): List<String> {
        fun hex(values: List<Int>) = values.joinToString(" ") { it.toHex2() }
        if (bytes.size <= 7) return listOf(hex(bytes))
        val frames = listOf(bytes.take(6)) + bytes.drop(6).chunked(7)
        return listOf(bytes.size.toString(16).uppercase().padStart(3, '0')) +
            frames.mapIndexed { i, frame -> "${(i and 0x0F).toString(16).uppercase()}: ${hex(frame)}" }
    }
}

class ReadPidsTest {

    private val car = mapOf(
        0x04 to listOf(0x33), // load 20 %
        0x05 to listOf(0x7B), // coolant 83 °C
        0x0B to listOf(0x21), // 33 kPa
        0x0C to listOf(0x0C, 0x80), // 800 rpm
        0x0D to listOf(0x00), // 0 km/h
        0x0F to listOf(0x3C), // intake 20 °C
        0x11 to listOf(0x26), // throttle 14.9 %
        0x42 to listOf(0x37, 0x6E), // 14.19 V
    )

    @Test
    fun upToSixPidsShareARequest() = runTest {
        val ecu = FakeEcu(car)
        val values = ObdClient(ecu).readPids(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x42, 0x0B, 0x0F))

        assertEquals(listOf("010C0D05041142", "010B0F"), ecu.sent)
        assertEquals(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x42, 0x0B, 0x0F), values.keys.toList())
        assertEquals("800", values.getValue(0x0C).text)
        assertEquals("83", values.getValue(0x05).text)
        assertEquals("14.19", values.getValue(0x42).text) // from the multi-frame reply
        assertEquals("20", values.getValue(0x0F).text)
    }

    @Test
    fun replyOrderDoesNotMatter() = runTest {
        val ecu = FakeEcu(car) { _, pids -> pids.reversed() }
        val values = ObdClient(ecu).readPids(listOf(0x0C, 0x0D, 0x05))
        assertEquals(listOf("010C0D05"), ecu.sent)
        assertEquals(listOf("800", "0", "83"), values.values.map { it.text })
    }

    @Test
    fun unansweredPidsAreLeftOut() = runTest {
        val ecu = FakeEcu(car)
        val values = ObdClient(ecu).readPids(listOf(0x0C, 0x10, 0x05)) // no MAF sensor
        assertEquals(listOf(0x0C, 0x05), values.keys.toList())
        assertEquals(listOf("010C1005", "0110"), ecu.sent) // asked once more on its own
    }

    @Test
    fun groupingStopsWhenTheEcuOnlyAnswersTheFirstPid() = runTest {
        val ecu = FakeEcu(car) { _, pids -> pids.take(1) }
        val client = ObdClient(ecu)
        val pids = listOf(0x0C, 0x0D)

        repeat(3) { assertEquals(listOf("800", "0"), client.readPids(pids).values.map { it.text }) }
        assertEquals(List(3) { listOf("010C0D", "010D") }.flatten(), ecu.sent)

        ecu.sent.clear()
        assertEquals(2, client.readPids(pids).size)
        assertEquals(listOf("010C", "010D"), ecu.sent)
    }

    @Test
    fun droppedRepliesDoNotStopGroupingOnceItWorked() = runTest {
        // The first grouped reply is complete; then a flaky adapter loses every grouped reply.
        val ecu = FakeEcu(car) { n, pids -> if (n == 1 || pids.size == 1) pids else emptyList() }
        val client = ObdClient(ecu)
        val pids = listOf(0x0C, 0x0D)

        repeat(5) { assertEquals(2, client.readPids(pids).size) }
        ecu.sent.clear()
        client.readPids(pids)
        assertEquals("010C0D", ecu.sent.first())
    }

    @Test
    fun duplicatesAreReadOnce() = runTest {
        val ecu = FakeEcu(car)
        assertEquals(listOf(0x0C, 0x0D), ObdClient(ecu).readPids(listOf(0x0C, 0x0D, 0x0C)).keys.toList())
        assertEquals(listOf("010C0D"), ecu.sent)
    }

    @Test
    fun pidsWithoutDecoderAreRejected() = runTest {
        assertFailsWith<IllegalArgumentException> { ObdClient(FakeEcu(car)).readPids(listOf(0x0C, 0x55)) }
    }

    @Test
    fun multiPidReplySplitting() {
        assertEquals(null, splitMultiPidReply(listOf(0x41, 0x05, 0x7B), listOf(0x0C, 0x0D)))
        // Trailing padding from a clone ends the reply.
        assertEquals(
            listOf(0x0C, 0x0D),
            splitMultiPidReply(listOf(0x41, 0x0C, 0x0C, 0x80, 0x0D, 0x00, 0x00, 0x00), listOf(0x0C, 0x0D))?.keys?.toList(),
        )
    }
}
