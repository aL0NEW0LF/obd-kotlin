package io.github.al0new0lf.obd.signalsets

import io.github.al0new0lf.obd.ModuleAddress
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * An OBDb signal set: the requests a car's modules answer beyond standard OBD-II, and how to decode
 * the values in their replies. Read one with [parse]; the files are the JSON files in `signalsets/v3` of the
 * make-and-model repositories at https://github.com/OBDb (licensed CC BY-SA 4.0 by the OBDb
 * contributors, who ask to be told before a product using them launches).
 *
 * Not every command can be sent by this library: see [SignalCommand.address].
 */
public class SignalSet(
    /** Every command in the file, in its order, including those for other model years. */
    public val commands: List<SignalCommand>,
    /** The kind of module behind each request header, see [moduleType]. */
    public val modules: List<ModuleEntry>,
) {
    /** The commands for a car of [modelYear]: those without a year filter, and those whose filter matches it. */
    public fun commandsFor(modelYear: Int?): List<SignalCommand> =
        commands.filter { it.years?.matches(modelYear) ?: true }

    /**
     * The kind of module [command] is sent to ("engine", "transmission", "gateway"…), or null if the
     * file doesn't say. Of the entries for its header, the most specific one that matches wins.
     */
    public fun moduleType(command: SignalCommand, modelYear: Int?): String? = modules
        .filter { entry ->
            entry.header.equals(command.header, ignoreCase = true) &&
                (entry.extendedAddress == null || entry.extendedAddress.equals(command.extendedAddress, ignoreCase = true)) &&
                (entry.receiveAddress == null || entry.receiveAddress.equals(command.receiveAddress, ignoreCase = true)) &&
                (entry.years == null || entry.years.matches(modelYear))
        }
        .maxByOrNull { listOfNotNull(it.extendedAddress, it.receiveAddress, it.years).size }
        ?.type

    public companion object {
        /**
         * Reads a signal set from its JSON text. Commands for services this library doesn't know are
         * left out, so a file written for a newer schema still loads.
         *
         * @throws IllegalArgumentException if [json] isn't a signal set.
         */
        public fun parse(json: String): SignalSet {
            val root = try {
                Json.parseToJsonElement(json).jsonObject
            } catch (e: IllegalArgumentException) {
                throw IllegalArgumentException("Not a signal set: ${e.message}", e)
            }
            val commands = root.array("commands")?.mapNotNull { parseCommand(it.jsonObject) }
                ?: throw IllegalArgumentException("Not a signal set: no \"commands\"")
            val modules = root.array("ecu").orEmpty().map { element ->
                val entry = element.jsonObject
                ModuleEntry(
                    header = entry.requireString("hdr"),
                    extendedAddress = entry.string("eax"),
                    receiveAddress = entry.string("rax"),
                    years = entry.obj("filter")?.let(::parseFilter),
                    type = entry.requireString("type"),
                )
            }
            return SignalSet(commands, modules)
        }

        private fun parseCommand(command: JsonObject): SignalCommand? {
            val cmd = command.obj("cmd") ?: throw IllegalArgumentException("A command has no \"cmd\"")
            val (serviceKey, identifier) = cmd.entries.singleOrNull()
                ?: throw IllegalArgumentException("A command's \"cmd\" must name one service")
            val service = SERVICES[serviceKey] ?: return null
            return SignalCommand(
                header = command.requireString("hdr"),
                receiveAddress = command.string("rax"),
                extendedAddress = command.string("eax"),
                service = service,
                identifier = identifier.jsonPrimitive.content.toInt(16),
                refreshSeconds = command.number("freq") ?: throw IllegalArgumentException("A command has no \"freq\""),
                diagnosticSession = command.string("din")?.toInt(16),
                sessionAfter = command.string("dout")?.toInt(16),
                protocol = command.string("proto"),
                years = command.obj("filter")?.let(::parseFilter),
                debug = command.boolean("dbg") ?: false,
                signals = command.array("signals").orEmpty().map { parseSignal(it.jsonObject) },
            )
        }

        private fun parseSignal(signal: JsonObject): Signal {
            val fmt = signal.obj("fmt") ?: throw IllegalArgumentException("A signal has no \"fmt\"")
            val offset = fmt.int("bix") ?: 0
            val length = fmt.int("len") ?: throw IllegalArgumentException("A signal has no \"len\"")
            val map = fmt.obj("map")
            val format = if (map != null) {
                SignalFormat.Enumerated(
                    bitOffset = offset,
                    bitLength = length,
                    values = map.entries.associate { (raw, value) ->
                        // An entry is either the text or {"value": text, "description": …}.
                        val text = (value as? JsonObject)?.string("value") ?: value.jsonPrimitive.content
                        raw.toLong() to text
                    },
                )
            } else {
                SignalFormat.Scaled(
                    bitOffset = offset,
                    bitLength = length,
                    lsbFirst = fmt.boolean("blsb") ?: false,
                    signed = fmt.boolean("sign") ?: false,
                    min = fmt.number("min") ?: 0.0,
                    max = fmt.number("max") ?: throw IllegalArgumentException("A signal has no \"max\""),
                    add = fmt.number("add") ?: 0.0,
                    mul = fmt.number("mul") ?: 1.0,
                    div = fmt.number("div") ?: 1.0,
                    unit = fmt.requireString("unit"),
                    nullMin = fmt.number("nullmin"),
                    nullMax = fmt.number("nullmax"),
                )
            }
            return Signal(
                id = signal.requireString("id"),
                name = signal.requireString("name"),
                description = signal.string("description"),
                path = signal.string("path"),
                hidden = signal.boolean("hidden") ?: false,
                suggestedMetric = signal.string("suggestedMetric"),
                format = format,
            )
        }

        private fun parseFilter(filter: JsonObject) = YearFilter(
            from = filter.int("from"),
            to = filter.int("to"),
            years = filter.array("years").orEmpty().mapNotNull { it.jsonPrimitive.intOrNull }.toSet(),
        )

        private val SERVICES = mapOf("01" to 0x01, "21" to 0x21, "22" to 0x22)
    }
}

/** Names the kind of module behind a request header (the file's `ecu` list). */
public data class ModuleEntry(
    val header: String,
    val extendedAddress: String?,
    val receiveAddress: String?,
    val years: YearFilter?,
    /** "engine", "transmission", "abs", "gateway"… */
    val type: String,
)

/**
 * One request and the signals its reply holds.
 *
 * Headers and addresses are kept as the file writes them, in hex: 3 digits for an 11-bit CAN
 * header, 4 for a 29-bit one.
 */
public data class SignalCommand(
    val header: String,
    /** The CAN ID the reply comes from; null if the file doesn't say. */
    val receiveAddress: String?,
    /** ISO 15765-4 extended address; null for normal addressing. */
    val extendedAddress: String?,
    /** 0x01 (OBD-II), 0x21 (KWP read by local identifier) or 0x22 (UDS read by identifier). */
    val service: Int,
    /** The PID, local identifier or data identifier. */
    val identifier: Int,
    /** How often its values are worth reading again, in seconds. */
    val refreshSeconds: Double,
    /** The diagnostic session (UDS service 10) the module must be in first, e.g. 0x03; null for none. */
    val diagnosticSession: Int?,
    /** The session to switch back to afterwards; null to leave it. */
    val sessionAfter: Int?,
    /** "15765-4-11bit", "15765-4-29bit", "14230", "9141-2"; null when the file doesn't say (CAN). */
    val protocol: String?,
    /** The model years it applies to; null for all. */
    val years: YearFilter?,
    /** Its values are still being verified by the OBDb contributors. */
    val debug: Boolean,
    val signals: List<Signal>,
) {
    /** The request bytes, e.g. `22 20 2F`. */
    public val request: List<Int>
        get() = if (service == 0x22) {
            listOf(service, identifier shr 8, identifier and 0xFF)
        } else {
            listOf(service, identifier)
        }

    /**
     * Where this library sends the command: an 11-bit CAN request / reply pair. Null if it can't:
     * 29-bit headers, extended addressing and K-line commands aren't supported, the functional
     * header 7DF doesn't reach one module, and the VIN (22 F190) is never read this way because it
     * is personal data.
     */
    public val address: ModuleAddress?
        get() {
            if (extendedAddress != null || header.length != 3) return null
            if (protocol != null && protocol != "15765-4-11bit") return null
            if (service == 0x22 && identifier == VIN_IDENTIFIER) return null
            val request = header.toIntOrNull(16) ?: return null
            // Without a reply address, only the ISO 15765-4 pairs (7E0 -> 7E8…) are known.
            val response = receiveAddress?.toIntOrNull(16)
                ?: if (request in 0x7E0..0x7E7) request + 8 else return null
            if (request == 0x7DF || request > 0x7FF || response > 0x7FF || request == response) return null
            return ModuleAddress(request, response)
        }

    private companion object {
        const val VIN_IDENTIFIER = 0xF190
    }
}

/**
 * Model years: [from] to [to] inclusive, and any of [years]. When [from] is after [to], it means the
 * years outside the gap between them: up to [to], and from [from] on.
 */
public data class YearFilter(val from: Int?, val to: Int?, val years: Set<Int> = emptySet()) {
    /** False for an unknown model year: a filtered command isn't for every car. */
    public fun matches(modelYear: Int?): Boolean {
        if (modelYear == null) return false
        if (modelYear in years) return true
        return when {
            from != null && to != null ->
                if (from <= to) modelYear in from..to else modelYear >= from || modelYear <= to
            from != null -> modelYear >= from
            to != null -> modelYear <= to
            else -> false
        }
    }
}

private fun JsonObject.obj(key: String): JsonObject? = (this[key] as? JsonObject)
private fun JsonObject.array(key: String): JsonArray? = (this[key] as? JsonArray)
private fun JsonObject.primitive(key: String): JsonPrimitive? = this[key] as? JsonPrimitive
private fun JsonObject.string(key: String): String? = primitive(key)?.takeIf { it.isString }?.content
private fun JsonObject.number(key: String): Double? = primitive(key)?.doubleOrNull
private fun JsonObject.int(key: String): Int? = primitive(key)?.intOrNull
private fun JsonObject.boolean(key: String): Boolean? = primitive(key)?.booleanOrNull
private fun JsonObject.requireString(key: String): String =
    string(key) ?: throw IllegalArgumentException("Missing \"$key\" in $this")
