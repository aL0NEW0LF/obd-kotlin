package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.obd.DtcStatus
import io.github.al0new0lf.obd.ModuleAddress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModulesTest {

    @Test
    fun parsesTheUsualWaysOfWritingAnAddressPair() {
        val abs = ModuleAddress(0x760, 0x768)
        for (text in listOf("760/768", "760 768", " 760 / 768 ", "0x760, 0x768", "760-768", "760,768")) {
            assertEquals(text, abs, parseModuleAddress(text))
        }
        assertEquals(ModuleAddress(0x714, 0x77E), parseModuleAddress("714/77e"))
    }

    @Test
    fun rejectsWhatIsNotAModuleAddressPair() {
        for (text in listOf("", "760", "760/", "7600/768", "76/768", "760/768/770", "GGG/768", "800/808", "7DF/7E8", "760/760")) {
            assertNull(text, parseModuleAddress(text))
        }
    }

    @Test
    fun formatsForDisplayAndStorageAndReadsItBack() {
        val cluster = ModuleAddress(0x714, 0x77E)
        assertEquals("714/77E", formatModuleAddress(cluster))
        assertEquals(cluster, parseModuleAddress(formatModuleAddress(cluster)))
        assertEquals("07A/082", formatModuleAddress(ModuleAddress(0x07A, 0x082)))
    }

    @Test
    fun labelsTheStatusOfAModuleCode() {
        assertEquals(listOf(R.string.dtc_status_failing_now, R.string.dtc_status_stored, R.string.dtc_status_warning_light), dtcStatusLabels(DtcStatus(0x89)))
        assertEquals(listOf(R.string.dtc_status_not_failing_now, R.string.dtc_status_stored), dtcStatusLabels(DtcStatus(0x28)))
        assertEquals(listOf(R.string.dtc_status_pending), dtcStatusLabels(DtcStatus(0x24)))
        assertEquals(listOf(R.string.dtc_status_failing_now, R.string.dtc_status_pending), dtcStatusLabels(DtcStatus(0x05)))
        assertEquals(emptyList<Int>(), dtcStatusLabels(DtcStatus(0x00)))
    }
}
