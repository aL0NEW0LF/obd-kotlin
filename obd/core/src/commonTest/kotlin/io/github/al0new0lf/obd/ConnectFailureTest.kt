package io.github.al0new0lf.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ConnectFailureTest {

    private val can = ObdProtocol.ISO_15765_4_CAN_11_500

    private suspend fun failure(adapter: ScriptedAdapter): EcuNotRespondingException =
        assertFailsWith { ObdClient(adapter).connect() }

    @Test
    fun aSilentCarIsNoDataOnEveryAttempt() = runTest {
        val error = failure(ScriptedAdapter())

        assertEquals(listOf(can, can, ObdProtocol.AUTO, ObdProtocol.AUTO), error.attempts.map { it.protocol })
        assertTrue(error.attempts.all { it.error is NoDataException })
    }

    @Test
    fun aFailedBusInitIsReportedWithTheAdaptersWords() = runTest {
        val adapter = ScriptedAdapter(
            replies = mapOf("0100" to listOf("BUS INIT: ...ERROR")),
            firstReplies = mapOf("0100" to listOf(listOf("NO DATA"), null)),
        )

        val error = failure(adapter)

        assertTrue(error.attempts[0].error is NoDataException)
        assertTrue(error.attempts[1].error is ObdTimeoutException)
        for (attempt in error.attempts.drop(2)) {
            assertEquals(ObdProtocol.AUTO, attempt.protocol)
            assertEquals("BUS INIT: ...ERROR", (attempt.error as AdapterErrorException).reply)
        }
        assertTrue("BUS INIT: ...ERROR" in error.message.orEmpty())
    }

    @Test
    fun anAnswerWithoutPidsIsReportedToo() = runTest {
        val error = failure(ScriptedAdapter(mapOf("0100" to listOf("7E8 03 7F 01 22"))))

        val attempt = error.attempts.single()
        assertEquals(can, attempt.protocol)
        assertTrue("7F 01 22" in (attempt.error as AdapterErrorException).reply)
    }
}
