# Module obd-android

Android transports for ELM327 adapters, for use with obd-core.

- [io.github.al0new0lf.obd.android.BluetoothConnector]: Bluetooth Classic (SPP) adapters, paired in
  the system settings. Most cheap "mini" ELM327 dongles.
- [io.github.al0new0lf.obd.android.BleConnector]: Bluetooth Low Energy adapters, found with
  [io.github.al0new0lf.obd.android.BleScanner]. Needed for iPhone-compatible dongles.

# Package io.github.al0new0lf.obd.android

Bluetooth Classic and Bluetooth Low Energy connections that return an `ObdTransport`.
