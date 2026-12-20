package io.github.al0new0lf.obd.simulator

import io.github.al0new0lf.obd.EcuNotRespondingException
import io.github.al0new0lf.obd.ModuleAddress
import io.github.al0new0lf.obd.ObdClient
import io.github.al0new0lf.obd.ObdOptions
import io.github.al0new0lf.obd.WriteNotAllowedException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.util.concurrent.Executors
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/** End-to-end: ObdClient talking to the simulated ELM327 through bytes, as it would over Bluetooth. */
class ObdClientSimulatorTest {

    private fun client(
        scenario: DemoScenario = DemoScenario.IBIZA_RUNNING,
        seed: Int = 42,
        allowWrites: Boolean = true,
    ) = ObdClient(SimulatedElm327(scenario, Random(seed)), ObdOptions(allowWrites = allowWrites))

    private fun connected(allowWrites: Boolean = true) = runBlocking {
        client(allowWrites = allowWrites).also { it.connect() }
    }

    @Test
    fun connectReadsAdapterAndVehicleInfo() = runBlocking {
        val info = client().connect()

        assertEquals("ELM327 v2.1", info.adapterVersion)
        assertEquals("ISO 15765-4 (CAN 11/500)", info.protocol)
        assertEquals(SimulatedEcu.VIN, info.vin)
        assertTrue(info.batteryVoltage!! in 14.0..14.4)
        assertEquals(listOf("7E8"), info.ecus)
        // All three PID ranges were discovered (0x42 lives in the 41-60 range).
        assertEquals(SimulatedEcu.SUPPORTED_PIDS + setOf(0x20, 0x40), info.supportedPids)
        assertFalse(0x10 in info.supportedPids) // this engine has no MAF sensor
    }

    @Test
    fun liveValuesAreDecoded() = runBlocking {
        val client = connected()
        val rpm = client.readPid(0x0C)
        assertEquals("Engine speed", rpm.name)
        assertTrue(rpm.value!! in 600.0..6000.0, "rpm=${rpm.text}")
        assertTrue(client.readPid(0x05).value!! in 0.0..100.0)
    }

    @Test
    fun severalPidsAreReadTogether() = runBlocking {
        val client = connected()
        // 8 PIDs, two of them unsupported (no MAF, no oil temp): two grouped requests, multi-frame replies.
        val pids = listOf(0x0C, 0x0D, 0x05, 0x10, 0x04, 0x11, 0x42, 0x5C)
        val values = client.readPids(pids)

        assertEquals(listOf(0x0C, 0x0D, 0x05, 0x04, 0x11, 0x42), values.keys.toList())
        assertTrue(values.getValue(0x0C).value!! in 600.0..6000.0)
        assertTrue(values.getValue(0x42).value!! in 13.0..15.0)
    }

    @Test
    fun readAndClearTroubleCodes() = runBlocking {
        val client = connected()
        val before = client.readTroubleCodes()
        assertEquals(listOf("P0301", "P0171"), before.stored)
        assertEquals(listOf("P0420"), before.pending)
        assertNull(before.permanent, "mode 0A not supported -> null, not bogus codes")

        client.clearTroubleCodes()
        val after = client.readTroubleCodes()
        assertTrue(after.stored.isEmpty())
        assertTrue(after.pending.isEmpty())
    }

    @Test
    fun codesClearedScenarioLooksJustCleared() = runBlocking {
        val client = client(DemoScenario.CODES_CLEARED).also { it.connect() }

        val codes = client.readTroubleCodes()
        assertTrue(codes.stored.isEmpty())
        assertTrue(codes.pending.isEmpty())
        val readiness = assertNotNull(client.readReadiness())
        assertFalse(readiness.milOn)
        assertTrue(readiness.incomplete.isNotEmpty(), "the self-tests start again after a clear")
        assertEquals(0, readiness.kmSinceClear)
        assertEquals(0, readiness.warmUpsSinceClear)
        // Mode 04 only reached the engine: the body module still has its code.
        val body = client.module(ModuleAddress(0x750, 0x758)).readFaultCodes()
        assertEquals(listOf("U0100"), body.map { it.code })
    }

    @Test
    fun clearingNeedsOptIn() = runBlocking {
        val client = connected(allowWrites = false)
        assertFailsWith<WriteNotAllowedException> { client.clearTroubleCodes() }
        assertFailsWith<WriteNotAllowedException> { client.sendRaw("04") }
        assertEquals(listOf("P0301", "P0171"), client.readTroubleCodes().stored) // nothing was sent
    }

    @Test
    fun cancellingAReadDoesNotShiftLaterReplies() = runBlocking {
        val client = connected()

        // What happens on a tab switch: the poller is cancelled while its request is on the wire,
        // and the caller's thread (Main in the app) is busy at that moment.
        val callerThread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
        try {
            val poll = launch(callerThread) { client.readPid(0x0C) }
            launch(callerThread) { Thread.sleep(300) } // keep the caller's thread busy
            delay(100.milliseconds)
            poll.cancelAndJoin()
        } finally {
            callerThread.close()
        }

        val codes = client.readTroubleCodes()
        assertEquals(listOf("P0301", "P0171"), codes.stored)
        assertEquals(listOf("P0420"), codes.pending)
        assertEquals("P0301", client.readFreezeFrame()?.dtc)
    }

    @Test
    fun freezeFrameIsReadAndErasedByClear() = runBlocking {
        val client = connected()
        val frame = assertNotNull(client.readFreezeFrame())
        assertEquals("P0301", frame.dtc)
        val byPid = frame.values.associateBy { it.pid }
        assertEquals("2140", byPid.getValue(0x0C).text)
        assertEquals("57", byPid.getValue(0x0D).text)
        assertEquals("88", byPid.getValue(0x05).text)
        assertTrue(byPid.getValue(0x03).text.startsWith("Closed loop"))
        assertFalse(0x42 in byPid, "not stored in this frame")

        client.clearTroubleCodes()
        val cleared = assertNotNull(client.readFreezeFrame())
        assertNull(cleared.dtc)
        assertTrue(cleared.values.isEmpty())
    }

    @Test
    fun readinessShowsMilAndMonitors() = runBlocking {
        val client = connected()
        val before = assertNotNull(client.readReadiness())
        assertTrue(before.milOn)
        assertEquals(2, before.storedCodeCount)
        assertEquals(listOf("Evaporative system (EVAP)"), before.incomplete.map { it.name })
        assertEquals(1873, before.kmSinceClear)
        assertEquals(112, before.warmUpsSinceClear)

        client.clearTroubleCodes()
        val after = assertNotNull(client.readReadiness())
        assertFalse(after.milOn)
        // Every monitor restarts after a clear.
        assertEquals(7, after.supported.size)
        assertEquals(after.supported, after.incomplete)
        assertEquals(0, after.kmSinceClear)
    }

    @Test
    fun ignitionOffReportsEcuNotResponding() = runBlocking<Unit> {
        assertFailsWith<EcuNotRespondingException> { client(DemoScenario.IGNITION_OFF).connect() }
    }

    @Test
    fun batteryVoltageIsReadWithoutConnectingToTheCar() = runBlocking {
        // The adapter measures it itself: no handshake needed, and the ignition can be off.
        assertEquals(12.4, client(DemoScenario.IGNITION_OFF).readBatteryVoltage())
    }

    @Test
    fun flakyCloneStillConnects() = runBlocking {
        val info = client(DemoScenario.FLAKY_CLONE, seed = 7).connect()
        assertTrue(0x0C in info.supportedPids)
    }

    @Test
    fun rawConsoleCommands() = runBlocking {
        val client = connected()
        assertEquals("ELM327 v2.1", client.sendRaw("ATI"))
        assertTrue(client.sendRaw("010D").startsWith("7E803410D"), "headers are on")
        assertFailsWith<IllegalArgumentException> { client.sendRaw("ATH0") }
        assertFailsWith<IllegalArgumentException> { client.sendRaw("ATZ") }
        assertTrue(client.sendRaw("ATDPN").isNotEmpty(), "ATDPN must not be mistaken for ATD")
    }
}
