package io.github.al0new0lf.carscanner.check

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.DistanceUnit
import io.github.al0new0lf.carscanner.ui.English
import io.github.al0new0lf.carscanner.ui.XmlStrings
import io.github.al0new0lf.carscanner.ui.inEnglish
import io.github.al0new0lf.obd.DtcStatus
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleIdentification
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.ObdTimeoutException
import io.github.al0new0lf.obd.Readiness
import io.github.al0new0lf.obd.TroubleCodes
import io.github.al0new0lf.obd.UdsTroubleCode
import io.github.al0new0lf.obd.UnansweredModule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class UsedCarCheckTest {

    private val noCodes = TroubleCodes(stored = emptyList(), pending = emptyList(), permanent = null)

    /** Spark ignition; catalyst, EVAP, O2 sensor and heater fitted. [incomplete]: bits of byte D. */
    private fun readiness(
        milOn: Boolean = false,
        stored: Int = 0,
        continuousIncomplete: Boolean = false,
        incomplete: Int = 0x00,
        warmUps: Int? = 200,
        km: Int? = 5000,
    ) = Readiness.parse(
        listOf((if (milOn) 0x80 else 0) or stored, if (continuousIncomplete) 0x77 else 0x07, 0x65, incomplete),
        warmUps = warmUps,
        kmSinceClear = km,
    )

    private fun module(request: Int, name: String, vararg codes: Pair<String, Int>) = ModuleScanResult(
        address = ModuleAddress(request, request + 8),
        identification = ModuleIdentification(name, null, null, null, null),
        faultCodes = codes.map { (code, status) -> UdsTroubleCode(code, 0x00, DtcStatus(status)) },
    )

    private val gearbox = module(0x7E1, "GEARBOX")

    private fun check(readings: UsedCarReadings) = UsedCarCheck(readings, LocalDateTime.of(2026, 12, 20, 15, 46))

    /** The finding whose English title starts with [title]. */
    private fun UsedCarCheck.finding(title: String): Finding =
        findings.firstOrNull { it.title.inEnglish().startsWith(title) }
            ?: throw AssertionError("No \"$title\" in ${findings.map { it.title.inEnglish() }}")

    @Test
    fun aCleanCarReportsNothingWrong() {
        val result = check(UsedCarReadings(noCodes, readiness(), modules = listOf(gearbox)))

        assertEquals(Verdict.NothingReported, result.verdict)
        assertTrue(result.findings.all { it.severity == Severity.Good })
        assertEquals(Severity.Good, result.finding("All 7 self-tests have completed").severity)
        assertEquals(Severity.Good, result.finding("The codes weren't cleared recently").severity)
        assertEquals("GEARBOX", result.finding("1 other module without fault codes").detail.inEnglish())
    }

    @Test
    fun aLitLightAndStoredCodesAreProblems() {
        val codes = TroubleCodes(stored = listOf("P0301", "P0171"), pending = listOf("P0420"), permanent = null)
        val result = check(UsedCarReadings(codes, readiness(milOn = true, stored = 2, incomplete = 0x04), kmWithMilOn = 37))

        assertEquals(Verdict.ProblemsFound, result.verdict)
        assertEquals("Check-engine light is on", result.findings.first().title.inEnglish())
        assertTrue(result.findings.first().detail.inEnglish().contains("37 km"))
        assertTrue(result.finding("2 stored fault codes").detail.inEnglish().startsWith("P0301 Cylinder 1 misfire detected; P0171"))
        assertEquals(Severity.Caution, result.finding("1 pending fault code").severity)
        // EVAP alone is common: worth mentioning, not worrying about.
        assertEquals(Severity.Info, result.finding("One self-test hasn't finished").severity)
    }

    @Test
    fun justClearedCodesAreWorthACloserLook() {
        val result = check(
            UsedCarReadings(noCodes, readiness(continuousIncomplete = true, incomplete = 0x65, warmUps = 0, km = 0)),
        )

        assertEquals(Verdict.WorthACloserLook, result.verdict)
        val cleared = result.finding("The codes were cleared recently")
        assertEquals(Severity.Caution, cleared.severity)
        assertTrue(cleared.detail.inEnglish(), cleared.detail.inEnglish().startsWith("Since then: 0 km, 0 warm-ups."))
        assertEquals(Severity.Caution, result.finding("7 of 7 self-tests haven't finished").severity)
    }

    @Test
    fun anyCounterUnderItsThresholdMeansRecentlyCleared() {
        fun cleared(km: Int?, warmUps: Int?, minutes: Int? = null) = check(
            UsedCarReadings(noCodes, readiness(km = km, warmUps = warmUps), minutesSinceClear = minutes),
        ).findings.any { it.title.inEnglish() == "The codes were cleared recently" }

        assertTrue(cleared(km = RECENT_CLEAR_KM - 1, warmUps = 100))
        assertTrue(cleared(km = 5000, warmUps = RECENT_CLEAR_WARM_UPS - 1))
        assertTrue(cleared(km = null, warmUps = null, minutes = 30))
        assertFalse(cleared(km = RECENT_CLEAR_KM, warmUps = RECENT_CLEAR_WARM_UPS, minutes = RECENT_CLEAR_ENGINE_MINUTES))
    }

    @Test
    fun withoutCountersTheCheckSaysSo() {
        val result = check(UsedCarReadings(noCodes, readiness(km = null, warmUps = null)))
        assertEquals(Severity.Info, result.finding("The car doesn't say when the codes were last cleared").severity)
    }

    @Test
    fun aPermanentCodeWithoutStoredCodesMeansAClearedFault() {
        val codes = TroubleCodes(stored = emptyList(), pending = emptyList(), permanent = listOf("P0301"))
        val result = check(UsedCarReadings(codes, readiness()))

        assertEquals(Verdict.ProblemsFound, result.verdict)
        assertTrue(result.finding("A fault was cleared but isn't fixed").detail.inEnglish().endsWith("P0301 Cylinder 1 misfire detected"))
    }

    @Test
    fun aLightThatWentOutByItselfIsMentioned() {
        val result = check(UsedCarReadings(noCodes, readiness(), kmWithMilOn = 12))
        val finding = result.finding("The check-engine light was on recently")
        assertEquals(Severity.Caution, finding.severity)
        assertTrue(finding.detail.inEnglish().contains("12 km"))
    }

    @Test
    fun moduleCodesFailingNowAreProblemsAndTheEngineIsNotCountedTwice() {
        val modules = listOf(
            module(0x7E0, "ENGINE", "P0301" to 0x08),
            module(0x760, "ABS ESP", "C0035" to 0x08),
            module(0x770, "AIRBAG", "B0001" to 0x89),
            gearbox,
        )
        val result = check(UsedCarReadings(noCodes, readiness(), modules = modules))

        assertEquals(Severity.Caution, result.finding("ABS ESP: 1 fault code").severity)
        assertEquals(Severity.Problem, result.finding("AIRBAG: 1 fault code").severity)
        assertTrue(result.finding("ABS ESP").detail.inEnglish().contains("C0035"))
        assertFalse(result.findings.any { it.title.inEnglish().startsWith("ENGINE") })
        assertEquals("GEARBOX", result.finding("1 other module without fault codes").detail.inEnglish())
    }

    @Test
    fun addressesTheAdapterFailedToCheckAreMentioned() {
        val failed = listOf(0x7E0, 0x7E2).map {
            UnansweredModule(ModuleAddress(it, it + 8), listOf(ObdTimeoutException("3E00")))
        }
        for (found in listOf(emptyList(), listOf(gearbox))) {
            val result = check(UsedCarReadings(noCodes, readiness(), modules = found, uncheckedModules = failed))
            val finding = result.finding("Some addresses couldn't be checked")
            assertEquals(Severity.Info, finding.severity)
            // The engine answered the OBD requests, so it was checked.
            assertTrue(finding.detail.inEnglish().contains("at 7E2/7EA."))
        }
    }

    @Test
    fun aModuleScanThatCouldNotRunIsExplained() {
        val result = check(UsedCarReadings(noCodes, readiness(), modules = null, moduleScanProblem = io.github.al0new0lf.carscanner.ui.rawText("Not on CAN.")))
        val finding = result.finding("Other modules weren't checked")
        assertEquals(Severity.Info, finding.severity)
        assertEquals("Not on CAN.", finding.detail.inEnglish())
    }

    @Test
    fun theReportListsFindingsAndReadings() {
        val codes = TroubleCodes(stored = emptyList(), pending = listOf("P0301"), permanent = null)
        val readings = UsedCarReadings(
            codes,
            readiness(continuousIncomplete = true, incomplete = 0x65, warmUps = 0, km = 0),
            modules = listOf(module(0x760, "ABS ESP", "C0035" to 0x28), gearbox),
        )
        val text = usedCarReportText(check(readings), appVersion = "0.1.0", English)

        assertTrue(text.startsWith("Used-car check, 2026-12-20 15:46\n\nResult: Worth a closer look\n"))
        assertTrue(text.contains("! The codes were cleared recently\n"))
        assertTrue(text.contains("  Pending: P0301 Cylinder 1 misfire detected\n"))
        assertTrue(text.contains("  Permanent: not reported by this car\n"))
        assertTrue(text.contains("Self-tests: 0 of 7 complete\n"))
        assertTrue(text.contains("Since the codes were last cleared: 0 km, 0 warm-ups\n"))
        assertTrue(text.contains("  ABS ESP (760/768): C0035 (Not failing now, Stored)\n"))
        assertTrue(text.contains("  GEARBOX (7E1/7E9): no fault codes\n"))
        assertTrue(text.endsWith("${English.string(R.string.check_limits)}\nMade with Car Scanner 0.1.0"))
    }

    @Test
    fun distancesFollowTheChosenUnitButThresholdsStayInKm() {
        val readings = UsedCarReadings(noCodes, readiness(milOn = true, km = 150, warmUps = 100), kmWithMilOn = 37)
        val result = UsedCarCheck(readings, LocalDateTime.of(2026, 12, 20, 15, 46), DistanceUnit.Miles)

        assertTrue(result.findings.first().detail.inEnglish().contains("driven 23 mi with the light on"))
        // 150 km is under the 200 km threshold, though 93 mi isn't under 200.
        val cleared = result.finding("The codes were cleared recently")
        assertTrue(cleared.detail.inEnglish(), cleared.detail.inEnglish().startsWith("Since then: 93 mi, 100 warm-ups."))
        assertTrue(usedCarReportText(result, "0.1.0", English).contains("Since the codes were last cleared: 93 mi, 100 warm-ups\n"))
        // Changing the unit afterwards writes the findings again.
        assertTrue(result.copy(distanceUnit = DistanceUnit.Kilometers).findings.first().detail.inEnglish().contains("37 km"))
    }

    /** Every finding and the report put into words in each language, without a missing argument. */
    @Test
    fun theReportReadsInEveryLanguage() {
        val codes = TroubleCodes(stored = listOf("P0301"), pending = listOf("P0420"), permanent = listOf("P0171"))
        val readings = UsedCarReadings(
            codes,
            readiness(milOn = true, continuousIncomplete = true, incomplete = 0x65, warmUps = 3, km = 12),
            kmWithMilOn = 37,
            minutesSinceClear = 75,
            modules = listOf(module(0x760, "ABS ESP", "C0035" to 0x28), module(0x770, "AIRBAG", "B0001" to 0x89), gearbox),
        )
        val french = usedCarReportText(check(readings), "0.1.0", XmlStrings("fr"))
        assertTrue(french, french.startsWith("Contrôle véhicule d’occasion, 2026-12-20 15:46\n\nRésultat\u00A0: Problèmes détectés\n"))
        assertTrue(french, french.contains("12 km, 3 cycles de chauffe, 1 h 15 min de fonctionnement moteur"))
        val arabic = usedCarReportText(check(readings), "0.1.0", XmlStrings("ar"))
        assertTrue(arabic, arabic.contains("النتيجة: وُجدت مشكلات"))
        assertTrue(arabic, arabic.contains("12 كم، 3 دورات تسخين"))
        for (text in listOf(french, arabic)) assertFalse(text, text.contains("%"))
    }
}
