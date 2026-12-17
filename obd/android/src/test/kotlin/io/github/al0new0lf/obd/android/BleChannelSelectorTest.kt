package io.github.al0new0lf.obd.android

import io.github.al0new0lf.obd.android.BleProfile.Companion.uuid16
import io.github.al0new0lf.obd.android.GattCharacteristicInfo.Companion.PROPERTY_INDICATE
import io.github.al0new0lf.obd.android.GattCharacteristicInfo.Companion.PROPERTY_NOTIFY
import io.github.al0new0lf.obd.android.GattCharacteristicInfo.Companion.PROPERTY_WRITE
import io.github.al0new0lf.obd.android.GattCharacteristicInfo.Companion.PROPERTY_WRITE_NO_RESPONSE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class BleChannelSelectorTest {

    private val gap = service(0x1800, char(0x2A00, 0x02))
    private val deviceInfo = service(0x180A, char(0x2A29, 0x02))

    private fun char(uuid: Int, properties: Int) = GattCharacteristicInfo(uuid16(uuid), properties)
    private fun service(uuid: Int, vararg chars: GattCharacteristicInfo) = GattServiceInfo(uuid16(uuid), chars.toList())
    private fun select(vararg services: GattServiceInfo) = BleChannelSelector.select(services.toList(), BleProfile.KNOWN)

    @Test
    fun `uuid16 expands to the Bluetooth base UUID`() {
        assertEquals(UUID.fromString("0000fff0-0000-1000-8000-00805f9b34fb"), uuid16(0xFFF0))
        assertEquals(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"), uuid16(0x2902))
    }

    @Test
    fun `FFF0 clone - replies on FFF1, commands to FFF2`() {
        val channel = select(
            gap,
            deviceInfo,
            service(0xFFF0, char(0xFFF1, PROPERTY_NOTIFY), char(0xFFF2, PROPERTY_WRITE or PROPERTY_WRITE_NO_RESPONSE)),
        )!!
        assertEquals(uuid16(0xFFF0), channel.service)
        assertEquals(uuid16(0xFFF1), channel.notify)
        assertEquals(uuid16(0xFFF2), channel.write)
        assertFalse(channel.useIndication)
        assertFalse("acknowledged writes are preferred when both are offered", channel.writeWithoutResponse)
    }

    @Test
    fun `HM-10 style - one characteristic both ways, write without response only`() {
        val channel = select(gap, service(0xFFE0, char(0xFFE1, PROPERTY_NOTIFY or PROPERTY_WRITE_NO_RESPONSE)))!!
        assertEquals(uuid16(0xFFE1), channel.notify)
        assertEquals(uuid16(0xFFE1), channel.write)
        assertTrue(channel.writeWithoutResponse)
    }

    @Test
    fun `vendor 128-bit service`() {
        val serviceUuid = UUID.fromString("e7810a71-73ae-499d-8c15-faa9aef0c3f2")
        val charUuid = UUID.fromString("bef8d6c9-9c21-4c9e-b632-bd58c1009f9f")
        val channel = select(
            gap,
            GattServiceInfo(serviceUuid, listOf(GattCharacteristicInfo(charUuid, PROPERTY_NOTIFY or PROPERTY_WRITE))),
        )!!
        assertEquals(serviceUuid, channel.service)
        assertEquals(charUuid, channel.notify)
        assertEquals(charUuid, channel.write)
    }

    @Test
    fun `known profile wins over an earlier unknown service`() {
        val channel = select(
            service(0xABCD, char(0xABCE, PROPERTY_NOTIFY or PROPERTY_WRITE)),
            service(0xFFF0, char(0xFFF1, PROPERTY_NOTIFY), char(0xFFF2, PROPERTY_WRITE)),
        )!!
        assertEquals(uuid16(0xFFF0), channel.service)
    }

    @Test
    fun `unknown adapter - generic search skips standard services`() {
        val channel = select(
            gap,
            service(0x180F, char(0x2A19, PROPERTY_NOTIFY or PROPERTY_WRITE)), // battery: never the link
            service(0xBEEF, char(0xBEE1, PROPERTY_INDICATE), char(0xBEE2, PROPERTY_WRITE)),
        )!!
        assertEquals(uuid16(0xBEEF), channel.service)
        assertEquals(uuid16(0xBEE1), channel.notify)
        assertEquals(uuid16(0xBEE2), channel.write)
        assertTrue("indicate-only reply characteristic", channel.useIndication)
    }

    @Test
    fun `known service with the wrong properties falls through to the generic search`() {
        // FFF1 can't notify here, so the FFF0 profile doesn't match; FFF0 itself is still a
        // candidate for the generic search through FFF3.
        val channel = select(service(0xFFF0, char(0xFFF1, PROPERTY_WRITE), char(0xFFF3, PROPERTY_NOTIFY)))!!
        assertEquals(uuid16(0xFFF3), channel.notify)
        assertEquals(uuid16(0xFFF1), channel.write)
    }

    @Test
    fun `no serial-like service - null`() {
        assertNull(select(gap, deviceInfo, service(0xAAAA, char(0xAAAB, 0x02))))
        assertNull(select())
    }

    @Test
    fun `writes are split into pieces of at most 20 bytes`() {
        val command = "0902\r".encodeToByteArray()
        assertEquals(1, chunkForBle(command, 20).size)
        assertArrayEquals(command, chunkForBle(command, 20).single())

        val long = ByteArray(45) { it.toByte() }
        val chunks = chunkForBle(long, 20)
        assertEquals(listOf(20, 20, 5), chunks.map { it.size })
        assertArrayEquals(long, chunks.reduce { acc, bytes -> acc + bytes })
        assertTrue(chunkForBle(ByteArray(0), 20).isEmpty())
    }
}
