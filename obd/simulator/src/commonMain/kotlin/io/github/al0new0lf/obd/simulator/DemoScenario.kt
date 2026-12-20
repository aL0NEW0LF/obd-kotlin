package io.github.al0new0lf.obd.simulator

/** Built-in simulated adapters, so an app can be developed and demoed without a car. */
public enum class DemoScenario(public val displayName: String, public val description: String) {
    IBIZA_RUNNING(
        displayName = "Demo · Ibiza 1.2 engine running",
        description = "Simulated ELM327 v2.1 and engine ECU: live data on a drive loop, 2 stored + 1 pending fault code; " +
            "gearbox, ABS, airbag, body and cluster modules answer UDS",
    ),
    FLAKY_CLONE(
        displayName = "Demo · flaky clone adapter",
        description = "Same car, but the adapter is slow, drops some replies and rejects some AT commands",
    ),
    IGNITION_OFF(
        displayName = "Demo · ignition off",
        description = "The adapter answers but the car doesn't (tests the error path)",
    ),
}
