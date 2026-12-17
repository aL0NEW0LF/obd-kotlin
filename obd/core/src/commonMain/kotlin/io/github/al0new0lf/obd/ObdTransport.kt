package io.github.al0new0lf.obd

/**
 * A byte pipe to an ELM327-compatible adapter: Bluetooth, Wi-Fi, USB serial, or a simulator.
 *
 * Implementations don't have to be thread-safe: [Elm327] makes one call at a time.
 * Ready-made implementations on the JVM: `StreamTransport` over an InputStream/OutputStream pair, and
 * `WifiConnector` for Wi-Fi (TCP) adapters.
 */
public interface ObdTransport : AutoCloseable {

    /** Writes all of [bytes]. Throws [ConnectionLostException] if the link is gone. */
    public suspend fun write(bytes: ByteArray)

    /**
     * Suspends until at least one byte has arrived, copies up to `buffer.size` bytes into [buffer]
     * and returns how many. Must be cancellable: timeouts are applied by cancelling this call.
     * Throws [ConnectionLostException] once the link is closed.
     */
    public suspend fun read(buffer: ByteArray): Int

    /** Releases the link. Must not throw. */
    override fun close()
}
