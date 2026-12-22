package io.github.al0new0lf.carscanner.ui.chart

import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/** One live-data point. [timeMs] is a monotonic clock (elapsedRealtime). */
data class Sample(val timeMs: Long, val value: Float)

data class AxisTicks(val values: List<Double>, val step: Double) {
    val min: Double get() = values.first()
    val max: Double get() = values.last()
}

object ChartMath {

    /** Clean y-axis ticks (steps of 1, 2 or 5 × 10ⁿ, plus 25/250…) covering [min]..[max]. */
    fun niceTicks(min: Double, max: Double, targetCount: Int = 4): AxisTicks {
        var lo = min
        var hi = max
        if (hi - lo < 1e-9) { // flat line: give it some room
            lo -= 1
            hi += 1
        }
        val step = niceStep((hi - lo) / targetCount)
        val first = floor(lo / step + 1e-9) * step
        val last = ceil(hi / step - 1e-9) * step
        val count = ((last - first) / step).roundToInt()
        return AxisTicks((0..count).map { first + it * step }, step)
    }

    fun niceStep(raw: Double): Double {
        val exponent = floor(log10(raw))
        val magnitude = 10.0.pow(exponent)
        val fraction = raw / magnitude
        val nice = when {
            fraction <= 1.0 -> 1.0
            fraction <= 2.0 -> 2.0
            // 25, 250… read well; 0.25 or 2.5 would add an extra decimal to every tick.
            fraction <= 2.5 && magnitude >= 10 -> 2.5
            fraction <= 5.0 -> 5.0
            else -> 10.0
        }
        return nice * magnitude
    }

    /** Number of decimals needed to print every multiple of [step] exactly (2.5 -> 1, 0.25 -> 2, 50 -> 0). */
    fun decimalsFor(step: Double): Int {
        for (decimals in 0..4) {
            val scaled = step * 10.0.pow(decimals)
            if (abs(scaled - scaled.roundToInt()) < 1e-6) return decimals
        }
        return 4
    }

    // Locale.ROOT: chart numbers keep 0-9 digits and a "." decimal separator in every language.
    fun format(value: Double, decimals: Int): String = String.format(Locale.ROOT, "%.${decimals}f", value)

    /** Display precision for stat values: whole numbers for big values, one decimal otherwise. */
    fun formatStat(value: Float): String =
        String.format(Locale.ROOT, if (abs(value) >= 100) "%.0f" else "%.1f", value)
}
