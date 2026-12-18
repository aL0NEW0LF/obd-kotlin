package io.github.al0new0lf.obd

public enum class MonitorStatus { Complete, Incomplete, NotSupported }

public data class Monitor(val name: String, val status: MonitorStatus, val continuous: Boolean)

/**
 * Readiness monitors: the ECU's emissions self-tests (mode 01 PID 01, plus PIDs 30/31 for context).
 *
 * Clearing codes or disconnecting the battery resets them to "incomplete". They complete again
 * after the right driving conditions have been met. Many inspections (e.g. the French contrôle
 * technique) check them.
 */
public data class Readiness(
    val milOn: Boolean,
    val storedCodeCount: Int,
    val compressionIgnition: Boolean,
    val monitors: List<Monitor>,
    /** PID 30, null if not supported. */
    val warmUpsSinceClear: Int? = null,
    /** PID 31, null if not supported. */
    val kmSinceClear: Int? = null,
) {
    public val supported: List<Monitor> get() = monitors.filter { it.status != MonitorStatus.NotSupported }
    public val incomplete: List<Monitor> get() = monitors.filter { it.status == MonitorStatus.Incomplete }
    public val allComplete: Boolean get() = incomplete.isEmpty()

    public companion object {
        private val CONTINUOUS = listOf("Misfire", "Fuel system", "Components")

        private val SPARK = listOf(
            "Catalyst", "Heated catalyst", "Evaporative system (EVAP)", "Secondary air system",
            "A/C refrigerant", "Oxygen sensor", "Oxygen sensor heater", "EGR / VVT system",
        )
        private val COMPRESSION = listOf(
            "NMHC catalyst", "NOx / SCR aftertreatment", null, "Boost pressure",
            null, "Exhaust gas sensor", "Particulate filter (DPF)", "EGR / VVT system",
        )

        /** Parses the 4 data bytes A B C D of mode 01 PID 01. */
        public fun parse(bytes: List<Int>, warmUps: Int? = null, kmSinceClear: Int? = null): Readiness {
            require(bytes.size >= 4) { "PID 01 needs 4 bytes" }
            val a = bytes[0]
            val b = bytes[1]
            val c = bytes[2]
            val d = bytes[3]
            val compression = b and 0x08 != 0

            val monitors = buildList {
                // Byte B: bits 0-2 = supported, bits 4-6 = incomplete.
                CONTINUOUS.forEachIndexed { bit, name ->
                    add(Monitor(name, status(b, bit, b, bit + 4), continuous = true))
                }
                // Bytes C (supported) and D (incomplete); their meaning depends on the engine type.
                (if (compression) COMPRESSION else SPARK).forEachIndexed { bit, name ->
                    if (name != null) add(Monitor(name, status(c, bit, d, bit), continuous = false))
                }
            }
            return Readiness(
                milOn = a and 0x80 != 0,
                storedCodeCount = a and 0x7F,
                compressionIgnition = compression,
                monitors = monitors,
                warmUpsSinceClear = warmUps,
                kmSinceClear = kmSinceClear,
            )
        }

        private fun status(supportedByte: Int, supportedBit: Int, incompleteByte: Int, incompleteBit: Int) = when {
            supportedByte and (1 shl supportedBit) == 0 -> MonitorStatus.NotSupported
            incompleteByte and (1 shl incompleteBit) != 0 -> MonitorStatus.Incomplete
            else -> MonitorStatus.Complete
        }
    }
}

/**
 * Mode 02 freeze frame: engine values the ECU saved when [dtc] was set.
 * [dtc] is null when the ECU answered but has no freeze frame stored.
 */
public data class FreezeFrame(val dtc: String?, val values: List<PidValue>)

/** Fault codes read from every ECU that answered. */
public data class TroubleCodes(
    /** Mode 03: confirmed codes, the ones that light the check-engine lamp. */
    val stored: List<String>,
    /** Mode 07: detected once, not confirmed yet. */
    val pending: List<String>,
    /** Mode 0A: can't be cleared with a scan tool. Null when the ECU doesn't support mode 0A. */
    val permanent: List<String>?,
)

/** Two DTC bytes -> "P0301"; null for 00 00 (no code). */
public fun decodeDtc(high: Int, low: Int): String? {
    if (high == 0 && low == 0) return null
    val letter = "PCBU"[(high shr 6) and 0x03]
    val firstDigit = (high shr 4) and 0x03
    val rest = ((high and 0x0F) shl 8) or (low and 0xFF)
    return "$letter$firstDigit" + rest.toString(16).uppercase().padStart(3, '0')
}

/** "P0301" -> [0x03, 0x01]. The inverse of [decodeDtc]. */
public fun encodeDtc(code: String): List<Int> {
    val letter = "PCBU".indexOf(code.firstOrNull()?.uppercaseChar() ?: ' ')
    // Checked by hand: digitToInt and toInt(16) would also take a sign or a non-ASCII digit.
    require(letter >= 0 && code.length == 5 && code[1] in '0'..'3' && code.drop(2).all { it.isHexDigit() }) {
        "Invalid DTC $code"
    }
    val firstDigit = code[1] - '0'
    val rest = code.substring(2).toInt(16)
    return listOf((letter shl 6) or (firstDigit shl 4) or (rest shr 8), rest and 0xFF)
}
