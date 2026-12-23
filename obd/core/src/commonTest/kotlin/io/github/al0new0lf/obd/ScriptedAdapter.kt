package io.github.al0new0lf.obd

/**
 * An ELM327 with headers off (the client's state before connect) that answers AT commands with OK,
 * except those in [rejected], and requests from [replies]; anything else gets NO DATA.
 *
 * A key `"760 3E00"` answers a request only while the header is 760 (set with `AT SH`); a key
 * `"3E00"` answers it whatever the header.
 *
 * [firstReplies] are used up one by one before [replies], with the same keys; a null one is silence:
 * not even a prompt.
 */
internal class ScriptedAdapter(
    private val replies: Map<String, List<String>> = emptyMap(),
    private val rejected: Set<String> = emptySet(),
    firstReplies: Map<String, List<List<String>?>> = emptyMap(),
) : ObdTransport {
    private val firstReplies = firstReplies.mapValues { ArrayDeque(it.value) }
    val sent = mutableListOf<String>()
    private val pending = ArrayDeque<Byte>()
    private var header = "7DF"

    override suspend fun write(bytes: ByteArray) {
        val command = bytes.decodeToString().trimEnd('\r')
        sent += command
        val first = firstReplies["$header $command"] ?: firstReplies[command]
        val lines = when {
            !first.isNullOrEmpty() -> first.removeFirst() ?: return
            command in rejected -> listOf("?")
            command.startsWith("AT") -> {
                if (command.startsWith("ATSH")) header = command.removePrefix("ATSH")
                listOf("OK")
            }
            else -> replies["$header $command"] ?: replies[command] ?: listOf("NO DATA")
        }
        (lines.joinToString("") { "$it\r" } + "\r>").encodeToByteArray().forEach { pending.addLast(it) }
    }

    override suspend fun read(buffer: ByteArray): Int {
        var n = 0
        while (n < buffer.size && pending.isNotEmpty()) buffer[n++] = pending.removeFirst()
        return n
    }

    override fun close() = Unit
}
