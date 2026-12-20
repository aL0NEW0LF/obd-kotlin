package io.github.al0new0lf.obd.signalsets

import io.github.al0new0lf.obd.NegativeResponseException
import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdClient

/**
 * Sends [command] to its module and decodes every signal in the reply, in the command's order.
 *
 * When the command needs a diagnostic session, the module is switched to it first, and back to
 * [SignalCommand.sessionAfter] afterwards when the file names one. The programming session is
 * refused by the client's write guard like any other state change. Only read services are sent.
 *
 * @throws IllegalArgumentException if this library can't send the command ([SignalCommand.address] is null).
 * @throws io.github.al0new0lf.obd.NoDataException if the module doesn't answer.
 * @throws io.github.al0new0lf.obd.NegativeResponseException if it refuses.
 * @throws IllegalStateException if the car isn't on 11-bit CAN.
 * @throws io.github.al0new0lf.obd.ConnectionLostException if the link fails.
 */
public suspend fun ObdClient.readSignals(command: SignalCommand): List<SignalValue> {
    val address = requireNotNull(command.address) {
        "Can't send ${command.header} ${command.request.joinToString("") { it.toHex2() }}: unsupported addressing"
    }
    val module = module(address)
    command.diagnosticSession?.let { module.request(0x10, it) }
    val reply = try {
        module.request(*command.request.toIntArray())
    } finally {
        command.sessionAfter?.let { session ->
            // Best effort: a module left in a session goes back to the default one by itself.
            try {
                module.request(0x10, session)
            } catch (_: NoDataException) {
            } catch (_: NegativeResponseException) {
            }
        }
    }
    // The positive reply echoes the service (+ 0x40) and the identifier before the data.
    val data = reply.drop(command.request.size)
    return command.signals.map { it.decode(data) }
}

private fun Int.toHex2(): String = toString(16).uppercase().padStart(2, '0')
