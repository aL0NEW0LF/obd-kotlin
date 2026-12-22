package io.github.al0new0lf.carscanner.obd

import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.RecordingTransport
import io.github.al0new0lf.obd.ReplayTransport
import io.github.al0new0lf.obd.Transcript
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.random.Random

class SessionLogTest {

    private val info = SessionLogInfo(
        appVersion = "1.0",
        phone = "samsung SM-G990B",
        android = "16",
        adapter = "OBDII",
        link = "Bluetooth Classic",
        date = LocalDate.of(2026, 12, 17),
    )

    /** A demo connection, recorded the way CarScanner records every connection. */
    private fun recordedDemoSession(): Transcript = runBlocking {
        val recorder = RecordingTransport(SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(1)), maxEvents = SESSION_LOG_MAX_EVENTS)
        ObdClient(recorder).use { it.connect() }
        recorder.transcript()
    }

    @Test
    fun exportMasksTheVinAndStillReplays(): Unit = runBlocking {
        val text = sessionLogText(recordedDemoSession(), info, truncated = false)

        val vin = ObdClient(ReplayTransport(Transcript.parse(text))).use { it.connect().vin }
        assertEquals("DEMXXXXXXXXXXXXXX", vin)
    }

    @Test
    fun headerSaysWhereTheLogComesFrom() {
        val metadata = Transcript.parse(sessionLogText(recordedDemoSession(), info, truncated = false)).metadata

        assertEquals(
            mapOf(
                "app" to "Car Scanner 1.0",
                "phone" to "samsung SM-G990B",
                "android" to "16",
                "adapter" to "OBDII",
                "link" to "Bluetooth Classic",
                "date" to "2026-12-17",
            ),
            metadata,
        )
    }

    @Test
    fun truncatedLogsSaySo() {
        val text = sessionLogText(Transcript(emptyList()), info, truncated = true)
        assertTrue(text.contains("meta truncated \"only the first $SESSION_LOG_MAX_EVENTS events were kept\""))
        assertFalse(sessionLogText(Transcript(emptyList()), info, truncated = false).contains("truncated"))
    }

    @Test
    fun fileNameSortsByDate() {
        assertEquals("obd-session-2026-12-17-0905.txt", sessionLogFileName(LocalDateTime.of(2026, 12, 17, 9, 5)))
    }
}
