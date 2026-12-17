package io.github.al0new0lf.obd

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * [ObdTransport] over a blocking stream pair: a Bluetooth RFCOMM socket, a USB serial port…
 * For Wi-Fi adapters (TCP) use [WifiConnector]: when a TCP peer closes the connection,
 * [InputStream.available] stays 0, so this class would keep waiting instead of reporting it.
 *
 * Reads poll [InputStream.available] every [pollInterval] instead of blocking in
 * [InputStream.read], so they can be cancelled and timed out. An ELM327 typically answers in
 * 30–150 ms, so a few milliseconds of polling cost nothing noticeable.
 *
 * @param onClose closes the underlying connection (e.g. the socket). Defaults to closing both streams.
 */
public class StreamTransport(
    private val input: InputStream,
    private val output: OutputStream,
    private val pollInterval: Duration = 5.milliseconds,
    private val onClose: () -> Unit = {
        input.close()
        output.close()
    },
) : ObdTransport {

    @Volatile
    private var closed = false

    override suspend fun write(bytes: ByteArray) {
        withContext(Dispatchers.IO) {
            if (closed) throw ConnectionLostException()
            try {
                output.write(bytes)
                output.flush()
            } catch (e: IOException) {
                throw ConnectionLostException(cause = e)
            }
        }
    }

    override suspend fun read(buffer: ByteArray): Int {
        while (true) {
            val count = withContext(Dispatchers.IO) { readAvailable(buffer) }
            if (count > 0) return count
            delay(pollInterval)
        }
    }

    /** Reads what is already there without blocking; 0 if nothing yet. */
    private fun readAvailable(buffer: ByteArray): Int {
        if (closed) throw ConnectionLostException()
        try {
            val available = input.available()
            if (available <= 0) return 0
            val count = input.read(buffer, 0, minOf(available, buffer.size))
            if (count < 0) throw ConnectionLostException("The adapter closed the connection")
            return count
        } catch (e: IOException) {
            throw ConnectionLostException(cause = e)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { onClose() }
    }
}
