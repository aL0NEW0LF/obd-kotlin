# Security policy

This project talks to cars. Besides ordinary software vulnerabilities, a "security" issue here is
anything that could change a car's state without the user meaning to.

## What to report privately

- A way to bypass the library's write guard: a request that changes the car's state (clearing
  codes, mode 08, UDS writes, routines, resets, security access) that gets sent without
  `ObdOptions(allowWrites = true)`, for example through `sendRaw`, `request` or the client's adapter
  driver (`client.elm`). An `Elm327` created without a client has no guard, so that isn't a bypass.
- The app sending a state-changing request without asking the user first.
- A way for another app on the phone to reach the adapter connection, the trip files or other
  data through this app's components.
- The app or library sending data off the phone, or leaking the VIN or trip data where other apps
  can read it.

Ordinary bugs (wrong values, crashes, adapters that don't connect) are not security issues: open a
normal issue.

## How to report

Use GitHub's private vulnerability reporting: on the repository page, go to **Security and quality** >
**Report a vulnerability**. Don't open a public issue for these.

Please include the affected module (`app`, `obd-core`, `obd-android`, `obd-simulator`, `obd-signalsets`), the version
or commit, and steps to reproduce. Reproducing with the simulator (`SimulatedElm327`) is preferred;
don't test write-guard bypasses on a car you depend on. Redact your VIN.

You'll get an answer as soon as possible. This is a spare-time project, so there's no fixed
response time. Once a fix is released, the report can be published with credit to you if you want.

## Supported versions

The project is before 1.0. Only the latest release and `main` get fixes.
