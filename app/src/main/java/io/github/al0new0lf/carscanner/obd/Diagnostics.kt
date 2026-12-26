package io.github.al0new0lf.carscanner.obd

import java.net.URLEncoder

/** The adapter report issue form, `.github/ISSUE_TEMPLATE/adapter_report.yml`. */
const val ADAPTER_REPORT_FORM = "https://github.com/aL0NEW0LF/obd-kotlin/issues/new?template=adapter_report.yml"

/** How a connection attempt went, as far as an adapter report needs to know. */
sealed interface SessionOutcome {
    /** Still connecting, or cancelled before it finished. */
    data object Unfinished : SessionOutcome

    data class Connected(val adapterVersion: String, val protocol: String, val lost: Boolean = false) : SessionOutcome

    /** [problem] is what the user was shown; [error] what actually failed (see [errorDetail]). */
    data class Failed(val problem: String, val error: String) : SessionOutcome
}

/**
 * What "Send diagnostics" puts next to the session log: the facts the adapter report form asks for,
 * as message text and as a pre-filled form. Like the log, it holds no VIN and no Bluetooth address.
 *
 * @property hasLog whether a session log comes with it; there is none when the link to the adapter
 *   couldn't even be opened.
 */
data class DiagnosticsReport(val info: SessionLogInfo, val outcome: SessionOutcome, val hasLog: Boolean) {

    val result: String
        get() = when (outcome) {
            SessionOutcome.Unfinished -> "Didn't finish connecting"
            is SessionOutcome.Connected -> if (outcome.lost) "Connected, then lost the connection" else "Connected"
            is SessionOutcome.Failed -> "Doesn't connect"
        }

    val subject: String
        get() = "Adapter report: ${info.adapter}, ${result.replaceFirstChar { it.lowercase() }}"

    /** For the share sheet: mail, chat… The user adds the car, which the app can't know. */
    fun text(): String = buildString {
        details().forEach { (label, value) -> append(label).append(": ").append(value).append('\n') }
        append("Car (make, model, year, engine): \n\n")
        if (hasLog) {
            append("The attached session log holds everything the adapter sent and received, with the VIN masked.\n")
        } else {
            append("No session log: the link to the adapter couldn't be opened.\n")
        }
        append("Adapter report form: ").append(ADAPTER_REPORT_FORM).append('\n')
    }

    /**
     * The adapter report form with its text fields filled in, keyed by field id. The `result`
     * dropdown is left to the user: GitHub documents pre-filling text fields only.
     */
    fun issueUrl(): String {
        val fields = buildMap {
            put("title", subject)
            put("adapter", "${info.adapter} (${info.link})")
            if (outcome is SessionOutcome.Connected) put("protocol", outcome.protocol)
            put("phone", "${info.phone}, Android ${info.android}")
            put("version", "Car Scanner ${info.appVersion}")
            put("notes", details().joinToString("\n") { (label, value) -> "$label: $value" })
        }
        return ADAPTER_REPORT_FORM + fields.entries.joinToString("") { (key, value) -> "&$key=${encode(value)}" }
    }

    private fun details(): List<Pair<String, String>> = buildList {
        add("Result" to result)
        when (outcome) {
            is SessionOutcome.Connected -> {
                add("Adapter reports" to outcome.adapterVersion)
                add("Protocol" to outcome.protocol)
            }
            is SessionOutcome.Failed -> {
                add("Problem" to outcome.problem)
                add("Error" to outcome.error)
            }
            SessionOutcome.Unfinished -> Unit
        }
        add("Adapter" to "${info.adapter} (${info.link})")
        add("Phone" to "${info.phone}, Android ${info.android}")
        add("App" to "Car Scanner ${info.appVersion}")
        add("Date" to info.date.toString())
    }

    // URLEncoder writes spaces as "+", which isn't a space everywhere in a query. The charset goes by
    // name: the overload that takes a Charset needs Android 13.
    private fun encode(value: String) = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
}

private val BLUETOOTH_ADDRESS = Regex("\\b[0-9A-Fa-f]{2}([:-][0-9A-Fa-f]{2}){5}\\b")

/**
 * The exception chain behind a failed connection, for the maintainer: the message the user sees is
 * written for drivers. Bluetooth addresses are masked: some stacks put them in their messages.
 */
fun errorDetail(e: Throwable): String =
    generateSequence(e) { it.cause }.take(4)
        .joinToString(" <- ") { "${it.javaClass.simpleName}: ${it.message ?: "(no message)"}" }
        .replace(BLUETOOTH_ADDRESS, "XX:XX:XX:XX:XX:XX")
