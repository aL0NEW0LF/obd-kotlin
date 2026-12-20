# Module obd-signalsets

Reads the manufacturer-specific values that an [OBDb](https://github.com/OBDb) signal set describes:
odometer, oil temperature, gearbox data and more, from the car's modules, through `obd-core`.

[io.github.al0new0lf.obd.signalsets.SignalSet.parse] reads a signal set (an OBDb
`signalsets/v3/*.json` file), [io.github.al0new0lf.obd.signalsets.SignalSet.commandsFor] picks the
commands for a model year, and [io.github.al0new0lf.obd.signalsets.readSignals] sends one and decodes
its values.

This module contains no OBDb data. Signal sets are licensed CC BY-SA 4.0 by the OBDb contributors:
an app that ships or downloads them must credit the OBDb, and the OBDb maintainers ask to be told
before a product using their data launches (see https://github.com/OBDb).

# Package io.github.al0new0lf.obd.signalsets

Signal sets, their decoding rules and the client extension that reads them.
