package io.github.al0new0lf.obd

import io.github.al0new0lf.obd.TranscriptEvent.Kind.CONNECTION_LOST
import io.github.al0new0lf.obd.TranscriptEvent.Kind.RECEIVED
import io.github.al0new0lf.obd.TranscriptEvent.Kind.SENT
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class TranscriptTest {

    private val sample = Transcript(
        events = listOf(
            TranscriptEvent(0.milliseconds, SENT, "ATZ\r"),
            TranscriptEvent(640.milliseconds, RECEIVED, "\r\rELM327 v1.5\r\r>"),
            TranscriptEvent(1200.milliseconds, RECEIVED, "\u0000\"\\\u00FF\t"),
            TranscriptEvent(5000.milliseconds, CONNECTION_LOST),
        ),
        metadata = mapOf("adapter" to "OBDII \"mini\"", "phone" to "Téléphone"),
    )

    private val sampleText = """
        obd-transcript 1
        # TX: sent to the adapter. RX: received from it. Times in ms from the start.
        meta adapter "OBDII \"mini\""
        meta phone "Téléphone"
           0 TX "ATZ\r"
         640 RX "\r\rELM327 v1.5\r\r>"
        1200 RX "\x00\"\\\xFF\t"
        5000 LOST

    """.trimIndent()

    @Test
    fun encodesReadableText() {
        assertEquals(sampleText, sample.encode())
    }

    @Test
    fun parsesWhatItEncodes() {
        assertEquals(sample, Transcript.parse(sample.encode()))
        assertEquals(sample, Transcript.parse(sampleText.replace("\n", "\r\n"))) // downloaded on Windows
    }

    @Test
    fun parseIgnoresCommentsAndBlankLines() {
        val text = "# from issue 12\n\nobd-transcript 1\n  # note\n0 TX \"0100\\r\"\n"
        assertEquals(listOf(TranscriptEvent(0.milliseconds, SENT, "0100\r")), Transcript.parse(text).events)
    }

    @Test
    fun parseRejectsInvalidInput() {
        fun error(text: String) = assertFailsWith<IllegalArgumentException> { Transcript.parse(text) }.message!!

        assertTrue("no \"obd-transcript\"" in error("# only a comment\n"))
        assertTrue("line 1: expected" in error("0 TX \"ATZ\\r\""))
        assertTrue("newer" in error("obd-transcript 2"))
        assertTrue("line 2: unknown escape" in error("obd-transcript 1\n0 TX \"\\q\""))
        assertTrue("line 2: bad \\x escape" in error("obd-transcript 1\n0 RX \"\\x4\""))
        assertTrue("line 2: unescaped quote" in error("obd-transcript 1\n0 RX \"a\"b\""))
        assertTrue("line 3: unrecognised" in error("obd-transcript 1\n0 TX \"A\"\n12 XX \"B\""))
    }

    @Test
    fun rejectsInvalidEventsAndKeys() {
        assertFailsWith<IllegalArgumentException> { TranscriptEvent(0.milliseconds, SENT, "\u0100") }
        assertFailsWith<IllegalArgumentException> { TranscriptEvent(0.milliseconds, CONNECTION_LOST, "x") }
        assertFailsWith<IllegalArgumentException> { Transcript(emptyList(), mapOf("app version" to "1")) }
    }

    // ---- VIN redaction ----

    @Test
    fun redactsVinWithHeadersAndSpacesOff() {
        // What ObdClient sees (ATH1, ATS0), with the reply split across two Bluetooth packets.
        val reply = canReply(VIN, spaces = false)
        val transcript = vinSession(reply.substring(0, 25), reply.substring(25))

        val redacted = transcript.withVinRedacted()

        assertEquals(canReply(MASKED, spaces = false), received(redacted))
        // Chunking and timings are unchanged, so the redacted transcript still replays.
        assertEquals(transcript.events.map { it.at to it.data.length }, redacted.events.map { it.at to it.data.length })
    }

    @Test
    fun redactsVinWithSpacesOn() {
        assertEquals(canReply(MASKED, spaces = true), received(vinSession(canReply(VIN, spaces = true)).withVinRedacted()))
    }

    @Test
    fun redactsVinWithHeadersOff() {
        assertEquals(headersOffReply(MASKED), received(vinSession(headersOffReply(VIN)).withVinRedacted()))
    }

    @Test
    fun redactsVinOnLegacyProtocols() {
        assertEquals(legacyReply(MASKED), received(vinSession(legacyReply(VIN)).withVinRedacted()))
    }

    @Test
    fun redactsTheVinWhereverItAppearsAgain() {
        // e.g. read again from the console with UDS 22 F1 90 later in the session
        val uds = "7E8 10 14 62 F1 90 54 45 53\r7E8 21 54 56 49 4E 30 31 32\r7E8 22 33 34 35 36 37 38 39\r\r>"
        val transcript = vinSession(canReply(VIN, spaces = true)).let {
            it.copy(events = it.events + TranscriptEvent(90.milliseconds, SENT, "22F190\r") + TranscriptEvent(120.milliseconds, RECEIVED, uds))
        }

        val udsRedacted = transcript.withVinRedacted().events.last().data

        assertEquals("7E8 10 14 62 F1 90 54 45 53\r7E8 21 58 58 58 58 58 58 58\r7E8 22 58 58 58 58 58 58 58\r\r>", udsRedacted)
    }

    @Test
    fun redactsVinReadOnlyThroughUds() {
        // A car that doesn't answer mode 09: the VIN is only ever read from a module.
        val reply = isoTpReply("7E8", listOf(0x62, 0xF1, 0x90) + VIN.map { it.code })
        val redacted = identifierSession("ATSH7E0", "22F190", reply).withVinRedacted()

        assertEquals(isoTpReply("7E8", listOf(0x62, 0xF1, 0x90) + MASKED.map { it.code }), redacted.events.last().data)
    }

    @Test
    fun redactsVinAmongOtherUdsIdentifiers() {
        val part = "SIM0ENG0001".map { it.code }
        val reply = isoTpReply("7E8", listOf(0x62, 0xF1, 0x87) + part + listOf(0xF1, 0x90) + VIN.map { it.code })
        val redacted = identifierSession("ATSH7E0", "22F187F190", reply).withVinRedacted()

        val expected = isoTpReply("7E8", listOf(0x62, 0xF1, 0x87) + part + listOf(0xF1, 0x90) + MASKED.map { it.code })
        assertEquals(expected, redacted.events.last().data)
    }

    @Test
    fun redactsVinFromKwpIdentification() {
        val reply = isoTpReply("7E8", listOf(0x5A, 0x90) + VIN.map { it.code })
        val redacted = identifierSession("ATSH7E0", "1A90", reply).withVinRedacted()

        assertEquals(isoTpReply("7E8", listOf(0x5A, 0x90) + MASKED.map { it.code }), redacted.events.last().data)
    }

    @Test
    fun otherIdentifiersAreNotTakenForAVin() {
        // 17 VIN-like characters, but identifier F187 (a part number), not F190.
        val reply = isoTpReply("7E8", listOf(0x62, 0xF1, 0x87) + VIN.map { it.code })
        val session = identifierSession("ATSH7E0", "22F187", reply)

        assertSame(session, session.withVinRedacted())
    }

    @Test
    fun transcriptWithoutVinIsUnchanged() {
        assertSame(sample, sample.withVinRedacted())
        val noVin = vinSession("NO DATA\r\r>")
        assertSame(noVin, noVin.withVinRedacted())
    }

    private companion object {
        const val VIN = "TESTVIN0123456789"
        const val MASKED = "TESXXXXXXXXXXXXXX"

        /** A VIN request after another exchange: in the received stream, its reply follows a `>`. */
        fun vinSession(vararg replyChunks: String) = Transcript(
            listOf(
                TranscriptEvent(0.milliseconds, SENT, "ATRV\r"),
                TranscriptEvent(10.milliseconds, RECEIVED, "14.2V\r\r>"),
                TranscriptEvent(10.milliseconds, SENT, "0902\r"),
            ) + replyChunks.mapIndexed { i, chunk -> TranscriptEvent((40 + i).milliseconds, RECEIVED, chunk) },
        )

        /** [setup] (an AT command answered OK), then [request] answered with [reply]. */
        fun identifierSession(setup: String, request: String, reply: String) = Transcript(
            listOf(
                TranscriptEvent(0.milliseconds, SENT, "$setup\r"),
                TranscriptEvent(10.milliseconds, RECEIVED, "OK\r\r>"),
                TranscriptEvent(10.milliseconds, SENT, "$request\r"),
                TranscriptEvent(60.milliseconds, RECEIVED, reply),
            ),
        )

        /** A CAN 11-bit ISO-TP reply from [ecu] with headers and spaces on, padded with 00. */
        fun isoTpReply(ecu: String, payload: List<Int>): String {
            val consecutive = payload.drop(6).chunked(7).mapIndexed { i, chunk ->
                listOf(0x20 or ((i + 1) and 0x0F)) + chunk + List(7 - chunk.size) { 0x00 }
            }
            val frames = listOf(listOf(0x10, payload.size) + payload.take(6)) + consecutive
            return frames.joinToString("") { "$ecu ${hex(it)}\r" } + "\r>"
        }

        /** The VIN reply: the received data after the 0902 request. */
        fun received(transcript: Transcript) = transcript.events.drop(3).joinToString("") { it.data }

        fun hex(bytes: List<Int>, spaces: Boolean = true) = bytes.joinToString(if (spaces) " " else "") { it.toHex2() }

        fun payload(vin: String) = listOf(0x49, 0x02, 0x01) + vin.map { it.code }

        /** CAN 11-bit, headers on: first frame and two consecutive frames. */
        fun canReply(vin: String, spaces: Boolean): String {
            val p = payload(vin)
            val frames = listOf(listOf(0x10, p.size) + p.take(6), listOf(0x21) + p.subList(6, 13), listOf(0x22) + p.subList(13, 20))
            return frames.joinToString("") { "7E8" + (if (spaces) " " else "") + hex(it, spaces) + "\r" } + "\r>"
        }

        /** The ELM327's own multi-frame layout when headers are off. */
        fun headersOffReply(vin: String): String {
            val p = payload(vin)
            return "014\r0: ${hex(p.take(6))}\r1: ${hex(p.subList(6, 13))}\r2: ${hex(p.subList(13, 20))}\r\r>"
        }

        /** ISO 9141-2: five messages of 4 data bytes each, with header and checksum. */
        fun legacyReply(vin: String): String {
            val chars = vin.map { it.code }
            val messages = listOf(listOf(0x49, 0x02, 0x01, 0x00, 0x00, 0x00, chars[0])) +
                (0 until 4).map { k -> listOf(0x49, 0x02, k + 2) + chars.subList(1 + 4 * k, 5 + 4 * k) }
            return messages.joinToString("") { "48 6B 10 ${hex(it)} 5C\r" } + "\r>"
        }
    }
}
