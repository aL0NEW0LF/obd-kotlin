package io.github.al0new0lf.obd.android

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import androidx.annotation.RequiresPermission
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.io.IOException

/** A Bluetooth LE device seen during a scan. */
public class BleDevice(
    /** MAC address, to pass to [BleConnector.connect]. */
    public val address: String,
    /** The name it advertises (e.g. `OBDII`, `IOS-Vlink`), or null if it doesn't advertise one. */
    public val name: String?,
    /** Signal strength in dBm: closer to 0 is nearer. */
    public val rssi: Int,
) {
    override fun toString(): String = "BleDevice(address=$address, name=$name, rssi=$rssi)"
}

/**
 * Finds nearby Bluetooth LE devices, to let the user pick their adapter.
 *
 * Needs the BLUETOOTH_SCAN runtime permission on Android 12+ (declare it with
 * `android:usesPermissionFlags="neverForLocation"` if the app doesn't use location), or location
 * permission on Android 11 and older. Android allows only a few scans per 30 seconds per app.
 */
public class BleScanner(context: Context) {

    private val context: Context = context.applicationContext

    /**
     * Scans while the flow is collected, emitting every advertisement (the same device repeatedly,
     * with updated [BleDevice.rssi]). No filter is applied: adapters don't share a common service
     * UUID, so pick by name. Stop the scan by cancelling the collection.
     *
     * @throws IOException (through the flow) if Bluetooth is off or the scan can't start.
     */
    @SuppressLint("MissingPermission") // Required by this function's own @RequiresPermission.
    @RequiresPermission(Manifest.permission.BLUETOOTH_SCAN)
    public fun scan(): Flow<BleDevice> = callbackFlow {
        val scanner = context.getSystemService(BluetoothManager::class.java)?.adapter?.bluetoothLeScanner
            ?: throw IOException("Bluetooth is off")
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                trySend(result.toBleDevice())
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { trySend(it.toBleDevice()) }
            }

            override fun onScanFailed(errorCode: Int) {
                close(IOException("Bluetooth LE scan failed (error $errorCode)"))
            }
        }
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanner.startScan(null, settings, callback)
        awaitClose { runCatching { scanner.stopScan(callback) } }
    }

    // The advertised name comes from the scan record: reading BluetoothDevice.name would need
    // BLUETOOTH_CONNECT as well.
    private fun ScanResult.toBleDevice() = BleDevice(
        address = device.address,
        name = scanRecord?.deviceName?.takeIf { it.isNotBlank() },
        rssi = rssi,
    )
}
