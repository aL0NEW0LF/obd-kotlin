package io.github.al0new0lf.obd.signalsets

import io.github.al0new0lf.obd.NoDataException
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.runBlocking
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** End to end: signal-set commands sent through ObdClient to the simulated car's modules. */
class ReadSignalsTest {

    private fun connected() = runBlocking {
        ObdClient(SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(42)), ObdOptions()).also { it.connect() }
    }

    // Our own test file, written for the simulated car's identification data.
    private val signalSet = SignalSet.parse(
        """
        { "commands": [
          { "hdr": "7E0", "cmd": {"22": "F187"}, "freq": 60,
            "signals": [{"id": "PART", "name": "Part number", "fmt": {"len": 88, "max": 0, "unit": "ascii"}}]},
          { "hdr": "760", "rax": "768", "cmd": {"22": "F197"}, "freq": 60, "din": "03", "dout": "01",
            "signals": [{"id": "SYSTEM", "name": "System", "fmt": {"len": 56, "max": 0, "unit": "ascii"}},
                        {"id": "FIRST", "name": "First letter", "fmt": {"len": 8, "max": 255, "unit": "hex"}}]},
          { "hdr": "7A0", "rax": "7A8", "cmd": {"22": "F187"}, "freq": 60,
            "signals": [{"id": "NOBODY", "name": "Nobody", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]},
          { "hdr": "18DA10F1", "cmd": {"22": "F187"}, "freq": 60,
            "signals": [{"id": "EXTENDED", "name": "29-bit", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]}
        ]}
        """.trimIndent(),
    )

    @Test
    fun readsAModuleWithTheStandardPair() = runBlocking {
        val values = connected().readSignals(signalSet.commands[0])
        assertEquals(listOf("SIM0ENG0001"), values.map { it.text })
    }

    @Test
    fun entersTheSessionTheCommandNeedsAndDecodesEverySignal() = runBlocking {
        // The ABS module also answers "response pending" first.
        val values = connected().readSignals(signalSet.commands[1])
        assertEquals(listOf("ABS ESP", "41"), values.map { it.text })
    }

    @Test
    fun aModuleThatIsNotThereIsNoData() = runBlocking {
        val client = connected()
        assertFailsWith<NoDataException> { client.readSignals(signalSet.commands[2]) }
        // The client still works afterwards.
        assertEquals("SIM0ENG0001", client.readSignals(signalSet.commands[0]).single().text)
    }

    @Test
    fun unsupportedAddressingIsRefusedBeforeSendingAnything() = runBlocking {
        assertFailsWith<IllegalArgumentException> { connected().readSignals(signalSet.commands[3]) }
        Unit
    }
}
