package io.github.al0new0lf.obd

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Which commands need [ObdOptions.allowWrites]. */
class WriteGuardTest {

    private val writes = listOf(
        "04", " 0 4 ", "041", // 1: how many replies the adapter waits for
        "08 01", "11 01", "14 FF FF FF", "27 01", "28 03 01", "2e f1 90 41", "2F 01 00 03", "31 01 FF 00",
        "34 00 44", "35 00 44", "36 01", "37", "38 02", "3B 01", "3D 14", "85 02",
        // Only in KWP2000.
        "30 01 07", "32 01", "39 01",
        // The programming session, asked to confirm it or not.
        "10 02", "10 82",
        // Adapter commands that carry a message of their own: keep-alive, flow control and OBDLink's.
        "AT WM C1 33 F1 04", "AT FC SD 01 04", "STPX H:7DF, D:04", "STPPMA 250, 7DF, 04", "STIFI 25, 25, C133F104E9",
    )

    private val reads = listOf(
        "0100", "010C", "02 0C 00", "03", "07", "09 02", "0A", "10 01", "10 03", "18 00 FF 00", "19 02 FF",
        "1A 90", "21 01", "22 F1 90", "33 01", "3A 01", "3E 00", "ATRV", "AT SH 7E0", "AT FC SD 30 00 00",
        "STDI", "STPRS", "STP 53",
    )

    /** After these the guard would misread what follows: `0100|04`, or `0104` as a raw frame, clears the codes. */
    private val settingsThatHideWrites = listOf(
        "AT CAF0", "AT SP B", "AT SP AC", "AT TP A", "AT PP 2C SV 81", "AT PP FF ON",
        "STBC 1", "STP 31", "STP 41", "STP 52", "STP 61",
    )

    @Test
    fun commandsThatChangeTheCarAreRefusedByDefault() = runTest {
        for (command in writes) {
            val adapter = ScriptedAdapter()
            val client = ObdClient(adapter)

            assertTrue(client.isWrite(command), command)
            assertFailsWith<WriteNotAllowedException>(command) { client.sendRaw(command) }
            assertFailsWith<WriteNotAllowedException>(command) { client.elm.send(command) }
            assertEquals(emptyList(), adapter.sent, command)
        }
    }

    @Test
    fun commandsThatChangeTheCarAreSentWhenAllowed() = runTest {
        for (command in writes) {
            val adapter = ScriptedAdapter()
            val client = ObdClient(adapter, ObdOptions(allowWrites = true))

            assertTrue(client.isWrite(command), "$command is still a write") // so an app can ask first
            client.sendRaw(command)
            client.elm.send(command)
            assertEquals(2, adapter.sent.size, command)
        }
    }

    @Test
    fun readingIsAlwaysAllowed() = runTest {
        for (command in reads) {
            val adapter = ScriptedAdapter()
            val client = ObdClient(adapter)

            assertFalse(client.isWrite(command), command)
            client.sendRaw(command)
            client.elm.send(command)
            assertEquals(2, adapter.sent.size, command)
        }
    }

    @Test
    fun requestsGoThroughTheSameGuard() = runTest {
        val adapter = ScriptedAdapter()
        val client = ObdClient(adapter)

        assertFailsWith<WriteNotAllowedException> { client.request(0x10, 0x82) }
        assertFailsWith<WriteNotAllowedException> { client.request(0x30, 0x01, 0x07) }
        assertEquals(emptyList(), adapter.sent)
    }

    @Test
    fun settingsThatWouldHideAWriteAreRefused() = runTest {
        for (command in settingsThatHideWrites) {
            val adapter = ScriptedAdapter()
            val client = ObdClient(adapter, ObdOptions(allowWrites = true))

            assertFailsWith<IllegalArgumentException>(command) { client.sendRaw(command) }
            assertEquals(emptyList(), adapter.sent, command)
        }
    }

    @Test
    fun theDriverTakesThemOnlyWhenWritesAreAllowed() = runTest {
        for (command in settingsThatHideWrites) {
            val adapter = ScriptedAdapter()

            assertFailsWith<WriteNotAllowedException>(command) { ObdClient(adapter).elm.send(command) }
            assertEquals(emptyList(), adapter.sent, command)

            ObdClient(adapter, ObdOptions(allowWrites = true)).elm.send(command)
            assertEquals(1, adapter.sent.size, command)
        }
    }

    /** That is what direct access is for: [ObdClient.sendRaw] refuses most of these. */
    @Test
    fun theDriverTakesOtherSettings() = runTest {
        for (command in listOf("ATZ", "AT D", "AT H0", "AT CAF1", "AT SP 0", "AT SP A6", "AT SP 6A", "AT TP 7", "AT PPS")) {
            val adapter = ScriptedAdapter()

            ObdClient(adapter).elm.send(command)
            assertEquals(1, adapter.sent.size, command)
        }
    }

    /** The options belong to a client. */
    @Test
    fun aDriverWithoutAClientHasNoGuard() = runTest {
        val adapter = ScriptedAdapter()

        Elm327(adapter).send("04")
        assertEquals(listOf("04"), adapter.sent)
    }

    /** Adapters skip control characters: with one inside, the guard wouldn't see what they carry out. */
    @Test
    fun invisibleCharactersAreRefused() = runTest {
        for (command in listOf("0\u00004", "0\u00014", "AT\u0007Z", "0\u200B4")) {
            val adapter = ScriptedAdapter()

            assertFailsWith<IllegalArgumentException> { ObdClient(adapter).sendRaw(command) }
            assertFailsWith<IllegalArgumentException> { ObdClient(adapter).elm.send(command) }
            assertEquals(emptyList(), adapter.sent)
        }
    }
}
