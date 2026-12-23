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
 * An address where no module answered a [scanModulesWithReport].
 *
 * @property attempts why each probe failed, in order: [NoDataException] if the adapter reported that
 *   nothing replied, [ObdTimeoutException] if the adapter itself didn't finish its reply, or
 *   [AdapterErrorException] for a bus error or an unusable reply. Only the first says something
 *   about the car, and even then the module may exist: at another address, or behind a gateway that
 *   doesn't forward the request.
 */
public data class UnansweredModule(val address: ModuleAddress, val attempts: List<ObdException>)

/** The outcome of a [scanModulesWithReport]: each candidate is in one of the two lists. */
public data class ModuleScanReport(
    /** The modules that answered. */
    val found: List<ModuleScanResult>,
    /** The addresses that didn't, and why. */
    val unanswered: List<UnansweredModule>,
)

/**
 * Like [scanModulesWithReport], for callers that only need the modules that answered.
 *
 * @throws AdapterErrorException if the adapter refuses the commands that point it at a module.
 * @throws IllegalStateException if the car isn't on 11-bit CAN.
 * @throws ConnectionLostException if the link fails.
 */
public suspend fun ObdClient.scanModules(
    candidates: List<ModuleAddress> = ModuleAddress.OBD_ECUS,
    onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> },
): List<ModuleScanResult> = scanModulesWithReport(candidates, onProgress).found

/**
 * Finds which of [candidates] answer, and reads the identification and fault codes of each one. For
 * the others, the report says why each probe failed.
 *
 * A module counts as present if it answers "tester present" (`3E 00`), even with a refusal. An
 * address that doesn't answer is asked once more, since a reply can get lost. The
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
public suspend fun ObdClient.scanModulesWithReport(
    candidates: List<ModuleAddress> = ModuleAddress.OBD_ECUS,
    onProgress: (checked: Int, total: Int) -> Unit = { _, _ -> },
): ModuleScanReport {
    val distinct = candidates.distinct()
    val found = mutableListOf<ModuleScanResult>()
    val unanswered = mutableListOf<UnansweredModule>()
    distinct.forEachIndexed { index, address ->
        val module = module(address)
        val failures = module.probe()
        if (failures == null) {
            found += ModuleScanResult(
                address = address,
                identification = orNull { module.readIdentification() }?.takeIf { it.hasAnyValue() },
                faultCodes = orNull { module.readFaultCodes() },
            )
        } else {
            unanswered += UnansweredModule(address, failures)
        }
        onProgress(index + 1, distinct.size)
    }
    return ModuleScanReport(found, unanswered)
}

/** Probes are answered (or NO DATA is printed by the adapter) well within this. */
private val PROBE_TIMEOUT: Duration = 2.seconds

private const val PROBE_ATTEMPTS = 2

/** Null if the module answers, otherwise why each attempt failed. */
private suspend fun DiagnosticModule.probe(): List<ObdException>? {
    val failures = mutableListOf<ObdException>()
    repeat(PROBE_ATTEMPTS) {
        try {
            request(0x3E, 0x00, timeout = PROBE_TIMEOUT)
            return null
        } catch (_: NegativeResponseException) {
            return null // refused, but it's there
        } catch (e: ConnectionLostException) {
            throw e
        } catch (e: ObdException) {
            // The adapter refusing AT SH / AT CRA would make every module look absent: report it instead.
            if (e is AdapterErrorException && e.command.startsWith("AT")) throw e
            failures += e
        }
    }
    return failures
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
