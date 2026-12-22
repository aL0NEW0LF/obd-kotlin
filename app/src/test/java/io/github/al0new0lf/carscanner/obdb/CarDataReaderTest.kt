package io.github.al0new0lf.carscanner.obdb

import io.github.al0new0lf.carscanner.ui.carDataSummaryText
import io.github.al0new0lf.carscanner.ui.inEnglish
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.signalsets.SignalSet
import io.github.al0new0lf.obd.simulator.DemoScenario
import io.github.al0new0lf.obd.simulator.SimulatedElm327
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.random.Random

/** Reading a signal set's values from the simulated car, as the Car data tab does. */
class CarDataReaderTest {

    // Our own file, written for the simulated car: its modules answer their identification only.
    private val set = SignalSet.parse(
        """
        { "commands": [
          { "hdr": "7E0", "cmd": {"22": "F187"}, "freq": 60,
            "signals": [{"id": "PART", "path": "ECU", "name": "Part number", "fmt": {"len": 88, "max": 0, "unit": "ascii"}},
                        {"id": "RAW", "path": "ECU", "name": "Raw", "hidden": true, "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]},
          { "hdr": "7E0", "cmd": {"22": "1234"}, "freq": 1,
            "signals": [{"id": "OIL", "path": "Engine", "name": "Oil temperature", "fmt": {"len": 8, "max": 215, "add": -40, "unit": "celsius"}}]},
          { "hdr": "760", "rax": "768", "cmd": {"22": "F197"}, "freq": 60, "din": "03", "dout": "01",
            "signals": [{"id": "ABS", "path": "Brakes.ABS", "name": "System", "fmt": {"len": 56, "max": 0, "unit": "ascii"}}]},
          { "hdr": "7A0", "rax": "7A8", "cmd": {"22": "0001"}, "freq": 1,
            "signals": [{"id": "A", "path": "Body", "name": "A", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]},
          { "hdr": "7A0", "rax": "7A8", "cmd": {"22": "0002"}, "freq": 1,
            "signals": [{"id": "B", "path": "Body", "name": "B", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]},
          { "hdr": "7E0", "cmd": {"22": "F189"}, "freq": 60, "dbg": true,
            "signals": [{"id": "SW", "path": "ECU", "name": "Software", "fmt": {"len": 32, "max": 0, "unit": "ascii"}}]},
          { "hdr": "7E0", "cmd": {"22": "F18C"}, "freq": 60, "filter": {"from": 2020},
            "signals": [{"id": "SERIAL", "path": "ECU", "name": "Serial", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]},
          { "hdr": "FC00", "cmd": {"22": "0100"}, "freq": 1,
            "signals": [{"id": "WIDE", "path": "Battery", "name": "Wide", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]}
        ]}
        """.trimIndent(),
    )

    private suspend fun connected() =
        ObdClient(SimulatedElm327(DemoScenario.IBIZA_RUNNING, Random(1)), ObdOptions()).also { it.connect() }

    @Test
    fun choosesWhatThisAppCanSendForTheCar() {
        // Not the 4-digit header, the unverified one, nor the one for 2020 and later.
        val commands = readableCommands(set, modelYear = 2012, includeUnverified = false, categories = null)
        assertEquals(listOf("F187", "1234", "F197", "0001", "0002"), commands.map { "%04X".format(it.identifier) })

        assertEquals(7, readableCommands(set, modelYear = 2021, includeUnverified = true, categories = null).size)
        assertEquals(
            listOf("F197"),
            readableCommands(set, 2012, includeUnverified = false, categories = setOf("Brakes")).map { "%04X".format(it.identifier) },
        )
        // Hidden signals don't count.
        assertEquals(mapOf("Body" to 2, "Brakes" to 1, "ECU" to 1, "Engine" to 1), readableCategories(set, 2012, includeUnverified = false))
    }

    @Test
    fun readsWhatAnswersAndRemembersWhatDoesNot() = runBlocking {
        val client = connected()
        val commands = readableCommands(set, modelYear = 2012, includeUnverified = false, categories = null)
        val memory = CarDataMemory()
        val values = mutableListOf<CarDataValue>()
        val progress = mutableListOf<Int>()

        val summary = readCarData(client, commands, memory, onProgress = { done, _ -> progress += done }) { values += it }

        assertEquals(
            listOf(
                CarDataValue("ECU", "Part number", "SIM0ENG0001", "", unverified = false),
                CarDataValue("Brakes.ABS", "System", "ABS ESP", "", unverified = false),
            ),
            values,
        )
        // 1234 is refused by the engine; nobody is at 7A0, so its second request isn't sent.
        assertEquals(CarDataSummary(answered = 2, refused = 1, noAnswer = 1, skipped = 1), summary)
        assertEquals(listOf(1, 2, 3, 4, 5), progress)

        // Reading again skips both.
        val again = readCarData(client, commands, memory) {}
        assertEquals(CarDataSummary(answered = 2, refused = 0, noAnswer = 0, skipped = 3), again)
    }

    @Test
    fun summarisesARead() {
        assertEquals("1 value from 1 request.", carDataSummaryText(CarDataSummary(1, 0, 0, 0), values = 1).inEnglish())
        assertEquals(
            "12 values from 5 requests. 3 requests refused by the car: those values aren't on this engine or trim. " +
                "1 request to modules that didn't answer: they may not be in this car. 4 requests not sent: to a " +
                "module that didn't answer, or refused before.",
            carDataSummaryText(CarDataSummary(5, 3, 1, 4), values = 12).inEnglish(),
        )
        assertEquals(
            "No values. 2 requests refused by the car: those values aren't on this engine or trim.",
            carDataSummaryText(CarDataSummary(0, 2, 0, 0), values = 0).inEnglish(),
        )
    }

    @Test
    fun showsPathsForPeople() {
        assertEquals("Engine › DPF", pathLabel("Engine.DPF"))
        assertEquals("Other", pathLabel(""))
        assertEquals("Engine", categoryOf("Engine.DPF"))
        assertEquals("Other", categoryOf(""))
    }
}
