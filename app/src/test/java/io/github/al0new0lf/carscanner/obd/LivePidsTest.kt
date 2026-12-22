package io.github.al0new0lf.carscanner.obd

import io.github.al0new0lf.obd.AdapterInfo
import io.github.al0new0lf.obd.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class LivePidsTest {

    private fun adapterInfo(supportedPids: Set<Int>, batteryVoltage: Double?) = AdapterInfo(
        adapterVersion = "ELM327 v2.1",
        protocol = "ISO 15765-4 (CAN 11/500)",
        batteryVoltage = batteryVoltage,
        vin = null,
        supportedPids = supportedPids,
        ecus = listOf("7E8"),
    )

    /** Every ECU value must be decodable by the OBD library, or its tile would stay empty. */
    @Test
    fun everyDashboardPidHasADecoder() {
        DASHBOARD_PIDS.filterNot { it.fromAdapter }.forEach { livePid ->
            assertNotNull(livePid.name, Pids[livePid.pid])
        }
    }

    @Test
    fun batteryKeyIsNotAPid() {
        assertNull(Pids[BATTERY_VOLTAGE])
        assertTrue(BATTERY_VOLTAGE !in 0x00..0xFF)
        assertEquals(listOf(BATTERY_VOLTAGE), DASHBOARD_PIDS.filter { it.fromAdapter }.map { it.pid })
    }

    @Test
    fun noDuplicates() {
        assertEquals(DASHBOARD_PIDS.size, DASHBOARD_PIDS.map { it.pid }.toSet().size)
    }

    @Test
    fun unitsComeFromTheLibrary() {
        assertEquals("rpm", DASHBOARD_PIDS.first { it.pid == 0x0C }.unit)
        assertEquals("°C", DASHBOARD_PIDS.first { it.pid == 0x05 }.unit)
        assertEquals("V", DASHBOARD_PIDS.first { it.pid == BATTERY_VOLTAGE }.unit)
    }

    @Test
    fun batteryIsAvailableWhenTheAdapterReportedIt() {
        val pids = availableDashboardPids(adapterInfo(setOf(0x0C, 0x05), batteryVoltage = 12.6)).map { it.pid }
        assertEquals(listOf(0x0C, 0x05, BATTERY_VOLTAGE), pids)
    }

    @Test
    fun batteryIsLeftOutWhenTheAdapterDidNot() {
        val pids = availableDashboardPids(adapterInfo(setOf(0x0C, 0x42), batteryVoltage = null)).map { it.pid }
        assertEquals(listOf(0x0C, 0x42), pids)
        assertFalse(BATTERY_VOLTAGE in pids)
    }

    @Test
    fun batteryValueUsesADotWhateverTheLocale() {
        val previous = Locale.getDefault()
        Locale.setDefault(Locale.FRANCE)
        try {
            val value = batteryVoltageValue(13.85)
            assertEquals("13.9", value.text)
            assertEquals(13.85, value.value!!, 0.0)
            assertEquals("V", value.unit)
            assertEquals(BATTERY_VOLTAGE, value.pid)
        } finally {
            Locale.setDefault(previous)
        }
    }
}
