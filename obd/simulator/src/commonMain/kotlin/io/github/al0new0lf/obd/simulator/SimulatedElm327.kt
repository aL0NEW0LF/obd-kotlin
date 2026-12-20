package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.ConnectionLostException
import io.github.al0new0lf.obd.ObdTransport
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.concurrent.Volatile
import kotlin.math.roundToLong
import kotlin.random.Random
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

/**
 * In-process ELM327 v2.1 emulator, behaving like the real chip as described in the ELM327 datasheet:
 * commands end with CR, replies end with a blank line and the `>` prompt, echo is on after reset,
 * AT E/L/S/H settings change the formatting, unknown commands answer `?`, the first request in
 * automatic protocol mode prints `SEARCHING...`, and CAN multi-frame replies use the `014 / 0: / 1:`
 * layout (headers off) or ISO-TP frames (headers on).
 *
 * Requests go to the functional address 7DF by default, where the engine ECU answers. `AT SH`
 * sends them to one module instead: the car has engine, gearbox, ABS, airbag, body and instrument
 * cluster modules that answer UDS (ISO 14229-1) read requests. The receive filter decides which
 * replies are shown: by default only the OBD response range 7E8-7EF, so modules outside it need
 * `AT CRA` (which works the same on real adapters). `AT FC` settings are accepted, but flow
 * control itself always succeeds.
 *
 * Replies only become readable after a simulated latency, like a real Bluetooth adapter.
 *
 * @param clock milliseconds from an arbitrary origin; monotonic.
 */
public class SimulatedElm327(
    scenario: DemoScenario,
    private val random: Random = Random.Default,
    private val clock: () -> Long = monotonicClock(),
) : ObdTransport {

    private val ecu = SimulatedEcu(startMs = clock(), random = random)
    private val modules = SimulatedModule.demoCar(ecu)
    private val ignitionOn = scenario != DemoScenario.IGNITION_OFF
    private val flaky = scenario == DemoScenario.FLAKY_CLONE

    init {
        // A generic scan tool's clear (mode 04) only reaches the emissions ECUs, so the other
        // modules keep their codes: one of the things a used-car check can notice.
        if (scenario == DemoScenario.CODES_CLEARED) ecu.handle(listOf(0x04), clock())
    }

    private class TimedByte(val value: Byte, val readyAtMs: Long)

    private val lock = Mutex()
    private val outgoing = ArrayDeque<TimedByte>() // guarded by lock
    private val lineBuffer = StringBuilder() // guarded by lock

    @Volatile
    private var closed = false

    // ELM327 settings (defaults after reset)
    private var echo = true
    private var lineFeeds = false
    private var spaces = true
    private var headers = false
    private var protocol = '0'
    private var protocolFound = false
    private var header = FUNCTIONAL_HEADER
    private var receiveFilter: String? = null // AT CRA pattern, X = any digit; null = automatic
    private var flowControlHeader: Int? = null
    private var flowControlData: List<Int>? = null
    private var lastCommand = ""

    override suspend fun write(bytes: ByteArray) {
        if (closed) throw ConnectionLostException("Simulated adapter disconnected")
        lock.withLock {
            for (b in bytes) {
                when (val c = (b.toInt() and 0xFF).toChar()) {
                    '\r' -> {
                        val line = lineBuffer.toString()
                        lineBuffer.clear()
                        onCommand(line)
                    }
                    '\n' -> Unit
                    else -> lineBuffer.append(c)
                }
            }
        }
    }

    override suspend fun read(buffer: ByteArray): Int {
        while (true) {
            if (closed) throw ConnectionLostException("Simulated adapter disconnected")
            val count = lock.withLock {
                val now = clock()
                var n = 0
                while (n < buffer.size) {
                    val next = outgoing.firstOrNull() ?: break
                    if (next.readyAtMs > now) break
                    buffer[n++] = outgoing.removeFirst().value
                }
                n
            }
            if (count > 0) return count
            delay(2.milliseconds)
        }
    }

    override fun close() {
        closed = true
    }

    // ---- Command handling ----

    private class Result(val lines: List<String>, val latencyMs: Long, val splitDelivery: Boolean = false)

    private fun onCommand(rawLine: String) {
        val echoThisCommand = echo // echo state *before* the command (e.g. "ATE0" itself is echoed)
        var command = rawLine.uppercase().filterNot { it.isWhitespace() }
        if (command.isEmpty()) command = lastCommand else lastCommand = command // CR alone repeats

        val result = when {
            command.isEmpty() -> Result(emptyList(), atLatency())
            command.startsWith("AT") -> handleAt(command.substring(2))
            else -> handleObd(command)
        }

        val eol = if (lineFeeds) "\r\n" else "\r"
        val text = buildString {
            if (echoThisCommand) append(rawLine).append(eol)
            result.lines.forEach { append(it).append(eol) }
            append(eol).append('>')
        }
        enqueue(text, result.latencyMs, result.splitDelivery)
    }

    private fun handleAt(cmd: String): Result {
        val ok = Result(listOf("OK"), atLatency())
        fun reply(text: String) = Result(listOf(text), atLatency())

        return when {
            cmd == "Z" || cmd == "WS" -> {
                resetSettings()
                Result(listOf("", ELM_ID), if (cmd == "Z") 600 else 300)
            }
            cmd == "D" -> {
                resetSettings()
                ok
            }
            cmd == "I" -> reply(ELM_ID)
            cmd == "@1" -> reply("OBDII to RS232 Interpreter")
            cmd == "RV" -> reply(batteryVoltage())
            cmd == "IGN" -> reply(if (ignitionOn) "ON" else "OFF")
            cmd == "DP" -> reply(describeProtocol())
            cmd == "DPN" -> reply(if (protocol == '0') (if (protocolFound) "A6" else "0") else "$protocol")
            cmd == "PC" -> {
                protocolFound = false
                ok
            }
            ON_OFF.matches(cmd) -> {
                val on = cmd.last() == '1'
                when (cmd.first()) {
                    'E' -> echo = on
                    'L' -> lineFeeds = on
                    'S' -> spaces = on
                    'H' -> headers = on
                }
                ok
            }
            ADAPTIVE_TIMING.matches(cmd) -> if (flaky) reply("?") else ok // some clones lack AT AT
            SET_HEADER.matches(cmd) -> {
                // 11-bit CAN uses only the 11 least significant bits of the stored header.
                header = cmd.substring(2).toLong(16).toInt() and 0x7FF
                ok
            }
            cmd == "CRA" || cmd == "AR" -> {
                receiveFilter = null
                ok
            }
            RECEIVE_ADDRESS.matches(cmd) -> {
                receiveFilter = cmd.substring(3)
                ok
            }
            FLOW_CONTROL_HEADER.matches(cmd) -> {
                flowControlHeader = cmd.substring(4).toLong(16).toInt()
                ok
            }
            FLOW_CONTROL_DATA.matches(cmd) -> {
                flowControlData = cmd.substring(4).chunked(2).map { it.toInt(16) }
                ok
            }
            FLOW_CONTROL_MODE.matches(cmd) -> {
                // Mode 1 sends a user-defined frame, so it needs its header and data first.
                val incomplete = cmd.last() == '1' && (flowControlHeader == null || flowControlData == null)
                if (incomplete) reply("?") else ok
            }
            else -> {
                val select = SELECT_PROTOCOL.matchEntire(cmd)
                when {
                    select != null -> {
                        val auto = select.groupValues[2] == "A"
                        protocol = if (auto) '0' else select.groupValues[3].single()
                        protocolFound = false
                        ok
                    }
                    ACCEPTED_SETTINGS.matches(cmd) -> ok
                    else -> reply("?")
                }
            }
        }
    }

    private fun handleObd(cmd: String): Result {
        if (!cmd.all { it.isDigit() || it in 'A'..'F' }) return Result(listOf("?"), atLatency())
        // An odd trailing digit is the optional "number of responses" hint (e.g. "010C1").
        val hex = if (cmd.length % 2 == 1) cmd.dropLast(1) else cmd
        if (hex.length < 2) return Result(listOf("?"), atLatency())
        val request = hex.chunked(2).map { it.toInt(16) }

        if (!ignitionOn) {
            return if (protocol == '0') {
                Result(listOf("SEARCHING...", "UNABLE TO CONNECT"), SEARCH_LATENCY_MS)
            } else {
                Result(listOf("CAN ERROR"), 300)
            }
        }
        if (protocol != '0' && protocol != CAN_11_500) return Result(listOf("NO DATA"), 300)

        val prefix = mutableListOf<String>()
        var latency = obdLatency()
        if (protocol == '0' && !protocolFound) {
            prefix += "SEARCHING..."
            latency += SEARCH_LATENCY_MS
            protocolFound = true
        }
        if (flaky && request[0] == 0x01 && random.nextDouble() < 0.06) {
            return Result(prefix + "NO DATA", latency)
        }

        // Functional requests (7DF) reach the engine, the only OBD-II ECU of this car.
        val module = if (header == FUNCTIONAL_HEADER) modules.first() else modules.firstOrNull { it.requestId == header }
        if (module == null || !accepts(module.responseId)) {
            return Result(prefix + "NO DATA", latency + NO_REPLY_WAIT_MS)
        }
        val replies = module.handle(request, clock())
        if (replies.size > 1) latency += RESPONSE_PENDING_MS * (replies.size - 1)
        val body = replies.flatMap { reply ->
            when (reply) {
                is SimulatedEcu.Reply.Positive -> formatFrames(reply.bytes, module.responseId)
                SimulatedEcu.Reply.NoData -> listOf("NO DATA")
                is SimulatedEcu.Reply.Negative -> formatFrames(listOf(0x7F, reply.service, reply.nrc), module.responseId)
            }
        }
        return Result(prefix + body, latency, splitDelivery = flaky && random.nextDouble() < 0.3)
    }

    /** Whether the receive filter lets through replies from CAN ID [id]. */
    private fun accepts(id: Int): Boolean {
        val pattern = receiveFilter ?: return id in OBD_RESPONSE_IDS
        val digits = hex3(id)
        return pattern.indices.all { pattern[it] == 'X' || pattern[it] == digits[it] }
    }

    /** Formats an ECU reply like the ELM327 does on ISO 15765-4 (CAN 11-bit), honouring ATS and ATH. */
    private fun formatFrames(bytes: List<Int>, responseId: Int): List<String> {
        val id = hex3(responseId)
        val sep = if (spaces) " " else ""
        fun hex(values: List<Int>) = values.joinToString(sep) { hex2(it) }

        if (bytes.size <= 7) {
            return listOf(if (headers) id + sep + hex(listOf(bytes.size) + bytes) else hex(bytes))
        }

        // ISO-TP: first frame carries 6 data bytes, consecutive frames 7 (last one padded).
        val first = bytes.take(6)
        val consecutive = bytes.drop(6).chunked(7).map { it + List(7 - it.size) { 0x00 } }
        return buildList {
            if (headers) {
                add(id + sep + hex(listOf(0x10 or (bytes.size shr 8), bytes.size and 0xFF) + first))
                consecutive.forEachIndexed { i, frame ->
                    add(id + sep + hex(listOf(0x20 or ((i + 1) and 0x0F)) + frame))
                }
            } else {
                add(bytes.size.toString(16).uppercase().padStart(3, '0'))
                add("0:" + sep + hex(first))
                consecutive.forEachIndexed { i, frame ->
                    add(((i + 1) and 0x0F).toString(16).uppercase() + ":" + sep + hex(frame))
                }
            }
        }
    }

    // ---- Helpers ----

    private fun resetSettings() {
        echo = true
        lineFeeds = false
        spaces = true
        headers = false
        protocol = '0'
        protocolFound = false
        header = FUNCTIONAL_HEADER
        receiveFilter = null
        flowControlHeader = null
        flowControlData = null
    }

    private fun describeProtocol(): String = when {
        protocol != '0' -> PROTOCOL_NAMES.getValue(protocol)
        protocolFound -> "AUTO, " + PROTOCOL_NAMES.getValue(CAN_11_500)
        else -> "AUTO"
    }

    private fun batteryVoltage(): String {
        val volts = if (ignitionOn) 14.1 + random.nextDouble() * 0.2 else 12.4
        val tenths = (volts * 10).roundToLong()
        return "${tenths / 10}.${tenths % 10}V"
    }

    private fun atLatency(): Long = if (flaky) random.nextLong(20, 80) else random.nextLong(5, 15)

    private fun obdLatency(): Long = if (flaky) random.nextLong(80, 400) else random.nextLong(25, 60)

    /** Called with [lock] held. */
    private fun enqueue(text: String, latencyMs: Long, split: Boolean) {
        val now = clock()
        val bytes = text.encodeToByteArray()
        val splitAt = if (split) bytes.size / 2 else bytes.size
        bytes.forEachIndexed { i, b ->
            val gap = if (i >= splitAt) SPLIT_GAP_MS else 0L
            outgoing.addLast(TimedByte(b, now + latencyMs + gap))
        }
    }

    private companion object {
        const val ELM_ID = "ELM327 v2.1"
        const val FUNCTIONAL_HEADER = 0x7DF
        val OBD_RESPONSE_IDS = 0x7E8..0x7EF
        const val CAN_11_500 = '6'
        const val SEARCH_LATENCY_MS = 1_500L

        /** How long the adapter waits for a reply that never comes before printing NO DATA. */
        const val NO_REPLY_WAIT_MS = 200L

        /** Extra time a module takes after each "response pending". */
        const val RESPONSE_PENDING_MS = 150L

        /** Gap between the two halves of a reply on the flaky clone (Bluetooth packet split). */
        const val SPLIT_GAP_MS = 120L

        val ON_OFF = Regex("[ELSH][01]")
        val ADAPTIVE_TIMING = Regex("AT[0-2]")
        val SELECT_PROTOCOL = Regex("(SP|TP)(A?)([0-9A-C])")
        val SET_HEADER = Regex("SH([0-9A-F]{3}|[0-9A-F]{6}|[0-9A-F]{8})")
        val RECEIVE_ADDRESS = Regex("CRA[0-9A-FX]{3}")
        val FLOW_CONTROL_HEADER = Regex("FCSH([0-9A-F]{3}|[0-9A-F]{8})")
        val FLOW_CONTROL_DATA = Regex("FCSD([0-9A-F]{2}){1,5}")
        val FLOW_CONTROL_MODE = Regex("FCSM[0-2]")
        val ACCEPTED_SETTINGS = Regex("M[01]|R[01]|AL|NL|CAF[01]|CFC[01]|ST[0-9A-F]{1,2}")

        val PROTOCOL_NAMES = mapOf(
            '1' to "SAE J1850 PWM",
            '2' to "SAE J1850 VPW",
            '3' to "ISO 9141-2",
            '4' to "ISO 14230-4 (KWP 5BAUD)",
            '5' to "ISO 14230-4 (KWP FAST)",
            '6' to "ISO 15765-4 (CAN 11/500)",
            '7' to "ISO 15765-4 (CAN 29/500)",
            '8' to "ISO 15765-4 (CAN 11/250)",
            '9' to "ISO 15765-4 (CAN 29/250)",
            'A' to "SAE J1939 (CAN 29/250)",
            'B' to "USER1 CAN (11/125)",
            'C' to "USER2 CAN (11/50)",
        )

        fun hex2(value: Int) = value.toString(16).uppercase().padStart(2, '0')
        fun hex3(value: Int) = value.toString(16).uppercase().padStart(3, '0')

        fun monotonicClock(): () -> Long {
            val origin = TimeSource.Monotonic.markNow()
            return { origin.elapsedNow().inWholeMilliseconds }
        }
    }
}
