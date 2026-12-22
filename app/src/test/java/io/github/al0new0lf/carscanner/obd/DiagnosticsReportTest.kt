package io.github.al0new0lf.carscanner.obd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.net.URLDecoder
import java.time.LocalDate

class DiagnosticsReportTest {

    private val info = SessionLogInfo(
        appVersion = "1.0",
        phone = "samsung SM-G990B",
        android = "16",
        adapter = "OBDII",
        link = "Bluetooth Classic",
        date = LocalDate.of(2026, 12, 18),
    )

    private val failed = SessionOutcome.Failed(
        problem = "Couldn't connect to OBDII. Check that it is plugged in.",
        error = "IOException: read failed, socket might closed or timeout, read ret: -1",
    )

    /** The query of [url], decoded, as GitHub will read it. */
    private fun queryOf(url: String): Map<String, String> =
        URI(url).rawQuery.split('&').associate { field ->
            val (key, value) = field.split('=', limit = 2)
            key to URLDecoder.decode(value, Charsets.UTF_8)
        }

    @Test
    fun issueUrlPrefillsTheAdapterReportForm() {
        val report = DiagnosticsReport(info, SessionOutcome.Connected("ELM327 v2.1", "ISO 15765-4 (CAN 11/500)"), hasLog = true)

        val query = queryOf(report.issueUrl())

        assertEquals("adapter_report.yml", query["template"])
        assertEquals("Adapter report: OBDII, connected", query["title"])
        assertEquals("OBDII (Bluetooth Classic)", query["adapter"])
        assertEquals("ISO 15765-4 (CAN 11/500)", query["protocol"])
        assertEquals("samsung SM-G990B, Android 16", query["phone"])
        assertEquals("Car Scanner 1.0", query["version"])
        assertTrue(query.getValue("notes").contains("Adapter reports: ELM327 v2.1"))
    }

    @Test
    fun issueUrlEncodesSpacesAndSymbolsUnambiguously() {
        val url = DiagnosticsReport(info.copy(adapter = "V-LINK & co+"), failed, hasLog = false).issueUrl()

        assertFalse("a '+' could be read as a space", url.substringAfter('?').contains('+'))
        assertFalse(url.contains(' '))
        assertEquals("V-LINK & co+ (Bluetooth Classic)", queryOf(url)["adapter"])
    }

    @Test
    fun failedConnectionReportsProblemAndError() {
        val report = DiagnosticsReport(info, failed, hasLog = false)

        assertEquals("Doesn't connect", report.result)
        assertEquals("Adapter report: OBDII, doesn't connect", report.subject)
        val text = report.text()
        assertTrue(text.contains("Problem: ${failed.problem}"))
        assertTrue(text.contains("Error: ${failed.error}"))
        assertTrue(text.contains("No session log"))
        assertTrue(text.contains(ADAPTER_REPORT_FORM))
        assertFalse("no protocol is known", queryOf(report.issueUrl()).containsKey("protocol"))
    }

    @Test
    fun lostConnectionIsNotReportedAsWorking() {
        val lost = DiagnosticsReport(info, SessionOutcome.Connected("ELM327 v1.5", "AUTO, ISO 9141-2", lost = true), hasLog = true)

        assertEquals("Connected, then lost the connection", lost.result)
        assertTrue(lost.text().contains("attached session log"))
    }

    @Test
    fun errorDetailFollowsCausesAndMasksBluetoothAddresses() {
        val e = IOException("Couldn't open GATT", IllegalStateException("Device 00:1D:A5:68:98:8B disconnected (status 133)"))

        assertEquals(
            "IOException: Couldn't open GATT <- IllegalStateException: Device XX:XX:XX:XX:XX:XX disconnected (status 133)",
            errorDetail(e),
        )
    }
}
