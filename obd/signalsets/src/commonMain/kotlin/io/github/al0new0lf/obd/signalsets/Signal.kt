package io.github.al0new0lf.obd.signalsets

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToLong

/** One value in a command's reply. */
public data class Signal(
    /** Unique in its signal set, e.g. "IBIZA_ODO". */
    val id: String,
    /** Short English name, e.g. "Odometer". */
    val name: String,
    val description: String?,
    /** Where it belongs, e.g. "Engine" or "Trips": the first part is one of a fixed list of groups. */
    val path: String?,
    /** Not meant to be shown on its own (e.g. a raw value another one is computed from). */
    val hidden: Boolean,
    /** What it stands for when it has a standard meaning, e.g. "odometer" or "engineOilTemperature". */
    val suggestedMetric: String?,
    val format: SignalFormat,
) {
    /** The unit to show after [SignalValue.text]: "°C", "km"… Empty when the text says it all. */
    public val unitSymbol: String
        get() = when (format) {
            is SignalFormat.Enumerated -> ""
            is SignalFormat.Scaled -> SignalUnits.symbol(format.unit)
        }

    /**
     * Decodes this signal from [data], the reply's data bytes after the echoed service and
     * identifier (for `62 22 03 00 3C 8D`, that is `00 3C 8D`).
     */
    public fun decode(data: List<Int>): SignalValue {
        val bits = format.bitOffset + format.bitLength
        if (format.bitOffset < 0 || format.bitLength <= 0 || bits > data.size * 8) return SignalValue(this, null, null)
        return when (format) {
            is SignalFormat.Enumerated -> {
                val raw = extractBits(data, format.bitOffset, format.bitLength, lsbFirst = false)
                // A value the map doesn't name has no meaning to show: no text.
                SignalValue(this, raw.toDouble(), format.values[raw])
            }
            is SignalFormat.Scaled -> decodeScaled(format, data)
        }
    }

    private fun decodeScaled(format: SignalFormat.Scaled, data: List<Int>): SignalValue {
        when (format.unit) {
            "ascii" -> {
                val text = bytesOf(data, format).map { it.toChar() }.joinToString("").trim { it <= ' ' }
                return SignalValue(this, null, text)
            }
            "hex" -> {
                val text = bytesOf(data, format).joinToString("") { it.toString(16).uppercase().padStart(2, '0') }
                return SignalValue(this, null, text)
            }
        }
        if (format.bitLength > 63) return SignalValue(this, null, null)
        var raw = extractBits(data, format.bitOffset, format.bitLength, format.lsbFirst)
        if (format.signed && raw and (1L shl (format.bitLength - 1)) != 0L) raw -= 1L shl format.bitLength
        var value = raw * format.mul / format.div + format.add
        if (format.max > format.min) value = value.coerceIn(format.min, format.max)
        // A value on a null bound means "not available", e.g. a sensor that isn't fitted.
        if (format.nullMin != null && value <= format.nullMin + EPSILON) return SignalValue(this, null, null)
        if (format.nullMax != null && value >= format.nullMax - EPSILON) return SignalValue(this, null, null)

        val text = BINARY_STATES[format.unit]?.let { if (value != 0.0) it.second else it.first }
            ?: formatNumber(value, decimalsFor(format))
        return SignalValue(this, value, text)
    }

    private fun bytesOf(data: List<Int>, format: SignalFormat): List<Int> =
        data.subList(format.bitOffset / 8, (format.bitOffset + format.bitLength + 7) / 8)

    private companion object {
        const val EPSILON = 2.220446049250313E-16

        /** Units whose two words name the value 0, then any other value. */
        val BINARY_STATES = mapOf(
            "offon" to ("off" to "on"),
            "onoff" to ("on" to "off"),
            "noyes" to ("no" to "yes"),
            "yesno" to ("yes" to "no"),
        )
    }
}

/** How a signal is stored in the reply. Bits are counted from the most significant bit of the first data byte. */
public sealed interface SignalFormat {
    public val bitOffset: Int
    public val bitLength: Int

    /** A number: `raw * mul / div + add`, kept within [min]..[max] when max > min. */
    public data class Scaled(
        override val bitOffset: Int,
        override val bitLength: Int,
        /** The bytes holding a value longer than 8 bits are least significant first. */
        val lsbFirst: Boolean,
        /** Two's complement. */
        val signed: Boolean,
        val min: Double,
        val max: Double,
        val add: Double,
        val mul: Double,
        val div: Double,
        /** An OBDb unit name: "celsius", "kilometers", "offon", "ascii"… */
        val unit: String,
        /** At or below it, the value isn't available. */
        val nullMin: Double?,
        /** At or above it, the value isn't available. */
        val nullMax: Double?,
    ) : SignalFormat

    /** A state: each raw value has a name. */
    public data class Enumerated(
        override val bitOffset: Int,
        override val bitLength: Int,
        val values: Map<Long, String>,
    ) : SignalFormat
}

/** A decoded signal. */
public data class SignalValue(
    val signal: Signal,
    /** The number (the raw value for a state); null when there is none, or for text values. */
    val value: Double?,
    /**
     * Ready to show with [Signal.unitSymbol], with a '.' decimal separator whatever the locale:
     * "15501", "26.5", "on", "PARK". Null when the car reported no value (too short a reply, a
     * value marked unavailable, or a state the file doesn't name).
     */
    val text: String?,
)

/**
 * Reads [length] bits from [offset], most significant bit first. With [lsbFirst] and more than 8
 * bits, the bytes holding them are read in reverse order first.
 */
internal fun extractBits(data: List<Int>, offset: Int, length: Int, lsbFirst: Boolean): Long {
    val bytes = if (lsbFirst && length > 8) {
        val first = offset / 8
        val last = minOf(first + (length + 7) / 8, data.size)
        data.subList(0, first) + data.subList(first, last).reversed() + data.subList(last, data.size)
    } else {
        data
    }
    var result = 0L
    for (bit in offset until offset + length) {
        val set = (bytes[bit / 8] shr (7 - bit % 8)) and 1
        result = (result shl 1) or set.toLong()
    }
    return result
}

/** Enough decimals to show one step of the scaling: 0.5 -> 1, 0.0977 -> 2, at most 3. */
internal fun decimalsFor(format: SignalFormat.Scaled): Int {
    val step = abs(format.mul / format.div)
    val stepDecimals = if (step >= 1) 0 else ceil(-log10(step) - 1e-9).toInt()
    val offsetDecimals = (0..3).firstOrNull { abs(format.add * 10.0.pow(it) - (format.add * 10.0.pow(it)).roundToLong()) < 1e-6 } ?: 3
    return maxOf(stepDecimals, offsetDecimals).coerceIn(0, 3)
}

/** Locale-independent: always '.' as the decimal separator. */
internal fun formatNumber(value: Double, decimals: Int): String {
    val factor = 10.0.pow(decimals).roundToLong()
    val scaled = (abs(value) * factor).roundToLong()
    val sign = if (value < 0 && scaled != 0L) "-" else ""
    val whole = scaled / factor
    if (decimals == 0) return "$sign$whole"
    return "$sign$whole." + (scaled % factor).toString().padStart(decimals, '0')
}
