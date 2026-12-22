package io.github.al0new0lf.carscanner.trip

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.StringWriter
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset

class TripCsvTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val columns = listOf(
        TripColumn(0x0C, TripCsv.header("Engine speed", "RPM")),
        TripColumn(0x05, TripCsv.header("Coolant temp", "°C")),
        TripColumn(0x1F, TripCsv.header("Time since start", "")),
    )
    private val t0 = OffsetDateTime.of(2026, 12, 17, 14, 3, 22, 512_000_000, ZoneOffset.ofHours(1))

    @Test
    fun headersAreAsciiWithUnits() {
        assertEquals(
            "timestamp,elapsed_s,Engine speed (RPM),Coolant temp (degC),Time since start",
            TripCsv.headerLine(columns),
        )
        assertEquals("Vehicle speed (km/h)", TripCsv.header("Vehicle speed", "Km/h"))
    }

    @Test
    fun rowNormalisesDecimalsAndLeavesGapsForMissingValues() {
        val row = TripCsv.rowLine(
            t0,
            elapsedMs = 1_250,
            columns = columns,
            values = mapOf(0x0C to "782", 0x05 to "45,3", 0x1F to null),
        )
        assertEquals("2026-12-17T14:03:22.512+01:00,1.3,782,45.3,", row)
    }

    @Test
    fun escaping() {
        assertEquals("plain", TripCsv.escape("plain"))
        assertEquals("\"a,b\"", TripCsv.escape("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", TripCsv.escape("say \"hi\""))
        assertEquals("00:12:04", TripCsv.normalize("00:12:04"))
    }

    @Test
    fun recorderWritesHeaderThenRows() {
        val out = StringWriter()
        val recorder = TripRecorder(out, columns)
        recorder.writeRow(t0, 0, mapOf(0x0C to "780", 0x05 to "20,0", 0x1F to "00:00:05"))
        recorder.writeRow(t0.plusSeconds(1), 1_000, mapOf(0x0C to "800"))
        recorder.close()
        recorder.writeRow(t0.plusSeconds(2), 2_000, mapOf(0x0C to "999")) // ignored after close

        val lines = out.toString().split("\r\n").filter { it.isNotEmpty() }
        assertEquals(3, lines.size)
        assertEquals(2, recorder.rows)
        assertEquals("2026-12-17T14:03:22.512+01:00,0.0,780,20.0,00:00:05", lines[1])
        assertEquals("2026-12-17T14:03:23.512+01:00,1.0,800,,", lines[2])
    }

    @Test
    fun storeListsSummariesNewestFirst() {
        val store = TripStore(tmp.root)
        val older = store.newTripFile(LocalDateTime.of(2026, 12, 16, 9, 0, 0))
        val newer = store.newTripFile(LocalDateTime.of(2026, 12, 17, 14, 3, 22))

        TripRecorder(older, columns).close() // header only
        TripRecorder(newer, columns).use {
            it.writeRow(t0, 0, mapOf(0x0C to "780"))
            it.writeRow(t0.plusSeconds(754), 754_400, mapOf(0x0C to "2100"))
        }

        val trips = store.list()
        assertEquals(listOf(newer.name, older.name), trips.map { it.file.name })
        assertEquals(LocalDateTime.of(2026, 12, 17, 14, 3, 22), trips[0].startedAt)
        assertEquals(2, trips[0].rows)
        assertEquals(754L, trips[0].durationSec)
        assertEquals(0, trips[1].rows)
        assertNull(trips[1].durationSec)
    }

    @Test
    fun sameSecondGetsSuffixAndDeleteStaysInsideFolder() {
        val store = TripStore(tmp.newFolder("trips"))
        val time = LocalDateTime.of(2026, 12, 17, 14, 3, 22)
        val first = store.newTripFile(time).apply { writeText("x") }
        val second = store.newTripFile(time)
        assertEquals("trip_2026-12-17_14-03-22_2.csv", second.name)

        val outside = tmp.newFile("elsewhere.csv")
        assertTrue(!store.delete(outside) && outside.exists())
        assertTrue(store.delete(first))
    }
}
