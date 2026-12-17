package io.github.al0new0lf.obd

/** Finds and masks VINs in recorded adapter traffic, for [Transcript.withVinRedacted]. */
internal object VinRedaction {

    /** Characters of the VIN that are kept: the world manufacturer identifier. */
    private const val KEPT = 3
    private const val MASK = 'X'
    private const val LINES_AHEAD = 8
    private val VIN_REQUEST = Regex("0902[0-9A-F]?")

    /** Layouts to try: the transcript doesn't say which protocol or header setting was in use. */
    private val LAYOUTS = listOf(Bus.CAN_11 to true, Bus.CAN_29 to true, Bus.LEGACY to true, Bus.CAN_11 to false)

    /** Every VIN decoded from the replies to mode 09 PID 02 requests, as [ObdClient.readVin] would. */
    fun findVins(events: List<TranscriptEvent>): Set<String> {
        val vins = mutableSetOf<String>()
        events.forEachIndexed { index, event ->
            if (event.kind != TranscriptEvent.Kind.SENT) return@forEachIndexed
            val command = event.data.filterNot { it.isWhitespace() }.uppercase()
            if (!VIN_REQUEST.matches(command)) return@forEachIndexed
            val lines = Elm327.replyLines(replyAfter(events, index), command)
            for ((bus, headers) in LAYOUTS) {
                FrameParser.parse(lines, bus, headers)
                    .filter { it.data.size > 3 && it.data[0] == 0x49 && it.data[1] == 0x02 }
                    .mapNotNullTo(vins) { decodeVin(it.data) }
            }
        }
        return vins
    }

    /** The received text after the request at [index], up to the `>` prompt or the next request. */
    private fun replyAfter(events: List<TranscriptEvent>, index: Int): String = buildString {
        for (event in events.subList(index + 1, events.size)) {
            if (event.kind != TranscriptEvent.Kind.RECEIVED) break
            val prompt = event.data.indexOf('>')
            if (prompt >= 0) {
                append(event.data, 0, prompt)
                break
            }
            append(event.data)
        }
    }

    /**
     * Masks every occurrence of [vin] in [stream] (received text), in place.
     *
     * The VIN's bytes are spread over several frames, each with its own header, PCI byte or `N:`
     * index, and possibly a checksum; spaces may be on or off. So a match is a run of hex byte
     * pairs that is contiguous within a line and may skip bytes only at line breaks.
     */
    fun mask(stream: CharArray, vin: String) {
        val target = vin.map { it.code }
        val replacement = vin.mapIndexed { i, c -> if (i < KEPT) c else MASK }.map { it.code.toHex2() }
        val slots = byteSlots(stream)
        var start = 0
        while (start < slots.size) {
            val matched = matchFrom(slots, target, start)
            if (matched == null) {
                start++
                continue
            }
            matched.forEachIndexed { i, s ->
                stream[slots[s].offset] = replacement[i][0]
                stream[slots[s].offset + 1] = replacement[i][1]
            }
            start = matched.last() + 1
        }
    }

    /** A hex byte pair in the stream: where its two digits are, which line it is on, its value. */
    private class Slot(val offset: Int, val line: Int, val value: Int)

    private fun byteSlots(stream: CharArray): List<Slot> {
        val slots = mutableListOf<Slot>()
        var line = 0
        var i = 0
        while (i < stream.size) {
            val c = stream[i]
            when {
                c.isLineBreak() -> {
                    line++
                    i++
                }
                c == ' ' -> i++
                else -> {
                    var end = i
                    while (end < stream.size && stream[end] != ' ' && !stream[end].isLineBreak()) end++
                    addToken(stream, i, end, line, slots)
                    i = end
                }
            }
        }
        return slots
    }

    /**
     * The stream joins every reply, so the previous reply's `>` prompt directly precedes the next
     * reply's first line. Some clones also send NUL bytes.
     */
    private fun Char.isLineBreak() = this == '\r' || this == '\n' || this == '>' || this == '\u0000'

    /**
     * One space-separated token: `7E8`, `49`, `7E8101449020157` (spaces off), `0:` or
     * `0:490201575657` (headers off). An odd number of hex digits means a 3-digit CAN header (or the
     * `014` length line) comes first.
     */
    private fun addToken(stream: CharArray, from: Int, to: Int, line: Int, slots: MutableList<Slot>) {
        var start = from
        if (to - start >= 2 && stream[start].isHexDigit() && stream[start + 1] == ':') start += 2
        if (start >= to || (start until to).any { !stream[it].isHexDigit() }) return
        if ((to - start) % 2 == 1) start += 3
        while (start + 1 < to) {
            val value = stream.concatToString(start, start + 2).toInt(16)
            slots += Slot(start, line, value)
            start += 2
        }
    }

    /**
     * Indices of the slots holding [target] if it starts at slot [start], else null. Backtracks over
     * line breaks, looking a few lines ahead: frames from several ECUs can be interleaved.
     */
    private fun matchFrom(slots: List<Slot>, target: List<Int>, start: Int): List<Int>? {
        if (slots[start].value != target[0]) return null
        val path = ArrayList<Int>(target.size).apply { add(start) }
        val failed = HashSet<Long>() // (target index, slot) pairs that can't complete a match

        fun extend(): Boolean {
            val next = path.size
            if (next == target.size) return true
            val last = path.last()
            val candidates = buildList {
                // Same line: the very next byte. Another line: any byte after a line break.
                val line = slots[last].line
                if (last + 1 < slots.size && slots[last + 1].line == line) add(last + 1)
                for (s in last + 1 until slots.size) {
                    if (slots[s].line > line + LINES_AHEAD) break
                    if (slots[s].line > line) add(s)
                }
            }
            for (s in candidates) {
                val key = next.toLong() shl 32 or s.toLong()
                if (slots[s].value != target[next] || key in failed) continue
                path += s
                if (extend()) return true
                path.removeAt(path.lastIndex)
                failed += key
            }
            return false
        }

        return if (extend()) path else null
    }
}
