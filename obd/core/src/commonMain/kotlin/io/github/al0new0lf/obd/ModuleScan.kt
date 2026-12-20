package io.github.al0new0lf.obd

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A module that answered a [scanModules], with what could be read from it. */
public data class ModuleScanResult(
    val address: ModuleAddress,
    /** Null if the module answered none of the identification requests. */
    val identification: ModuleIdentification?,
    /**
     * Null if the module doesn't report fault codes with UDS (an engine ECU that only speaks
     * OBD-II modes 03 / 07, for example), or refused or failed to answer.
     */
    val faultCodes: List<UdsTroubleCode>?,
)

/**
 * Finds which of [candidates] answer, and reads the identification and fault codes of each one.
 *
 * A module counts as present if it answers "tester present" (`3E 00`), even with a refusal. The
 * default candidates are the 8 address pairs ISO 15765-4 reserves for emission-related ECUs (engine,
 * often gearbox, sometimes hybrid or other powertrain modules). Other modules use
 * manufacturer-specific addresses: pass them in [candidates].
 *
 * Only the addresses given are contacted: guessing IDs could send frames to IDs the car uses for
 * normal traffic. The scan reads only; nothing is cleared or changed.
 *
 * [onProgress] is called after each candidate with the number checked so far and the total.
 * Cancelling the calling coroutine stops the scan after the current request.
 *
 * @throws AdapterErrorException if the adapter refuses the commands that point it at a module.
 * @throws IllegalStateException if the car isn't on 11-bit CAN.
 * @throws ConnectionLostException if the link fails.
 */
public suspend fun ObdClient.scanModules(
    candidates: List<ModuleAddress> = ModuleAddress.OBD_ECUS,
    onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> },
): List<ModuleScanResult> {
    val distinct = candidates.distinct()
    val found = mutableListOf<ModuleScanResult>()
    distinct.forEachIndexed { index, address ->
        val module = module(address)
        if (module.answers()) {
            found += ModuleScanResult(
                address = address,
                identification = orNull { module.readIdentification() }?.takeIf { it.hasAnyValue() },
                faultCodes = orNull { module.readFaultCodes() },
            )
        }
        onProgress(index + 1, distinct.size)
    }
    return found
}

/** Probes are answered (or NO DATA is printed by the adapter) well within this. */
private val PROBE_TIMEOUT: Duration = 2.seconds

private suspend fun DiagnosticModule.answers(): Boolean = try {
    request(0x3E, 0x00, timeout = PROBE_TIMEOUT)
    true
} catch (_: NegativeResponseException) {
    true // refused, but it's there
} catch (e: AdapterErrorException) {
    // The adapter refusing AT SH / AT CRA would make every module look absent: report it instead.
    if (e.command.startsWith("AT")) throw e
    false
} catch (e: ConnectionLostException) {
    throw e
} catch (_: ObdException) {
    false // NO DATA, or no reply in time
}

/** [block]'s result, or null on any error except a lost connection or a refused adapter setup. */
private suspend fun <T> orNull(block: suspend () -> T): T? = try {
    block()
} catch (e: ConnectionLostException) {
    throw e
} catch (e: AdapterErrorException) {
    if (e.command.startsWith("AT")) throw e
    null
} catch (_: ObdException) {
    null
}

private fun ModuleIdentification.hasAnyValue(): Boolean =
    listOf(systemName, partNumber, softwareVersion, hardwareNumber, serialNumber).any { it != null }
