package io.github.al0new0lf.obd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FrameParserTest {

    private fun can(vararg lines: String) = FrameParser.parse(lines.toList(), Bus.CAN_11, headers = true)

    @Test
    fun canSingleFrameWithAndWithoutSpaces() {
        assertEquals(listOf(EcuResponse("7E8", listOf(0x41, 0x0D, 0x39))), can("7E8 03 41 0D 39"))
        assertEquals(listOf(EcuResponse("7E8", listOf(0x41, 0x0D, 0x39))), can("7E803410D39"))
    }

    @Test
    fun canPaddingBytesAreIgnored() {
        // Real ECUs pad CAN frames to 8 bytes (0x00, 0x55 or 0xAA); the PCI byte gives the length.
        assertEquals(listOf(0x41, 0x0D, 0x39), can("7E8 03 41 0D 39 AA AA AA AA").single().data)
    }

    @Test
    fun twoEcusAnswerSeparately() {
        // Engine and automatic gearbox both answer "PIDs supported": the bug that broke kotlin-obd-api.
        val responses = can("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 00 01")
        assertEquals(listOf("7E8", "7E9"), responses.map { it.ecu })
        assertEquals(listOf(0x41, 0x00, 0x98, 0x18, 0x00, 0x01), responses[1].data)
    }

    @Test
    fun canMultiFrameIsReassembled() {
        val vin = can(
            "7E8 10 14 49 02 01 44 45 4D",
            "7E8 21 4F 30 45 4C 4D 33 32",
            "7E8 22 37 53 49 4D 30 30 31",
        ).single()
        assertEquals(20, vin.data.size)
        assertEquals("DEMO0ELM327SIM001", vin.data.drop(3).map { it.toChar() }.joinToString(""))
    }

    @Test
    fun interleavedMultiFrameFromTwoEcus() {
        val responses = can(
            "7E8 10 0A 43 04 03 01 01 71",
            "7E9 03 43 01 07 00",
            "7E8 21 04 20 01 33 00 00 00",
        )
        assertEquals(listOf(0x43, 0x04, 0x03, 0x01, 0x01, 0x71, 0x04, 0x20, 0x01, 0x33), responses.first { it.ecu == "7E8" }.data)
        assertEquals(listOf(0x43, 0x01, 0x07), responses.first { it.ecu == "7E9" }.data.take(3))
    }

    @Test
    fun garbledFirstFrameDoesNotReplaceAnEarlierAnswer() {
        // Found by ParserFuzzTest: a first frame with length 0 turned the next frame into an empty
        // message, which replaced the ECU's real answer.
        assertEquals(listOf(0x41, 0x0D, 0x39), can("7E8 03 41 0D 39", "7E8 10 00 41 00", "7E8 21 01 02").single().data)
        assertEquals(listOf(0x41, 0x0D, 0x39), can("7E8 03 41 0D 39", "7E8 10 05 41 00 BE 3F A8", "7E8 21 13").single().data)
    }

    @Test
    fun headersOffShortLengthLineIsIgnored() {
        assertTrue(FrameParser.parse(listOf("000", "0: 41 00"), Bus.CAN_11, headers = false).isEmpty())
    }

    @Test
    fun responsePendingIsSkipped() {
        val responses = can("7E8 03 7F 22 78", "7E8 05 62 F1 90 41 42")
        assertEquals(listOf(0x62, 0xF1, 0x90, 0x41, 0x42), responses.single().data)
    }

    @Test
    fun can29BitHeaders() {
        val response = FrameParser.parse(listOf("18 DA F1 10 03 41 0D 39"), Bus.CAN_29, headers = true).single()
        assertEquals("18DAF110", response.ecu)
        assertEquals(listOf(0x41, 0x0D, 0x39), response.data)
    }

    @Test
    fun legacyHeadersAndChecksumAreRemoved() {
        // ISO 9141-2: 48 6B <ECU> <data> <checksum>
        val response = FrameParser.parse(listOf("48 6B 10 41 0D 39 F2"), Bus.LEGACY, headers = true).single()
        assertEquals("10", response.ecu)
        assertEquals(listOf(0x41, 0x0D, 0x39), response.data)
    }

    @Test
    fun legacyMultiFrameCodesAreJoined() {
        val response = FrameParser.parse(
            listOf("48 6B 10 43 03 01 01 71 04 20 AA", "48 6B 10 43 01 33 00 00 00 00 BB"),
            Bus.LEGACY,
            headers = true,
        ).single()
        assertEquals(listOf(0x43, 0x03, 0x01, 0x01, 0x71, 0x04, 0x20, 0x01, 0x33, 0x00, 0x00, 0x00, 0x00), response.data)
    }

    @Test
    fun headersOffUsesElmMultiFrameLayout() {
        val responses = FrameParser.parse(
            listOf("014", "0: 49 02 01 44 45 4D", "1: 4F 30 45 4C 4D 33 32", "2: 37 53 49 4D 30 30 31"),
            Bus.CAN_11,
            headers = false,
        )
        assertEquals(20, responses.single().data.size)
        assertEquals("", responses.single().ecu)
    }

    @Test
    fun headersOffKeepsEveryLine() {
        val responses = FrameParser.parse(listOf("410080000000", "410040000000"), Bus.CAN_11, headers = false)
        assertEquals(2, responses.size)
    }

    @Test
    fun cloneThatIgnoresAth1IsStillParsed() {
        assertEquals(listOf(0x41, 0x0D, 0x39), can("410D39").single().data)
    }

    @Test
    fun adapterMessagesGiveNoResponses() {
        assertTrue(can("NO DATA").isEmpty())
        assertTrue(can("CAN ERROR").isEmpty())
    }

    @Test
    fun busFromProtocolNumber() {
        assertEquals(Bus.CAN_11, Bus.fromProtocolNumber('6'))
        assertEquals(Bus.CAN_29, Bus.fromProtocolNumber('7'))
        assertEquals(Bus.LEGACY, Bus.fromProtocolNumber('3'))
        assertEquals(Bus.CAN_11, Bus.guess("7E803410D39"))
        assertEquals(Bus.CAN_29, Bus.guess("18DAF11003410D39"))
        assertEquals(Bus.LEGACY, Bus.guess("486B10410D39F2"))
    }
}
