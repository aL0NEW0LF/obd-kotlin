package io.github.al0new0lf.obd.signalsets

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SignalDecodingTest {

    private fun scaled(
        len: Int,
        bix: Int = 0,
        lsbFirst: Boolean = false,
        signed: Boolean = false,
        min: Double = 0.0,
        max: Double = 1e9,
        add: Double = 0.0,
        mul: Double = 1.0,
        div: Double = 1.0,
        unit: String = "scalar",
        nullMin: Double? = null,
        nullMax: Double? = null,
    ) = Signal(
        id = "S",
        name = "S",
        description = null,
        path = null,
        hidden = false,
        suggestedMetric = null,
        format = SignalFormat.Scaled(bix, len, lsbFirst, signed, min, max, add, mul, div, unit, nullMin, nullMax),
    )

    @Test
    fun bitsAreCountedFromTheMostSignificantBitOfTheFirstByte() {
        val data = listOf(0b1010_0000, 0xFF)
        assertEquals(0b101L, extractBits(data, offset = 0, length = 3, lsbFirst = false))
        // Across the byte boundary: bits 2-8 are 1 0 0 0 0 0 | 1.
        assertEquals(0b100_0001L, extractBits(data, offset = 2, length = 7, lsbFirst = false))
        assertEquals(0xA0FFL, extractBits(data, offset = 0, length = 16, lsbFirst = false))
        assertEquals(0xFFA0L, extractBits(data, offset = 0, length = 16, lsbFirst = true))
        // Least significant byte first only reorders values longer than a byte.
        assertEquals(0xA0L, extractBits(data, offset = 0, length = 8, lsbFirst = true))
    }

    @Test
    fun scalingSignAndLimits() {
        assertEquals(26.5, scaled(len = 8, div = 2.0, add = -50.0, min = -50.0, max = 77.5).decode(listOf(0x99)).value)
        assertEquals(-2.0, scaled(len = 8, signed = true, min = -128.0, max = 127.0).decode(listOf(0xFE)).value)
        // min defaults to 0, so a negative result is kept at 0 when the file gives no min.
        assertEquals(0.0, scaled(len = 8, add = -40.0, max = 215.0).decode(listOf(0x10)).value)
        assertEquals(100.0, scaled(len = 16, mul = 0.09766, max = 100.0).decode(listOf(0x04, 0x02)).value)
    }

    @Test
    fun valuesOnANullBoundAreNotAvailable() {
        val oil = scaled(len = 8, add = -58.0, min = -58.0, max = 197.0, unit = "celsius", nullMin = -58.0, nullMax = 160.0)
        assertNull(oil.decode(listOf(0x00)).text)
        assertNull(oil.decode(listOf(218)).value)
        assertEquals("92", oil.decode(listOf(150)).text)
        assertEquals("°C", oil.unitSymbol)
    }

    @Test
    fun textHasEnoughDecimalsForOneStepAndAlwaysADot() {
        assertEquals("26.5", scaled(len = 8, div = 2.0, add = -50.0, min = -50.0).decode(listOf(0x99)).text)
        assertEquals("99.91", scaled(len = 16, mul = 0.09766).decode(listOf(0x03, 0xFF)).text)
        assertEquals("12.6", scaled(len = 8, div = 10.0, add = 10.6).decode(listOf(20)).text)
        assertEquals("15501", scaled(len = 24, unit = "kilometers").decode(listOf(0x00, 0x3C, 0x8D)).text)
        assertEquals("-0.5", formatNumber(-0.5, 1))
        assertEquals("0", formatNumber(-0.0001, 0))
    }

    @Test
    fun binaryStatesNameTheValueZeroFirst() {
        val bit = { unit: String -> scaled(len = 1, bix = 7, max = 1.0, unit = unit) }
        assertEquals("on", bit("offon").decode(listOf(0x01)).text)
        assertEquals("off", bit("offon").decode(listOf(0x00)).text)
        assertEquals("yes", bit("noyes").decode(listOf(0x01)).text)
        assertEquals("no", bit("yesno").decode(listOf(0x01)).text)
        assertEquals("", bit("offon").unitSymbol)
    }

    @Test
    fun statesTextAndHex() {
        val gear = Signal("G", "Gear", null, null, false, null, SignalFormat.Enumerated(4, 4, mapOf(1L to "PARK", 2L to "DRIVE")))
        assertEquals("DRIVE", gear.decode(listOf(0xF2)).text)
        assertEquals(2.0, gear.decode(listOf(0xF2)).value)
        assertNull(gear.decode(listOf(0x05)).text, "a state the file doesn't name")

        assertEquals("AB", scaled(len = 24, unit = "ascii").decode(listOf(0x41, 0x42, 0x20)).text)
        assertEquals("0A1B", scaled(len = 16, bix = 8, unit = "hex").decode(listOf(0xFF, 0x0A, 0x1B)).text)
    }

    @Test
    fun aReplyTooShortHasNoValue() {
        val value = scaled(len = 16, bix = 8).decode(listOf(0x01, 0x02))
        assertNull(value.value)
        assertNull(value.text)
    }

    @Test
    fun unitSymbols() {
        assertEquals("km/h", SignalUnits.symbol("kilometersPerHour"))
        assertEquals("", SignalUnits.symbol("unknown"))
        assertEquals("furlongs", SignalUnits.symbol("furlongs"))
    }
}
