package io.github.aL0NEW0LF.obd

public data class DtcInfo(
    val code: String,
    /** Generic description in this library's own wording, or null if not in the offline table. */
    val description: String?,
    /** The system the code belongs to, always available (derived from the code's structure). */
    val system: String,
    val manufacturerSpecific: Boolean,
)

/**
 * Offline descriptions for generic OBD-II fault codes.
 *
 * Covers the common generic P0/P2/U0 codes. Manufacturer-specific codes (P1xxx, most P3xxx,
 * B1/B2, C1/C2, U1/U2) have no generic meaning: their definition depends on the car maker.
 */
public object DtcDescriptions {

    public fun describe(rawCode: String): DtcInfo {
        val code = rawCode.trim().uppercase()
        val manufacturer = isManufacturerSpecific(code)
        return DtcInfo(
            code = code,
            description = if (manufacturer) null else TABLE[code],
            system = systemOf(code),
            manufacturerSpecific = manufacturer,
        )
    }

    private fun isManufacturerSpecific(code: String): Boolean {
        if (code.length != 5) return false
        val digit = code[1]
        return when (code[0]) {
            'P' -> digit == '1' || (digit == '3' && code[2] in '0'..'3')
            'B', 'C', 'U' -> digit == '1' || digit == '2'
            else -> false
        }
    }

    private fun systemOf(code: String): String {
        if (code.length != 5) return "Unknown"
        return when (code[0]) {
            'P' -> when {
                code[1] == '1' -> "Powertrain · manufacturer-specific"
                code[1] == '3' && code[2] in '0'..'3' -> "Powertrain · manufacturer-specific"
                code[1] == '3' -> "Powertrain · cylinder deactivation"
                code[1] == '2' -> "Powertrain · fuel, air or emissions"
                code[1] == '0' -> when (code[2]) {
                    '0', '1', '2' -> "Fuel and air metering"
                    '3' -> "Ignition system or misfire"
                    '4' -> "Auxiliary emission controls"
                    '5' -> "Vehicle speed, idle control and auxiliary inputs"
                    '6' -> "Computer and output circuits"
                    '7', '8', '9' -> "Transmission"
                    'A' -> "Hybrid propulsion"
                    else -> "Powertrain"
                }
                else -> "Powertrain"
            }
            'C' -> "Chassis (ABS, steering, suspension)"
            'B' -> "Body (airbag, comfort, lighting)"
            'U' -> "Network communication"
            else -> "Unknown"
        }
    }

    private val STATIC: Map<String, String> = mapOf(
        // Camshaft / crankshaft timing
        "P0010" to "Intake camshaft position actuator circuit (Bank 1)",
        "P0011" to "Intake camshaft position timing over-advanced or system performance (Bank 1)",
        "P0012" to "Intake camshaft position timing over-retarded (Bank 1)",
        "P0016" to "Crankshaft position / camshaft position correlation (Bank 1 Sensor A)",
        "P0030" to "O2 sensor heater control circuit (Bank 1 Sensor 1)",
        "P0036" to "O2 sensor heater control circuit (Bank 1 Sensor 2)",
        "P0068" to "MAP/MAF and throttle position correlation",
        "P0087" to "Fuel rail/system pressure too low",
        "P0088" to "Fuel rail/system pressure too high",
        // Air metering and sensors
        "P0100" to "Mass air flow (MAF) circuit malfunction",
        "P0101" to "Mass air flow (MAF) circuit range/performance",
        "P0102" to "Mass air flow (MAF) circuit low input",
        "P0103" to "Mass air flow (MAF) circuit high input",
        "P0105" to "Manifold absolute pressure (MAP) / barometric pressure circuit malfunction",
        "P0106" to "Manifold absolute pressure (MAP) / barometric pressure circuit range/performance",
        "P0107" to "Manifold absolute pressure (MAP) / barometric pressure circuit low input",
        "P0108" to "Manifold absolute pressure (MAP) / barometric pressure circuit high input",
        "P0110" to "Intake air temperature circuit malfunction",
        "P0111" to "Intake air temperature circuit range/performance",
        "P0112" to "Intake air temperature circuit low input",
        "P0113" to "Intake air temperature circuit high input",
        "P0115" to "Engine coolant temperature circuit malfunction",
        "P0116" to "Engine coolant temperature circuit range/performance",
        "P0117" to "Engine coolant temperature circuit low input",
        "P0118" to "Engine coolant temperature circuit high input",
        "P0120" to "Throttle/pedal position sensor A circuit malfunction",
        "P0121" to "Throttle/pedal position sensor A circuit range/performance",
        "P0122" to "Throttle/pedal position sensor A circuit low input",
        "P0123" to "Throttle/pedal position sensor A circuit high input",
        "P0125" to "Insufficient coolant temperature for closed loop fuel control",
        "P0128" to "Coolant thermostat (coolant temperature below thermostat regulating temperature)",
        // Fuel trim / fuel system
        "P0169" to "Incorrect fuel composition",
        "P0170" to "Fuel trim malfunction (Bank 1)",
        "P0171" to "System too lean (Bank 1)",
        "P0172" to "System too rich (Bank 1)",
        "P0173" to "Fuel trim malfunction (Bank 2)",
        "P0174" to "System too lean (Bank 2)",
        "P0175" to "System too rich (Bank 2)",
        "P0190" to "Fuel rail pressure sensor circuit malfunction",
        "P0191" to "Fuel rail pressure sensor circuit range/performance",
        "P0192" to "Fuel rail pressure sensor circuit low input",
        "P0193" to "Fuel rail pressure sensor circuit high input",
        "P0200" to "Injector circuit malfunction",
        "P0219" to "Engine overspeed condition",
        "P0220" to "Throttle/pedal position sensor B circuit malfunction",
        "P0221" to "Throttle/pedal position sensor B circuit range/performance",
        "P0222" to "Throttle/pedal position sensor B circuit low input",
        "P0223" to "Throttle/pedal position sensor B circuit high input",
        "P0230" to "Fuel pump primary circuit malfunction",
        "P0234" to "Turbocharger/supercharger overboost condition",
        "P0299" to "Turbocharger/supercharger underboost",
        // Ignition / misfire
        "P0300" to "Random/multiple cylinder misfire detected",
        "P0313" to "Misfire detected with low fuel",
        "P0314" to "Single cylinder misfire (cylinder not specified)",
        "P0320" to "Ignition/distributor engine speed input circuit malfunction",
        "P0321" to "Ignition/distributor engine speed input circuit range/performance",
        "P0322" to "Ignition/distributor engine speed input circuit no signal",
        "P0325" to "Knock sensor 1 circuit malfunction (Bank 1 or single sensor)",
        "P0326" to "Knock sensor 1 circuit range/performance (Bank 1 or single sensor)",
        "P0327" to "Knock sensor 1 circuit low input (Bank 1 or single sensor)",
        "P0328" to "Knock sensor 1 circuit high input (Bank 1 or single sensor)",
        "P0330" to "Knock sensor 2 circuit malfunction (Bank 2)",
        "P0335" to "Crankshaft position sensor A circuit malfunction",
        "P0336" to "Crankshaft position sensor A circuit range/performance",
        "P0337" to "Crankshaft position sensor A circuit low input",
        "P0338" to "Crankshaft position sensor A circuit high input",
        "P0339" to "Crankshaft position sensor A circuit intermittent",
        "P0340" to "Camshaft position sensor A circuit malfunction (Bank 1 or single sensor)",
        "P0341" to "Camshaft position sensor A circuit range/performance (Bank 1 or single sensor)",
        "P0342" to "Camshaft position sensor A circuit low input (Bank 1 or single sensor)",
        "P0343" to "Camshaft position sensor A circuit high input (Bank 1 or single sensor)",
        "P0344" to "Camshaft position sensor A circuit intermittent (Bank 1 or single sensor)",
        // Emission controls
        "P0400" to "Exhaust gas recirculation (EGR) flow malfunction",
        "P0401" to "Exhaust gas recirculation (EGR) flow insufficient detected",
        "P0402" to "Exhaust gas recirculation (EGR) flow excessive detected",
        "P0403" to "Exhaust gas recirculation (EGR) circuit malfunction",
        "P0404" to "Exhaust gas recirculation (EGR) circuit range/performance",
        "P0405" to "Exhaust gas recirculation (EGR) sensor A circuit low",
        "P0406" to "Exhaust gas recirculation (EGR) sensor A circuit high",
        "P0410" to "Secondary air injection system malfunction",
        "P0411" to "Secondary air injection system incorrect flow detected",
        "P0420" to "Catalyst system efficiency below threshold (Bank 1)",
        "P0421" to "Warm-up catalyst efficiency below threshold (Bank 1)",
        "P0430" to "Catalyst system efficiency below threshold (Bank 2)",
        "P0440" to "Evaporative emission (EVAP) control system malfunction",
        "P0441" to "Evaporative emission (EVAP) control system incorrect purge flow",
        "P0442" to "Evaporative emission (EVAP) control system leak detected (small leak)",
        "P0443" to "Evaporative emission (EVAP) purge control valve circuit malfunction",
        "P0444" to "Evaporative emission (EVAP) purge control valve circuit open",
        "P0445" to "Evaporative emission (EVAP) purge control valve circuit shorted",
        "P0446" to "Evaporative emission (EVAP) vent control circuit malfunction",
        "P0455" to "Evaporative emission (EVAP) control system leak detected (gross leak/no flow)",
        "P0456" to "Evaporative emission (EVAP) control system leak detected (very small leak)",
        "P0460" to "Fuel level sensor circuit malfunction",
        "P0461" to "Fuel level sensor circuit range/performance",
        "P0462" to "Fuel level sensor circuit low input",
        "P0463" to "Fuel level sensor circuit high input",
        "P0480" to "Cooling fan 1 control circuit malfunction",
        "P0481" to "Cooling fan 2 control circuit malfunction",
        "P0491" to "Secondary air injection system (Bank 1)",
        // Speed / idle / auxiliary inputs
        "P0500" to "Vehicle speed sensor malfunction",
        "P0501" to "Vehicle speed sensor range/performance",
        "P0502" to "Vehicle speed sensor circuit low input",
        "P0503" to "Vehicle speed sensor intermittent/erratic/high",
        "P0505" to "Idle control system malfunction",
        "P0506" to "Idle control system RPM lower than expected",
        "P0507" to "Idle control system RPM higher than expected",
        "P0520" to "Engine oil pressure sensor/switch circuit malfunction",
        "P0521" to "Engine oil pressure sensor/switch circuit range/performance",
        "P0530" to "A/C refrigerant pressure sensor circuit malfunction",
        "P0560" to "System voltage malfunction",
        "P0562" to "System voltage low",
        "P0563" to "System voltage high",
        "P0571" to "Brake switch A circuit malfunction",
        // Computer / output circuits
        "P0600" to "Serial communication link malfunction",
        "P0601" to "Internal control module memory checksum error",
        "P0602" to "Control module programming error",
        "P0603" to "Internal control module keep-alive memory (KAM) error",
        "P0604" to "Internal control module random access memory (RAM) error",
        "P0605" to "Internal control module read only memory (ROM) error",
        "P0606" to "ECM/PCM processor fault",
        "P0627" to "Fuel pump control circuit open",
        "P0638" to "Throttle actuator control range/performance (Bank 1)",
        "P0641" to "Sensor reference voltage A circuit open",
        "P0650" to "Malfunction indicator lamp (MIL) control circuit malfunction",
        // Transmission
        "P0700" to "Transmission control system malfunction (MIL request)",
        "P0705" to "Transmission range sensor circuit malfunction",
        "P0715" to "Input/turbine speed sensor circuit malfunction",
        "P0720" to "Output speed sensor circuit malfunction",
        "P0730" to "Incorrect gear ratio",
        "P0740" to "Torque converter clutch circuit malfunction",
        // P2xxx generic
        "P2004" to "Intake manifold runner control stuck open (Bank 1)",
        "P2096" to "Post-catalyst fuel trim system too lean (Bank 1)",
        "P2097" to "Post-catalyst fuel trim system too rich (Bank 1)",
        "P2101" to "Throttle actuator control motor circuit range/performance",
        "P2135" to "Throttle/pedal position sensor A/B voltage correlation",
        "P2138" to "Throttle/pedal position sensor D/E voltage correlation",
        "P2177" to "System too lean off idle (Bank 1)",
        "P2178" to "System too rich off idle (Bank 1)",
        "P2181" to "Cooling system performance",
        "P2187" to "System too lean at idle (Bank 1)",
        "P2188" to "System too rich at idle (Bank 1)",
        "P2195" to "O2 sensor signal stuck lean (Bank 1 Sensor 1)",
        "P2196" to "O2 sensor signal stuck rich (Bank 1 Sensor 1)",
        "P2270" to "O2 sensor signal stuck lean (Bank 1 Sensor 2)",
        "P2271" to "O2 sensor signal stuck rich (Bank 1 Sensor 2)",
        "P2279" to "Intake air system leak",
        "P2610" to "ECM/PCM internal engine off timer performance",
        // Network
        "U0001" to "High speed CAN communication bus",
        "U0100" to "Lost communication with ECM/PCM A",
        "U0101" to "Lost communication with TCM",
        "U0121" to "Lost communication with anti-lock brake system (ABS) control module",
        "U0155" to "Lost communication with instrument panel cluster (IPC) control module",
    )

    private val O2_SENSOR_FAMILIES = listOf(
        130 to "Bank 1 Sensor 1",
        136 to "Bank 1 Sensor 2",
        142 to "Bank 1 Sensor 3",
        150 to "Bank 2 Sensor 1",
        156 to "Bank 2 Sensor 2",
        162 to "Bank 2 Sensor 3",
    )
    private val O2_SENSOR_FAULTS = listOf(
        "circuit malfunction",
        "circuit low voltage",
        "circuit high voltage",
        "circuit slow response",
        "circuit no activity detected",
        "heater circuit malfunction",
    )

    /** Static table plus the code families that follow a numbering pattern (per cylinder / sensor). */
    private val TABLE: Map<String, String> = buildMap {
        putAll(STATIC)
        for (cylinder in 1..12) {
            put(code("P03", cylinder), "Cylinder $cylinder misfire detected")
            put(code("P02", cylinder), "Injector circuit malfunction, cylinder $cylinder")
            put(code("P03", 50 + cylinder), "Ignition coil ${'A' + cylinder - 1} (cylinder $cylinder) primary/secondary circuit malfunction")
            val injectorBase = 261 + (cylinder - 1) * 3
            put("P0$injectorBase", "Cylinder $cylinder injector circuit low")
            put("P0${injectorBase + 1}", "Cylinder $cylinder injector circuit high")
            put("P0${injectorBase + 2}", "Cylinder $cylinder contribution/balance fault")
        }
        for (family in O2_SENSOR_FAMILIES) {
            O2_SENSOR_FAULTS.forEachIndexed { i, fault ->
                put("P0${family.first + i}", "O2 sensor $fault (${family.second})")
            }
        }
    }

    private fun code(prefix: String, number: Int) = prefix + number.toString().padStart(2, '0')
}
