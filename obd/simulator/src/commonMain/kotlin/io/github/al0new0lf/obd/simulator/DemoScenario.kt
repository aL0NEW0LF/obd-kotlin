package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.ModuleAddress

/** Built-in simulated adapters, so an app can be developed and demoed without a car. */
public enum class DemoScenario(public val displayName: String, public val description: String) {
    IBIZA_RUNNING(
        displayName = "Demo · Ibiza 1.2 engine running",
        description = "Simulated ELM327 v2.1 and engine ECU: live data on a drive loop, 2 stored + 1 pending fault code; " +
            "gearbox, ABS, airbag, body and cluster modules answer UDS",
    ),
    CODES_CLEARED(
        displayName = "Demo · codes just cleared",
        description = "Same car, but its engine fault codes were cleared just before you connected, as a seller " +
            "might do: the light is off and the self-tests start again. The other modules keep their codes",
    ),
    FLAKY_CLONE(
        displayName = "Demo · flaky clone adapter",
        description = "Same car, but the adapter is slow, drops some replies and rejects some AT commands",
    ),
    IGNITION_OFF(
        displayName = "Demo · ignition off",
        description = "The adapter answers but the car doesn't (tests the error path)",
    ),
    ;

    /**
     * The request / reply address pairs of the simulated car's modules (engine, gearbox, ABS, airbag,
     * body, instrument cluster), to pass to `ObdClient.scanModules`. Outside 7E0-7E7 they are made up
     * for the demo, not taken from a real car.
     */
    public val moduleAddresses: List<ModuleAddress> get() = SimulatedModule.DEMO_CAR_ADDRESSES
}
