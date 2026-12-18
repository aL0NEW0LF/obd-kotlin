package io.github.al0new0lf.obd

import io.github.al0new0lf.obd.TranscriptEvent.Kind.RECEIVED
import io.github.al0new0lf.obd.TranscriptEvent.Kind.SENT
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration

class BatteryVoltageTest {

    private fun adapterAnswering(reply: String) = ObdClient(
        ReplayTransport(Transcript(listOf(TranscriptEvent(Duration.ZERO, SENT, "ATRV\r"), TranscriptEvent(Duration.ZERO, RECEIVED, reply)))),
    )

    @Test
    fun voltageIsReadFromTheAdapter() = runTest {
        // Echo still on, as before connect() turns it off.
        assertEquals(12.6, adapterAnswering("ATRV\r12.6V\r\r>").readBatteryVoltage())
        assertEquals(14.2, adapterAnswering("14.2V\r\r>").readBatteryVoltage())
    }

    @Test
    fun adapterWithoutVoltageGivesNull() = runTest {
        assertNull(adapterAnswering("?\r\r>").readBatteryVoltage())
        assertNull(adapterAnswering("\r\r>").readBatteryVoltage())
    }

    @Test
    fun voltageLinesAreParsed() {
        assertEquals(12.6, parseVoltage(listOf("12.6V")))
        assertEquals(12.6, parseVoltage(listOf(" 12.6v ")))
        assertEquals(12.6, parseVoltage(listOf("12.6 V")))
        assertEquals(12.0, parseVoltage(listOf("12V")))
        assertEquals(13.85, parseVoltage(listOf("13.85V")))
        assertEquals(0.0, parseVoltage(listOf("0.0V"))) // adapter powered without a car
        assertEquals(12.6, parseVoltage(listOf("OK", "12.6V")))
    }

    @Test
    fun otherRepliesAreNotVoltages() {
        for (line in listOf("?", "OK", "12.6", "12,6V", "ELM327 v1.5", "41 0D 39", "-12.6V", "123.4V", "12.6V 12.7V", "")) {
            assertNull(parseVoltage(listOf(line)), line)
        }
        assertNull(parseVoltage(emptyList()))
    }
}
