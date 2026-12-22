package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import java.util.Locale
import kotlin.math.log10
import kotlin.math.roundToInt

enum class DistanceUnit(val distance: String, val speed: String) {
    Kilometers("km", "km/h"),
    Miles("mi", "mph"),
}

enum class TemperatureUnit(val symbol: String) {
    Celsius("°C"),
    Fahrenheit("°F"),
}

enum class PressureUnit(val symbol: String) {
    Kilopascals("kPa"),
    Bar("bar"),
    Psi("psi"),
}

/** A value ready to show: "194" and "°F". */
data class Measure(val text: String, val unit: String)

/**
 * The units values are shown in. The OBD library and the OBDb decode to metric, and values are only
 * converted on screen, so the trip CSV, the session log and the adapter report keep the car's units.
 */
data class Units(
    val distance: DistanceUnit = DistanceUnit.Kilometers,
    val temperature: TemperatureUnit = TemperatureUnit.Celsius,
    val pressure: PressureUnit = PressureUnit.Kilopascals,
) {
    /**
     * [text], a number in [unit] with a '.' decimal separator, in these units: ("90", "°C") becomes
     * ("194", "°F"). Anything else (a state, a unit that isn't converted) is returned as it is.
     *
     * The result keeps the precision of [text], adjusted for the size of the new unit: 101 kPa is
     * 14.6 psi and 1.01 bar.
     */
    fun show(text: String, unit: String): Measure {
        val from = LINEAR_UNITS[unit] ?: return Measure(text, unit)
        val to = target(from.quantity)
        if (to === from) return Measure(text, unit)
        val value = text.toDoubleOrNull() ?: return Measure(text, unit)
        val decimals = (decimalsOf(text) + log10(to.factor / from.factor).roundToInt()).coerceAtLeast(0)
        return Measure(format(convert(value, from, to), decimals), to.symbol)
    }

    fun show(reading: LiveReading): LiveReading {
        if (!reading.available) return reading
        val (text, unit) = show(reading.value, reading.unit)
        return reading.copy(value = text, unit = unit)
    }

    /** [value] in [unit] converted to these units, for charts; unchanged if [unit] isn't converted. */
    fun convert(value: Double, unit: String): Double {
        val from = LINEAR_UNITS[unit] ?: return value
        return convert(value, from, target(from.quantity))
    }

    /** The symbol [unit] is shown with in these units: "mph" for "km/h". */
    fun symbol(unit: String): String = LINEAR_UNITS[unit]?.let { target(it.quantity).symbol } ?: unit

    private fun target(quantity: Quantity): LinearUnit = LINEAR_UNITS.getValue(
        when (quantity) {
            Quantity.Distance -> distance.distance
            Quantity.Speed -> distance.speed
            Quantity.Temperature -> temperature.symbol
            Quantity.Pressure -> pressure.symbol
        },
    )
}

/** [km] as words in a sentence: "1873 km", "1164 mi", whole units. */
fun DistanceUnit.text(km: Int): UiText = when (this) {
    DistanceUnit.Kilometers -> uiText(R.string.unit_distance_km, km)
    DistanceUnit.Miles -> uiText(R.string.unit_distance_mi, (km / KM_PER_MILE).roundToInt())
}

private const val KM_PER_MILE = 1.609344

private enum class Quantity { Distance, Speed, Temperature, Pressure }

/** A value in this unit is `value * factor + offset` in the quantity's metric unit. */
private class LinearUnit(val symbol: String, val quantity: Quantity, val factor: Double, val offset: Double = 0.0)

private val LINEAR_UNITS: Map<String, LinearUnit> = listOf(
    LinearUnit("km", Quantity.Distance, 1.0),
    LinearUnit("mi", Quantity.Distance, KM_PER_MILE),
    LinearUnit("km/h", Quantity.Speed, 1.0),
    LinearUnit("mph", Quantity.Speed, KM_PER_MILE),
    LinearUnit("°C", Quantity.Temperature, 1.0),
    LinearUnit("°F", Quantity.Temperature, 5.0 / 9, -32.0 * 5 / 9),
    LinearUnit("kPa", Quantity.Pressure, 1.0),
    LinearUnit("bar", Quantity.Pressure, 100.0),
    LinearUnit("psi", Quantity.Pressure, 6.894757),
).associateBy { it.symbol }

private fun convert(value: Double, from: LinearUnit, to: LinearUnit): Double =
    (value * from.factor + from.offset - to.offset) / to.factor

private fun decimalsOf(text: String): Int = text.substringAfter('.', "").length

private fun format(value: Double, decimals: Int): String {
    val text = String.format(Locale.ROOT, "%.${decimals}f", value)
    // -0.2 °C rounds to "-0" °F otherwise.
    return if (text.trimStart('-').all { it == '0' || it == '.' }) text.trimStart('-') else text
}
