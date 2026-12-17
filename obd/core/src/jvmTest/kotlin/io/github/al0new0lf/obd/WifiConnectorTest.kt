package io.github.al0new0lf.obd

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.SocketFactory
import kotlin.concurrent.thread
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class WifiConnectorTest {

    private val loopback = InetAddress.getLoopbackAddress()
    private val server = ServerSocket(0, 1, loopback)
    private val host = loopback.hostAddress
    private val port = server.localPort

    @AfterTest
    fun tearDown() {
        server.close()
    }

    /** Accepts one connection and answers each CR-terminated command like an ELM327 would. */
    private fun serveOneClient(reply: (String) -> String): Thread = thread(isDaemon = true) {
        server.accept().use { client ->
            val input = client.getInputStream()
            val output = client.getOutputStream()
            val command = StringBuilder()
            while (true) {
                val byte = input.read()
                if (byte < 0) break
                if (byte == '\r'.code) {
                    output.write(("${command}\r${reply(command.toString())}\r\r>").encodeToByteArray())
                    output.flush()
                    command.clear()
                } else {
                    command.append(byte.toChar())
                }
            }
        }
    }

    private fun runWithTimeout(block: suspend () -> Unit) = runBlocking { withTimeout(10.seconds) { block() } }

    @Test
    fun exchangesCommandsWithAnAdapterOverTcp() = runWithTimeout {
        serveOneClient { command -> if (command == "ATI") "ELM327 v1.5" else "?" }
        Elm327(WifiConnector().connect(host, port)).use { elm ->
            assertEquals(listOf("ELM327 v1.5"), elm.send("ATI"))
            assertEquals(listOf("?"), elm.send("ATXX"))
        }
    }

    @Test
    fun disablesNagleAndClosesTheSocketWithTheTransport() = runWithTimeout {
        serveOneClient { "OK" }
        val sockets = mutableListOf<Socket>()
        val factory = object : SocketFactory() {
            override fun createSocket(): Socket = Socket().also { sockets += it }
            override fun createSocket(host: String, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int) =
                throw UnsupportedOperationException()
            override fun createSocket(host: InetAddress, port: Int) = throw UnsupportedOperationException()
            override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int) =
                throw UnsupportedOperationException()
        }

        val transport = WifiConnector(socketFactory = factory).connect(host, port)
        val socket = sockets.single()
        assertTrue(socket.tcpNoDelay)

        transport.close()
        assertTrue(socket.isClosed)
        assertFailsWith<ConnectionLostException> { transport.write("ATI\r".encodeToByteArray()) }
    }

    @Test
    fun readFailsWhenTheAdapterDropsTheConnection() = runWithTimeout {
        val server = thread(isDaemon = true) { server.accept().close() }
        val transport = WifiConnector().connect(host, port)
        server.join()
        assertFailsWith<ConnectionLostException> { transport.read(ByteArray(16)) }
        transport.close()
    }

    @Test
    fun readWaitingForDataCanBeCancelled() = runWithTimeout {
        serveOneClient { "OK" }
        WifiConnector().connect(host, port).use { transport ->
            // Elm327 applies its timeouts this way: by cancelling a read that has no data yet.
            assertNull(withTimeoutOrNull(200.milliseconds) { transport.read(ByteArray(16)) })
            transport.write("ATI\r".encodeToByteArray())
            assertTrue(transport.read(ByteArray(16)) > 0)
        }
    }

    @Test
    fun throwsIOExceptionWhenNothingListens()= runWithTimeout {
        server.close() // frees the port: connecting to it is refused
        assertFailsWith<IOException> { WifiConnector().connect(host, port) }
    }

    @Test
    fun rejectsInvalidArguments() = runWithTimeout {
        assertFailsWith<IllegalArgumentException> { WifiConnector(connectTimeout = Duration.ZERO) }
        assertFailsWith<IllegalArgumentException> { WifiConnector().connect(host, 0) }
    }

    @Test
    fun defaultsMatchCommonWifiAdapters() {
        assertEquals("192.168.0.10", WifiConnector.DEFAULT_HOST)
        assertEquals(35000, WifiConnector.DEFAULT_PORT)
    }
}
