package io.github.al0new0lf.obd.android

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresPermission
import io.github.al0new0lf.obd.ConnectionLostException
import io.github.al0new0lf.obd.ObdTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * Connects to Bluetooth Low Energy ELM327 adapters (the "BLE" or "iOS-compatible" dongles).
 *
 * BLE adapters aren't paired in the system settings: find them with [BleScanner], then pass the
 * address to [connect]. On Android 12+ the app needs the BLUETOOTH_CONNECT runtime permission
 * (and BLUETOOTH_SCAN to scan). Classic "mini" adapters that pair with a PIN use
 * [BluetoothConnector] instead.
 *
 * @param profiles where to look for the adapter's serial link, in order; see [BleProfile.KNOWN].
 * @param connectTimeout how long the connection and service discovery may take.
 */
public class BleConnector(
    context: Context,
    private val profiles: List<BleProfile> = BleProfile.KNOWN,
    private val connectTimeout: Duration = 15.seconds,
) {
    private val context: Context = context.applicationContext

    /**
     * Connects to the BLE adapter with the given MAC [address], finds its serial service and
     * subscribes to its replies. The result is an [ObdTransport] for
     * [io.github.al0new0lf.obd.ObdClient].
     *
     * @throws IOException if the device can't be reached or isn't an ELM327 adapter.
     */
    @RequiresPermission(Manifest.permission.BLUETOOTH_CONNECT)
    public suspend fun connect(address: String): ObdTransport {
        val adapter = context.getSystemService(BluetoothManager::class.java)?.adapter
            ?: throw IOException("This device has no Bluetooth")
        val transport = BleTransport(context)
        try {
            transport.open(adapter.getRemoteDevice(address), profiles, connectTimeout)
            return transport
        } catch (e: Throwable) {
            transport.close()
            throw e
        }
    }
}

/**
 * [ObdTransport] over a GATT connection: commands are written to one characteristic (in pieces of
 * at most 20 bytes, each acknowledged before the next) and replies arrive as notifications on
 * another, queued until [read] takes them.
 */
@SuppressLint("MissingPermission") // Only created by BleConnector.connect, which requires BLUETOOTH_CONNECT.
internal class BleTransport(private val context: Context) : ObdTransport {

    private val incoming = Channel<ByteArray>(Channel.UNLIMITED)
    private var pending: ByteArray? = null
    private var pendingOffset = 0

    private val writeLock = Mutex()
    private val connected = CompletableDeferred<Unit>()
    private val servicesDiscovered = CompletableDeferred<Unit>()

    @Volatile private var descriptorWritten: CompletableDeferred<Int>? = null
    @Volatile private var characteristicWritten: CompletableDeferred<Int>? = null
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var closed = false

    private lateinit var channel: BleChannel
    private lateinit var writeCharacteristic: BluetoothGattCharacteristic

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS && newState == BluetoothProfile.STATE_CONNECTED) {
                connected.complete(Unit)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED || status != BluetoothGatt.GATT_SUCCESS) {
                linkLost(IOException("Bluetooth LE connection lost (status $status)"))
            }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                servicesDiscovered.complete(Unit)
            } else {
                servicesDiscovered.completeExceptionally(IOException("Service discovery failed (status $status)"))
            }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            descriptorWritten?.complete(status)
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            characteristicWritten?.complete(status)
        }

        // Android 13+.
        override fun onCharacteristicChanged(
            gatt: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            received(characteristic, value)
        }

        // Android 12 and older. On 13+ only the overload above is called.
        @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                received(characteristic, characteristic.value ?: return)
            }
        }
    }

    suspend fun open(device: BluetoothDevice, profiles: List<BleProfile>, timeout: Duration) {
        // Deprecated in API 37 in favour of connectGatt(BluetoothGattConnectionSettings, ...), which
        // older versions don't have. This overload still works everywhere from API 23.
        @Suppress("DEPRECATION")
        val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Couldn't start a Bluetooth LE connection")
        this.gatt = gatt
        step(timeout, "connecting") { connected.await() }

        if (!gatt.discoverServices()) throw IOException("Couldn't start service discovery")
        step(timeout, "listing its services") { servicesDiscovered.await() }

        val services = gatt.services.map { service ->
            GattServiceInfo(service.uuid, service.characteristics.map { GattCharacteristicInfo(it.uuid, it.properties) })
        }
        val selected = BleChannelSelector.select(services, profiles)
            ?: throw IOException("This Bluetooth LE device doesn't look like an ELM327 adapter (no serial service)")
        channel = selected
        val service = gatt.getService(selected.service)
        writeCharacteristic = service.getCharacteristic(selected.write)
        subscribe(gatt, service.getCharacteristic(selected.notify), selected.useIndication)
    }

    private suspend fun subscribe(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, indication: Boolean) {
        if (!gatt.setCharacteristicNotification(characteristic, true)) {
            throw IOException("The adapter refused notifications")
        }
        // Some clones notify without a client configuration descriptor: nothing more to do then.
        val descriptor = characteristic.getDescriptor(CLIENT_CONFIG) ?: return
        val value = if (indication) {
            BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
        } else {
            BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        }
        val done = CompletableDeferred<Int>().also { descriptorWritten = it }
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeDescriptor(descriptor, value) == BluetoothStatusCodes.SUCCESS
        } else {
            @Suppress("DEPRECATION")
            descriptor.value = value
            @Suppress("DEPRECATION")
            gatt.writeDescriptor(descriptor)
        }
        if (!started) throw IOException("Couldn't subscribe to the adapter's replies")
        val status = step(WRITE_TIMEOUT, "subscribing to replies") { done.await() }
        if (status != BluetoothGatt.GATT_SUCCESS) throw IOException("Subscribing to replies failed (status $status)")
    }

    override suspend fun write(bytes: ByteArray) {
        val gatt = gatt
        if (closed || gatt == null) throw ConnectionLostException()
        writeLock.withLock {
            for (chunk in chunkForBle(bytes, CHUNK_SIZE)) writeChunk(gatt, chunk)
        }
    }

    private suspend fun writeChunk(gatt: BluetoothGatt, chunk: ByteArray) {
        val type = if (channel.writeWithoutResponse) {
            BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        } else {
            BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
        }
        val done = CompletableDeferred<Int>().also { characteristicWritten = it }
        val started = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            gatt.writeCharacteristic(writeCharacteristic, chunk, type) == BluetoothStatusCodes.SUCCESS
        } else {
            writeCharacteristic.writeType = type
            @Suppress("DEPRECATION")
            writeCharacteristic.value = chunk
            @Suppress("DEPRECATION")
            gatt.writeCharacteristic(writeCharacteristic)
        }
        if (!started) throw ConnectionLostException("The adapter refused a write")
        // Android reports every write here, with or without response, once the stack has sent it.
        val status = withTimeoutOrNull(WRITE_TIMEOUT) { done.await() }
            ?: throw ConnectionLostException("The adapter didn't acknowledge a write")
        if (status != BluetoothGatt.GATT_SUCCESS) throw ConnectionLostException("Write to the adapter failed (status $status)")
    }

    override suspend fun read(buffer: ByteArray): Int {
        val chunk = pending ?: try {
            incoming.receive().also { pendingOffset = 0 }
        } catch (e: ClosedReceiveChannelException) {
            throw ConnectionLostException(cause = e)
        }
        val count = minOf(buffer.size, chunk.size - pendingOffset)
        chunk.copyInto(buffer, 0, pendingOffset, pendingOffset + count)
        pendingOffset += count
        pending = if (pendingOffset < chunk.size) chunk else null
        return count
    }

    override fun close() {
        if (closed) return
        closed = true
        linkLost(IOException("Connection closed"))
        gatt?.let { gatt ->
            runCatching { gatt.disconnect() }
            runCatching { gatt.close() }
        }
    }

    private fun received(characteristic: BluetoothGattCharacteristic, value: ByteArray) {
        if (::channel.isInitialized && characteristic.uuid == channel.notify && value.isNotEmpty()) {
            incoming.trySend(value.copyOf())
        }
    }

    /** Fails everything that is waiting: the connection steps, a pending write, and [read]. */
    private fun linkLost(cause: IOException) {
        connected.completeExceptionally(cause)
        servicesDiscovered.completeExceptionally(cause)
        descriptorWritten?.completeExceptionally(cause)
        characteristicWritten?.completeExceptionally(ConnectionLostException(cause = cause))
        incoming.close(ConnectionLostException(cause = cause))
    }

    private suspend fun <T : Any> step(timeout: Duration, what: String, block: suspend () -> T): T =
        withTimeoutOrNull(timeout) { block() }
            ?: throw IOException("The Bluetooth LE adapter didn't respond while $what")

    private companion object {
        /** Client Characteristic Configuration descriptor: turns notifications on. */
        val CLIENT_CONFIG: UUID = BleProfile.uuid16(0x2902)

        /** A write without a negotiated MTU carries at most 20 bytes; ELM327 commands are shorter. */
        const val CHUNK_SIZE = 20
        val WRITE_TIMEOUT = 5.seconds
    }
}
