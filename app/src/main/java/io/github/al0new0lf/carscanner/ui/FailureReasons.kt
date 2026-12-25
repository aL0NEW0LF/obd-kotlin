package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.obd.AdapterErrorException
import io.github.al0new0lf.obd.EcuNotRespondingException
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanReport
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdException
import io.github.al0new0lf.obd.ObdProtocol
import io.github.al0new0lf.obd.ObdTimeoutException
import io.github.al0new0lf.obd.UnansweredModule

/*
 * Why the car or a module couldn't be reached. "Nothing answered" is about the car (often just the
 * ignition); an unfinished or garbled reply is about the adapter or the bus, and needs other advice.
 */

/**
 * The adapter did its job and heard nothing. `UNABLE TO CONNECT` counts: it is how the automatic
 * protocol search says so, and what a car with the ignition off usually gives.
 */
private val ObdException.nothingAnswered: Boolean
    get() = this is NoDataException || (this is AdapterErrorException && "UNABLE TO CONNECT" in reply)

/**
 * True if every attempt fits a car that is asleep. With the ignition off no module is awake to
 * acknowledge a frame, which the adapter may report as `CAN ERROR` on a fixed protocol; that only
 * counts as silence if the automatic search heard nothing either.
 */
private val EcuNotRespondingException.carIsSilent: Boolean
    get() {
        val searchHeardNothing = attempts.any { it.protocol == ObdProtocol.AUTO && it.error.nothingAnswered }
        return attempts.all { (_, error) ->
            error.nothingAnswered || (searchHeardNothing && error is AdapterErrorException && "CAN ERROR" in error.reply)
        }
    }

/** Why one request failed, as part of a sentence. The adapter's own words are kept as they are. */
fun failureReason(e: ObdException): UiText = when (e) {
    is NoDataException -> uiText(R.string.msg_reason_no_answer)
    is ObdTimeoutException -> uiText(R.string.msg_reason_adapter_unfinished)
    // The prefix is the library's, in English; "replied" already says it.
    is AdapterErrorException -> uiText(R.string.msg_reason_adapter_replied, e.reply.removePrefix("unexpected reply: "))
    else -> rawText(e.message ?: e.javaClass.simpleName)
}

/** The message for a connection that found the adapter but not the car. */
fun carNotReachedMessage(e: EcuNotRespondingException): UiText {
    return when {
        e.carIsSilent -> uiText(R.string.msg_connect_car_silent)
        e.attempts.all { it.error is ObdTimeoutException } -> uiText(R.string.msg_connect_adapter_unfinished)
        else -> {
            // A protocol is tried more than once, usually with the same result.
            val attempts = e.attempts.map { attempt ->
                val protocol = when (attempt.protocol) {
                    ObdProtocol.AUTO -> uiText(R.string.msg_connect_automatic_search)
                    else -> rawText(attempt.protocol.displayName)
                }
                uiText(R.string.msg_connect_attempt, protocol, failureReason(attempt.error))
            }.distinct()
            UiText.Joined(
                listOf(
                    uiText(R.string.msg_connect_car_not_reached),
                    uiText(R.string.msg_connect_attempts, UiText.Joined(attempts, uiText(R.string.code_list_separator))),
                ),
            )
        }
    }
}

/** The same in a few words, for the reconnection messages. */
fun carNotReachedReason(e: EcuNotRespondingException): UiText =
    if (e.carIsSilent) {
        uiText(R.string.msg_reason_car_silent)
    } else {
        // "No answer" next to a real error adds nothing in this short form.
        reasons(e.attempts.map { it.error }.filterNot { it.nothingAnswered })
    }

/**
 * True if the adapter never got as far as reporting that nothing replied, so the scan says nothing
 * about whether there is a module at this address.
 */
val UnansweredModule.notChecked: Boolean
    get() = attempts.none { it.nothingAnswered }

/** Addresses that failed the same way, in the order they were tried. */
data class UnansweredGroup(val reason: UiText, val addresses: List<ModuleAddress>)

fun groupByReason(unanswered: List<UnansweredModule>): List<UnansweredGroup> =
    unanswered.groupBy({ reasons(it.attempts) }, { it.address }).map { (reason, addresses) -> UnansweredGroup(reason, addresses) }

/** What to say above the results of a module scan; null if the results speak for themselves. */
fun moduleScanMessage(report: ModuleScanReport): UiText? = when {
    report.found.isNotEmpty() -> null
    report.unanswered.isNotEmpty() && report.unanswered.all { it.notChecked } -> uiText(R.string.msg_modules_not_checked)
    else -> uiText(R.string.msg_modules_none_answered)
}

private fun reasons(errors: List<ObdException>): UiText =
    UiText.Joined(errors.map(::failureReason).distinct(), uiText(R.string.list_separator))
