package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.encodeDtc
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Simulated engine ECU of a petrol 1.2 3-cylinder (roughly a 2012 SEAT Ibiza 6J), answering standard
 * OBD-II requests (SAE J1979 / ISO 15031-5 encodings). Works on raw bytes; the ELM327 text layer
 * is in [SimulatedElm327].
 *
 * The car warms up from cold and repeats a 70 s drive loop: idle, accelerate to 80 km/h, cruise,
 * slow down, idle. It has two stored codes (P0301, P0171), one pending (P0420) and a freeze frame.
 */
public class SimulatedEcu(
    private val startMs: Long,
    private val random: Random = Random.Default,
) {
    public sealed interface Reply {
        public data class Positive(val bytes: List<Int>) : Reply
        public data object NoData : Reply
        public data class Negative(val service: Int, val nrc: Int) : Reply
    }

    private val storedCodes = mutableListOf("P0301", "P0171")
    private val pendingCodes = mutableListOf("P0420")
    private var clearedAtMs: Long? = null

    /** Freeze frame #0 (PID -> data bytes), saved when the misfire was confirmed. Erased by mode 04. */
    private var freezeFrame: Map<Int, List<Int>>? = MISFIRE_FREEZE_FRAME

    /** Answers one request ([request] = service byte, then parameters) at time [nowMs]. */
    public fun handle(request: List<Int>, nowMs: Long): Reply {
        val service = request.firstOrNull() ?: return Reply.NoData
        return when (service) {
            0x01 -> mode01(request.drop(1), nowMs)
            0x02 -> request.getOrNull(1)?.let { mode02(it, frame = request.getOrNull(2) ?: 0) } ?: Reply.NoData
            0x03 -> dtcReply(0x43, storedCodes)
            0x07 -> dtcReply(0x47, pendingCodes(nowMs))
            0x04 -> clearCodes(nowMs)
            0x09 -> request.getOrNull(1)?.let { mode09(it) } ?: Reply.NoData
            // 06, 0A (permanent codes)… not simulated: "service not supported".
            else -> Reply.Negative(service, NRC_SERVICE_NOT_SUPPORTED)
        }
    }

    // ---- Mode 01: live data ----

    /**
     * Up to 6 PIDs per request (CAN): the reply holds each supported one, `41 0C 1A F8 0D 39`, and
     * leaves out the others; NO DATA if none is supported.
     */
    private fun mode01(pids: List<Int>, nowMs: Long): Reply {
        if (pids.isEmpty() || pids.size > 6) return Reply.NoData
        val data = pids.flatMap { pid -> (mode01Pid(pid, nowMs) as? Reply.Positive)?.bytes?.drop(1).orEmpty() }
        return if (data.isEmpty()) Reply.NoData else Reply.Positive(listOf(0x41) + data)
    }

    private fun mode01Pid(pid: Int, nowMs: Long): Reply {
        if (pid % 0x20 == 0) {
            return if (pid == 0 || SUPPORTED_PIDS.any { it > pid }) {
                Reply.Positive(listOf(0x41, pid) + supportMask(pid))
            } else {
                Reply.NoData
            }
        }
        val s = snapshot(nowMs)
        val data: List<Int> = when (pid) {
            0x01 -> monitorStatus(nowMs)
            0x03 -> listOf(0x02, 0x00) // fuel system 1: closed loop
            0x04 -> listOf(percent(s.load))
            0x05 -> listOf(temperature(s.coolant))
            0x06 -> listOf(fuelTrim(s.shortTrim))
            0x07 -> listOf(fuelTrim(s.longTrim))
            0x0B -> listOf(byte(s.manifoldKpa))
            0x0C -> word(s.rpm * 4)
            0x0D -> listOf(byte(s.speed))
            0x0E -> listOf(byte((s.timing + 64) * 2))
            0x0F -> listOf(temperature(s.intakeAir))
            0x11 -> listOf(percent(s.throttle))
            0x13 -> listOf(0x03) // O2 sensors present: bank 1 sensors 1 and 2
            0x1C -> listOf(0x06) // OBD standard: EOBD (Europe)
            0x1F -> word(s.runtimeSec.toDouble())
            0x21 -> word(if (storedCodes.isNotEmpty()) 37.0 else 0.0) // km driven with MIL on
            0x30 -> listOf(warmUpsSinceClear(nowMs))
            0x31 -> word(distanceSinceClearKm(nowMs).toDouble())
            0x33 -> listOf(101) // barometric pressure, kPa
            0x42 -> word(s.voltage * 1000)
            0x46 -> listOf(temperature(AMBIENT_C))
            else -> return Reply.NoData
        }
        return Reply.Positive(listOf(0x41, pid) + data)
    }

    private fun supportMask(base: Int): List<Int> {
        var bits = 0L
        for (i in 1..32) {
            val pid = base + i
            val supported = pid in SUPPORTED_PIDS || (i == 32 && SUPPORTED_PIDS.any { it > pid })
            if (supported) bits = bits or (1L shl (32 - i))
        }
        return listOf(24, 16, 8, 0).map { ((bits shr it) and 0xFF).toInt() }
    }

    private fun monitorStatus(nowMs: Long): List<Int> {
        val milOn = storedCodes.isNotEmpty()
        val a = (if (milOn) 0x80 else 0) or storedCodes.size.coerceAtMost(0x7F)
        val cleared = clearedAtMs
        if (cleared == null) {
            // Never cleared: everything has run except EVAP, which needs a cold start and is often
            // the last one to complete.
            return listOf(a, 0x07, SUPPORTED_MONITORS, EVAP)
        }
        // After a clear every monitor restarts and completes once its conditions have been met.
        val sinceClear = nowMs - cleared
        var b = 0x07 // spark ignition; misfire, fuel system, components supported
        for (monitor in CONTINUOUS_COMPLETE_AFTER_MS) {
            if (sinceClear < monitor.second) b = b or (1 shl (monitor.first + 4))
        }
        var d = 0
        for (monitor in MONITOR_COMPLETE_AFTER_MS) {
            if (sinceClear < monitor.second) d = d or monitor.first
        }
        return listOf(a, b, SUPPORTED_MONITORS, d)
    }

    private fun warmUpsSinceClear(nowMs: Long): Int {
        val cleared = clearedAtMs ?: return INITIAL_WARM_UPS
        return ((nowMs - cleared) / 60_000).toInt().coerceAtMost(255) // demo: one "warm-up" a minute
    }

    // ---- Mode 02: freeze frame ----

    private fun mode02(pid: Int, frame: Int): Reply {
        if (frame != 0) return Reply.NoData // only frame #0 is stored
        val ff = freezeFrame
        if (pid == 0x02) {
            val dtc = if (ff != null) encodeDtc(MISFIRE) else listOf(0x00, 0x00)
            return Reply.Positive(listOf(0x42, 0x02, 0x00) + dtc)
        }
        ff ?: return Reply.NoData
        if (pid % 0x20 == 0) {
            val stored = ff.keys + 0x02
            if (pid != 0 && stored.none { it > pid }) return Reply.NoData
            var bits = 0L
            for (i in 1..32) {
                val p = pid + i
                if (p in stored || (i == 32 && stored.any { it > p })) bits = bits or (1L shl (32 - i))
            }
            return Reply.Positive(listOf(0x42, pid, 0x00) + listOf(24, 16, 8, 0).map { ((bits shr it) and 0xFF).toInt() })
        }
        val data = ff[pid] ?: return Reply.NoData
        return Reply.Positive(listOf(0x42, pid, 0x00) + data)
    }

    // ---- Fault codes ----

    private fun dtcReply(responseService: Int, codes: List<String>): Reply =
        Reply.Positive(listOf(responseService, codes.size) + codes.flatMap(::encodeDtc))

    private fun pendingCodes(nowMs: Long): List<String> {
        val cleared = clearedAtMs
        // The misfire isn't really fixed: it comes back as pending a while after clearing.
        val misfireBack = cleared != null && nowMs - cleared > MISFIRE_RETURNS_AFTER_MS
        return if (misfireBack && MISFIRE !in pendingCodes) pendingCodes + MISFIRE else pendingCodes.toList()
    }

    private fun clearCodes(nowMs: Long): Reply {
        storedCodes.clear()
        pendingCodes.clear()
        freezeFrame = null
        clearedAtMs = nowMs
        return Reply.Positive(listOf(0x44))
    }

    /**
     * The same fault codes seen through UDS (service 19), so that modes 03/07 and UDS agree and
     * clearing through either one (mode 04 or service 14) clears both.
     */
    internal val faultMemory: SimulatedModule.FaultMemory = object : SimulatedModule.FaultMemory {
        override fun codes(nowMs: Long): List<SimulatedModule.Dtc> {
            val status = linkedMapOf<String, Int>()
            for (code in storedCodes) {
                status[code] = SimulatedModule.CONFIRMED or SimulatedModule.WARNING_INDICATOR or
                    SimulatedModule.TEST_FAILED_SINCE_LAST_CLEAR
            }
            for (code in pendingCodes(nowMs)) {
                status[code] = (status[code] ?: SimulatedModule.TEST_FAILED_SINCE_LAST_CLEAR) or SimulatedModule.PENDING
            }
            return status.map { (code, bits) -> SimulatedModule.Dtc(code, failureType = 0x00, status = bits) }
        }

        override fun clear(nowMs: Long) {
            clearCodes(nowMs)
        }
    }

    // ---- Mode 09: vehicle info ----

    private fun mode09(pid: Int): Reply = when (pid) {
        0x00 -> Reply.Positive(listOf(0x49, 0x00, 0x40, 0x00, 0x00, 0x00)) // only 02 (VIN) supported
        0x02 -> Reply.Positive(listOf(0x49, 0x02, 0x01) + VIN.map { it.code })
        else -> Reply.NoData
    }

    // ---- Physics-ish model ----

    private class Snapshot(
        val speed: Double,
        val rpm: Double,
        val load: Double,
        val throttle: Double,
        val manifoldKpa: Double,
        val timing: Double,
        val coolant: Double,
        val intakeAir: Double,
        val shortTrim: Double,
        val longTrim: Double,
        val voltage: Double,
        val runtimeSec: Long,
    )

    private enum class Phase { IDLE, ACCELERATE, CRUISE, DECELERATE }

    private fun snapshot(nowMs: Long): Snapshot {
        val t = (nowMs - startMs).coerceAtLeast(0) / 1000.0
        val cycle = t % DRIVE_CYCLE_S
        val drive: Pair<Double, Phase> = when {
            cycle < 12 -> 0.0 to Phase.IDLE
            cycle < 27 -> (cycle - 12) / 15 * 80 to Phase.ACCELERATE
            cycle < 47 -> 80 + 2 * sin(cycle) to Phase.CRUISE
            cycle < 62 -> 80 * (1 - (cycle - 47) / 15) to Phase.DECELERATE
            else -> 0.0 to Phase.IDLE
        }
        val speed = drive.first
        val phase = drive.second

        val coolant = 90 - (90 - AMBIENT_C) * exp(-t / 90)
        val idleRpm = if (coolant < 50) 950.0 else 780.0
        val rpm = if (speed < 4) {
            idleRpm + noise(15.0)
        } else {
            val ratio = when {
                speed < 18 -> 125.0
                speed < 35 -> 68.0
                speed < 55 -> 45.0
                speed < 75 -> 34.0
                else -> 28.0
            }
            (speed * ratio).coerceAtLeast(idleRpm + 50) + noise(25.0)
        }

        // load %, throttle %, manifold pressure kPa, ignition timing °
        val levels = when (phase) {
            Phase.IDLE -> listOf(22.0, 15.0, 33.0, 6.0)
            Phase.ACCELERATE -> listOf(75.0, 52.0, 88.0, 18.0)
            Phase.CRUISE -> listOf(38.0, 24.0, 52.0, 30.0)
            Phase.DECELERATE -> listOf(8.0, 14.0, 22.0, 10.0)
        }

        return Snapshot(
            speed = (speed + noise(0.4)).coerceAtLeast(0.0),
            rpm = rpm,
            load = levels[0] + noise(2.0),
            throttle = levels[1] + noise(0.8),
            manifoldKpa = levels[2] + noise(1.5),
            timing = levels[3] + noise(1.0),
            coolant = coolant + noise(0.3),
            intakeAir = 18 + 10 * (1 - exp(-t / 300)) + noise(0.3),
            shortTrim = noise(4.0),
            longTrim = 8.6, // slightly lean engine, matching the stored P0171
            voltage = 14.15 + noise(0.05),
            runtimeSec = t.toLong(),
        )
    }

    private fun distanceSinceClearKm(nowMs: Long): Int {
        val since = clearedAtMs ?: startMs
        val driven = ((nowMs - since) / 1000.0 * AVERAGE_KMH / 3600).toInt()
        return if (clearedAtMs == null) INITIAL_KM_SINCE_CLEAR + driven else driven
    }

    private fun noise(amplitude: Double) = (random.nextDouble() * 2 - 1) * amplitude

    public companion object {
        /** Obviously fake, 17 characters. */
        public const val VIN: String = "DEMO0ELM327SIM001"

        /** Mode 01 PIDs this ECU answers. */
        public val SUPPORTED_PIDS: Set<Int> = setOf(
            0x01, 0x03, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11, 0x13, 0x1C, 0x1F,
            0x21, 0x30, 0x31, 0x33,
            0x42, 0x46,
        )

        private const val MISFIRE = "P0301"
        private const val NRC_SERVICE_NOT_SUPPORTED = 0x11
        private const val AMBIENT_C = 12.0
        private const val DRIVE_CYCLE_S = 70.0
        private const val AVERAGE_KMH = 43.0
        private const val INITIAL_KM_SINCE_CLEAR = 1873
        private const val MISFIRE_RETURNS_AFTER_MS = 90_000L
        private const val INITIAL_WARM_UPS = 112
        private const val EVAP = 0x04

        /** Catalyst, evap system, O2 sensor, O2 sensor heater. */
        private const val SUPPORTED_MONITORS = 0x65

        /** After clearing codes (demo-speed): continuous monitor bit (byte B) -> time to complete. */
        private val CONTINUOUS_COMPLETE_AFTER_MS = listOf(0 to 20_000L, 1 to 30_000L, 2 to 5_000L)

        /** After clearing codes: monitor bit (bytes C/D) -> time to complete. */
        private val MONITOR_COMPLETE_AFTER_MS = listOf(
            0x40 to 40_000L, // O2 sensor heater
            0x20 to 100_000L, // O2 sensor
            0x01 to 150_000L, // catalyst
            EVAP to 240_000L,
        )

        /** Engine conditions when the cylinder 1 misfire was confirmed: hot engine, pulling at 2140 rpm. */
        private val MISFIRE_FREEZE_FRAME: Map<Int, List<Int>> = mapOf(
            0x03 to listOf(0x02, 0x00), // closed loop
            0x04 to listOf(percent(68.6)),
            0x05 to listOf(temperature(88.0)),
            0x06 to listOf(fuelTrim(3.9)),
            0x07 to listOf(fuelTrim(8.6)),
            0x0B to listOf(74),
            0x0C to word(2140.0 * 4),
            0x0D to listOf(57),
            0x0E to listOf(byte((12.0 + 64) * 2)),
            0x0F to listOf(temperature(24.0)),
            0x11 to listOf(percent(31.4)),
            0x1F to word(1312.0),
        )

        private fun byte(value: Double) = value.roundToInt().coerceIn(0, 255)
        private fun word(value: Double): List<Int> {
            val v = value.roundToInt().coerceIn(0, 0xFFFF)
            return listOf(v shr 8, v and 0xFF)
        }
        private fun percent(value: Double) = byte(value * 255 / 100)
        private fun temperature(celsius: Double) = byte(celsius + 40)
        private fun fuelTrim(percent: Double) = byte(percent * 128 / 100 + 128)
    }
}
