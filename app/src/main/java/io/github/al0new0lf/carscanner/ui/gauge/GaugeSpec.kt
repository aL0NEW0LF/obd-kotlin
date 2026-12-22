package io.github.al0new0lf.carscanner.ui.gauge

import io.github.al0new0lf.carscanner.ui.DistanceUnit
import io.github.al0new0lf.carscanner.ui.Units

/** One tick on a round gauge's scale. [label] is null for minor ticks. */
data class GaugeTick(val value: Float, val fraction: Float, val label: String?)

/**
 * Scale of a round gauge: 0..[max], a major (labelled) tick every [majorStep], a minor tick every [minorStep].
 * Labels are `value / labelDivisor`, so an RPM dial reads "0 1 2 … 7" with a "×1000" hint.
 * From [redFrom] on, the track is drawn as the red zone.
 */
data class GaugeSpec(
    val max: Float,
    val majorStep: Float,
    val minorStep: Float,
    val unit: String,
    val labelDivisor: Float = 1f,
    val scaleHint: String? = null,
    val redFrom: Float? = null,
) {
    init {
        require(max > 0f && majorStep > 0f && minorStep > 0f)
    }

    /** Position of [value] on the dial, clamped to 0..1. */
    fun fraction(value: Float): Float = (value / max).coerceIn(0f, 1f)

    fun isInRedZone(value: Float): Boolean = redFrom != null && value >= redFrom

    fun ticks(): List<GaugeTick> {
        val count = Math.round(max / minorStep)
        return (0..count).map { i ->
            val value = i * minorStep
            val major = isMultiple(value, majorStep)
            val label = if (major) formatLabel(value / labelDivisor) else null
            GaugeTick(value, fraction(value), label)
        }
    }

    private fun isMultiple(value: Float, step: Float): Boolean {
        val ratio = value / step
        return kotlin.math.abs(ratio - Math.round(ratio)) < 1e-3f
    }

    private fun formatLabel(v: Float): String =
        if (v == Math.round(v).toFloat()) Math.round(v).toString() else v.toString()

    companion object {
        /**
         * Round gauges, keyed by mode 01 PID. The 1.2 12V (CGPA) cuts fuel a little above 6000 rpm,
         * so the dial goes to 7000 with the red zone from 6000.
         */
        val BY_PID: Map<Int, GaugeSpec> = mapOf(
            0x0C to GaugeSpec(
                max = 7000f, majorStep = 1000f, minorStep = 500f, unit = "rpm",
                labelDivisor = 1000f, scaleHint = "×1000", redFrom = 6000f,
            ),
            // The 70 hp Ibiza tops out around 170 km/h.
            0x0D to GaugeSpec(max = 200f, majorStep = 40f, minorStep = 20f, unit = "km/h"),
        )

        /** The same range as the km/h dial, in round numbers. */
        private val SPEED_MPH = GaugeSpec(max = 120f, majorStep = 20f, minorStep = 10f, unit = "mph")

        /** [pid]'s gauge in the user's [units], or null if it has none; see [BY_PID]. */
        fun forPid(pid: Int, units: Units): GaugeSpec? =
            if (pid == 0x0D && units.distance == DistanceUnit.Miles) SPEED_MPH else BY_PID[pid]
    }
}
