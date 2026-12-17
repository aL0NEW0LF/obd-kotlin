package io.github.al0new0lf.obd

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/** One thing that happened on the link, [at] a time from the start of the recording. */
public data class TranscriptEvent(
    val at: Duration,
    val kind: Kind,
    /**
     * The bytes sent or received, one char per byte (`'\u0000'..'\u00FF'`, i.e. Latin-1), so that
     * ELM327 text reads naturally: `"010C\r"`. Empty for [Kind.CONNECTION_LOST].
     */
    val data: String = "",
) {
    init {
        require(!at.isNegative()) { "Negative time: $at" }
        require(data.all { it.code <= 0xFF }) { "Event data must be bytes (chars up to U+00FF)" }
        require(kind != Kind.CONNECTION_LOST || data.isEmpty()) { "A lost connection carries no data" }
    }

    /** What happened. */
    public enum class Kind {
        /** Written by the client to the adapter (`TX` in the file). */
        SENT,

        /** Read from the adapter: one chunk, as the transport delivered it (`RX` in the file). */
        RECEIVED,

        /** The transport reported the link as gone (`LOST` in the file). */
        CONNECTION_LOST,
    }
}

/**
 * A recorded adapter session: every byte sent and received, with timings. Record one with
 * [RecordingTransport], save it with [encode], load it with [parse] and replay it with
 * [ReplayTransport].
 *
 * The file format is plain text, so a transcript can be read in a bug report and diffed in review:
 *
 * ```
 * obd-transcript 1
 * meta adapter "OBDII v1.5"
 *    0 TX "ATZ\r"
 *  640 RX "ATZ\r\r\rELM327 v1.5\r\r>"
 * 5000 LOST
 * ```
 *
 * Times are whole milliseconds from the start of the recording. `TX` is sent to the adapter, `RX`
 * received from it, `LOST` is the link failing. In quoted data, `\r`, `\n`, `\t`, `\\`, `\"` and
 * `\xHH` are escapes; other bytes from space to `~` are written as they are. Lines starting with `#`
 * are comments.
 *
 * The VIN is personal data in the EU: call [withVinRedacted] before sharing or storing a transcript.
 *
 * @property metadata free-form information about the session (adapter name, app version…). Keys use
 *   letters, digits, `.`, `_` and `-`.
 */
public data class Transcript(
    val events: List<TranscriptEvent>,
    val metadata: Map<String, String> = emptyMap(),
) {
    init {
        metadata.keys.forEach { require(META_KEY.matches(it)) { "Invalid metadata key: \"$it\"" } }
    }

    /** The transcript in the text format described on [Transcript]; [parse] reads it back. */
    public fun encode(): String = buildString {
        append(HEADER).append(' ').append(FORMAT_VERSION).append('\n')
        append("# TX: sent to the adapter. RX: received from it. Times in ms from the start.\n")
        for ((key, value) in metadata) {
            append("meta ").append(key).append(" \"").append(escape(value, bytes = false)).append("\"\n")
        }
        val width = events.maxOfOrNull { it.at.inWholeMilliseconds.toString().length } ?: 1
        for (event in events) {
            append(event.at.inWholeMilliseconds.toString().padStart(width)).append(' ')
            when (event.kind) {
                TranscriptEvent.Kind.SENT -> append("TX \"").append(escape(event.data, bytes = true)).append('"')
                TranscriptEvent.Kind.RECEIVED -> append("RX \"").append(escape(event.data, bytes = true)).append('"')
                TranscriptEvent.Kind.CONNECTION_LOST -> append("LOST")
            }
            append('\n')
        }
    }

    /**
     * A copy in which every VIN the car reported (mode 09 PID 02) is masked wherever it appears in
     * the received data, keeping only the first three characters (the manufacturer code):
     * `VSSZZZ6JZCR012345` becomes `VSSXXXXXXXXXXXXXX`. Lengths and chunking are unchanged, so the
     * copy still replays; [ObdClient.connect] then reports the masked VIN.
     */
    public fun withVinRedacted(): Transcript {
        val vins = VinRedaction.findVins(events)
        if (vins.isEmpty()) return this
        val received = events.filter { it.kind == TranscriptEvent.Kind.RECEIVED }
        // Replies can be split across chunks anywhere, so mask the received bytes as one stream.
        val stream = received.joinToString("") { it.data }.toCharArray()
        vins.forEach { VinRedaction.mask(stream, it) }
        var offset = 0
        return copy(
            events = events.map { event ->
                if (event.kind != TranscriptEvent.Kind.RECEIVED) return@map event
                val end = offset + event.data.length
                event.copy(data = stream.concatToString(offset, end)).also { offset = end }
            },
        )
    }

    public companion object {
        /** The version of the text format written by [encode]. */
        public const val FORMAT_VERSION: Int = 1

        private const val HEADER = "obd-transcript"
        private val META_KEY = Regex("[A-Za-z0-9._-]+")
        private val META_LINE = Regex("""meta\s+(\S+)\s+"(.*)"""")
        private val DATA_LINE = Regex("""(\d+)\s+(TX|RX)\s+"(.*)"""")
        private val LOST_LINE = Regex("""(\d+)\s+LOST""")

        /**
         * Reads a transcript written by [encode]. Accepts `\n` or `\r\n` line endings.
         *
         * @throws IllegalArgumentException if [text] isn't a transcript, or is from a newer format.
         */
        public fun parse(text: String): Transcript {
            val events = mutableListOf<TranscriptEvent>()
            val metadata = LinkedHashMap<String, String>()
            var headerSeen = false
            text.split('\n').forEachIndexed { index, rawLine ->
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith('#')) return@forEachIndexed
                fun fail(reason: String): Nothing = throw IllegalArgumentException("Transcript line ${index + 1}: $reason")

                if (!headerSeen) {
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size != 2 || parts[0] != HEADER) fail("expected \"$HEADER $FORMAT_VERSION\"")
                    val version = parts[1].toIntOrNull() ?: fail("bad format version \"${parts[1]}\"")
                    if (version > FORMAT_VERSION) fail("format version $version is newer than this library supports")
                    headerSeen = true
                    return@forEachIndexed
                }
                try {
                    META_LINE.matchEntire(line)?.let { match ->
                        metadata[match.groupValues[1]] = unescape(match.groupValues[2])
                        return@forEachIndexed
                    }
                    DATA_LINE.matchEntire(line)?.let { match ->
                        val kind = if (match.groupValues[2] == "TX") TranscriptEvent.Kind.SENT else TranscriptEvent.Kind.RECEIVED
                        events += TranscriptEvent(millis(match.groupValues[1]), kind, unescape(match.groupValues[3]))
                        return@forEachIndexed
                    }
                    LOST_LINE.matchEntire(line)?.let { match ->
                        events += TranscriptEvent(millis(match.groupValues[1]), TranscriptEvent.Kind.CONNECTION_LOST)
                        return@forEachIndexed
                    }
                } catch (e: IllegalArgumentException) {
                    fail(e.message ?: "invalid line")
                }
                fail("unrecognised line")
            }
            require(headerSeen) { "Not a transcript: no \"$HEADER\" line" }
            return Transcript(events, metadata)
        }

        private fun millis(digits: String) =
            (digits.toLongOrNull() ?: throw IllegalArgumentException("time out of range")).milliseconds

        /**
         * [bytes]: event data, where everything outside printable ASCII is written as `\xHH`.
         * Otherwise (metadata) only control characters are escaped and other text is kept as UTF-8.
         */
        internal fun escape(text: String, bytes: Boolean): String = buildString {
            for (c in text) {
                when {
                    c == '\\' -> append("\\\\")
                    c == '"' -> append("\\\"")
                    c == '\r' -> append("\\r")
                    c == '\n' -> append("\\n")
                    c == '\t' -> append("\\t")
                    c.code < 0x20 || c.code == 0x7F || (bytes && c.code > 0x7E) ->
                        append("\\x").append(c.code.toHex2())
                    else -> append(c)
                }
            }
        }

        internal fun unescape(text: String): String = buildString {
            var i = 0
            while (i < text.length) {
                val c = text[i++]
                require(c != '"') { "unescaped quote" }
                if (c != '\\') {
                    append(c)
                    continue
                }
                require(i < text.length) { "dangling backslash" }
                when (val e = text[i++]) {
                    '\\', '"' -> append(e)
                    'r' -> append('\r')
                    'n' -> append('\n')
                    't' -> append('\t')
                    'x' -> {
                        val hex = text.substring(i, minOf(i + 2, text.length))
                        require(hex.length == 2 && hex.isHex()) { "bad \\x escape" }
                        append(hex.toInt(16).toChar())
                        i += 2
                    }
                    else -> throw IllegalArgumentException("unknown escape \\$e")
                }
            }
        }
    }
}
