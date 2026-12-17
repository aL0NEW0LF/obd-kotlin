package io.github.al0new0lf.obd

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/** A transport that answers each command with a scripted reply after a scripted delay (virtual time). */
private class ScriptedTransport(
    private val now: () -> Long,
    private val script: (String) -> Pair<String, Duration>,
) : ObdTransport {
    private class Chunk(val bytes: ByteArray, val readyAtMs: Long)

    private val queue = ArrayDeque<Chunk>()
    val sent = mutableListOf<String>()

    override suspend fun write(bytes: ByteArray) {
        val command = bytes.decodeToString().trimEnd('\r')
        sent += command
        val reply = script(command)
        queue += Chunk(reply.first.encodeToByteArray(), now() + reply.second.inWholeMilliseconds)
    }

    override suspend fun read(buffer: ByteArray): Int {
        while (true) {
            val chunk = queue.firstOrNull()
            if (chunk == null) {
                delay(10.milliseconds)
                continue
            }
            val wait = chunk.readyAtMs - now()
            if (wait > 0) delay(wait.milliseconds)
            queue.removeFirst()
            chunk.bytes.copyInto(buffer)
            return chunk.bytes.size
        }
    }

    override fun close() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class) // TestCoroutineScheduler.currentTime
class Elm327Test {

    @Test
    fun replyLinesDropEchoBlankLinesAndProgress() {
        val lines = Elm327.replyLines("0100\rSEARCHING...\r7E8 06 41 00 BE 3F A8 13\r\r", "0100")
        assertEquals(listOf("7E8 06 41 00 BE 3F A8 13"), lines)
        assertEquals(listOf("OK"), Elm327.replyLines("ATE0\rOK\r\r", "ATE0"))
        assertEquals(listOf("41 0D 39"), Elm327.replyLines("BUS INIT: ...OK\r\n41 0D 39\r\n", "010D"))
    }

    @Test
    fun cancelledCallerDoesNotShiftLaterReplies() = runTest {
        val transport = ScriptedTransport({ testScheduler.currentTime }) { command ->
            "$command-reply\r\r>" to 100.milliseconds
        }
        val elm = Elm327(transport)

        val first = async { elm.send("010C") }
        delay(50.milliseconds) // the request is on the wire, its reply not read yet
        first.cancel()
        assertFailsWith<CancellationException> { first.await() }

        // Without the cancellation guard this would return "010C-reply".
        assertEquals(listOf("010D-reply"), elm.send("010D"))
    }

    @Test
    fun lateReplyAfterTimeoutIsSwallowed() = runTest {
        val transport = ScriptedTransport({ testScheduler.currentTime }) { command ->
            if (command == "010C") "late\r\r>" to 5_500.milliseconds else "$command-reply\r\r>" to 50.milliseconds
        }
        val elm = Elm327(transport)

        assertFailsWith<ObdTimeoutException> { elm.send("010C", timeout = 5.seconds) }
        assertEquals(listOf("010D-reply"), elm.send("010D"))
    }

    @Test
    fun nulBytesFromClonesAreIgnored() = runTest {
        val transport = ScriptedTransport({ testScheduler.currentTime }) { "\u0000OK\r\r>" to Duration.ZERO }
        assertEquals(listOf("OK"), Elm327(transport).send("ATE0"))
    }

    @Test
    fun multiLineCommandsAreRejected() = runTest {
        val elm = Elm327(ScriptedTransport({ 0 }) { "" to Duration.ZERO })
        assertTrue(runCatching { elm.send("ATZ\rATE0") }.exceptionOrNull() is IllegalArgumentException)
    }
}
