package com.example.carscanner.obd

import io.github.al0new0lf.obd.Pids
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class LivePidsTest {

    /** Every dashboard value must be decodable by the OBD library, or its tile would stay empty. */
    @Test
    fun everyDashboardPidHasADecoder() {
        DASHBOARD_PIDS.forEach { livePid ->
            assertNotNull(livePid.label, Pids[livePid.pid])
        }
    }

    @Test
    fun noDuplicates() {
        assertEquals(DASHBOARD_PIDS.size, DASHBOARD_PIDS.map { it.pid }.toSet().size)
    }

    @Test
    fun unitsComeFromTheLibrary() {
        assertEquals("rpm", DASHBOARD_PIDS.first { it.pid == 0x0C }.unit)
        assertEquals("°C", DASHBOARD_PIDS.first { it.pid == 0x05 }.unit)
    }
}
