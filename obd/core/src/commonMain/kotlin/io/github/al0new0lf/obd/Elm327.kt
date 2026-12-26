package io.github.al0new0lf.obd

import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Low-level ELM327 driver: sends one text command at a time and returns the reply lines.
 *
 * - **Serialised:** concurrent callers are queued; only one command is on the wire at a time.
 * - **Cancellation-safe:** once a command has been sent, its reply is read up to the `>` prompt even
 *   if the caller is cancelled. Otherwise the unread reply would be taken as the answer to the next
 *   command, and every reply after it would be shifted by one.
 * - **Timeout recovery:** if the prompt doesn't arrive in time, a late reply is swallowed before the
 *   next command is sent.
 *
 * Most apps use [ObdClient], which builds on this class and checks what its own driver, [ObdClient.elm],
 * sends. A driver created without a client has no write guard: it sends whatever it is given.
 */
public class Elm327 internal constructor(
    private val transport: ObdTransport,
    /** Throws if [send] must not send this command. */
    private val guard: (command: String) -> Unit,
) : AutoCloseable {

    public constructor(transport: ObdTransport) : this(transport, guard = {})

    private val mutex = Mutex()
    private val buffer = ByteArray(512)

    /** Set after a timeout: the reply to the timed-out command may still arrive. */
    @Volatile
    private var desynchronised = false

    /**
     * Sends [command] (e.g. `ATZ`, `010C`) and returns the non-empty reply lines, without the echo,
     * the `>` prompt and progress lines such as `SEARCHING...`. Adapter messages such as `NO DATA`
     * are returned as lines: interpreting them is up to the caller (see [ObdClient]).
     *
     * @throws ObdTimeoutException if the reply isn't complete within [timeout].
     * @throws ConnectionLostException if the link is gone.
     * @throws WriteNotAllowedException from [ObdClient.elm], for a command that can change the car's
     *   state, unless [ObdOptions.allowWrites] is set.
     */
    public suspend fun send(command: String, timeout: Duration = DEFAULT_TIMEOUT): List<String> {
        guard(command)
        return sendUnguarded(command, timeout)
    }

    /** For [ObdClient], which checks requests itself and has to set the adapter up. */
    internal suspend fun sendUnguarded(command: String, timeout: Duration): List<String> {
        require(command.none { it == '\r' || it == '\n' }) { "Send one command at a time, without CR" }
        return mutex.withLock {
            withContext(NonCancellable) { exchange(command, timeout) }
        }
    }

    /**
     * Called when a reply turned out to belong to another request: a late reply may still be on its
     * way, so it is swallowed before the next command.
     */
    internal fun markDesynchronised() {
        desynchronised = true
    }

    /** Closes the transport. */
    override fun close() {
        transport.close()
    }

    private suspend fun exchange(command: String, timeout: Duration): List<String> {
        if (desynchronised) {
            // Swallow the late reply to the command that timed out, if it comes.
            withTimeoutOrNull(RESYNC_WAIT) { readUntilPrompt() }
            desynchronised = false
        }
        transport.write("$command\r".encodeToByteArray())
        val reply = withTimeoutOrNull(timeout) { readUntilPrompt() }
        if (reply == null) {
            desynchronised = true
            throw ObdTimeoutException(command)
        }
        return replyLines(reply, command)
    }

    private suspend fun readUntilPrompt(): String {
        val reply = StringBuilder()
        while (true) {
            val count = transport.read(buffer)
            if (count < 0) throw ConnectionLostException()
            if (count == 0) {
                delay(1.milliseconds) // misbehaving transport: stay cancellable
                continue
            }
            for (i in 0 until count) {
                val c = (buffer[i].toInt() and 0xFF).toChar()
                if (c == '>') return reply.toString()
                if (c != '\u0000') reply.append(c) // some clones send NUL bytes
            }
        }
    }

    public companion object {
        /** Default time to wait for the `>` prompt. */
        public val DEFAULT_TIMEOUT: Duration = 5.seconds
        private val RESYNC_WAIT = 1.seconds

        /** Splits a raw reply into lines, dropping blank lines, the command echo and progress messages. */
        internal fun replyLines(reply: String, command: String): List<String> {
            val sent = command.filterNot { it.isWhitespace() }.uppercase()
            return reply.split('\r', '\n')
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .filterIndexed { i, line -> !(i == 0 && line.filterNot { it.isWhitespace() }.uppercase() == sent) }
                .filterNot { it.startsWith("SEARCHING") || (it.startsWith("BUS INIT") && it.endsWith("OK")) }
        }
    }
}
