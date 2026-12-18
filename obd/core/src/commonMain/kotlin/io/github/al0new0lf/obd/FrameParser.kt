package io.github.al0new0lf.obd

/** One ECU's answer to a request. */
public data class EcuResponse(
    /**
     * The ECU's address as the adapter shows it: `7E8` (CAN 11-bit), `18DAF110` (CAN 29-bit), `10`
     * (older K-line / J1850 protocols), or an empty string if the adapter can't show headers.
     */
    val ecu: String,
    /** The payload, starting with the response service byte (request service + 0x40, or 0x7F). */
    val data: List<Int>,
)

/** How ECU replies are laid out on the bus the adapter is connected to. */
internal enum class Bus {
    CAN_11,
    CAN_29,
    LEGACY;

    val isCan: Boolean get() = this != LEGACY

    companion object {
        /** From the ELM327 protocol number (ATDPN, without the "A" prefix): '1'..'5' are K-line / J1850. */
        fun fromProtocolNumber(number: Char): Bus = when (number.uppercaseChar()) {
            in '1'..'5' -> LEGACY
            '7', '9', 'A' -> CAN_29
            else -> CAN_11
        }

        /** Guess from a reply line (headers on, spaces off) when the adapter can't say which protocol it uses. */
        fun guess(line: String): Bus = when {
            line.length % 2 == 1 -> CAN_11 // 3-digit header + whole bytes
            line.startsWith("18DA") -> CAN_29
            else -> LEGACY
        }
    }
}

/**
 * Turns ELM327 reply lines into one [EcuResponse] per ECU.
 *
 * - CAN with headers on (`ATH1`): `7E8 03 41 0D 39`. The first byte after the header is the ISO-TP
 *   PCI byte; multi-frame replies (first frame `1x`, consecutive frames `2x`) are reassembled per ECU,
 *   and padding bytes are ignored.
 * - K-line / J1850 with headers on: `48 6B 10 41 0D 39 xx`: 3 header bytes (the third is the ECU
 *   address), the data, and a checksum byte.
 * - Headers off (clones that reject `ATH1`): every line is one message; CAN multi-frame replies use the
 *   ELM327 layout `014` / `0: …` / `1: …`.
 */
internal object FrameParser {

    private class Message(val ecu: String, val data: List<Int>)

    private class MultiFrame(val length: Int) {
        val data = mutableListOf<Int>()
    }

    private val LENGTH_LINE = Regex("[0-9A-F]{3}")
    private val INDEXED_LINE = Regex("[0-9A-F]:(.*)")

    /** Up to 7 bytes fit in a single frame, so a longer length is the only valid one for a multi-frame message. */
    private const val MIN_MULTI_FRAME_LENGTH = 8

    fun parse(lines: List<String>, bus: Bus, headers: Boolean): List<EcuResponse> {
        val compact = lines.map { line -> line.filterNot { it == ' ' }.uppercase() }
        var messages = when {
            !headers -> parseWithoutHeaders(compact)
            bus == Bus.LEGACY -> parseLegacy(compact)
            else -> parseCan(compact, headerLength = if (bus == Bus.CAN_11) 3 else 8)
        }
        // A clone that said OK to ATH1 but doesn't actually show headers.
        if (messages.isEmpty() && headers) messages = parseWithoutHeaders(compact)

        val answered = messages.filterNot { isResponsePending(it.data) }
        if (!headers || answered.all { it.ecu.isEmpty() }) return answered.map { EcuResponse(it.ecu, it.data) }

        // One response per ECU (its last complete one), in the order the ECUs answered.
        val byEcu = LinkedHashMap<String, List<Int>>()
        for (message in answered) byEcu[message.ecu] = message.data
        return byEcu.map { EcuResponse(it.key, it.value) }
    }

    /** `7F xx 78`: "request received, response pending". The real answer follows. */
    private fun isResponsePending(data: List<Int>): Boolean =
        data.size >= 3 && data[0] == 0x7F && data[2] == 0x78

    private fun parseCan(lines: List<String>, headerLength: Int): List<Message> {
        val messages = mutableListOf<Message>()
        val partial = HashMap<String, MultiFrame>()
        for (line in lines) {
            if (line.length <= headerLength || !line.isHex()) continue
            val ecu = line.substring(0, headerLength)
            val bytes = hexBytes(line.substring(headerLength)) ?: continue
            if (bytes.isEmpty()) continue
            val pci = bytes[0]
            when (pci shr 4) {
                0x0 -> { // single frame
                    val length = pci and 0x0F
                    if (length in 1 until bytes.size) messages += Message(ecu, bytes.subList(1, 1 + length))
                }
                0x1 -> { // first frame of a multi-frame message
                    val length = if (bytes.size < 2) 0 else ((pci and 0x0F) shl 8) or bytes[1]
                    // A garbled first frame: don't let it swallow the frames that follow it.
                    if (length < MIN_MULTI_FRAME_LENGTH) {
                        partial.remove(ecu)
                        continue
                    }
                    val frame = MultiFrame(length)
                    frame.data += bytes.drop(2)
                    partial[ecu] = frame
                }
                0x2 -> { // consecutive frame
                    val frame = partial[ecu] ?: continue
                    frame.data += bytes.drop(1)
                    if (frame.data.size >= frame.length) {
                        messages += Message(ecu, frame.data.take(frame.length))
                        partial.remove(ecu)
                    }
                }
                // 0x3: flow control, sent by the adapter itself. Ignored.
            }
        }
        return messages
    }

    private fun parseLegacy(lines: List<String>): List<Message> {
        val framesByEcu = LinkedHashMap<String, MutableList<List<Int>>>()
        for (line in lines) {
            val bytes = hexBytes(line) ?: continue
            if (bytes.size < 5) continue // 3 header bytes, at least 1 data byte, checksum
            framesByEcu.getOrPut(bytes[2].toHex2()) { mutableListOf() } += bytes.subList(3, bytes.size - 1)
        }
        return framesByEcu.map { Message(it.key, mergeLegacyFrames(it.value)) }
    }

    /**
     * Joins the frames of one ECU's reply. Every frame repeats the service byte (and for mode 09 also
     * the PID and a sequence number), which is kept only once.
     */
    private fun mergeLegacyFrames(frames: List<List<Int>>): List<Int> {
        val first = frames.first()
        val repeated = if (first.firstOrNull() == 0x49) 3 else 1
        return first + frames.drop(1).flatMap { it.drop(repeated) }
    }

    private fun parseWithoutHeaders(lines: List<String>): List<Message> {
        val messages = mutableListOf<Message>()
        var expected = -1
        val multi = mutableListOf<Int>()
        for (line in lines) {
            if (LENGTH_LINE.matches(line)) { // "014": a 20-byte multi-frame message follows
                expected = line.toInt(16).takeIf { it >= MIN_MULTI_FRAME_LENGTH } ?: -1
                multi.clear()
                continue
            }
            val indexed = INDEXED_LINE.matchEntire(line)
            if (indexed != null && expected >= 0) {
                hexBytes(indexed.groupValues[1])?.let { multi += it }
                if (multi.size >= expected) {
                    messages += Message("", multi.take(expected))
                    expected = -1
                    multi.clear()
                }
                continue
            }
            hexBytes(line)?.takeIf { it.isNotEmpty() }?.let { messages += Message("", it) }
        }
        return messages
    }
}
