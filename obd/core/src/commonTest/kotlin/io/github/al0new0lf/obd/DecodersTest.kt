package io.github.al0new0lf.obd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DecodersTest {

    @Test
    fun sparkIgnitionMonitorsAreDecoded() {
        // MIL on + 2 codes; misfire/fuel/components supported, fuel system incomplete;
        // catalyst, EVAP, O2 sensor, O2 heater supported; EVAP and O2 sensor incomplete.
        val r = Readiness.parse(listOf(0x82, 0x27, 0x65, 0x24))

        assertTrue(r.milOn)
        assertEquals(2, r.storedCodeCount)
        assertFalse(r.compressionIgnition)
        assertEquals(7, r.supported.size)
        assertEquals(
            listOf("Fuel system", "Evaporative system (EVAP)", "Oxygen sensor"),
            r.incomplete.map { it.name },
        )
        val notFitted = r.monitors.filter { it.status == MonitorStatus.NotSupported }.map { it.name }
        assertTrue("Secondary air system" in notFitted)
        assertTrue("EGR / VVT system" in notFitted)
    }

    @Test
    fun allCompleteWithMilOff() {
        val r = Readiness.parse(listOf(0x00, 0x07, 0x65, 0x00))
        assertFalse(r.milOn)
        assertTrue(r.allComplete)
    }

    @Test
    fun dieselUsesTheCompressionIgnitionTable() {
        // Bit 3 of B = compression ignition; C bit 6 = particulate filter supported, D bit 6 = incomplete.
        val r = Readiness.parse(listOf(0x00, 0x0F, 0x40, 0x40))
        assertTrue(r.compressionIgnition)
        assertEquals(listOf("Particulate filter (DPF)"), r.incomplete.map { it.name })
    }

    @Test
    fun dtcBytesAreDecodedAndEncoded() {
        assertEquals("P0301", decodeDtc(0x03, 0x01))
        assertEquals("U0100", decodeDtc(0xC1, 0x00))
        assertEquals("P2A00", decodeDtc(0x2A, 0x00))
        assertEquals("C0035", decodeDtc(0x40, 0x35))
        assertNull(decodeDtc(0x00, 0x00))
        assertEquals(listOf(0x03, 0x01), encodeDtc("P0301"))
        assertEquals(listOf(0xD1, 0x00), encodeDtc("U1100"))
        listOf("P0171", "B1234", "C0035", "U0100", "P2A00").forEach { assertEquals(it, decodeDtc(encodeDtc(it)[0], encodeDtc(it)[1])) }
    }

    @Test
    fun encodeDtcRejectsSignsAndNonAsciiDigits() {
        // Found by ParserFuzzTest: "P0-12" used to encode to [-1, 0xEE], "P0+12" to P0012's bytes.
        for (code in listOf("P0-12", "P0+12", "P\u0663012", "P4012", "P0 12", "P012", "P03011")) {
            assertFailsWith<IllegalArgumentException>(code) { encodeDtc(code) }
        }
        assertEquals(listOf(0x2A, 0xBC), encodeDtc("p2abc"))
    }

    @Test
    fun pidValuesAreDecoded() {
        val rpm = Pids.decode(0x0C, listOf(0x21, 0x70))!!
        assertEquals("2140", rpm.text)
        assertEquals(2140.0, rpm.value)
        assertEquals("rpm", rpm.unit)
        assertEquals("88", Pids.decode(0x05, listOf(128))!!.text)
        assertEquals("8.6", Pids.decode(0x07, listOf(0x8B))!!.text) // 139 -> +8.6 %
        assertEquals("-100.0", Pids.decode(0x06, listOf(0x00))!!.text)
        assertEquals("0.0", Pids.decode(0x06, listOf(0x80))!!.text)
        assertEquals("3661", Pids.decode(0x1F, listOf(0x0E, 0x4D))!!.text)
        assertEquals("14.15", Pids.decode(0x42, listOf(0x37, 0x46))!!.text)
        assertTrue(Pids.decode(0x03, listOf(0x02, 0x00))!!.text.startsWith("Closed loop"))
        assertNull(Pids.decode(0x03, listOf(0x02, 0x00))!!.value)
        assertNull(Pids.decode(0x0C, listOf(0x21)), "too few bytes")
        assertNull(Pids.decode(0x99, listOf(1)), "unknown PID")
    }

    @Test
    fun everyPidHasAUniqueNumber() {
        assertEquals(Pids.all.size, Pids.all.map { it.pid }.toSet().size)
    }

    @Test
    fun supportedPidMasks() {
        // BE 3F A8 13 -> 01,03,04,05,06,07, 0B..10, 11,13,15, 1C,1F,20
        val expected = setOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07,
            0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x10,
            0x11, 0x13, 0x15,
            0x1C, 0x1F, 0x20,
        )
        assertEquals(expected, SupportedPids.decode(listOf(0xBE, 0x3F, 0xA8, 0x13), base = 0x00))
        assertEquals(setOf(0x21, 0x40), SupportedPids.decode(listOf(0x80, 0x00, 0x00, 0x01), base = 0x20))
        assertTrue(SupportedPids.decode(listOf(0x80), base = 0x00).isEmpty())
    }

    @Test
    fun fixedPointFormattingIgnoresLocale() {
        assertEquals("68.6", 68.627.toFixed(1))
        assertEquals("0.0", (-0.04).toFixed(1))
        assertEquals("-3.9", (-3.906).toFixed(1))
        assertEquals("2140", 2140.25.toFixed(0))
        assertEquals("0.05", 0.05.toFixed(2))
    }
}
