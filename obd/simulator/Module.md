# Module obd-simulator

An in-process ELM327 adapter and petrol engine ECU, to develop and test OBD apps without a car.

[io.github.al0new0lf.obd.simulator.SimulatedElm327] is an `ObdTransport`: pass it to `ObdClient`
instead of a Bluetooth connection. [io.github.al0new0lf.obd.simulator.DemoScenario] picks the
situation: engine running with fault codes, a flaky clone adapter, or the ignition off.

# Package io.github.al0new0lf.obd.simulator

The simulated adapter, the simulated engine ECU and the demo scenarios.
