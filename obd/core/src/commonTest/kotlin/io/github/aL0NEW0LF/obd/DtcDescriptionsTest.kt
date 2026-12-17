package io.github.aL0NEW0LF.obd

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DtcDescriptionsTest {

    @Test
    fun commonCodesHaveDescriptions() {
        assertEquals("Cylinder 1 misfire detected", DtcDescriptions.describe("P0301").description)
        assertEquals("System too lean (Bank 1)", DtcDescriptions.describe("P0171").description)
        assertEquals("Catalyst system efficiency below threshold (Bank 1)", DtcDescriptions.describe("P0420").description)
    }

    @Test
    fun generatedFamilies() {
        assertEquals("Cylinder 3 misfire detected", DtcDescriptions.describe("P0303").description)
        assertEquals("Injector circuit malfunction, cylinder 2", DtcDescriptions.describe("P0202").description)
        assertEquals(
            "Ignition coil A (cylinder 1) primary/secondary circuit malfunction",
            DtcDescriptions.describe("P0351").description,
        )
        assertEquals("Cylinder 1 contribution/balance fault", DtcDescriptions.describe("P0263").description)
        assertEquals("Cylinder 12 contribution/balance fault", DtcDescriptions.describe("P0296").description)
        assertEquals("O2 sensor heater circuit malfunction (Bank 1 Sensor 2)", DtcDescriptions.describe("P0141").description)
        assertEquals("O2 sensor circuit slow response (Bank 1 Sensor 1)", DtcDescriptions.describe("P0133").description)
    }

    @Test
    fun manufacturerSpecificCodesHaveNoGenericMeaning() {
        val info = DtcDescriptions.describe("P1570")
        assertTrue(info.manufacturerSpecific)
        assertNull(info.description)
        assertEquals("Powertrain · manufacturer-specific", info.system)
        assertTrue(DtcDescriptions.describe("U1100").manufacturerSpecific)
    }

    @Test
    fun unknownGenericCodeStillGetsASystem() {
        val info = DtcDescriptions.describe("p0399")
        assertEquals("P0399", info.code)
        assertNull(info.description)
        assertFalse(info.manufacturerSpecific)
        assertEquals("Ignition system or misfire", info.system)
    }

    @Test
    fun otherDomains() {
        assertEquals("Chassis (ABS, steering, suspension)", DtcDescriptions.describe("C0035").system)
        assertEquals("Network communication", DtcDescriptions.describe("U0100").system)
        assertEquals("Lost communication with ECM/PCM A", DtcDescriptions.describe("U0100").description)
    }
}
