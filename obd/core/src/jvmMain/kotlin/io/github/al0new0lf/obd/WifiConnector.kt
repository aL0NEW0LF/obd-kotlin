package io.github.al0new0lf.obd

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import javax.net.SocketFactory
import kotlin.concurrent.Volatile
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

/**
 * Connects to Wi-Fi ELM327 adapters. They are plain TCP servers, almost always at
 * [DEFAULT_HOST]:[DEFAULT_PORT] on the access point they create. Join that Wi-Fi network first.
 * This also works with any ELM327 reachable over TCP, such as a desktop emulator.
 *
 * On Android the app needs the INTERNET permission. The adapter's network has no internet access,
 * so Android may send the connection over mobile data instead. To prevent that, pass the Wi-Fi
 * network's factory as [socketFactory] (`network.socketFactory`, with the `Network` obtained from a
 * `NetworkRequest` with `TRANSPORT_WIFI`).
 *
 * @param socketFactory creates the socket. Defaults to the system factory.
 * @param connectTimeout how long to wait for the adapter to accept the connection. Cancelling
 *   [connect] takes effect once the attempt ends, so this also bounds how long cancellation waits.
 */
public class WifiConnector(
    private val socketFactory: SocketFactory = SocketFactory.getDefault(),
    private val connectTimeout: Duration = 5.seconds,
) {

    init {
        require(connectTimeout.isPositive()) { "connectTimeout must be positive: $connectTimeout" }
    }

    /**
     * Opens a TCP connection to the adapter and returns it as an [ObdTransport] for [ObdClient].
     *
     * The transport throws [ConnectionLostException] once the adapter closes the connection.
     *
     * @throws IOException if the adapter can't be reached (wrong network, wrong address, adapter
     *   off or already used by another app), including a `SocketTimeoutException` after
     *   [connectTimeout].
     */
    public suspend fun connect(host: String = DEFAULT_HOST, port: Int = DEFAULT_PORT): ObdTransport {
        require(port in 1..65535) { "Invalid port: $port" }
        val socket = socketFactory.createSocket()
        try {
            return withContext(Dispatchers.IO) {
                // Commands are a few bytes each; don't let Nagle's algorithm hold them back.
                socket.tcpNoDelay = true
                val timeoutMillis = connectTimeout.inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
                socket.connect(InetSocketAddress(host, port), timeoutMillis)
                SocketTransport(socket)
            }
        } catch (e: Throwable) {
            // Also on cancellation: withContext throws after a successful connect if cancelled.
            runCatching { socket.close() }
            throw e
        }
    }

    public companion object {
        /** The address used by nearly all Wi-Fi ELM327 adapters. */
        public const val DEFAULT_HOST: String = "192.168.0.10"

        /** The TCP port used by nearly all Wi-Fi ELM327 adapters. */
        public const val DEFAULT_PORT: Int = 35000
    }
}

/**
 * [ObdTransport] over a connected TCP socket.
 *
 * Unlike [StreamTransport], reads block in [java.io.InputStream.read] for at most [readSlice] at a
 * time. That way the end of the stream is seen (`available()` stays 0 on a closed TCP connection, so
 * polling it would wait forever), data is returned as soon as it arrives, and cancellation still
 * takes effect within [readSlice].
 */
internal class SocketTransport(
    private val socket: Socket,
    readSlice: Duration = 50.milliseconds,
) : ObdTransport {

    private val input = socket.getInputStream()
    private val output = socket.getOutputStream()

    @Volatile
    private var closed = false

    init {
        socket.soTimeout = readSlice.inWholeMilliseconds.coerceIn(1, Int.MAX_VALUE.toLong()).toInt()
    }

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
        require(buffer.isNotEmpty()) { "Empty buffer" }
        while (true) {
            // withContext checks for cancellation each time a slice ends.
            val count = withContext(Dispatchers.IO) { readSlice(buffer) }
            if (count > 0) return count
        }
    }

    /** Waits up to one read slice for data; 0 if none arrived. */
    private fun readSlice(buffer: ByteArray): Int {
        if (closed) throw ConnectionLostException()
        try {
            val count = input.read(buffer, 0, buffer.size)
            if (count < 0) throw ConnectionLostException("The adapter closed the connection")
            return count
        } catch (_: SocketTimeoutException) {
            return 0
        } catch (e: IOException) {
            throw ConnectionLostException(cause = e)
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { socket.close() }
    }
}
