package io.github.al0new0lf.carscanner.obdb

import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.NegativeResponseException
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.signalsets.Signal
import io.github.al0new0lf.obd.signalsets.SignalCommand
import io.github.al0new0lf.obd.signalsets.SignalSet
import io.github.al0new0lf.obd.signalsets.readSignals

/** A value read with an OBDb definition, ready to show. */
data class CarDataValue(
    /** The signal's place in the OBDb's tree, e.g. "Engine.DPF"; empty if it has none. */
    val path: String,
    val name: String,
    /** Null when the car answered without a value for it. */
    val text: String?,
    val unit: String,
    /** From a definition the OBDb marks as still being worked out: may be wrong. */
    val unverified: Boolean,
)

/** "Engine" for "Engine.DPF"; what the user picks to read. */
val Signal.category: String get() = categoryOf(path.orEmpty())

fun categoryOf(path: String): String = path.substringBefore('.').ifBlank { OTHER_CATEGORY }

/** For signals the OBDb files under no path. */
const val OTHER_CATEGORY = "Other"

/** "Engine › DPF": how a path is shown. */
fun pathLabel(path: String): String = path.split('.').filter { it.isNotBlank() }.joinToString(" › ").ifEmpty { OTHER_CATEGORY }

/** The signals worth showing: the OBDb hides those that only feed other signals. */
private fun SignalCommand.shownSignals(): List<Signal> = signals.filter { !it.hidden }

/** The categories of [set]'s readable signals for [modelYear], sorted, with how many signals each has. */
fun readableCategories(set: SignalSet, modelYear: Int?, includeUnverified: Boolean): Map<String, Int> =
    readableCommands(set, modelYear, includeUnverified, categories = null)
        .flatMap { it.shownSignals() }
        .groupingBy { it.category }
        .eachCount()
        .toSortedMap()

/**
 * The commands of [set] this app can send for a car of [modelYear] that have something to show in
 * [categories] (all of them when null): 11-bit CAN addressing only, unverified ones only on request.
 */
fun readableCommands(
    set: SignalSet,
    modelYear: Int?,
    includeUnverified: Boolean,
    categories: Set<String>?,
): List<SignalCommand> = set.commandsFor(modelYear).filter { command ->
    command.address != null &&
        (includeUnverified || !command.debug) &&
        command.shownSignals().any { categories == null || it.category in categories }
}

/**
 * What the car showed it doesn't have during this connection, so reading again doesn't spend time on
 * it: modules that never answer, and requests a module refused. Start a new one for each connection.
 */
class CarDataMemory {
    internal val absentModules = mutableSetOf<ModuleAddress>()
    internal val refused = mutableSetOf<SignalCommand>()

    fun skips(command: SignalCommand): Boolean = command in refused || command.address in absentModules
}

/** How a read went: requests answered, refused by a module, sent to a module that didn't answer, and skipped. */
data class CarDataSummary(val answered: Int, val refused: Int, val noAnswer: Int, val skipped: Int)

/**
 * Sends each of [commands] and reports the values of every command that answered through [onValues],
 * as they come. Reading only: [readSignals] sends nothing but read requests and session changes, and
 * the client's write guard still applies.
 *
 * A module that doesn't answer once is taken as missing for the rest of the connection (see
 * [memory]); one that refuses a request is still asked the others.
 *
 * @throws IllegalStateException if the car isn't on 11-bit CAN.
 * @throws io.github.al0new0lf.obd.ObdException for anything else that stops the read, e.g. a lost
 *   connection or an adapter that refuses the commands needed to address a module.
 */
suspend fun readCarData(
    client: ObdClient,
    commands: List<SignalCommand>,
    memory: CarDataMemory,
    onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    onValues: (List<CarDataValue>) -> Unit,
): CarDataSummary {
    var answered = 0
    var refused = 0
    var noAnswer = 0
    var skipped = 0
    commands.forEachIndexed { index, command ->
        if (memory.skips(command)) {
            skipped++
        } else {
            try {
                val shown = command.shownSignals().toSet()
                val values = client.readSignals(command).filter { it.signal in shown }
                answered++
                onValues(
                    values.map {
                        CarDataValue(
                            path = it.signal.path.orEmpty(),
                            name = it.signal.name,
                            text = it.text,
                            unit = it.signal.unitSymbol,
                            unverified = command.debug,
                        )
                    },
                )
            } catch (_: NoDataException) {
                noAnswer++
                command.address?.let { memory.absentModules += it }
            } catch (_: NegativeResponseException) {
                refused++
                memory.refused += command
            }
        }
        onProgress(index + 1, commands.size)
    }
    return CarDataSummary(answered, refused, noAnswer, skipped)
}
