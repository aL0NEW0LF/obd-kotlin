package io.github.al0new0lf.obd

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The CAN identifiers of one control module on an 11-bit CAN bus: requests are sent to [request],
 * replies come from [response]. For example the engine ECU is `7E0` / `7E8`; other modules use
 * manufacturer-specific pairs.
 */
public data class ModuleAddress(val request: Int, val response: Int) {
    init {
        require(request in 0..0x7FF && response in 0..0x7FF) { "11-bit CAN IDs are 000..7FF" }
        require(request != FUNCTIONAL_ID) { "7DF is the functional address of all ECUs, not one module" }
    }

    /**
     * ISO 15765-4 pairs each reply ID with the request ID 8 below it, which is what the adapter's
     * automatic flow control assumes. Other pairs need flow control set up by hand.
     */
    internal val isStandardPair: Boolean get() = response - request == 8

    internal val requestHex: String get() = request.toHex3()
    internal val responseHex: String get() = response.toHex3()

    /** `760/768`. */
    override fun toString(): String = "$requestHex/$responseHex"

    public companion object {
        /** The engine ECU's address pair, defined by ISO 15765-4 for OBD-II. */
        public val ENGINE: ModuleAddress = ModuleAddress(0x7E0, 0x7E8)

        /**
         * The 8 address pairs ISO 15765-4 reserves for emission-related ECUs, 7E0 / 7E8 to 7E7 / 7EF.
         * Which module sits at each one (after the engine at 7E0) depends on the car.
         */
        public val OBD_ECUS: List<ModuleAddress> = (0..7).map { ModuleAddress(0x7E0 + it, 0x7E8 + it) }

        internal const val FUNCTIONAL_ID = 0x7DF
    }
}

/** UDS diagnostic sessions (ISO 14229-1). The programming session is left out on purpose. */
public enum class UdsSession(public val id: Int) {
    /** The session a module is in after power-up; reading identifiers and fault codes works here. */
    DEFAULT(0x01),

    /**
     * Unlocks more services on many modules. The module drops back to [DEFAULT] after a few seconds
     * without requests, so send [DiagnosticModule.testerPresent] regularly while it is needed.
     */
    EXTENDED(0x03),
}

/** The ISO 14229-1 status byte of a fault code. */
public data class DtcStatus(val bits: Int) {
    /** The most recent test failed. */
    public val testFailed: Boolean get() = bits and 0x01 != 0

    /** A test failed during the current operation cycle. */
    public val testFailedThisCycle: Boolean get() = bits and 0x02 != 0

    /** Failed during the current or last operation cycle, not confirmed yet. */
    public val pending: Boolean get() = bits and 0x04 != 0

    /** Confirmed: stored in the module's fault memory. */
    public val confirmed: Boolean get() = bits and 0x08 != 0

    /** The test hasn't completed since the codes were last cleared. */
    public val testNotCompletedSinceClear: Boolean get() = bits and 0x10 != 0

    /** A test failed at least once since the codes were last cleared. */
    public val testFailedSinceClear: Boolean get() = bits and 0x20 != 0

    /** The test hasn't completed during the current operation cycle. */
    public val testNotCompletedThisCycle: Boolean get() = bits and 0x40 != 0

    /** The module asks for a warning lamp to be on. */
    public val warningIndicator: Boolean get() = bits and 0x80 != 0
}

/**
 * A fault code read from a module with UDS.
 *
 * @property code the first two bytes as a J2012 code, e.g. `C0035`. Codes from the `1` and `3`
 *   ranges (`P1xxx`, `B1xxx`…) are manufacturer-specific.
 * @property failureType the third byte: what kind of failure (ISO 14229-1 / J2012 failure type).
 */
public data class UdsTroubleCode(val code: String, val failureType: Int, val status: DtcStatus)

/**
 * What a module says about itself (UDS identifiers from ISO 14229-1). Each value is null if the
 * module doesn't provide it. Text values are decoded as ASCII; values that aren't text are given
 * as hex.
 *
 * The VIN (identifier F190) is not part of this on purpose: it is personal data and not needed to
 * tell modules apart. Read it with [DiagnosticModule.readIdentifier] if you really need it.
 */
public data class ModuleIdentification(
    /** F197, e.g. "ABS ESP". */
    val systemName: String?,
    /** F187: the manufacturer's spare part number. */
    val partNumber: String?,
    /** F189: the software version. */
    val softwareVersion: String?,
    /** F191: the hardware number. */
    val hardwareNumber: String?,
    /** F18C: the module's serial number. */
    val serialNumber: String?,
)

/**
 * One control module (engine, gearbox, ABS, airbag…) reached with physical addressing on an
 * 11-bit CAN bus, using UDS (ISO 14229-1). Get one with [ObdClient.module].
 *
 * ```
 * val abs = client.module(ModuleAddress(0x760, 0x768))
 * val id = abs.readIdentification()
 * val codes = abs.readFaultCodes()
 * ```
 *
 * Requests are queued with the client's other requests. Before each one, the client points the
 * adapter at this module if it isn't already (`AT SH`, `AT CRA` and, for pairs that aren't 8 apart,
 * custom flow control), and OBD-II requests point it back at all ECUs. So a module request never
 * mixes with live data being polled at the same time.
 *
 * Every function throws [NoDataException] if the module doesn't answer, [NegativeResponseException]
 * if it refuses, [IllegalStateException] if the car isn't on 11-bit CAN, and [ConnectionLostException]
 * if the link fails.
 */
public class DiagnosticModule internal constructor(
    private val client: ObdClient,
    public val address: ModuleAddress,
) {
    /**
     * Sends any request to this module, e.g. `request(0x22, 0xF1, 0x87)`, and returns its positive
     * reply, starting with the response service byte. Requests that change the car's state need
     * [ObdOptions.allowWrites].
     */
    public suspend fun request(vararg bytes: Int, timeout: Duration = client.options.commandTimeout): List<Int> {
        val responses = client.requestModule(address, bytes, timeout)
        // With headers on, the receive filter only lets this module's replies through.
        return (responses.firstOrNull { it.ecu == address.responseHex } ?: responses.first()).data
    }

    /** Switches the module to [session]. */
    public suspend fun startSession(session: UdsSession) {
        request(0x10, session.id)
    }

    /** Tells the module a tester is still there, so it stays in a non-default session. */
    public suspend fun testerPresent() {
        request(0x3E, 0x00)
    }

    /** Reads data identifier [identifier] (UDS service 22), e.g. `0xF187`, and returns its data bytes. */
    public suspend fun readIdentifier(identifier: Int): List<Int> {
        require(identifier in 0..0xFFFF) { "Data identifiers are 0000..FFFF" }
        return request(0x22, identifier shr 8, identifier and 0xFF).drop(3)
    }

    /**
     * Reads the module's name, part number, software and hardware numbers and serial number, one
     * identifier at a time (many modules refuse several in one request). An identifier the module
     * refuses or doesn't answer is null; [NoDataException] only if it answered none of them.
     */
    public suspend fun readIdentification(): ModuleIdentification {
        var answered = false
        suspend fun text(identifier: Int): String? = try {
            decodeIdentifierText(readIdentifier(identifier)).also { answered = true }
        } catch (_: NegativeResponseException) {
            answered = true
            null
        } catch (_: NoDataException) {
            null // some modules stay silent instead of refusing
        }

        val identification = ModuleIdentification(
            systemName = text(SYSTEM_NAME),
            partNumber = text(SPARE_PART_NUMBER),
            softwareVersion = text(SOFTWARE_VERSION),
            hardwareNumber = text(HARDWARE_NUMBER),
            serialNumber = text(SERIAL_NUMBER),
        )
        if (!answered) throw NoDataException("22F197")
        return identification
    }

    /**
     * Reads the fault codes whose status matches [statusMask] (UDS service 19, sub-function 02).
     * The default `0xFF` returns every code the module reports.
     */
    public suspend fun readFaultCodes(statusMask: Int = 0xFF): List<UdsTroubleCode> {
        require(statusMask in 0..0xFF) { "The status mask is one byte" }
        return parseUdsFaultCodes(request(0x19, 0x02, statusMask))
    }

    /** Clears every fault code of this module (UDS service 14, all groups). Requires [ObdOptions.allowWrites]. */
    public suspend fun clearFaultCodes() {
        request(0x14, 0xFF, 0xFF, 0xFF, timeout = maxOf(client.options.commandTimeout, 10.seconds))
    }

    override fun toString(): String = "DiagnosticModule($address)"

    private companion object {
        const val SPARE_PART_NUMBER = 0xF187
        const val SOFTWARE_VERSION = 0xF189
        const val SERIAL_NUMBER = 0xF18C
        const val HARDWARE_NUMBER = 0xF191
        const val SYSTEM_NAME = 0xF197
    }
}

/** `59 02 <availability> (<3 DTC bytes> <status>)*` -> codes; groups of all-zero DTC bytes are skipped. */
internal fun parseUdsFaultCodes(data: List<Int>): List<UdsTroubleCode> =
    data.drop(3).chunked(4)
        .filter { it.size == 4 }
        .mapNotNull { (high, low, failureType, status) ->
            decodeDtc(high, low)?.let { UdsTroubleCode(it, failureType, DtcStatus(status)) }
        }

/**
 * An identifier's value as text: ASCII without the padding modules add (spaces, 00 or FF bytes),
 * or hex if it isn't text. Null if empty.
 */
internal fun decodeIdentifierText(data: List<Int>): String? {
    val trimmed = data.dropWhile { it.isPadding() }.dropLastWhile { it.isPadding() }
    if (trimmed.isEmpty()) return null
    return if (trimmed.all { it in 0x20..0x7E }) {
        trimmed.map { it.toChar() }.joinToString("").trim().ifEmpty { null }
    } else {
        trimmed.joinToString("") { it.toHex2() }
    }
}

private fun Int.isPadding(): Boolean = this == 0x00 || this == 0xFF || this == 0x20

/** "7E0", "760": three upper-case hex digits, as an 11-bit CAN ID. */
internal fun Int.toHex3(): String = toString(16).uppercase().padStart(3, '0')
