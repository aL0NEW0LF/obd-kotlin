package io.github.al0new0lf.carscanner.obdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

class ObdbStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val signalSet = """{ "commands": [ { "hdr": "7E0", "cmd": {"22": "1234"}, "freq": 1,
        "signals": [{"id": "X", "name": "X", "fmt": {"len": 8, "max": 255, "unit": "scalar"}}]} ] }"""

    /** Answers from [replies] by URL fragment, counting requests; throws for anything else. */
    private class FakeHttp(val replies: Map<String, String>) : HttpGet {
        val requests = mutableListOf<String>()
        var failWith: IOException? = null

        override fun get(url: String): String {
            requests += url
            failWith?.let { throw it }
            return replies.entries.firstOrNull { it.key in url }?.value ?: throw HttpStatusException(404, url)
        }
    }

    private fun repoPage(vararg names: String) = names.joinToString(",", "[", "]") { """{"name": "$it"}""" }

    @Test
    fun readsEveryPageOfTheCarListThenKeepsItForAWeek() {
        val full = (1..100).map { "Make-Model$it" }.toTypedArray()
        val http = FakeHttp(mapOf("&page=1" to repoPage(*full), "&page=2" to repoPage("Seat-Ibiza", ".github")))
        var now = System.currentTimeMillis()
        val store = ObdbStore(folder.root, http, now = { now })

        val vehicles = store.vehicles()
        assertEquals(101, vehicles.size)
        assertEquals(2, http.requests.size)
        assertTrue(http.requests.all { it.startsWith("https://api.github.com/orgs/OBDb/repos?") })

        // A day later: from storage.
        now += 24 * 60 * 60 * 1000L
        assertEquals(vehicles, ObdbStore(folder.root, http, now = { now }).vehicles())
        assertEquals(2, http.requests.size)
    }

    @Test
    fun anOldListIsBetterThanNoneWhenOffline() {
        val http = FakeHttp(mapOf("&page=1" to repoPage("Seat-Ibiza")))
        var now = 0L
        val store = ObdbStore(folder.root, http, now = { now })
        store.vehicles()
        // Files keep the real modification time: jump far past it.
        now = System.currentTimeMillis() + ObdbStore.VEHICLE_LIST_MAX_AGE_MS * 2
        http.failWith = IOException("offline")
        assertEquals(listOf(ObdbVehicle("Seat-Ibiza")), store.vehicles())
        // …but a reload the user asked for reports the failure.
        try {
            store.vehicles(refresh = true)
            fail("expected the failure")
        } catch (_: IOException) {
        }
    }

    @Test
    fun downloadsASignalSetAndKeepsIt() {
        val http = FakeHttp(mapOf("/OBDb/Seat-Ibiza/HEAD/signalsets/v3/default.json" to signalSet))
        val store = ObdbStore(folder.root, http)
        val ibiza = ObdbVehicle("Seat-Ibiza")
        assertNull(store.cachedSignalSet(ibiza))
        assertNull(store.downloadedAt(ibiza))

        val (json, set) = store.downloadSignalSet(ibiza)
        assertEquals(1, set.commands.size)
        assertEquals("https://raw.githubusercontent.com/OBDb/Seat-Ibiza/HEAD/signalsets/v3/default.json", http.requests.single())
        assertEquals(json, ObdbStore(folder.root, http).cachedSignalSet(ibiza))
        assertTrue(store.downloadedAt(ibiza) != null)
    }

    @Test
    fun measuresAndDeletesWhatWasDownloaded() {
        val ibiza = vehicleFromRepo("Seat-Ibiza")!!
        val http = FakeHttp(mapOf("&page=1" to repoPage("Seat-Ibiza"), "Seat-Ibiza/HEAD" to signalSet))
        val dir = folder.root.resolve("obdb")
        val store = ObdbStore(dir, http)
        assertEquals(0L, store.sizeBytes())
        store.deleteAll() // nothing downloaded yet: nothing to do

        store.vehicles()
        store.downloadSignalSet(ibiza)
        assertEquals(dir.walk().filter { it.isFile }.sumOf { it.length() }, store.sizeBytes())
        assertTrue(store.sizeBytes() > signalSet.length)

        store.deleteAll()
        assertEquals(0L, store.sizeBytes())
        assertNull(store.cachedSignalSet(ibiza))
        // Downloaded again when next needed.
        store.vehicles()
        assertEquals(2, http.requests.count { "api.github.com" in it })
    }

    @Test
    fun aBrokenDownloadNeverReplacesAWorkingFile() {
        val ibiza = ObdbVehicle("Seat-Ibiza")
        ObdbStore(folder.root, FakeHttp(mapOf("Seat-Ibiza" to signalSet))).downloadSignalSet(ibiza)

        val broken = ObdbStore(folder.root, FakeHttp(mapOf("Seat-Ibiza" to "<html>Not here</html>")))
        try {
            broken.downloadSignalSet(ibiza)
            fail("expected the parse to fail")
        } catch (_: IllegalArgumentException) {
        }
        assertEquals(signalSet, broken.cachedSignalSet(ibiza))
    }

    @Test
    fun aCarWithoutDefinitionsIsA404() {
        val store = ObdbStore(folder.root, FakeHttp(emptyMap()))
        try {
            store.downloadSignalSet(ObdbVehicle("Seat-Altea"))
            fail("expected a 404")
        } catch (e: HttpStatusException) {
            assertEquals(404, e.code)
        }
    }
}
