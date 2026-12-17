# Module obd-core

ELM327 / OBD-II client for Kotlin: the adapter driver, the reply parser and the decoders.

Start with [io.github.al0new0lf.obd.ObdClient]: give it an [io.github.al0new0lf.obd.ObdTransport]
(Bluetooth, Wi-Fi, USB or the simulator), call `connect()`, then read live values, fault codes,
the freeze frame and the readiness monitors. Requests that change the car's state are refused
unless `ObdOptions(allowWrites = true)`.

# Package io.github.al0new0lf.obd

The client, the ELM327 driver, the transport interface, the decoders and the exceptions.
