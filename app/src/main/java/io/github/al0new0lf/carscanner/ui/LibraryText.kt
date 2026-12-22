package io.github.al0new0lf.carscanner.ui

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.obd.simulator.DemoScenario

/*
 * The OBD library speaks English: its readiness monitor names and connection steps are fixed texts.
 * They are matched here to translated resources; a text the app doesn't know yet (a newer library)
 * is shown as the library wrote it.
 */

private val MONITORS = mapOf(
    "Misfire" to R.string.monitor_misfire,
    "Fuel system" to R.string.monitor_fuel_system,
    "Components" to R.string.monitor_components,
    "Catalyst" to R.string.monitor_catalyst,
    "Heated catalyst" to R.string.monitor_heated_catalyst,
    "Evaporative system (EVAP)" to R.string.monitor_evap,
    "Secondary air system" to R.string.monitor_secondary_air,
    "A/C refrigerant" to R.string.monitor_ac_refrigerant,
    "Oxygen sensor" to R.string.monitor_oxygen_sensor,
    "Oxygen sensor heater" to R.string.monitor_oxygen_sensor_heater,
    "EGR / VVT system" to R.string.monitor_egr_vvt,
    "NMHC catalyst" to R.string.monitor_nmhc_catalyst,
    "NOx / SCR aftertreatment" to R.string.monitor_nox_scr,
    "Boost pressure" to R.string.monitor_boost_pressure,
    "Exhaust gas sensor" to R.string.monitor_exhaust_gas_sensor,
    "Particulate filter (DPF)" to R.string.monitor_dpf,
)

/** A readiness monitor's name ([io.github.al0new0lf.obd.Monitor.name]) in the user's language. */
fun monitorLabel(name: String): UiText = MONITORS[name]?.let { uiText(it) } ?: rawText(name)

private val STEPS = mapOf(
    "Opening connection…" to R.string.step_opening,
    "Resetting adapter…" to R.string.step_resetting,
    "Configuring adapter…" to R.string.step_configuring,
    "Searching for the car's protocol…" to R.string.step_searching_protocol,
    "Reading vehicle info…" to R.string.step_reading_info,
)

// No else branch: a new scenario in the simulator doesn't compile until it has its texts.
/** A demo adapter's name, in the user's language. */
fun demoName(scenario: DemoScenario): UiText = uiText(
    when (scenario) {
        DemoScenario.IBIZA_RUNNING -> R.string.demo_ibiza_running
        DemoScenario.CODES_CLEARED -> R.string.demo_codes_cleared
        DemoScenario.FLAKY_CLONE -> R.string.demo_flaky_clone
        DemoScenario.IGNITION_OFF -> R.string.demo_ignition_off
    },
)

/** What a demo adapter simulates, in the user's language. */
fun demoDescription(scenario: DemoScenario): UiText = uiText(
    when (scenario) {
        DemoScenario.IBIZA_RUNNING -> R.string.demo_ibiza_running_description
        DemoScenario.CODES_CLEARED -> R.string.demo_codes_cleared_description
        DemoScenario.FLAKY_CLONE -> R.string.demo_flaky_clone_description
        DemoScenario.IGNITION_OFF -> R.string.demo_ignition_off_description
    },
)

private val CONTACTING = Regex("""Contacting the car \((.+)\)…""")

/** A step of [io.github.al0new0lf.carscanner.obd.AdapterLink.connect] in the user's language. */
fun connectStepText(step: String): UiText {
    STEPS[step]?.let { return uiText(it) }
    CONTACTING.matchEntire(step)?.let { return uiText(R.string.step_contacting, it.groupValues[1]) }
    return rawText(step)
}
