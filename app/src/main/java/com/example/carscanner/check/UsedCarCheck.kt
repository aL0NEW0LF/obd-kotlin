package com.example.carscanner.check

import com.example.carscanner.ui.dtcStatusLabels
import com.example.carscanner.ui.formatModuleAddress
import io.github.al0new0lf.obd.DtcDescriptions
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ModuleScanResult
import io.github.al0new0lf.obd.MonitorStatus
import io.github.al0new0lf.obd.Readiness
import io.github.al0new0lf.obd.TroubleCodes
import io.github.al0new0lf.obd.UdsTroubleCode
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
    val moduleScanProblem: String? = null,
)

enum class Severity(val symbol: String) {
    Problem("✕"),
    Caution("!"),
    Info("i"),
    Good("✓"),
}

data class Finding(val severity: Severity, val title: String, val detail: String)

enum class Verdict(val headline: String) {
    ProblemsFound("Problems found"),
    WorthACloserLook("Worth a closer look"),
    NothingReported("No problems reported"),
}

/** A finished check: what was read, what it means, and when. */
data class UsedCarCheck(val readings: UsedCarReadings, val takenAt: LocalDateTime) {
    /** Most serious first. */
    val findings: List<Finding> = assessUsedCar(readings)

    val verdict: Verdict
        get() = when {
            findings.any { it.severity == Severity.Problem } -> Verdict.ProblemsFound
            findings.any { it.severity == Severity.Caution } -> Verdict.WorthACloserLook
            else -> Verdict.NothingReported
        }
}

/** What the check can't tell, shown with every result. */
const val CHECK_LIMITS: String =
    "This check reads what the car's electronics report. It can't see mechanical wear, rust or " +
        "accident damage, and it can't verify the mileage. Have the car inspected by a mechanic before buying."

/** Turns the readings into findings, most serious first. */
fun assessUsedCar(r: UsedCarReadings): List<Finding> = buildList {
    val codes = r.codes
    val readiness = r.readiness
    val milOn = readiness?.milOn == true
    val kmWithMil = r.kmWithMilOn?.takeIf { it > 0 }

    if (milOn) {
        val driven = kmWithMil?.let { " The car has been driven $it km with the light on." }.orEmpty()
        add(Finding(Severity.Problem, "Check-engine light is on", "The engine computer has confirmed a fault.$driven"))
    } else if (kmWithMil != null) {
        add(
            Finding(
                Severity.Caution,
                "The check-engine light was on recently",
                "The car was driven $kmWithMil km with it on. It goes out by itself when a fault stops " +
                    "showing up for a while. Ask the seller what it was.",
            ),
        )
    }

    if (codes.stored.isNotEmpty()) {
        add(Finding(Severity.Problem, count(codes.stored.size, "stored fault code"), describeCodes(codes.stored)))
    }

    val permanentOnly = codes.permanent.orEmpty() - codes.stored.toSet()
    if (permanentOnly.isNotEmpty()) {
        add(
            Finding(
                Severity.Problem,
                "A fault was cleared but isn't fixed",
                "The engine computer keeps a permanent code until it has checked that the fault is gone, " +
                    "and a scan tool can't erase it: ${describeCodes(permanentOnly)}",
            ),
        )
    }

    if (codes.pending.isNotEmpty()) {
        add(
            Finding(
                Severity.Caution,
                count(codes.pending.size, "pending fault code"),
                "Seen once, not confirmed yet. Often the first sign of a fault coming back after the codes " +
                    "were cleared: ${describeCodes(codes.pending)}",
            ),
        )
    }

    addAll(clearFindings(r))
    readiness?.let { addAll(readinessFindings(it)) }
        ?: add(Finding(Severity.Info, "The engine didn't report its self-tests", "Readiness monitors (PID 01) weren't answered."))
    addAll(moduleFindings(r))
}.sortedBy { it.severity.ordinal }

private fun clearFindings(r: UsedCarReadings): List<Finding> {
    val km = r.readiness?.kmSinceClear
    val warmUps = r.readiness?.warmUpsSinceClear
    val minutes = r.minutesSinceClear
    val since = sinceClear(km, warmUps, minutes) ?: return listOf(
        Finding(
            Severity.Info,
            "The car doesn't say when the codes were last cleared",
            "It doesn't report the distance or warm-ups since then.",
        ),
    )
    val recent = (km != null && km < RECENT_CLEAR_KM) ||
        (warmUps != null && warmUps < RECENT_CLEAR_WARM_UPS) ||
        (minutes != null && minutes < RECENT_CLEAR_ENGINE_MINUTES)
    return listOf(
        if (recent) {
            Finding(
                Severity.Caution,
                "The codes were cleared recently",
                "Since then: $since. Clearing the codes, or disconnecting the battery, also turns off the " +
                    "check-engine light, so a fault can stay hidden for a while. Ask the seller why, or check " +
                    "again after a few days of driving.",
            )
        } else {
            Finding(Severity.Good, "The codes weren't cleared recently", "Since the last clear: $since.")
        },
    )
}

/** "1873 km, 112 warm-ups"; null if the car reports none of them. */
internal fun sinceClear(km: Int?, warmUps: Int?, engineMinutes: Int?): String? = listOfNotNull(
    km?.let { "$it km" },
    warmUps?.let { count(it, "warm-up") },
    engineMinutes?.let { "${formatEngineTime(it)} of engine running" },
).takeIf { it.isNotEmpty() }?.joinToString(", ")

private fun formatEngineTime(minutes: Int): String =
    if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"

private fun readinessFindings(readiness: Readiness): List<Finding> {
    val supported = readiness.supported
    val incomplete = readiness.incomplete
    return listOf(
        when {
            incomplete.isEmpty() -> Finding(
                Severity.Good,
                "All ${supported.size} self-tests have completed",
                "The engine computer has run every emissions self-test (readiness monitor) it has since the codes were last cleared.",
            )
            // EVAP needs a cold start with a part-full tank and can take days: alone, it isn't suspicious.
            incomplete.size == 1 && incomplete.single().name.contains("EVAP") -> Finding(
                Severity.Info,
                "One self-test hasn't finished: ${incomplete.single().name}",
                "Common: it only runs under specific conditions and can take several days.",
            )
            else -> Finding(
                Severity.Caution,
                "${incomplete.size} of ${supported.size} self-tests haven't finished",
                "Not finished: ${incomplete.joinToString { it.name }}. They start again when the codes are " +
                    "cleared or the battery is disconnected, and finish after some ordinary driving. A car whose " +
                    "codes were cleared to hide a fault looks the same.",
            )
        },
    )
}

private fun moduleFindings(r: UsedCarReadings): List<Finding> {
    val modules = r.modules ?: return listOf(
        Finding(Severity.Info, "Other modules weren't checked", r.moduleScanProblem ?: "The module scan didn't run."),
    )
    // The engine's codes are the OBD ones above.
    val others = modules.filter { it.address != ModuleAddress.ENGINE }
    if (others.isEmpty()) {
        return listOf(
            Finding(
                Severity.Info,
                "No other module answered",
                "Modules outside the standard OBD addresses need their address added on the Modules tab.",
            ),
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
                    "${moduleName(module)}: ${count(codes.size, "fault code")}",
                    codes.joinToString("; ") { describeModuleCode(it) },
                ),
            )
        }
        if (clean.isNotEmpty()) {
            add(Finding(Severity.Good, "${count(clean.size, "other module")} without fault codes", clean.joinToString { moduleName(it) }))
        }
    }
}

internal fun moduleName(module: ModuleScanResult): String =
    module.identification?.systemName ?: "Module at ${formatModuleAddress(module.address)}"

private fun describeCodes(codes: List<String>): String = codes.joinToString("; ") { describeCode(it) }

private fun describeCode(code: String): String {
    val description = DtcDescriptions.describe(code).description ?: return code
    return "$code $description"
}

private fun describeModuleCode(code: UdsTroubleCode): String {
    val labels = dtcStatusLabels(code.status)
    return describeCode(code.code) + if (labels.isEmpty()) "" else " (${labels.joinToString().lowercase()})"
}

private fun count(n: Int, noun: String): String = "$n $noun${if (n == 1) "" else "s"}"

/**
 * The check as plain text, to share with a mechanic or keep. Leaves out the VIN: it identifies the
 * car's owner, and whoever reads the report can see it on the car.
 */
fun usedCarReportText(check: UsedCarCheck, appVersion: String): String = buildString {
    val r = check.readings
    appendLine("Used-car check, ${check.takenAt.format(REPORT_DATE)}")
    appendLine()
    appendLine("Result: ${check.verdict.headline}")
    for (finding in check.findings) {
        appendLine()
        appendLine("${finding.severity.symbol} ${finding.title}")
        appendLine("  ${finding.detail}")
    }

    appendLine()
    appendLine("Engine fault codes")
    appendLine("  Stored: ${codeList(r.codes.stored)}")
    appendLine("  Pending: ${codeList(r.codes.pending)}")
    appendLine("  Permanent: ${r.codes.permanent?.let(::codeList) ?: "not reported by this car"}")

    r.readiness?.let { readiness ->
        appendLine()
        val supported = readiness.supported
        appendLine("Self-tests: ${supported.count { it.status == MonitorStatus.Complete }} of ${supported.size} complete")
        supported.forEach { appendLine("  ${if (it.status == MonitorStatus.Complete) "✓" else "…"} ${it.name}") }
    }
    sinceClear(r.readiness?.kmSinceClear, r.readiness?.warmUpsSinceClear, r.minutesSinceClear)?.let {
        appendLine()
        appendLine("Since the codes were last cleared: $it")
    }

    r.modules?.filter { it.address != ModuleAddress.ENGINE }?.takeIf { it.isNotEmpty() }?.let { modules ->
        appendLine()
        appendLine("Other modules")
        for (module in modules) {
            val codes = module.faultCodes
            val text = when {
                codes == null -> "fault codes not reported"
                codes.isEmpty() -> "no fault codes"
                else -> codes.joinToString("; ") { describeModuleCode(it) }
            }
            appendLine("  ${moduleName(module)} (${formatModuleAddress(module.address)}): $text")
        }
    }

    appendLine()
    appendLine(CHECK_LIMITS)
    append("Made with Car Scanner $appVersion")
}

private fun codeList(codes: List<String>): String = if (codes.isEmpty()) "none" else describeCodes(codes)

private val REPORT_DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm", Locale.ROOT)
