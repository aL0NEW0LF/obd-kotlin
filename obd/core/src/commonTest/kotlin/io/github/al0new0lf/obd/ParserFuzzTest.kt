package io.github.al0new0lf.obd

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * Randomised tests for everything that parses what an adapter, an ECU or a file hands us. Clones send
 * truncated, garbled and interleaved replies; a parser that throws on one of them ends the session
 * instead of failing one request, and one that mis-assembles a reply shows a wrong value.
 *
 * The seed is fixed, so a failure always reproduces; its message names the case and the input.
 */
class ParserFuzzTest {

    // ---- FrameParser: garbage in, no exception and well-formed responses out ----

    @Test
    fun frameParserSurvivesRandomLines() {
        fuzz({ random -> List(random.nextInt(0, 6)) { randomLine(random) } }) { lines ->
            for (bus in Bus.entries) for (headers in listOf(true, false)) {
                assertWellFormed(FrameParser.parse(lines, bus, headers), bus, headers)
            }
        }
    }

    @Test
    fun frameParserSurvivesMutatedRealReplies() {
        fuzz({ random -> mutate(REAL_REPLIES.random(random), random) }) { (bus, headers, lines) ->
            assertWellFormed(FrameParser.parse(lines, bus, headers), bus, headers)
        }
    }

    @Test
    fun frameParserSurvivesCorruptedFrames() {
        val sources: List<(Random) -> Case> = listOf(
            { random -> Case(Bus.CAN_11, true, canReply(Bus.CAN_11, random).lines) },
            { random -> Case(Bus.CAN_29, true, canReply(Bus.CAN_29, random).lines) },
            { random -> Case(Bus.LEGACY, true, legacyReply(random).lines) },
            { random -> Case(Bus.CAN_11, false, headersOffReply(random).lines) },
        )
        fuzz({ random -> corrupt(sources.random(random)(random), random) }, cases = 10 * CASES) { (bus, headers, lines) ->
            assertWellFormed(FrameParser.parse(lines, bus, headers), bus, headers)
        }
    }

    // ---- FrameParser: well-formed replies, however they are laid out, come back intact ----

    @Test
    fun canRepliesFromSeveralEcusAreReassembled() {
        for (bus in listOf(Bus.CAN_11, Bus.CAN_29)) {
            fuzz({ random -> canReply(bus, random) }) { (lines, sent) ->
                val responses = FrameParser.parse(lines, bus, headers = true)
                assertEquals(sent, responses.associate { it.ecu to it.data })
                assertEquals(sent.size, responses.size)
            }
        }
    }

    @Test
    fun headersOffRepliesAreReassembled() {
        fuzz({ random -> headersOffReply(random) }) { (lines, sent) ->
            val responses = FrameParser.parse(lines, Bus.CAN_11, headers = false)
            assertEquals(sent, responses.map { it.data })
            assertTrue(responses.all { it.ecu.isEmpty() })
        }
    }

    @Test
    fun legacyRepliesFromSeveralEcusAreJoined() {
        fuzz({ random -> legacyReply(random) }) { (lines, sent) ->
            val responses = FrameParser.parse(lines, Bus.LEGACY, headers = true)
            assertEquals(sent, responses.associate { it.ecu to it.data })
        }
    }

    // ---- Decoders of ECU data ----

    @Test
    fun pidDecodersAcceptAnyBytes() {
        fuzz({ random -> Pids.all.random(random) to randomBytes(random, 0, 7) }) { (spec, data) ->
            val value = spec.decode(data)
            if (data.size < spec.byteCount) {
                assertNull(value)
            } else {
                assertNotNull(value)
                assertEquals(spec.pid, value.pid)
                assertTrue(value.text.isNotEmpty())
                value.value?.let { assertTrue(it.isFinite(), "value $it") }
            }
        }
    }

    @Test
    fun multiPidRepliesAcceptAnyBytes() {
        val known = Pids.all.map { it.pid }
        fuzz({ random ->
            val requested = known.shuffled(random).take(random.nextInt(1, 7))
            // Mostly replies that start like a real one, so the splitting itself is exercised.
            val start = if (random.nextInt(4) > 0) listOf(0x41, requested.random(random)) else emptyList()
            requested to start + randomBytes(random, 0, 12)
        }) { (requested, data) ->
            val values = splitMultiPidReply(data, requested) ?: return@fuzz
            assertTrue(requested.containsAll(values.keys), "unrequested PIDs in $values")
            values.forEach { (pid, value) -> assertEquals(pid, value.pid) }
        }
    }

    @Test
    fun everyDtcByteCombinationRoundTrips() {
        for (high in 0..0xFF) for (low in 0..0xFF) {
            val code = decodeDtc(high, low)
            if (high == 0 && low == 0) {
                assertNull(code)
                continue
            }
            assertNotNull(code)
            assertTrue(DTC.matches(code), "decodeDtc($high, $low) = $code")
            assertEquals(listOf(high, low), encodeDtc(code))
        }
    }

    @Test
    fun encodeDtcRejectsWhatItCannotEncode() {
        // Mostly the right shape, with one or two wrong characters: a sign, a space, a non-ASCII digit.
        fuzz({ random ->
            val shape = listOf("PCBUpcbuX", "0123\u0663", HEX, HEX, HEX).map { it + "-+ 4\u0663".random(random) }
            String(CharArray(random.nextInt(3, 7)) { i -> shape.getOrElse(i) { HEX }.random(random) })
        }) { code ->
            val bytes = try {
                encodeDtc(code)
            } catch (_: IllegalArgumentException) {
                return@fuzz
            }
            assertEquals(2, bytes.size)
            assertTrue(bytes.all { it in 0..0xFF }, "encodeDtc(\"$code\") = $bytes")
            if (bytes != listOf(0, 0)) assertEquals(code.uppercase(), decodeDtc(bytes[0], bytes[1]))
        }
    }

    @Test
    fun vinDecoderAcceptsAnyBytes() {
        fuzz({ random -> randomBytes(random, 0, 24) }) { data ->
            val vin = decodeVin(data) ?: return@fuzz
            assertEquals(17, vin.length)
            assertTrue(vin.all { it.code in 0x21..0x7E }, vin)
        }
    }

    @Test
    fun supportedPidMasksStayInTheirRange() {
        fuzz({ random -> random.nextInt(0, 8) * 0x20 to randomBytes(random, 0, 6) }) { (base, mask) ->
            val pids = SupportedPids.decode(mask, base)
            if (mask.size < 4) return@fuzz assertTrue(pids.isEmpty())
            assertTrue(pids.all { it in base + 1..base + 32 }, "$pids")
            assertEquals(mask.take(4).sumOf { it.countOneBits() }, pids.size)
        }
    }

    @Test
    fun readinessAcceptsAnyStatusBytes() {
        fuzz({ random -> randomBytes(random, 4, 6) }) { bytes ->
            val readiness = Readiness.parse(bytes)
            assertTrue(readiness.storedCodeCount in 0..0x7F)
            assertEquals(if (readiness.compressionIgnition) 9 else 11, readiness.monitors.size)
        }
    }

    // ---- Text from the adapter and from files ----

    @Test
    fun replyLinesAcceptAnyText() {
        fuzz({ random -> randomText(random, LINE_CHARS + "\r\n>", 0, 60) }) { reply ->
            for (line in Elm327.replyLines(reply, "010C")) {
                assertTrue(line.isNotEmpty() && line == line.trim(), "line \"$line\"")
                assertTrue('\r' !in line && '\n' !in line, "line \"$line\"")
            }
        }
    }

    @Test
    fun transcriptParserEitherReadsOrRejectsMutatedFiles() {
        val original = Transcript(
            listOf(
                TranscriptEvent(0.milliseconds, TranscriptEvent.Kind.SENT, "ATZ\r"),
                TranscriptEvent(602.milliseconds, TranscriptEvent.Kind.RECEIVED, "ATZ\r\rELM327 v2.1\r\r>"),
                TranscriptEvent(640.milliseconds, TranscriptEvent.Kind.SENT, "0100\r"),
                TranscriptEvent(700.milliseconds, TranscriptEvent.Kind.RECEIVED, "7E8 06 41 00 BE 3F A8 13\r\u0000\r>"),
                TranscriptEvent(900.milliseconds, TranscriptEvent.Kind.CONNECTION_LOST),
            ),
            mapOf("adapter" to "ELM327 \"clone\"\tv2.1"),
        ).encode()

        fuzz({ random ->
            var text = original
            repeat(random.nextInt(1, 4)) { text = mutateText(text, TRANSCRIPT_CHARS, random) }
            text
        }) { text ->
            val transcript = try {
                Transcript.parse(text)
            } catch (_: IllegalArgumentException) {
                return@fuzz
            }
            assertEquals(transcript, Transcript.parse(transcript.encode()))
        }
    }

    // ---- Invariants ----

    private fun assertWellFormed(responses: List<EcuResponse>, bus: Bus, headers: Boolean) {
        for (response in responses) {
            assertTrue(response.data.isNotEmpty(), "empty payload from \"${response.ecu}\"")
            assertTrue(response.data.all { it in 0..0xFF }, "byte out of range in ${response.data}")
            val pending = response.data.size >= 3 && response.data[0] == 0x7F && response.data[2] == 0x78
            assertTrue(!pending, "response pending returned as an answer")
        }
        if (!headers) {
            assertTrue(responses.all { it.ecu.isEmpty() }, "ECU address without headers")
            return
        }
        val ecus = responses.map { it.ecu }.filter { it.isNotEmpty() }
        assertEquals(ecus.distinct(), ecus, "an ECU answered twice")
        val headerLength = when (bus) {
            Bus.CAN_11 -> 3
            Bus.CAN_29 -> 8
            Bus.LEGACY -> 2
        }
        assertTrue(ecus.all { it.length == headerLength && it.isHex() }, "bad ECU address in $ecus")
    }

    // ---- Generators ----

    private data class Reply<T>(val lines: List<String>, val sent: T)

    private data class Case(val bus: Bus, val headers: Boolean, val lines: List<String>)

    /** One message per ECU as ISO-TP frames, interleaved across ECUs the way the adapter prints them. */
    private fun canReply(bus: Bus, random: Random): Reply<Map<String, List<Int>>> {
        val ecus = if (bus == Bus.CAN_11) {
            (0x7E8..0x7EF).shuffled(random).take(random.nextInt(1, 5)).map { it.toString(16).uppercase() }
        } else {
            (0..0xFF).shuffled(random).take(random.nextInt(1, 5)).map { "18DAF1" + it.toHex2() }
        }
        val sent = ecus.associateWith { randomPayload(random, maxSize = 120) }
        val spaced = random.nextBoolean()
        val queues = sent.map { (ecu, payload) ->
            // Slow ECUs first say "response pending" (7F xx 78); the answer follows.
            val pending = if (random.nextInt(4) == 0) listOf(listOf(0x03, 0x7F, payload[0] - 0x40, 0x78)) else emptyList()
            (pending + isoTpFrames(payload, random)).map { frame -> canLine(ecu, frame, spaced, random) }
        }
        return Reply(interleave(queues, random), sent)
    }

    private fun isoTpFrames(payload: List<Int>, random: Random): List<List<Int>> {
        if (payload.size <= 7) return listOf(padded(listOf(payload.size) + payload, random))
        val first = listOf(0x10 or (payload.size shr 8), payload.size and 0xFF) + payload.take(6)
        val consecutive = payload.drop(6).chunked(7).mapIndexed { i, chunk ->
            padded(listOf(0x20 or ((i + 1) and 0x0F)) + chunk, random)
        }
        return listOf(first) + consecutive
    }

    /** ECUs pad frames to 8 bytes with 00, 55 or AA; some adapters strip it. */
    private fun padded(frame: List<Int>, random: Random): List<Int> =
        if (random.nextBoolean()) frame else frame + List(8 - frame.size) { listOf(0x00, 0x55, 0xAA).random(random) }

    private fun canLine(ecu: String, frame: List<Int>, spaced: Boolean, random: Random): String {
        val separator = if (spaced) " " else ""
        val header = if (spaced) ecu.chunked(if (ecu.length == 3) 3 else 2).joinToString(" ") else ecu
        val line = header + separator + frame.joinToString(separator) { it.toHex2() }
        return if (random.nextInt(8) == 0) line.lowercase() else line
    }

    /** Without headers: single frames as plain lines, longer messages as `LLL` / `0: …` / `1: …`. */
    private fun headersOffReply(random: Random): Reply<List<List<Int>>> {
        val sent = List(random.nextInt(1, 4)) { randomPayload(random, maxSize = 120) }
        val separator = if (random.nextBoolean()) " " else ""
        val lines = sent.flatMap { payload ->
            if (payload.size <= 7) {
                listOf(payload.joinToString(separator) { it.toHex2() })
            } else {
                val chunks = listOf(payload.take(6)) + payload.drop(6).chunked(7)
                listOf(payload.size.toString(16).uppercase().padStart(3, '0')) +
                    chunks.mapIndexed { i, chunk ->
                        (i and 0x0F).toString(16).uppercase() + ":" + separator + chunk.joinToString(separator) { it.toHex2() }
                    }
            }
        }
        return Reply(lines, sent)
    }

    /**
     * K-line / J1850: every frame is `<target> <source> <ECU> <data…> <checksum>` and repeats the
     * service byte (mode 09 also the PID and a sequence number).
     */
    private fun legacyReply(random: Random): Reply<Map<String, List<Int>>> {
        val ecus = (0..0xFF).shuffled(random).take(random.nextInt(1, 4))
        val sent = LinkedHashMap<String, List<Int>>()
        val queues = ecus.map { ecu ->
            val service = (0x41..0x4A).random(random)
            val chunks = List(random.nextInt(1, 5)) { randomBytes(random, 1, 4) }
            val frames = if (service == 0x49) {
                val pid = random.nextInt(0x100)
                sent[ecu.toHex2()] = listOf(0x49, pid, 1) + chunks.flatten()
                chunks.mapIndexed { i, chunk -> listOf(0x49, pid, i + 1) + chunk }
            } else {
                sent[ecu.toHex2()] = listOf(service) + chunks.flatten()
                chunks.map { chunk -> listOf(service) + chunk }
            }
            frames.map { data ->
                (listOf(0x48, 0x6B, ecu) + data + random.nextInt(0x100)).joinToString(" ") { it.toHex2() }
            }
        }
        return Reply(interleave(queues, random), sent)
    }

    /** A positive reply (service byte 40..7E) of [maxSize] bytes at most. */
    private fun randomPayload(random: Random, maxSize: Int): List<Int> =
        listOf(random.nextInt(0x40, 0x7F)) + randomBytes(random, 0, maxSize - 1)

    /** Merges the queues in a random order, keeping the order within each. */
    private fun interleave(queues: List<List<String>>, random: Random): List<String> {
        val remaining = queues.map { ArrayDeque(it) }.filter { it.isNotEmpty() }.toMutableList()
        return buildList {
            while (remaining.isNotEmpty()) {
                val queue = remaining.random(random)
                add(queue.removeFirst())
                if (queue.isEmpty()) remaining.remove(queue)
            }
        }
    }

    private fun randomLine(random: Random): String =
        if (random.nextInt(5) == 0) ADAPTER_MESSAGES.random(random) else randomText(random, LINE_CHARS, 0, 30)

    private fun mutate(case: Case, random: Random): Case {
        val lines = case.lines.toMutableList()
        repeat(random.nextInt(1, 5)) {
            val i = if (lines.isEmpty()) 0 else random.nextInt(lines.size)
            when (random.nextInt(7)) {
                0 -> if (lines.isNotEmpty()) lines[i] = mutateText(lines[i], LINE_CHARS, random)
                1 -> if (lines.isNotEmpty()) lines[i] = lines[i].take(random.nextInt(lines[i].length + 1))
                2 -> if (lines.isNotEmpty()) lines.removeAt(i)
                3 -> if (lines.isNotEmpty()) lines.add(i, lines[i])
                4 -> if (lines.size >= 2) lines.add(random.nextInt(lines.size), lines.removeAt(i))
                5 -> lines.add(i, ADAPTER_MESSAGES.random(random))
                else -> lines.add(i, randomLine(random))
            }
        }
        return case.copy(lines = lines)
    }

    /**
     * Replaces, drops, adds or repeats whole bytes, so that lines stay hex and reach the frame logic
     * instead of being skipped as text. Bytes at the start of a frame (PCI, length) are hit more often.
     */
    private fun corrupt(case: Case, random: Random): Case {
        val lines = case.lines.map { line -> line.filterNot { it == ' ' }.uppercase() }.toMutableList()
        repeat(random.nextInt(1, 4)) {
            val i = random.nextInt(lines.size)
            val line = lines[i]
            if (!case.headers && line.length == 3) { // headers-off "LLL" length line
                lines[i] = listOf(0, 1, 7, 8, random.nextInt(0x1000)).random(random).toString(16).uppercase().padStart(3, '0')
                return@repeat
            }
            val prefix = when {
                !case.headers -> line.indexOf(':') + 1
                case.bus == Bus.CAN_11 -> 3
                case.bus == Bus.CAN_29 -> 8
                else -> 0
            }
            val bytes = hexBytes(line.substring(prefix))?.toMutableList() ?: return@repeat
            val at = if (bytes.size > 2 && random.nextBoolean()) random.nextInt(2) else random.nextInt(bytes.size + 1)
            when (random.nextInt(4)) {
                0 -> if (at < bytes.size) bytes[at] = interestingByte(random)
                1 -> if (at < bytes.size) bytes.removeAt(at)
                2 -> bytes.add(at, interestingByte(random))
                else -> {
                    lines.add(i, line) // the adapter printed a frame twice
                    return@repeat
                }
            }
            lines[i] = line.substring(0, prefix) + bytes.joinToString("") { it.toHex2() }
        }
        return case.copy(lines = lines)
    }

    /** Values that mean something in a frame: PCI types and lengths, services, "response pending". */
    private fun interestingByte(random: Random): Int =
        if (random.nextInt(3) == 0) random.nextInt(0x100) else INTERESTING_BYTES.random(random)

    private fun mutateText(text: String, alphabet: String, random: Random): String {
        if (text.isEmpty()) return alphabet.random(random).toString()
        val i = random.nextInt(text.length)
        return when (random.nextInt(4)) {
            0 -> text.removeRange(i, i + 1)
            1 -> text.substring(0, i) + alphabet.random(random) + text.substring(i)
            2 -> text.substring(0, i) + alphabet.random(random) + text.substring(i + 1)
            else -> text.substring(0, i) + text.substring(i, minOf(text.length, i + random.nextInt(1, 10))) + text.substring(i)
        }
    }

    private fun randomBytes(random: Random, minSize: Int, maxSize: Int): List<Int> =
        List(random.nextInt(minSize, maxSize + 1)) { random.nextInt(0x100) }

    private fun randomText(random: Random, alphabet: String, minLength: Int, maxLength: Int): String =
        String(CharArray(random.nextInt(minLength, maxLength + 1)) { alphabet.random(random) })

    private fun <T> fuzz(generate: (Random) -> T, cases: Int = CASES, check: (T) -> Unit) {
        val random = Random(SEED)
        repeat(cases) { case ->
            val input = generate(random)
            try {
                check(input)
            } catch (e: Throwable) {
                throw AssertionError("Case $case of seed $SEED, input ${show(input)}: ${e.message}", e)
            }
        }
    }

    /** Inputs with control characters, readable in a failure message. */
    private fun show(input: Any?): String = Transcript.escape(input.toString(), bytes = true)

    private companion object {
        const val SEED = 0x0BD2
        const val CASES = 2_000

        val DTC = Regex("[PCBU][0-3][0-9A-F]{3}")
        const val HEX = "0123456789ABCDEFabcdef"

        val INTERESTING_BYTES = listOf(0x00, 0x01, 0x06, 0x07, 0x08, 0x0F, 0x10, 0x1F, 0x20, 0x21, 0x2F, 0x30, 0x41, 0x49, 0x78, 0x7F, 0xFF)

        /** Hex in both cases, the characters adapters put around it, and a few that should never come. */
        const val LINE_CHARS = "0123456789ABCDEFabcdef     :.?<>-\u0000\u00DF\u2126"
        const val TRANSCRIPT_CHARS = "0123456789 \"\\xrnt#\nTXRLOSmeta"

        val ADAPTER_MESSAGES = listOf(
            "NO DATA", "SEARCHING...", "CAN ERROR", "BUFFER FULL", "STOPPED", "?", "OK",
            "UNABLE TO CONNECT", "BUS INIT: ...ERROR", "<RX ERROR", "7E8 03 41 0D 39 <DATA ERROR",
            "ELM327 v2.1", "12.4V", "BUS BUSY", "FB ERROR", "LV RESET", "ACT ALERT",
        )

        /** Replies shaped like real ones, as seeds for mutation. */
        val REAL_REPLIES = listOf(
            Case(Bus.CAN_11, true, listOf("7E8 06 41 00 BE 3F A8 13", "7E9 06 41 00 98 18 00 01")),
            Case(Bus.CAN_11, true, listOf("7E8 10 14 49 02 01 44 45 4D", "7E8 21 4F 30 45 4C 4D 33 32", "7E8 22 37 53 49 4D 30 30 31")),
            Case(Bus.CAN_11, true, listOf("7E8 10 0A 43 04 03 01 01 71", "7E9 03 43 01 07 00", "7E8 21 04 20 01 33 00 00 00")),
            Case(Bus.CAN_11, true, listOf("7E8 03 7F 22 78", "7E8 05 62 F1 90 41 42 AA AA")),
            Case(Bus.CAN_11, true, listOf("7E8 08 41 0C 1A F8 0D 39 05 7B")),
            Case(Bus.CAN_29, true, listOf("18 DA F1 10 03 41 0D 39", "18DAF11806410098180001")),
            Case(Bus.CAN_29, true, listOf("18DAF110101449020144454D", "18DAF110214F30454C4D3332", "18DAF110223753494D303031")),
            Case(Bus.LEGACY, true, listOf("48 6B 10 41 0D 39 F2", "48 6B 18 41 0D 39 FA")),
            Case(Bus.LEGACY, true, listOf("48 6B 10 43 03 01 01 71 04 20 AA", "48 6B 10 43 01 33 00 00 00 00 BB")),
            Case(Bus.LEGACY, true, listOf("48 6B 10 49 02 01 00 00 00 44 AA", "48 6B 10 49 02 02 45 4D 4F 30 BB")),
            Case(Bus.CAN_11, false, listOf("014", "0: 49 02 01 44 45 4D", "1: 4F 30 45 4C 4D 33 32", "2: 37 53 49 4D 30 30 31")),
            Case(Bus.CAN_11, false, listOf("410080000000", "410040000000")),
            Case(Bus.CAN_11, true, listOf("410D39")),
        )
    }
}
