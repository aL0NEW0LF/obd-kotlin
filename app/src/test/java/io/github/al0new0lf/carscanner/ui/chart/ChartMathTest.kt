package io.github.al0new0lf.carscanner.ui.chart

import org.junit.Assert.assertEquals
import org.junit.Test

class ChartMathTest {

    private fun ticks(min: Double, max: Double) = ChartMath.niceTicks(min, max).values

    @Test
    fun percentRange() {
        assertEquals(listOf(0.0, 25.0, 50.0, 75.0, 100.0), ticks(0.0, 100.0))
    }

    @Test
    fun rpmRange() {
        assertEquals(listOf(0.0, 1000.0, 2000.0, 3000.0, 4000.0), ticks(752.0, 3480.0))
    }

    @Test
    fun narrowVoltageRange() {
        val t = ChartMath.niceTicks(14.1, 14.2)
        assertEquals(14.1, t.min, 1e-9)
        assertEquals(14.2, t.max, 1e-9)
        assertEquals(2, ChartMath.decimalsFor(t.step))
    }

    @Test
    fun flatLineGetsRoom() {
        val t = ticks(90.0, 90.0)
        assertEquals(89.0, t.first(), 1e-9)
        assertEquals(91.0, t.last(), 1e-9)
    }

    @Test
    fun negativeValuesLikeFuelTrim() {
        val t = ticks(-4.0, 4.0)
        assertEquals(-4.0, t.first(), 1e-9)
        assertEquals(4.0, t.last(), 1e-9)
    }

    @Test
    fun decimals() {
        assertEquals(0, ChartMath.decimalsFor(1000.0))
        assertEquals(0, ChartMath.decimalsFor(25.0))
        assertEquals(1, ChartMath.decimalsFor(2.5))
        assertEquals(1, ChartMath.decimalsFor(0.5))
        assertEquals(2, ChartMath.decimalsFor(0.25))
    }
}
