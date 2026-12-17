package io.github.al0new0lf.obd

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** "0C", "7F": two upper-case hex digits. */
internal fun Int.toHex2(): String = toString(16).uppercase().padStart(2, '0')

internal fun Char.isHexDigit(): Boolean = this in '0'..'9' || this in 'A'..'F' || this in 'a'..'f'

internal fun String.isHex(): Boolean = isNotEmpty() && all { it.isHexDigit() }

/** "410D39" -> [0x41, 0x0D, 0x39]; null if not an even number of hex digits. */
internal fun hexBytes(hex: String): List<Int>? {
    if (hex.length % 2 != 0 || !hex.all { it.isHexDigit() }) return null
    return List(hex.length / 2) { i -> hex.substring(i * 2, i * 2 + 2).toInt(16) }
}

/**
 * Fixed-point formatting with a '.' separator, whatever the device locale:
 * 68.627.toFixed(1) == "68.6", (-0.04).toFixed(1) == "0.0".
 */
internal fun Double.toFixed(decimals: Int): String {
    val factor = 10.0.pow(decimals).roundToLong()
    val scaled = (abs(this) * factor).roundToLong()
    val sign = if (this < 0 && scaled != 0L) "-" else ""
    if (decimals == 0) return sign + scaled
    val fraction = (scaled % factor).toString().padStart(decimals, '0')
    return "$sign${scaled / factor}.$fraction"
}
