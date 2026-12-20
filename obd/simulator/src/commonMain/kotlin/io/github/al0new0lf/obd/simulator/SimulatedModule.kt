package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.encodeDtc
import io.github.al0new0lf.obd.simulator.SimulatedEcu.Reply

/**
 * One control module on the simulated car's diagnostic CAN bus. It answers physical requests sent to
 * [requestId] from [responseId], with the read services of UDS (ISO 14229-1) plus clearing its
 * fault codes. The engine module also answers OBD-II services through [obd].
 *
 * Addresses follow the "request + 8" convention of ISO 15765-4. Outside 7E0-7E7 they are
 * illustrative: real cars use manufacturer-specific layouts.
 */
internal class SimulatedModule(
    val name: String,
    val requestId: Int,
    val responseId: Int,
    private val identifiers: Map<Int, List<Int>>,
    private val memory: FaultMemory,
    private val obd: SimulatedEcu? = null,
    /** Answers fault code reads with "response pending" first, like a busy module. */
    private val slowFaultCodeRead: Boolean = false,
) {
    /** A UDS fault code: the J2012 code, its failure type byte and its status byte. */
    data class Dtc(val code: String, val failureType: Int, val status: Int)

    /** Where a module keeps its fault codes. */
    interface FaultMemory {
        fun codes(nowMs: Long): List<Dtc>
        fun clear(nowMs: Long)
    }

    /** Fault codes of a module that isn't simulated beyond them. */
    class FixedFaultMemory(codes: List<Dtc>) : FaultMemory {
        private val codes = codes.toMutableList()
        override fun codes(nowMs: Long): List<Dtc> = codes.toList()
        override fun clear(nowMs: Long) = codes.clear()
    }

    /**
     * The replies to one request, in order. More than one when the module first answers "response
     * pending" (`7F xx 78`); [Reply.NoData] when it doesn't answer (e.g. suppressed positive reply).
     */
    fun handle(request: List<Int>, nowMs: Long): List<Reply> {
        val service = request.firstOrNull() ?: return listOf(Reply.NoData)
        if (obd != null && service in OBD_SERVICES) return listOf(obd.handle(request, nowMs))
        return when (service) {
            0x10 -> listOf(sessionControl(request))
            0x3E -> listOf(testerPresent(request))
            0x22 -> listOf(readIdentifiers(request))
            0x19 -> {
                val reply = readFaultCodes(request, nowMs)
                if (slowFaultCodeRead && reply is Reply.Positive) {
                    listOf(Reply.Negative(service, NRC_RESPONSE_PENDING), reply)
                } else {
                    listOf(reply)
                }
            }
            0x14 -> listOf(clearFaultCodes(request, nowMs))
            else -> listOf(Reply.Negative(service, NRC_SERVICE_NOT_SUPPORTED))
        }
    }

    private fun sessionControl(request: List<Int>): Reply {
        if (request.size != 2) return Reply.Negative(0x10, NRC_INCORRECT_LENGTH)
        val session = request[1] and 0x7F
        if (session != DEFAULT_SESSION && session != EXTENDED_SESSION) {
            return Reply.Negative(0x10, NRC_SUB_FUNCTION_NOT_SUPPORTED)
        }
        if (request[1] and SUPPRESS_POSITIVE_REPLY != 0) return Reply.NoData
        // P2 server max 50 ms, P2* server max 5 s (in units of 10 ms).
        return Reply.Positive(listOf(0x50, session, 0x00, 0x32, 0x01, 0xF4))
    }

    private fun testerPresent(request: List<Int>): Reply {
        if (request.size != 2) return Reply.Negative(0x3E, NRC_INCORRECT_LENGTH)
        return when (request[1]) {
            0x00 -> Reply.Positive(listOf(0x7E, 0x00))
            SUPPRESS_POSITIVE_REPLY -> Reply.NoData
            else -> Reply.Negative(0x3E, NRC_SUB_FUNCTION_NOT_SUPPORTED)
        }
    }

    /** `22 F1 87 F1 89` -> `62 F1 87 <data> F1 89 <data>`, leaving out identifiers it doesn't have. */
    private fun readIdentifiers(request: List<Int>): Reply {
        if (request.size < 3 || request.size % 2 == 0) return Reply.Negative(0x22, NRC_INCORRECT_LENGTH)
        val data = request.drop(1).chunked(2).flatMap { (high, low) ->
            val did = (high shl 8) or low
            identifiers[did]?.let { listOf(high, low) + it }.orEmpty()
        }
        if (data.isEmpty()) return Reply.Negative(0x22, NRC_REQUEST_OUT_OF_RANGE)
        return Reply.Positive(listOf(0x62) + data)
    }

    private fun readFaultCodes(request: List<Int>, nowMs: Long): Reply {
        if (request.size < 2) return Reply.Negative(0x19, NRC_INCORRECT_LENGTH)
        return when (request[1]) {
            NUMBER_OF_DTC_BY_STATUS_MASK, DTC_BY_STATUS_MASK -> {
                if (request.size != 3) return Reply.Negative(0x19, NRC_INCORRECT_LENGTH)
                val mask = request[2] and STATUS_AVAILABILITY_MASK
                val matching = memory.codes(nowMs).filter { it.status and mask != 0 }
                if (request[1] == NUMBER_OF_DTC_BY_STATUS_MASK) {
                    Reply.Positive(
                        listOf(0x59, request[1], STATUS_AVAILABILITY_MASK, DTC_FORMAT_ISO_15031_6) +
                            listOf(matching.size shr 8, matching.size and 0xFF),
                    )
                } else {
                    Reply.Positive(
                        listOf(0x59, request[1], STATUS_AVAILABILITY_MASK) +
                            matching.flatMap { encodeDtc(it.code) + it.failureType + it.status },
                    )
                }
            }
            else -> Reply.Negative(0x19, NRC_SUB_FUNCTION_NOT_SUPPORTED)
        }
    }

    private fun clearFaultCodes(request: List<Int>, nowMs: Long): Reply {
        if (request.size != 4) return Reply.Negative(0x14, NRC_INCORRECT_LENGTH)
        // Only "all groups" (FF FF FF) is supported, as on most modules.
        if (request.drop(1) != listOf(0xFF, 0xFF, 0xFF)) return Reply.Negative(0x14, NRC_REQUEST_OUT_OF_RANGE)
        memory.clear(nowMs)
        return Reply.Positive(listOf(0x54))
    }

    companion object {
        /** UDS status bits (ISO 14229-1 DTC status byte). */
        const val TEST_FAILED: Int = 0x01
        const val PENDING: Int = 0x04
        const val CONFIRMED: Int = 0x08
        const val TEST_FAILED_SINCE_LAST_CLEAR: Int = 0x20
        const val WARNING_INDICATOR: Int = 0x80

        /** The services an OBD-II engine ECU answers (SAE J1979 modes 01-0A). */
        private val OBD_SERVICES = 0x01..0x0A

        private const val DEFAULT_SESSION = 0x01
        private const val EXTENDED_SESSION = 0x03
        private const val SUPPRESS_POSITIVE_REPLY = 0x80
        private const val NUMBER_OF_DTC_BY_STATUS_MASK = 0x01
        private const val DTC_BY_STATUS_MASK = 0x02
        private const val STATUS_AVAILABILITY_MASK = 0xFF

        /** DTC format identifier 00: two-byte J2012 / ISO 15031-6 code plus a failure type byte. */
        private const val DTC_FORMAT_ISO_15031_6 = 0x00

        private const val NRC_SERVICE_NOT_SUPPORTED = 0x11
        private const val NRC_SUB_FUNCTION_NOT_SUPPORTED = 0x12
        private const val NRC_INCORRECT_LENGTH = 0x13
        private const val NRC_REQUEST_OUT_OF_RANGE = 0x31
        private const val NRC_RESPONSE_PENDING = 0x78

        /**
         * The modules of the demo car: the engine (also the OBD-II ECU, backed by [engine]), and
         * gearbox, ABS, airbag, body and instrument cluster modules. The ABS has a stored wheel speed
         * sensor code and answers fault code reads slowly; the body module remembers a lost
         * communication with the engine.
         */
        fun demoCar(engine: SimulatedEcu): List<SimulatedModule> = listOf(
            SimulatedModule(
                name = "Engine",
                requestId = 0x7E0,
                responseId = 0x7E8,
                identifiers = identification("ENGINE", "SIM0ENG0001", "0410") +
                    (VIN_DID to SimulatedEcu.VIN.map { it.code }),
                memory = engine.faultMemory,
                obd = engine,
            ),
            SimulatedModule(
                name = "Gearbox",
                requestId = 0x7E1,
                responseId = 0x7E9,
                identifiers = identification("GEARBOX", "SIM0TCU0001", "0102"),
                memory = FixedFaultMemory(emptyList()),
            ),
            SimulatedModule(
                name = "ABS / ESP",
                requestId = 0x760,
                responseId = 0x768,
                identifiers = identification("ABS ESP", "SIM0ABS0001", "0230"),
                memory = FixedFaultMemory(
                    listOf(Dtc("C0035", failureType = 0x00, status = CONFIRMED or TEST_FAILED_SINCE_LAST_CLEAR)),
                ),
                slowFaultCodeRead = true,
            ),
            SimulatedModule(
                name = "Airbag",
                requestId = 0x770,
                responseId = 0x778,
                identifiers = identification("AIRBAG", "SIM0ACU0001", "0015"),
                memory = FixedFaultMemory(emptyList()),
            ),
            SimulatedModule(
                name = "Body",
                requestId = 0x750,
                responseId = 0x758,
                identifiers = identification("BODY", "SIM0BCM0001", "0344"),
                memory = FixedFaultMemory(listOf(Dtc("U0100", failureType = 0x00, status = CONFIRMED))),
            ),
            SimulatedModule(
                name = "Instrument cluster",
                requestId = 0x720,
                responseId = 0x728,
                identifiers = identification("CLUSTER", "SIM0IPC0001", "0121"),
                memory = FixedFaultMemory(emptyList()),
            ),
        )

        private const val VIN_DID = 0xF190

        /** The request / reply addresses of [demoCar]'s modules, in the same order. */
        val DEMO_CAR_ADDRESSES: List<ModuleAddress> by lazy {
            demoCar(SimulatedEcu(startMs = 0)).map { ModuleAddress(it.requestId, it.responseId) }
        }

        /** System name (F197), spare part number (F187), software version (F189), serial (F18C). */
        private fun identification(system: String, partNumber: String, software: String): Map<Int, List<Int>> =
            mapOf(
                0xF197 to system,
                0xF187 to partNumber,
                0xF189 to software,
                0xF18C to "SIM" + partNumber.takeLast(4) + "00042",
            ).mapValues { (_, text) -> text.map { it.code } }
    }
}
