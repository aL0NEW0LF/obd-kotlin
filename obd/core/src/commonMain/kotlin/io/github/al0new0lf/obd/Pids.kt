package io.github.al0new0lf.obd

/** A decoded PID value. */
public data class PidValue(
    val pid: Int,
    /** Short English name, e.g. "Coolant temp". */
    val name: String,
    /** Numeric value in [unit]; null for values that are a state, such as the fuel system status. */
    val value: Double?,
    /** Ready to display, with a '.' decimal separator whatever the locale: "68.6", "2140". */
    val text: String,
    /** "°C", "km/h", "%"… Empty for values without a unit. */
    val unit: String,
)

/**
 * Standard mode 01 / mode 02 PIDs and how to decode them (SAE J1979 / ISO 15031-5 formulas).
 * Live data (mode 01) and freeze frames (mode 02) use the same encoding.
 */
public object Pids {

    /** How to decode one PID. */
    public class Spec internal constructor(
        public val pid: Int,
        public val name: String,
        public val unit: String,
        /** Number of data bytes in the reply. */
        public val byteCount: Int,
        private val decimals: Int,
        private val numeric: ((List<Int>) -> Double)?,
        private val state: ((List<Int>) -> String)? = null,
    ) {
        /** Decodes the data bytes (after the service and PID bytes); null if there are too few. */
        public fun decode(data: List<Int>): PidValue? {
            if (data.size < byteCount) return null
            val bytes = data.take(byteCount)
            if (state != null) return PidValue(pid, name, null, state(bytes), unit)
            val value = numeric!!(bytes)
            return PidValue(pid, name, value, value.toFixed(decimals), unit)
        }
    }

    private fun a(b: List<Int>) = b[0].toDouble()
    private fun ab(b: List<Int>) = (b[0] * 256 + b[1]).toDouble()
    private fun percent(b: List<Int>) = a(b) * 100 / 255
    private fun fuelTrim(b: List<Int>) = (a(b) - 128) * 100 / 128
    private fun temperature(b: List<Int>) = a(b) - 40

    private fun spec(pid: Int, name: String, unit: String, bytes: Int, decimals: Int, formula: (List<Int>) -> Double) =
        Spec(pid, name, unit, bytes, decimals, formula)

    /** Every PID this library can decode, in PID order. */
    public val all: List<Spec> = listOf(
        Spec(0x03, "Fuel system", "", 2, 0, null) { fuelSystemStatus(it[0]) },
        spec(0x04, "Engine load", "%", 1, 1, ::percent),
        spec(0x05, "Coolant temp", "°C", 1, 0, ::temperature),
        spec(0x06, "Short fuel trim B1", "%", 1, 1, ::fuelTrim),
        spec(0x07, "Long fuel trim B1", "%", 1, 1, ::fuelTrim),
        spec(0x08, "Short fuel trim B2", "%", 1, 1, ::fuelTrim),
        spec(0x09, "Long fuel trim B2", "%", 1, 1, ::fuelTrim),
        spec(0x0A, "Fuel pressure", "kPa", 1, 0) { a(it) * 3 },
        spec(0x0B, "Intake pressure", "kPa", 1, 0, ::a),
        spec(0x0C, "Engine speed", "rpm", 2, 0) { ab(it) / 4 },
        spec(0x0D, "Vehicle speed", "km/h", 1, 0, ::a),
        spec(0x0E, "Timing advance", "°", 1, 1) { a(it) / 2 - 64 },
        spec(0x0F, "Intake air temp", "°C", 1, 0, ::temperature),
        spec(0x10, "Air flow (MAF)", "g/s", 2, 2) { ab(it) / 100 },
        spec(0x11, "Throttle", "%", 1, 1, ::percent),
        spec(0x1F, "Time since start", "s", 2, 0, ::ab),
        spec(0x21, "Distance with MIL on", "km", 2, 0, ::ab),
        spec(0x22, "Fuel rail pressure (relative)", "kPa", 2, 0) { ab(it) * 0.079 },
        spec(0x23, "Fuel rail pressure", "kPa", 2, 0) { ab(it) * 10 },
        spec(0x2C, "Commanded EGR", "%", 1, 1, ::percent),
        spec(0x2F, "Fuel level", "%", 1, 1, ::percent),
        spec(0x30, "Warm-ups since codes cleared", "", 1, 0, ::a),
        spec(0x31, "Distance since codes cleared", "km", 2, 0, ::ab),
        spec(0x33, "Barometric pressure", "kPa", 1, 0, ::a),
        spec(0x3C, "Catalyst temp B1S1", "°C", 2, 1) { ab(it) / 10 - 40 },
        spec(0x42, "ECU voltage", "V", 2, 2) { ab(it) / 1000 },
        spec(0x43, "Absolute load", "%", 2, 1) { ab(it) * 100 / 255 },
        spec(0x44, "Commanded lambda", "", 2, 3) { ab(it) * 2 / 65536 },
        spec(0x45, "Relative throttle", "%", 1, 1, ::percent),
        spec(0x46, "Ambient temp", "°C", 1, 0, ::temperature),
        spec(0x47, "Throttle position B", "%", 1, 1, ::percent),
        spec(0x49, "Accelerator pedal D", "%", 1, 1, ::percent),
        spec(0x4A, "Accelerator pedal E", "%", 1, 1, ::percent),
        spec(0x4C, "Commanded throttle", "%", 1, 1, ::percent),
        spec(0x4D, "Time with MIL on", "min", 2, 0, ::ab),
        spec(0x4E, "Time since codes cleared", "min", 2, 0, ::ab),
        spec(0x52, "Ethanol", "%", 1, 1, ::percent),
        spec(0x5A, "Relative accelerator pedal", "%", 1, 1, ::percent),
        spec(0x5C, "Oil temp", "°C", 1, 0, ::temperature),
        spec(0x5E, "Fuel rate", "L/h", 2, 2) { ab(it) / 20 },
    )

    private val byPid: Map<Int, Spec> = all.associateBy { it.pid }

    /** The decoder for [pid], or null if this library doesn't know it. */
    public operator fun get(pid: Int): Spec? = byPid[pid]

    /** Decodes [data] (the bytes after the service and PID bytes) of [pid]; null if unknown or too short. */
    public fun decode(pid: Int, data: List<Int>): PidValue? = byPid[pid]?.decode(data)

    /** PID 03, fuel system 1 status byte. */
    public fun fuelSystemStatus(a: Int): String = when (a) {
        0x00 -> "Not reported"
        0x01 -> "Open loop: engine still cold"
        0x02 -> "Closed loop (normal, using O2 sensor)"
        0x04 -> "Open loop: load or deceleration"
        0x08 -> "Open loop: system fault"
        0x10 -> "Closed loop with a fault in the feedback (O2 sensor)"
        else -> "Unknown (0x${a.toHex2()})"
    }
}

/** Decoder for the "PIDs supported" bitmasks (mode 01 / mode 02, PIDs 00, 20, 40…). */
public object SupportedPids {

    /**
     * Decodes the 4 mask bytes for the range after [base]: the most significant bit means PID
     * base+1 is supported, the least significant bit means base+32 (= the next range exists).
     */
    public fun decode(mask: List<Int>, base: Int): Set<Int> {
        if (mask.size < 4) return emptySet()
        val bits = mask.take(4).fold(0L) { acc, byte -> (acc shl 8) or byte.toLong() }
        return (0 until 32).filter { bits and (1L shl (31 - it)) != 0L }.map { base + it + 1 }.toSet()
    }
}
