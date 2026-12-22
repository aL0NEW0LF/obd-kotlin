package io.github.al0new0lf.carscanner.ui.gauge

import io.github.al0new0lf.carscanner.ui.DistanceUnit
import io.github.al0new0lf.carscanner.ui.Units
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GaugeSpecTest {

    private val rpm = GaugeSpec.BY_PID.getValue(0x0C)
    private val speed = GaugeSpec.BY_PID.getValue(0x0D)

    @Test
    fun rpmDialReadsInThousandsWithMinorTicksBetween() {
        val ticks = rpm.ticks()
        assertEquals(15, ticks.size) // 0, 500, 1000 … 7000
        assertEquals(listOf("0", "1", "2", "3", "4", "5", "6", "7"), ticks.mapNotNull { it.label })
        assertNull(ticks[1].label) // 500 rpm is a minor tick
        assertEquals(0f, ticks.first().fraction, 0f)
        assertEquals(1f, ticks.last().fraction, 0f)
    }

    @Test
    fun speedDialFollowsTheDistanceUnit() {
        val mph = GaugeSpec.forPid(0x0D, Units(distance = DistanceUnit.Miles))!!
        assertEquals("mph", mph.unit)
        assertEquals(listOf("0", "20", "40", "60", "80", "100", "120"), mph.ticks().mapNotNull { it.label })
        assertEquals(speed, GaugeSpec.forPid(0x0D, Units()))
        assertEquals(rpm, GaugeSpec.forPid(0x0C, Units(distance = DistanceUnit.Miles)))
        assertNull(GaugeSpec.forPid(0x05, Units()))
    }

    @Test
    fun speedDialEndsOnALabelledTick() {
        val labels = speed.ticks().mapNotNull { it.label }
        assertEquals(listOf("0", "40", "80", "120", "160", "200"), labels)
    }

    @Test
    fun fractionIsClampedToTheDial() {
        assertEquals(0.5f, rpm.fraction(3500f), 1e-6f)
        assertEquals(0f, rpm.fraction(-10f), 0f)
        assertEquals(1f, speed.fraction(260f), 0f)
    }

    @Test
    fun redZoneStartsAtSixThousand() {
        assertFalse(rpm.isInRedZone(5999f))
        assertTrue(rpm.isInRedZone(6000f))
        assertFalse(speed.isInRedZone(200f)) // no red zone on the speedo
    }
}
