package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.ConnectionLostException
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

/** Byte-level tests of the ELM327 emulator (what a terminal app would see). */
class SimulatedElm327Test {

    private fun elm(scenario: DemoScenario = DemoScenario.IBIZA_RUNNING) =
        SimulatedElm327(scenario, Random(1))

    /** Sends a command and returns everything up to (not including) the '>' prompt. */
    private fun SimulatedElm327.send(command: String): String = runBlocking {
        write("$command\r".encodeToByteArray())
        val reply = StringBuilder()
        val buffer = ByteArray(64)
        while (true) {
            val count = read(buffer)
            val text = buffer.decodeToString(0, count)
            val prompt = text.indexOf('>')
            if (prompt >= 0) {
                reply.append(text, 0, prompt)
                break
            }
            reply.append(text)
        }
        reply.toString()
    }

    private fun SimulatedElm327.quietCanSetup() {
        send("ATE0")
        send("ATSP6")
    }

    @Test
    fun resetEchoesCommandAndReportsVersion() {
        val reply = elm().send("ATZ")
        assertTrue(reply.startsWith("ATZ\r"))
        assertTrue("ELM327 v2.1" in reply)
        assertTrue(reply.endsWith("\r\r"))
    }

    @Test
    fun echoOffRemovesCommandFromReply() {
        val elm = elm()
        elm.send("ATE0")
        assertEquals("ELM327 v2.1", elm.send("ATI").trim())
    }

    @Test
    fun rpmReplyHasStandardFormat() {
        val elm = elm().apply { quietCanSetup() }
        val reply = elm.send("010C").trim()
        assertTrue(reply.matches(Regex("41 0C [0-9A-F]{2} [0-9A-F]{2}")), reply)
    }

    @Test
    fun spacesOffAndHeadersOn() {
        val elm = elm().apply { quietCanSetup() }
        elm.send("ATS0")
        assertTrue(elm.send("010D").trim().matches(Regex("410D[0-9A-F]{2}")))
        elm.send("ATH1")
        assertTrue(elm.send("010D").trim().matches(Regex("7E803410D[0-9A-F]{2}")))
    }

    @Test
    fun automaticProtocolSearchesOnlyOnce() {
        val elm = elm()
        elm.send("ATE0")
        assertTrue("SEARCHING..." in elm.send("0100"))
        assertTrue("SEARCHING..." !in elm.send("0100"))
        assertEquals("AUTO, ISO 15765-4 (CAN 11/500)", elm.send("ATDP").trim())
    }

    @Test
    fun unknownCommandsAnswerQuestionMark() {
        val elm = elm()
        elm.send("ATE0")
        assertEquals("?", elm.send("ATXYZ").trim())
        assertEquals("?", elm.send("HELLO").trim())
    }

    @Test
    fun vinIsSentAsCanMultiFrame() {
        val elm = elm().apply { quietCanSetup() }
        elm.send("ATS0")
        val lines = elm.send("0902").trim().lines()
        assertEquals(listOf("014", "0:49020144454D", "1:4F30454C4D3332", "2:3753494D303031"), lines)
    }

    @Test
    fun unsupportedServiceGivesNegativeResponse() {
        val elm = elm().apply { quietCanSetup() }
        assertEquals("7F 0A 11", elm.send("0A").trim())
    }

    @Test
    fun ignitionOffMeansNoEcu() {
        val elm = elm(DemoScenario.IGNITION_OFF)
        elm.send("ATE0")
        assertEquals("12.4V", elm.send("ATRV").trim())
        elm.send("ATSP6")
        assertEquals("CAN ERROR", elm.send("0100").trim())
    }

    @Test
    fun writingToClosedLinkFails() {
        val elm = elm()
        elm.close()
        assertFailsWith<ConnectionLostException> { elm.send("ATZ") }
    }
}
