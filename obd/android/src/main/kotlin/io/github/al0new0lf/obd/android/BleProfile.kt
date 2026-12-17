package io.github.al0new0lf.obd.android

import java.util.UUID

/**
 * Where a Bluetooth LE ELM327 adapter exposes its serial link: the GATT [service], the
 * characteristic it sends replies on ([notify]) and the one that takes commands ([write]).
 * Both can be the same characteristic.
 *
 * BLE adapters have no standard serial profile, so every manufacturer picks its own. [KNOWN] covers
 * the common ones; [BleConnector] falls back to a generic search when none of them matches.
 */
public class BleProfile(
    public val service: UUID,
    public val notify: UUID,
    public val write: UUID,
) {
    override fun toString(): String = "BleProfile(service=$service, notify=$notify, write=$write)"

    public companion object {
        /** Profiles of common ELM327 BLE adapters, tried in this order. */
        public val KNOWN: List<BleProfile> = listOf(
            // Most BLE clones: replies on FFF1, commands to FFF2.
            BleProfile(uuid16(0xFFF0), uuid16(0xFFF1), uuid16(0xFFF2)),
            // HM-10 style modules: one characteristic for both directions.
            BleProfile(uuid16(0xFFE0), uuid16(0xFFE1), uuid16(0xFFE1)),
            // Vgate iCar / vLinker family.
            BleProfile(
                UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2"),
                UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
                UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f"),
            ),
            BleProfile(uuid16(0x18F0), uuid16(0x2AF0), uuid16(0x2AF1)),
        )

        /** Expands a 16-bit Bluetooth UUID such as `0xFFF0` to its 128-bit form. */
        public fun uuid16(value: Int): UUID {
            require(value in 0..0xFFFF) { "Not a 16-bit UUID: $value" }
            val hex = value.toString(16).padStart(4, '0')
            return UUID.fromString("0000$hex-0000-1000-8000-00805f9b34fb")
        }
    }
}

/** A GATT characteristic as reported by service discovery: its UUID and property bits. */
internal class GattCharacteristicInfo(val uuid: UUID, val properties: Int) {
    val canNotify: Boolean get() = properties and (PROPERTY_NOTIFY or PROPERTY_INDICATE) != 0
    val canWrite: Boolean get() = properties and (PROPERTY_WRITE or PROPERTY_WRITE_NO_RESPONSE) != 0

    companion object {
        // Same values as BluetoothGattCharacteristic.PROPERTY_*; kept here so this file is plain JVM.
        const val PROPERTY_WRITE_NO_RESPONSE = 0x04
        const val PROPERTY_WRITE = 0x08
        const val PROPERTY_NOTIFY = 0x10
        const val PROPERTY_INDICATE = 0x20
    }
}

internal class GattServiceInfo(val uuid: UUID, val characteristics: List<GattCharacteristicInfo>)

/** The characteristics chosen for the serial link, and how to use them. */
internal data class BleChannel(
    val service: UUID,
    val notify: UUID,
    val write: UUID,
    /** The reply characteristic only supports indications (acknowledged notifications). */
    val useIndication: Boolean,
    /** The command characteristic only supports writes without response. */
    val writeWithoutResponse: Boolean,
)

internal object BleChannelSelector {

    /** GAP, GATT, Device Information, Battery and Nordic DFU: never the serial link. */
    private val STANDARD_SERVICES: Set<UUID> =
        listOf(0x1800, 0x1801, 0x180A, 0x180F, 0xFE59).map { BleProfile.uuid16(it) }.toSet()

    /**
     * Picks the serial link among the discovered [services]: the first matching known profile,
     * otherwise the first vendor service that has a characteristic to subscribe to and one to
     * write to (preferring a single characteristic that does both). Null if there's none.
     */
    fun select(services: List<GattServiceInfo>, profiles: List<BleProfile>): BleChannel? {
        for (profile in profiles) {
            val service = services.firstOrNull { it.uuid == profile.service } ?: continue
            val notify = service.characteristics.firstOrNull { it.uuid == profile.notify && it.canNotify } ?: continue
            val write = service.characteristics.firstOrNull { it.uuid == profile.write && it.canWrite } ?: continue
            return channel(service, notify, write)
        }
        for (service in services) {
            if (service.uuid in STANDARD_SERVICES) continue
            val both = service.characteristics.firstOrNull { it.canNotify && it.canWrite }
            if (both != null) return channel(service, both, both)
            val notify = service.characteristics.firstOrNull { it.canNotify } ?: continue
            val write = service.characteristics.firstOrNull { it.canWrite } ?: continue
            return channel(service, notify, write)
        }
        return null
    }

    private fun channel(service: GattServiceInfo, notify: GattCharacteristicInfo, write: GattCharacteristicInfo) =
        BleChannel(
            service = service.uuid,
            notify = notify.uuid,
            write = write.uuid,
            useIndication = notify.properties and GattCharacteristicInfo.PROPERTY_NOTIFY == 0,
            writeWithoutResponse = write.properties and GattCharacteristicInfo.PROPERTY_WRITE == 0,
        )
}

/** Splits [bytes] into pieces of at most [size] bytes: what fits in one BLE write. */
internal fun chunkForBle(bytes: ByteArray, size: Int): List<ByteArray> {
    require(size > 0) { "Chunk size must be positive" }
    return (bytes.indices step size).map { start -> bytes.copyOfRange(start, minOf(start + size, bytes.size)) }
}
