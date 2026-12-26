package io.github.al0new0lf.obd

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** What [ObdClient.connect] found out about the adapter and the car. */
public data class AdapterInfo(
    /** e.g. "ELM327 v2.1". Clones often claim a version they don't fully implement. */
    val adapterVersion: String,
    /** The protocol the adapter is using, as it describes it (ATDP). */
    val protocol: String,
    /** Battery voltage at the OBD port ([ObdClient.readBatteryVoltage]); null if not reported. */
    val batteryVoltage: Double?,
    /** Null if the car doesn't report it (mode 09 PID 02). */
    val vin: String?,
    /** Mode 01 PIDs supported by at least one ECU, including the range PIDs 20, 40… */
    val supportedPids: Set<Int>,
    /** Addresses of the ECUs that answered (e.g. "7E8" engine, "7E9" gearbox); empty if headers are off. */
    val ecus: List<String>,
)

/**
 * OBD-II client for ELM327 adapters.
 *
 * ```
 * val client = ObdClient(transport)
 * val info = client.connect()
 * val rpm = client.readPid(0x0C)   // PidValue(name = "Engine speed", text = "812", unit = "rpm")
 * val codes = client.readTroubleCodes()
 * client.close()
 * ```
 *
 * All functions can be called concurrently: requests are queued (see [Elm327]).
 * Errors are [ObdException]s; [ConnectionLostException] means the link is gone and the client
 * should be closed.
 */
public class ObdClient(
    transport: ObdTransport,
    internal val options: ObdOptions = ObdOptions(),
) : AutoCloseable {

    /**
     * The underlying driver, for raw adapter access. Unlike [sendRaw], it accepts commands that change
     * settings this client relies on, such as `ATZ`: reconnect after those. Commands that can change the
     * car's state still need [ObdOptions.allowWrites], and so do settings after which the write guard would
     * misread requests, such as `ATCAF0`.
     */
    public val elm: Elm327 = Elm327(transport, guard = ::checkWriteAllowed)

    private var bus = Bus.CAN_11
    private var headers = false

    /** A reply to a multi-PID request held several PIDs: the ECU handles them. */
    private var groupingWorks = false

    /** Times the ECU answered a PID on its own after leaving it out of a multi-PID reply. */
    private var groupingStrikes = 0

    /** Mode 01 PIDs supported by the car; known after [connect]. */
    public var supportedPids: Set<Int> = emptySet()
        private set

    /** Where the adapter sends requests and which replies it shows. */
    private sealed interface Target {
        /** All ECUs (7DF), replies from the OBD range: the adapter's defaults. */
        data object AllEcus : Target

        data class Module(val address: ModuleAddress) : Target

        /** Changed with [sendRaw]: left alone by OBD requests, as before modules existed. */
        data object Custom : Target

        /** A switch was interrupted: anything is possible, so set everything again. */
        data object Unknown : Target
    }

    /** Held from pointing the adapter at a target until the request to that target is answered. */
    private val targetLock = Mutex()
    private var target: Target = Target.AllEcus // guarded by targetLock

    /**
     * Resets and configures the adapter, finds the car's protocol and reads basic vehicle info.
     * [onStep] receives short progress messages for the UI.
     *
     * @throws EcuNotRespondingException if the adapter works but the car doesn't answer; its
     *   [attempts][EcuNotRespondingException.attempts] say what happened on each protocol.
     * @throws ConnectionLostException if the link fails.
     */
    public suspend fun connect(onStep: (String) -> Unit = {}): AdapterInfo {
        onStep("Resetting adapter…")
        groupingWorks = false
        groupingStrikes = 0
        // ATZ restores the adapter's default header and filters.
        targetLock.withLock { target = Target.AllEcus }
        val version = (sendOrNull("ATZ", RESET_TIMEOUT) ?: sendOrNull("ATI"))
            ?.firstNotNullOfOrNull { ELM_VERSION.find(it)?.value }
            ?: "ELM327 (version unknown)"

        onStep("Configuring adapter…")
        for (command in listOf("ATE0", "ATL0", "ATS0", "ATAT1")) sendOrNull(command)
        // Headers show which ECU sent each reply; needed to tell apart engine, gearbox, ABS… replies.
        headers = sendOrNull("ATH1")?.any { it == "OK" } == true

        val attempts = mutableListOf<ProtocolAttempt>()
        var firstReply: List<String>? = null
        var answeredOn = ObdProtocol.AUTO
        for (protocol in options.protocols) {
            onStep(
                if (protocol == ObdProtocol.AUTO) "Searching for the car's protocol…"
                else "Contacting the car (${protocol.displayName})…",
            )
            sendOrNull("ATSP${protocol.elmNumber}")
            val timeout = if (protocol == ObdProtocol.AUTO) options.searchTimeout else options.commandTimeout
            firstReply = firstPidRange(timeout) { attempts += ProtocolAttempt(protocol, it) }
            if (firstReply != null) {
                bus = detectBus(protocol, firstReply)
                answeredOn = protocol
                break
            }
        }
        if (firstReply == null) throw EcuNotRespondingException(attempts)

        val firstResponses = FrameParser.parse(firstReply, bus, headers).filter { it.isPositiveFor(0x01, 0x00) }
        supportedPids = readSupportedPids(firstResponses)
        if (supportedPids.isEmpty()) {
            // Something answered, but not with a list of PIDs (a refusal, for example).
            val error = AdapterErrorException("0100", "unexpected reply: " + firstReply.joinToString(" / "))
            throw EcuNotRespondingException(attempts + ProtocolAttempt(answeredOn, error))
        }

        onStep("Reading vehicle info…")
        val description = sendOrNull("ATDP")?.firstOrNull() ?: "Unknown"
        val voltage = try {
            readBatteryVoltage()
        } catch (e: ConnectionLostException) {
            throw e
        } catch (_: ObdException) {
            null
        }
        return AdapterInfo(
            adapterVersion = version,
            protocol = description,
            batteryVoltage = voltage,
            vin = readVin(),
            supportedPids = supportedPids,
            ecus = firstResponses.map { it.ecu }.filter { it.isNotEmpty() },
        )
    }

    /**
     * Reads a mode 01 PID and decodes it (see [Pids]). With several ECUs answering, the engine
     * ECU's reply (lowest address) is used.
     *
     * @throws IllegalArgumentException if this library has no decoder for [pid] (use [request]).
     * @throws NoDataException if the car doesn't answer this PID.
     */
    public suspend fun readPid(pid: Int): PidValue {
        val spec = Pids[pid] ?: throw IllegalArgumentException("No decoder for PID ${pid.toHex2()}; use request(0x01, pid)")
        val data = primary(request(0x01, pid)).data
        return spec.decode(data.drop(2)) ?: throw AdapterErrorException("01${pid.toHex2()}", "reply too short: $data")
    }

    /**
     * Reads several mode 01 PIDs and decodes them (see [Pids]). On CAN, up to 6 PIDs share one
     * request, so a dashboard refreshes several times faster than with one [readPid] per value;
     * K-line and J1850 only allow one PID per request.
     *
     * The result holds the PIDs that were answered, in the order of [pids]: a PID the car didn't
     * answer is left out rather than failing the others. With several ECUs answering, the engine
     * ECU's value is used, as with [readPid].
     *
     * PIDs missing from a grouped reply are asked again on their own. Some ECUs only answer the
     * first PID of a group: if that keeps happening before any reply has held several PIDs, the
     * client stops grouping until the next [connect].
     *
     * @throws IllegalArgumentException if this library has no decoder for one of [pids].
     * @throws ConnectionLostException if the link fails.
     */
    public suspend fun readPids(pids: Collection<Int>): Map<Int, PidValue> {
        val wanted = pids.distinct()
        for (pid in wanted) {
            require(Pids[pid] != null) { "No decoder for PID ${pid.toHex2()}; use request(0x01, pid)" }
        }
        val values = HashMap<Int, PidValue>()
        if (bus.isCan && groupingStrikes < MAX_GROUPING_STRIKES) {
            for (group in wanted.chunked(MAX_PIDS_PER_REQUEST)) readGroup(group, values)
        } else {
            for (pid in wanted) readPidOrNull(pid)?.let { values[pid] = it }
        }
        return wanted.mapNotNull { pid -> values[pid]?.let { pid to it } }.toMap()
    }

    /** Stored, pending and permanent fault codes from every ECU that answered. */
    public suspend fun readTroubleCodes(): TroubleCodes = TroubleCodes(
        stored = readCodes(0x03) ?: emptyList(),
        pending = readCodes(0x07) ?: emptyList(),
        permanent = readCodes(0x0A),
    )

    /**
     * Mode 02 freeze frame [frame] (usually only 0 exists): the code that triggered it and every
     * decodable PID the ECU stored. Null if the ECU doesn't support mode 02.
     */
    public suspend fun readFreezeFrame(frame: Int = 0): FreezeFrame? {
        val dtcData = dataOrNull(0x02, 0x02, frame) ?: return null
        if (dtcData.size < 5) return null
        val dtc = decodeDtc(dtcData[3], dtcData[4]) ?: return FreezeFrame(dtc = null, values = emptyList())

        val stored = mutableSetOf<Int>()
        var base = 0x00
        while (base <= 0xE0 && (base == 0 || base in stored)) {
            val mask = dataOrNull(0x02, base, frame) ?: break
            stored += SupportedPids.decode(mask.drop(3), base)
            base += 0x20
        }
        // Some ECUs don't answer "02 00": try the PIDs they support live instead.
        val candidates = stored.ifEmpty { supportedPids }

        val values = Pids.all.filter { it.pid in candidates }.mapNotNull { spec ->
            dataOrNull(0x02, spec.pid, frame)?.let { spec.decode(it.drop(3)) }
        }
        return FreezeFrame(dtc, values)
    }

    /**
     * Readiness monitors (mode 01 PID 01) with warm-ups (PID 30) and distance (PID 31) since the
     * codes were cleared. Null if the ECU didn't answer.
     */
    public suspend fun readReadiness(): Readiness? {
        val status = dataOrNull(0x01, 0x01)?.drop(2)?.takeIf { it.size >= 4 } ?: return null
        val warmUps = if (0x30 in supportedPids) dataOrNull(0x01, 0x30)?.getOrNull(2) else null
        val km = if (0x31 in supportedPids) {
            dataOrNull(0x01, 0x31)?.takeIf { it.size >= 4 }?.let { it[2] * 256 + it[3] }
        } else {
            null
        }
        return Readiness.parse(status, warmUps, km)
    }

    /**
     * Mode 04: clears fault codes, freeze frames and readiness monitors on every ECU.
     * Requires [ObdOptions.allowWrites].
     */
    public suspend fun clearTroubleCodes() {
        request(0x04, timeout = maxOf(options.commandTimeout, 10.seconds))
    }

    /** The VIN (mode 09 PID 02), or null if the car doesn't report it. */
    public suspend fun readVin(): String? {
        return decodeVin(dataOrNull(0x09, 0x02) ?: return null)
    }

    /**
     * The battery voltage at the OBD port in volts, as the adapter measures it (`ATRV`), e.g. 12.6
     * with the engine off or about 14 while the alternator charges. The adapter measures it itself,
     * so this works before [connect] and with the ignition off. It is not a precise measurement:
     * expect it to be a few tenths of a volt off.
     *
     * Null if the adapter doesn't measure it: it rejects `ATRV` or answers something else.
     *
     * @throws ObdTimeoutException if the adapter doesn't answer in time.
     * @throws ConnectionLostException if the link fails.
     */
    public suspend fun readBatteryVoltage(): Double? = parseVoltage(elm.sendUnguarded("ATRV", options.commandTimeout))

    /**
     * Sends any OBD / UDS request, e.g. `request(0x01, 0x0C)` or `request(0x22, 0xF1, 0x90)`, and
     * returns the positive reply of every ECU that answered.
     *
     * @throws NoDataException if no ECU answered.
     * @throws NegativeResponseException if the ECUs only refused.
     * @throws WriteNotAllowedException for requests that change the car's state, unless
     *   [ObdOptions.allowWrites] is set.
     */
    public suspend fun request(vararg bytes: Int, timeout: Duration = options.commandTimeout): List<EcuResponse> =
        requestTo(Target.AllEcus, bytes, timeout)

    /**
     * A [DiagnosticModule] for the module at [address], to read its identification and fault codes
     * with UDS. Needs an 11-bit CAN bus.
     */
    public fun module(address: ModuleAddress): DiagnosticModule = DiagnosticModule(this, address)

    internal suspend fun requestModule(address: ModuleAddress, bytes: IntArray, timeout: Duration): List<EcuResponse> {
        check(bus == Bus.CAN_11) { "Module requests need an 11-bit CAN bus" }
        return requestTo(Target.Module(address), bytes, timeout)
    }

    private suspend fun requestTo(to: Target, bytes: IntArray, timeout: Duration): List<EcuResponse> {
        require(bytes.isNotEmpty() && bytes.all { it in 0..0xFF }) { "Request bytes must be 0..255" }
        val command = bytes.joinToString("") { it.toHex2() }
        if (!options.allowWrites && isWrite(bytes.toList())) throw WriteNotAllowedException(command)

        val lines = send(command, timeout, to)
        val responses = FrameParser.parse(lines, bus, headers)
        if (responses.isEmpty()) throw errorFor(command, lines)

        val positive = responses.filter { it.isPositiveFor(*bytes) }
        if (positive.isNotEmpty()) return positive
        val negative = responses.firstOrNull { it.data.size >= 3 && it.data[0] == 0x7F && it.data[1] == bytes[0] }
        if (negative != null) throw NegativeResponseException(negative.data[1], negative.data[2])
        // Probably the late reply to an earlier request: drop whatever follows it before the next command.
        elm.markDesynchronised()
        throw AdapterErrorException(command, "unexpected reply: " + lines.joinToString(" / "))
    }

    /**
     * Sends a command typed by a user, e.g. `ATRV` or `0902`, and returns the adapter's reply lines
     * joined with '\n'. Requests that change the car's state need [ObdOptions.allowWrites].
     *
     * Requests go to all ECUs, as with [request], even after a module request. A header or filter set
     * here, e.g. `ATSH7E0`, stays in effect until a module request or [connect].
     *
     * @throws IllegalArgumentException for adapter commands that would change settings this client
     *   relies on (reset, headers off, protocol, formatting, several commands per line): reconnect
     *   instead. Also for characters that no command contains, such as control characters.
     * @throws WriteNotAllowedException for a command that [isWrite], unless [ObdOptions.allowWrites] is set.
     */
    public suspend fun sendRaw(text: String, timeout: Duration = options.commandTimeout): String {
        val command = normalise(text)
        require(command.isNotEmpty()) { "Empty command" }
        requirePlainAscii(command)
        val unsafe = command in UNSAFE_COMMANDS || UNSAFE_PREFIXES.any { command.startsWith(it) }
        require(!unsafe && !HIDES_WRITES.matches(command)) {
            "$command changes adapter settings this session relies on; reconnect instead"
        }
        checkWriteAllowed(command)
        val setsTarget = TARGET_AT_PREFIXES.any { command.startsWith(it) }
        return targetLock.withLock {
            // A module request leaves its header and receive filter in the adapter. A request must not go
            // to that module, and a header typed here must not keep its filter. AT commands about the
            // adapter itself, such as ATRV, depend on neither.
            if (setsTarget || !command.startsWith("AT")) pointAt(Target.AllEcus)
            if (setsTarget) target = Target.Custom
            elm.sendUnguarded(command, timeout)
        }.joinToString("\n")
    }

    /**
     * Whether [text], a command as typed for [sendRaw], changes the car's state: `04` clears the fault
     * codes, for example. Also true for adapter commands that carry a message of their own, such as
     * `ATWM`, whatever the message. An app that sets [ObdOptions.allowWrites] can use this to ask the
     * user before sending it.
     */
    public fun isWrite(text: String): Boolean {
        val command = normalise(text)
        if (TRANSMIT_COMMANDS.any { command.startsWith(it) }) return true
        return command.isHex() && isWrite(hexBytes(command.take(command.length / 2 * 2)).orEmpty())
    }

    /** Closes the transport. */
    override fun close() {
        elm.close()
    }

    // ---- Internals ----

    /**
     * First "PIDs supported" request; null if no ECU answered. Retried once, clones sometimes miss it.
     * [onFailure] receives the reason of each failed attempt.
     */
    private suspend fun firstPidRange(timeout: Duration, onFailure: (ObdException) -> Unit): List<String>? {
        repeat(2) {
            try {
                val lines = send("0100", timeout, Target.AllEcus)
                if (lines.any { line -> line.filterNot { it == ' ' }.let { it.isHex() && it.length >= 6 } }) return lines
                onFailure(errorFor("0100", lines))
            } catch (e: ConnectionLostException) {
                throw e
            } catch (e: ObdException) {
                onFailure(e)
            }
        }
        return null
    }

    private suspend fun detectBus(selected: ObdProtocol, firstReply: List<String>): Bus {
        val number = sendOrNull("ATDPN")?.firstOrNull()?.trim()?.uppercase()
            ?.let { if (it.length == 2 && it[0] == 'A') it[1] else it.lastOrNull() }
            ?.takeIf { it.isHexDigit() && it != '0' }
            ?: selected.elmNumber.takeIf { selected != ObdProtocol.AUTO }
        if (number != null) return Bus.fromProtocolNumber(number)
        val line = firstReply.map { line -> line.filterNot { it == ' ' } }.firstOrNull { it.isHex() } ?: return Bus.CAN_11
        return if (headers) Bus.guess(line) else Bus.CAN_11
    }

    /** Queries PIDs 00, 20, 40…; the last bit of each range says whether the next range exists. */
    private suspend fun readSupportedPids(first: List<EcuResponse>): Set<Int> {
        val result = first.flatMap { SupportedPids.decode(it.data.drop(2), 0x00) }.toMutableSet()
        var base = 0x20
        while (base <= 0xE0 && base in result) {
            val responses = try {
                request(0x01, base)
            } catch (e: ConnectionLostException) {
                throw e
            } catch (_: ObdException) {
                break
            }
            responses.forEach { result += SupportedPids.decode(it.data.drop(2), base) }
            base += 0x20
        }
        return result
    }

    private suspend fun readCodes(service: Int): List<String>? {
        val responses = try {
            request(service)
        } catch (_: NoDataException) {
            return if (service == 0x0A) null else emptyList()
        } catch (_: NegativeResponseException) {
            return null // service not supported (typical for mode 0A on cars before ~2010)
        }
        return responses.flatMap { decodeCodes(it.data) }.distinct()
    }

    /** CAN replies carry a count byte after the service byte; older protocols don't. */
    private fun decodeCodes(data: List<Int>): List<String> {
        val start = if (bus.isCan) 2 else 1
        val count = if (bus.isCan) data.getOrNull(1) ?: 0 else Int.MAX_VALUE
        return data.drop(start).chunked(2)
            .filter { it.size == 2 }
            .mapNotNull { decodeDtc(it[0], it[1]) }
            .take(count)
    }

    /** Reads [group] with one request, then each PID missing from the reply on its own. */
    private suspend fun readGroup(group: List<Int>, into: MutableMap<Int, PidValue>) {
        if (group.size == 1) {
            readPidOrNull(group[0])?.let { into[group[0]] = it }
            return
        }
        val answered = requestPids(group)
        into += answered

        var recovered = false
        for (pid in group) {
            if (pid in answered) continue
            val value = readPidOrNull(pid) ?: continue
            into[pid] = value
            recovered = true
        }
        // Answered alone but not in a group. Once grouping has worked, it's a dropped reply instead.
        if (recovered && !groupingWorks) groupingStrikes++
    }

    /** One mode 01 request for several PIDs: the values in the reply, empty if there were none. */
    private suspend fun requestPids(group: List<Int>): Map<Int, PidValue> {
        val lines = sendOrNull("01" + group.joinToString("") { it.toHex2() }) ?: return emptyMap()
        val values = HashMap<Int, PidValue>()
        // Lowest address first, so the engine ECU's value wins, as with readPid.
        for (response in FrameParser.parse(lines, bus, headers).sortedBy { it.ecu }) {
            if (response.data.firstOrNull() != 0x41) continue
            val decoded = splitMultiPidReply(response.data, group)
            if (decoded == null) {
                // The late reply to an earlier request: this one's reply is still on its way.
                elm.markDesynchronised()
                return emptyMap()
            }
            if (decoded.size >= 2) groupingWorks = true
            for ((pid, value) in decoded) if (pid !in values) values[pid] = value
        }
        return values
    }

    private suspend fun readPidOrNull(pid: Int): PidValue? = try {
        readPid(pid)
    } catch (e: ConnectionLostException) {
        throw e
    } catch (_: ObdException) {
        null
    }

    /** The data of the main ECU's positive reply, or null on any error except a lost connection. */
    private suspend fun dataOrNull(vararg bytes: Int): List<Int>? = try {
        primary(request(*bytes)).data
    } catch (e: ConnectionLostException) {
        throw e
    } catch (_: ObdException) {
        null
    }

    private suspend fun sendOrNull(command: String, timeout: Duration = options.commandTimeout): List<String>? = try {
        send(command, timeout, Target.AllEcus)
    } catch (e: ConnectionLostException) {
        throw e
    } catch (_: ObdException) {
        null
    }

    /** Points the adapter at [to] if needed, then sends [command], as one step. */
    private suspend fun send(command: String, timeout: Duration, to: Target): List<String> = targetLock.withLock {
        pointAt(to)
        elm.sendUnguarded(command, timeout)
    }

    /** Called with [targetLock] held. */
    private suspend fun pointAt(to: Target) {
        val from = target
        if (from == to || (to == Target.AllEcus && from == Target.Custom)) return
        // Until every setting below is confirmed, the adapter's state is unknown (a timeout, or the
        // caller cancelled between two commands).
        target = Target.Unknown
        val customFlowControlWasOn = when (from) {
            Target.AllEcus -> false
            is Target.Module -> !from.address.isStandardPair
            Target.Custom, Target.Unknown -> true
        }
        when (to) {
            Target.AllEcus -> {
                setUp("ATSH${ModuleAddress.FUNCTIONAL_ID.toHex3()}")
                setUp("ATAR")
                if (customFlowControlWasOn) setUpOptional("ATFCSM0")
            }
            is Target.Module -> {
                setUp("ATSH${to.address.requestHex}")
                setUp("ATCRA${to.address.responseHex}")
                if (!to.address.isStandardPair) {
                    // Automatic flow control follows ISO 15765-4, whose ID pairs are 8 apart, so it
                    // may not reach this module. Clones without these commands may then miss
                    // replies longer than one frame.
                    setUpOptional("ATFCSH${to.address.requestHex}")
                    setUpOptional("ATFCSD300000") // clear to send, no block limit, no gap
                    setUpOptional("ATFCSM1")
                } else if (customFlowControlWasOn) {
                    setUpOptional("ATFCSM0")
                }
            }
            Target.Custom, Target.Unknown -> error("Not a target to point at: $to")
        }
        target = to
    }

    /** Sends an AT command that must be accepted. */
    private suspend fun setUp(command: String) {
        val lines = elm.sendUnguarded(command, options.commandTimeout)
        if (lines.none { it.trim() == "OK" }) {
            throw AdapterErrorException(command, lines.joinToString(" / ").ifEmpty { "(empty reply)" })
        }
    }

    /** Sends an AT command that older or clone adapters may not know. */
    private suspend fun setUpOptional(command: String) {
        try {
            elm.sendUnguarded(command, options.commandTimeout)
        } catch (e: ConnectionLostException) {
            throw e
        } catch (_: ObdException) {
            // Not supported: carry on without it.
        }
    }

    /** A typed command the way adapters read it: spaces and case don't matter. */
    private fun normalise(text: String): String = text.filterNot { it.isWhitespace() }.uppercase()

    /** The write guard for typed commands, from [sendRaw] and [elm]. */
    private fun checkWriteAllowed(text: String) {
        if (options.allowWrites) return
        val command = normalise(text)
        requirePlainAscii(command)
        if (isWrite(command) || HIDES_WRITES.matches(command)) throw WriteNotAllowedException(command)
    }

    /** Adapters skip control characters, so one inside a command would hide it from the write guard. */
    private fun requirePlainAscii(command: String) {
        require(command.all { it in '!'..'~' }) { "Commands can only contain plain ASCII characters" }
    }

    private fun isWrite(request: List<Int>): Boolean {
        val service = request.firstOrNull() ?: return false
        // Bit 80 of the session only asks the ECU not to confirm it.
        val programmingSession = service == 0x10 && request.getOrNull(1)?.and(0x7F) == 0x02
        return service in WRITE_SERVICES || programmingSession
    }

    private companion object {
        val ELM_VERSION = Regex("""ELM327\s*v?[\d.]+""", RegexOption.IGNORE_CASE)
        val RESET_TIMEOUT = 5.seconds

        /** SAE J1979 limit for one mode 01 request on CAN (7 data bytes with the service byte). */
        const val MAX_PIDS_PER_REQUEST = 6

        /** Grouping is given up after this many PIDs the ECU only answered on their own. */
        const val MAX_GROUPING_STRIKES = 3

        /**
         * Services that change the car's state: OBD clear codes (04) and on-board tests (08); UDS and
         * KWP2000 ECU reset (11), clear DTCs (14), security access (27), communication control (28),
         * write data (2E, 3B), I/O control (2F, 30), routines (31, 32, 38, 39), downloads, uploads and
         * file transfer (34-38), write memory (3D) and DTC settings (85).
         */
        val WRITE_SERVICES = setOf(
            0x04, 0x08, 0x11, 0x14, 0x27, 0x28, 0x2E, 0x2F, 0x30, 0x31, 0x32,
            0x34, 0x35, 0x36, 0x37, 0x38, 0x39, 0x3B, 0x3D, 0x85,
        )

        /**
         * Adapter commands that carry a message for the car: the keep-alive message (ATWM), flow control
         * data that is a request of its own (single frames start with 0), and OBDLink's commands to send
         * any message once (STPX), repeatedly (STPPMA) or to open a K-line connection (STIFI). They count
         * as writes whatever the message: the guard doesn't read it.
         */
        val TRANSMIT_COMMANDS = listOf("ATWM", "ATFCSD0", "STPX", "STPPMA", "STIFI")

        /** Adapter commands that would break this client's assumptions about the adapter's settings. */
        val UNSAFE_COMMANDS = setOf("ATZ", "ATWS", "ATD", "ATH0", "ATR0")
        val UNSAFE_PREFIXES = listOf("ATSP", "ATTP", "ATPP")

        /**
         * Adapter settings after which the write guard would misread requests: several commands on one line
         * (STBC), raw CAN frames or J1939 (ATCAF0, protocols A to C, and OBDLink's STP presets for them),
         * and new defaults, which can turn those on (ATPP and a number; ATPPS only lists them).
         */
        val HIDES_WRITES = Regex("STBC.*|ATCAF0|AT[ST]PA?[ABC]A?|STP(31|32|4|51|52|61|62).*|ATPP[0-9A-F].*")

        /** AT commands that change where requests go or which replies are shown. */
        val TARGET_AT_PREFIXES = listOf("ATSH", "ATCRA", "ATAR", "ATCF", "ATCM", "ATCP", "ATFC", "ATCEA", "ATTA", "ATSR", "ATRA")

        /** The main ECU's response: the engine has the lowest address (7E8, 18DAF110, 10). */
        fun primary(responses: List<EcuResponse>): EcuResponse = responses.minBy { it.ecu }

        /** Turns a reply without any ECU data into the right exception. */
        fun errorFor(command: String, lines: List<String>): ObdException = when {
            lines.isEmpty() -> AdapterErrorException(command, "(empty reply)")
            lines.any { it.startsWith("NO DATA") } -> NoDataException(command)
            else -> AdapterErrorException(command, lines.joinToString(" / "))
        }

        /**
         * A positive reply to [request]: service + 0x40, and for modes 01, 02 and 09 the same PID.
         * Checking the PID also catches a reply that belongs to a different request.
         */
        fun EcuResponse.isPositiveFor(vararg request: Int): Boolean {
            if (data.firstOrNull() != request[0] + 0x40) return false
            return when (request[0]) {
                0x01, 0x02, 0x09 -> request.size < 2 || data.getOrNull(1) == request[1]
                0x22 -> request.size < 3 || (data.getOrNull(1) == request[1] && data.getOrNull(2) == request[2])
                // UDS sub-functions are echoed (the suppress-reply bit 80 is not).
                0x10, 0x19, 0x3E -> request.size < 2 || data.getOrNull(1) == (request[1] and 0x7F)
                else -> true
            }
        }
    }
}

/** The voltage in an `ATRV` reply, `12.6V`; null if no line is one. */
internal fun parseVoltage(lines: List<String>): Double? = lines.firstNotNullOfOrNull { line ->
    VOLTAGE.matchEntire(line.trim())?.groupValues?.get(1)?.toDoubleOrNull()
}

/** `12.6V`; whole volts and a space before the unit are tolerated. */
private val VOLTAGE = Regex("""(\d{1,2}(?:\.\d{1,2})?) ?V""", RegexOption.IGNORE_CASE)

/** The VIN in a mode 09 PID 02 reply (`49 02 <count> …`); null if it isn't 17 characters. */
internal fun decodeVin(data: List<Int>): String? {
    val vin = data.drop(3).filter { it in 0x21..0x7E }.map { it.toChar() }.joinToString("")
    return vin.takeLast(17).takeIf { it.length == 17 }
}

/**
 * Splits a reply to a multi-PID request, `41 0C 1A F8 0D 39 …`, into decoded values, in any order.
 * Null if its first PID wasn't asked for: a reply to another request. Stops at a byte that isn't a
 * requested PID (padding from some clones) or at a truncated value.
 */
internal fun splitMultiPidReply(data: List<Int>, requested: Collection<Int>): Map<Int, PidValue>? {
    if (data.size >= 2 && data[1] !in requested) return null
    val values = LinkedHashMap<Int, PidValue>()
    var i = 1
    while (i < data.size) {
        val pid = data[i]
        if (pid !in requested) break
        val spec = Pids[pid] ?: break
        val end = i + 1 + spec.byteCount
        if (end > data.size) break
        values[pid] = spec.decode(data.subList(i + 1, end)) ?: break
        i = end
    }
    return values
}
