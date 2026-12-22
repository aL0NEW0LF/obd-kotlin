package io.github.al0new0lf.carscanner.obd

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import io.github.al0new0lf.obd.ObdTransport
import io.github.al0new0lf.obd.WifiConnector
import kotlinx.coroutines.CompletableDeferred
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/** The phone isn't on any Wi-Fi network, so it can't be on the adapter's. */
class NoWifiNetworkException : IOException("The phone isn't connected to a Wi-Fi network")

/** The phone is on Wi-Fi, but the adapter didn't accept a connection at [host]:[port]. */
class WifiAdapterUnreachableException(val host: String, val port: Int, cause: IOException) :
    IOException("No adapter answered at $host:$port", cause)

/** How long to wait for Android to hand over the Wi-Fi network. */
private val WIFI_NETWORK_TIMEOUT = 3.seconds

/**
 * Connects to a Wi-Fi ELM327 adapter over the phone's Wi-Fi network.
 *
 * The adapter's network has no internet, so Android would send the connection over mobile data
 * and may even leave that Wi-Fi network. Requesting a Wi-Fi network without the internet capability
 * avoids both: the socket is bound to it, and the request (held until the transport is closed) tells
 * Android the network is in use.
 */
suspend fun connectWifiAdapter(context: Context, host: String, port: Int): ObdTransport {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val wifi = CompletableDeferred<Network?>()
    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            wifi.complete(network)
        }

        override fun onUnavailable() {
            wifi.complete(null)
        }
    }
    val request = NetworkRequest.Builder()
        .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
        .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        .build()
    connectivity.requestNetwork(request, callback, WIFI_NETWORK_TIMEOUT.inWholeMilliseconds.toInt())

    fun release() {
        try {
            connectivity.unregisterNetworkCallback(callback)
        } catch (_: IllegalArgumentException) {
            // Already unregistered.
        }
    }
    try {
        val network = wifi.await() ?: throw NoWifiNetworkException()
        val transport = try {
            WifiConnector(socketFactory = network.socketFactory).connect(host, port)
        } catch (e: IOException) {
            throw WifiAdapterUnreachableException(host, port, e)
        }
        return object : ObdTransport by transport {
            override fun close() {
                transport.close()
                release()
            }
        }
    } catch (e: Throwable) {
        release()
        throw e
    }
}
