package io.github.al0new0lf.carscanner.check

import androidx.annotation.StringRes
import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.DistanceUnit
import io.github.al0new0lf.carscanner.ui.StringSource
import io.github.al0new0lf.carscanner.ui.UiText
import io.github.al0new0lf.carscanner.ui.dtcStatusLabels
import io.github.al0new0lf.carscanner.ui.formatModuleAddress
import io.github.al0new0lf.carscanner.ui.monitorLabel
import io.github.al0new0lf.carscanner.ui.rawText
import io.github.al0new0lf.carscanner.ui.resolve
import io.github.al0new0lf.carscanner.ui.text
import io.github.al0new0lf.carscanner.ui.uiPlural
import io.github.al0new0lf.carscanner.ui.uiText
import io.github.al0new0lf.obd.DtcDescriptions
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.MonitorStatus
import io.github.al0new0lf.obd.Readiness
import io.github.al0new0lf.obd.TroubleCodes
import io.github.al0new0lf.obd.UdsTroubleCode
import io.github.al0new0lf.obd.UnansweredModule
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/*
 * Thresholds for "the codes were cleared recently". There is no standard for this: a seller who
 * clears the codes usually does it days before a viewing, so anything within roughly the last two
 * weeks of ordinary driving is worth asking about.
 */
internal const val RECENT_CLEAR_KM = 200
internal const val RECENT_CLEAR_WARM_UPS = 15
internal const val RECENT_CLEAR_ENGINE_MINUTES = 300

/** What the car reported for a used-car check. */
data class UsedCarReadings(
    val codes: TroubleCodes,
    /** Null if the engine didn't answer PID 01. */
    val readiness: Readiness?,
    /** PID 21, distance driven with the check-engine light on; null if not supported. */
    val kmWithMilOn: Int? = null,
    /** PID 4E, engine running time since the codes were cleared; null if not supported. */
    val minutesSinceClear: Int? = null,
    /** The modules found by the module scan; null if it couldn't run, see [moduleScanProblem]. */
    val modules: List<ModuleScanResult>? = null,
    val moduleScanProblem: UiText? = null,
    /** Addresses the adapter failed to check: there may be a module with fault codes there. */
    val uncheckedModules: List<UnansweredModule> = emptyList(),
)

enum class Severity(val symbol: String) {
    Problem("✕"),
    Caution("!"),
    Info("i"),
    Good("✓"),
}

data class Finding(val severity: Severity, val title: UiText, val detail: UiText)

enum class Verdict(@param:StringRes val headline: Int) {
    ProblemsFound(R.string.check_verdict_problems),
    WorthACloserLook(R.string.check_verdict_closer_look),
    NothingReported(R.string.check_verdict_nothing),
}

/**
 * A finished check: what was read, what it means, and when. Distances are put in [distanceUnit];
 * the thresholds stay in km, as the car reports them.
 */
data class UsedCarCheck(
    val readings: UsedCarReadings,
    val takenAt: LocalDateTime,
    val distanceUnit: DistanceUnit = DistanceUnit.Kilometers,
) {
    /** Most serious first. */
    val findings: List<Finding> = assessUsedCar(readings, distanceUnit)

    val verdict: Verdict
        get() = when {
            findings.any { it.severity == Severity.Problem } -> Verdict.ProblemsFound
            findings.any { it.severity == Severity.Caution } -> Verdict.WorthACloserLook
            else -> Verdict.NothingReported
        }
}

/** Turns the readings into findings, most serious first. */
fun assessUsedCar(r: UsedCarReadings, distanceUnit: DistanceUnit = DistanceUnit.Kilometers): List<Finding> = buildList {
    val codes = r.codes
    val readiness = r.readiness
    val milOn = readiness?.milOn == true
    val kmWithMil = r.kmWithMilOn?.takeIf { it > 0 }

    if (milOn) {
        val confirmed = uiText(R.string.check_mil_on_detail)
        val detail = kmWithMil?.let { sentences(confirmed, uiText(R.string.check_mil_on_driven, distanceUnit.text(it))) } ?: confirmed
        add(Finding(Severity.Problem, uiText(R.string.check_mil_on_title), detail))
    } else if (kmWithMil != null) {
        add(
            Finding(
                Severity.Caution,
                uiText(R.string.check_mil_recent_title),
                uiText(R.string.check_mil_recent_detail, distanceUnit.text(kmWithMil)),
            ),
        )
    }

    if (codes.stored.isNotEmpty()) {
        add(Finding(Severity.Problem, uiPlural(R.plurals.check_stored_codes, codes.stored.size), describeCodes(codes.stored)))
    }

    val permanentOnly = codes.permanent.orEmpty() - codes.stored.toSet()
    if (permanentOnly.isNotEmpty()) {
        add(
            Finding(
                Severity.Problem,
                uiText(R.string.check_permanent_title),
                uiText(R.string.check_permanent_detail, describeCodes(permanentOnly)),
            ),
        )
    }

    if (codes.pending.isNotEmpty()) {
        add(
            Finding(
                Severity.Caution,
                uiPlural(R.plurals.check_pending_codes, codes.pending.size),
                uiText(R.string.check_pending_detail, describeCodes(codes.pending)),
            ),
        )
    }

    addAll(clearFindings(r, distanceUnit))
    readiness?.let { addAll(readinessFindings(it)) }
        ?: add(Finding(Severity.Info, uiText(R.string.check_readiness_missing_title), uiText(R.string.check_readiness_missing_detail)))
    addAll(moduleFindings(r))
}.sortedBy { it.severity.ordinal }

private fun clearFindings(r: UsedCarReadings, distanceUnit: DistanceUnit): List<Finding> {
    val km = r.readiness?.kmSinceClear
    val warmUps = r.readiness?.warmUpsSinceClear
    val minutes = r.minutesSinceClear
    val since = sinceClear(km, warmUps, minutes, distanceUnit) ?: return listOf(
        Finding(Severity.Info, uiText(R.string.check_clear_unknown_title), uiText(R.string.check_clear_unknown_detail)),
    )
    val recent = (km != null && km < RECENT_CLEAR_KM) ||
        (warmUps != null && warmUps < RECENT_CLEAR_WARM_UPS) ||
        (minutes != null && minutes < RECENT_CLEAR_ENGINE_MINUTES)
    return listOf(
        if (recent) {
            Finding(Severity.Caution, uiText(R.string.check_cleared_recently_title), uiText(R.string.check_cleared_recently_detail, since))
        } else {
            Finding(Severity.Good, uiText(R.string.check_not_cleared_recently_title), uiText(R.string.check_not_cleared_recently_detail, since))
        },
    )
}

/** "1873 km, 112 warm-ups"; null if the car reports none of them. */
internal fun sinceClear(km: Int?, warmUps: Int?, engineMinutes: Int?, distanceUnit: DistanceUnit): UiText? = listOfNotNull(
    km?.let { distanceUnit.text(it) },
    warmUps?.let { uiPlural(R.plurals.check_since_warm_ups, it) },
    engineMinutes?.let { uiText(R.string.check_since_engine_time, formatEngineTime(it)) },
).takeIf { it.isNotEmpty() }?.let { UiText.Joined(it, uiText(R.string.list_separator)) }

private fun formatEngineTime(minutes: Int): UiText =
    if (minutes < 60) uiText(R.string.check_minutes, minutes) else uiText(R.string.check_hours_minutes, minutes / 60, minutes % 60)

private fun readinessFindings(readiness: Readiness): List<Finding> {
    val supported = readiness.supported
    val incomplete = readiness.incomplete
    return listOf(
        when {
            incomplete.isEmpty() -> Finding(
                Severity.Good,
                uiPlural(R.plurals.check_self_tests_complete, supported.size),
                uiText(R.string.check_self_tests_complete_detail),
            )
            // EVAP needs a cold start with a part-full tank and can take days: alone, it isn't suspicious.
            incomplete.size == 1 && incomplete.single().name.contains("EVAP") -> Finding(
                Severity.Info,
                uiText(R.string.check_one_self_test_pending_title, monitorLabel(incomplete.single().name)),
                uiText(R.string.check_one_self_test_pending_detail),
            )
            else -> Finding(
                Severity.Caution,
                uiPlural(R.plurals.check_self_tests_incomplete, incomplete.size, incomplete.size, supported.size),
                uiText(R.string.check_self_tests_incomplete_detail, list(incomplete.map { monitorLabel(it.name) })),
            )
        },
    )
}

private fun moduleFindings(r: UsedCarReadings): List<Finding> {
    val modules = r.modules ?: return listOf(
        Finding(
            Severity.Info,
            uiText(R.string.check_modules_not_checked_title),
            r.moduleScanProblem ?: uiText(R.string.check_module_scan_not_run),
        ),
    )
    val unchecked = r.uncheckedModules.map { it.address }.filter { it != ModuleAddress.ENGINE }
    val uncheckedFinding = if (unchecked.isEmpty()) {
        null
    } else {
        Finding(
            Severity.Info,
            uiText(R.string.check_modules_unchecked_title),
            uiText(R.string.check_modules_unchecked_detail, list(unchecked.map { rawText(formatModuleAddress(it)) })),
        )
    }
    // The engine's codes are the OBD ones above.
    val others = modules.filter { it.address != ModuleAddress.ENGINE }
    if (others.isEmpty()) {
        return listOfNotNull(
            Finding(Severity.Info, uiText(R.string.check_no_other_module_title), uiText(R.string.check_no_other_module_detail)),
            uncheckedFinding,
        )
    }
    val withCodes = others.filter { !it.faultCodes.isNullOrEmpty() }
    val clean = others.filter { it.faultCodes?.isEmpty() == true }
    return buildList {
        for (module in withCodes) {
            val codes = module.faultCodes.orEmpty()
            // A code failing now or lighting a warning lamp in the ABS or airbag is more than history.
            val serious = codes.any { it.status.testFailed || it.status.warningIndicator }
            add(
                Finding(
                    if (serious) Severity.Problem else Severity.Caution,
                    uiPlural(R.plurals.check_module_codes, codes.size, moduleName(module), codes.size),
                    codeList(codes.map { describeModuleCode(it) }),
                ),
            )
        }
        if (clean.isNotEmpty()) {
            add(
                Finding(
                    Severity.Good,
                    uiPlural(R.plurals.check_clean_modules, clean.size),
                    list(clean.map { moduleName(it) }),
                ),
            )
        }
        uncheckedFinding?.let(::add)
    }
}

internal fun moduleName(module: ModuleScanResult): UiText =
    module.identification?.systemName?.let(::rawText) ?: uiText(R.string.check_module_at, formatModuleAddress(module.address))

private fun sentences(vararg parts: UiText): UiText = UiText.Joined(parts.toList())

private fun list(items: List<UiText>): UiText = UiText.Joined(items, uiText(R.string.list_separator))

/** Fault codes with their descriptions, which come from the OBD library in English. */
private fun codeList(items: List<UiText>): UiText = UiText.Joined(items, uiText(R.string.code_list_separator))

private fun describeCodes(codes: List<String>): UiText = codeList(codes.map { rawText(describeCode(it)) })

private fun describeCode(code: String): String {
    val description = DtcDescriptions.describe(code).description ?: return code
    return "$code $description"
}

private fun describeModuleCode(code: UdsTroubleCode): UiText {
    val labels = dtcStatusLabels(code.status)
    if (labels.isEmpty()) return rawText(describeCode(code.code))
    return uiText(R.string.check_code_with_status, describeCode(code.code), list(labels.map { uiText(it) }))
}

/**
 * The check as plain text in the user's language, to share with a mechanic or keep. Leaves out the
 * VIN: it identifies the car's owner, and whoever reads the report can see it on the car.
 */
fun usedCarReportText(check: UsedCarCheck, appVersion: String, strings: StringSource): String = buildString {
    fun words(text: UiText) = text.resolve(strings)
    fun words(@StringRes id: Int, vararg args: Any) = words(uiText(id, *args))

    val r = check.readings
    appendLine(words(R.string.check_report_title, check.takenAt.format(REPORT_DATE)))
    appendLine()
    appendLine(words(R.string.check_report_result, uiText(check.verdict.headline)))
    for (finding in check.findings) {
        appendLine()
        appendLine("${finding.severity.symbol} ${words(finding.title)}")
        appendLine("  ${words(finding.detail)}")
    }

    appendLine()
    appendLine(words(R.string.check_report_engine_codes))
    appendLine("  " + words(R.string.check_report_stored, reportCodes(r.codes.stored)))
    appendLine("  " + words(R.string.check_report_pending, reportCodes(r.codes.pending)))
    appendLine(
        "  " + words(
            R.string.check_report_permanent,
            r.codes.permanent?.let(::reportCodes) ?: uiText(R.string.check_report_permanent_unsupported),
        ),
    )

    r.readiness?.let { readiness ->
        appendLine()
        val supported = readiness.supported
        appendLine(words(R.string.check_report_self_tests, supported.count { it.status == MonitorStatus.Complete }, supported.size))
        supported.forEach { appendLine("  ${if (it.status == MonitorStatus.Complete) "✓" else "…"} ${words(monitorLabel(it.name))}") }
    }
    sinceClear(r.readiness?.kmSinceClear, r.readiness?.warmUpsSinceClear, r.minutesSinceClear, check.distanceUnit)?.let {
        appendLine()
        appendLine(words(R.string.check_report_since_clear, it))
    }

    r.modules?.filter { it.address != ModuleAddress.ENGINE }?.takeIf { it.isNotEmpty() }?.let { modules ->
        appendLine()
        appendLine(words(R.string.check_report_other_modules))
        for (module in modules) {
            val codes = module.faultCodes
            val text = when {
                codes == null -> uiText(R.string.check_report_module_codes_unknown)
                codes.isEmpty() -> uiText(R.string.check_report_module_no_codes)
                else -> codeList(codes.map { describeModuleCode(it) })
            }
            appendLine("  " + words(R.string.check_report_module, moduleName(module), formatModuleAddress(module.address), text))
        }
    }

    appendLine()
    appendLine(words(R.string.check_limits))
    append(words(R.string.check_report_made_with, appVersion))
}

private fun reportCodes(codes: List<String>): UiText = if (codes.isEmpty()) uiText(R.string.check_report_none) else describeCodes(codes)

private val REPORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
