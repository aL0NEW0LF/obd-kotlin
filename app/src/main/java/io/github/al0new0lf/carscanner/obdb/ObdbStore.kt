package io.github.al0new0lf.carscanner.obdb

import io.github.al0new0lf.obd.signalsets.SignalSet
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI

/** Fetches a URL's body as text. Blocking: call it off the main thread. */
fun interface HttpGet {
    /** @throws HttpStatusException when the server answers with something else than 200. */
    fun get(url: String): String
}

/** The server answered [url] with [code]; [rateLimited] when GitHub's limit for anonymous requests is used up. */
class HttpStatusException(val code: Int, val url: String, val rateLimited: Boolean = false) :
    IOException("HTTP $code for $url")

/** [HttpGet] over HTTPS with the platform's [HttpURLConnection]. */
object HttpsGet : HttpGet {

    /** The biggest signal set (a make's shared one) is under 1 MB; this only stops a runaway reply. */
    private const val MAX_BYTES = 16 * 1024 * 1024

    override fun get(url: String): String {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 30_000
            // GitHub's API refuses requests without one. A plain name: nothing about the user or phone.
            connection.setRequestProperty("User-Agent", "CarScanner-Android")
            connection.setRequestProperty("Accept", "application/vnd.github+json")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                val rateLimited = (code == 403 || code == 429) && connection.getHeaderField("x-ratelimit-remaining") == "0"
                throw HttpStatusException(code, url, rateLimited)
            }
            val bytes = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buffer)
                    if (n < 0) break
                    out.write(buffer, 0, n)
                    if (out.size() > MAX_BYTES) throw IOException("Reply from $url is too big")
                }
                out.toByteArray()
            }
            return bytes.decodeToString()
        } finally {
            connection.disconnect()
        }
    }
}

/**
 * Downloads OBDb data on demand and keeps it in [dir]: the list of cars, refreshed weekly, and the
 * signal set of each car the user picked. Nothing is downloaded until the user asks for it.
 *
 * Blocking (files and network): call it off the main thread.
 */
class ObdbStore(
    private val dir: File,
    private val http: HttpGet = HttpsGet,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val vehicleList = File(dir, "vehicles.txt")
    private val signalSets = File(dir, "signalsets")

    /**
     * Every car in the OBDb, sorted. The list is downloaded again when older than [VEHICLE_LIST_MAX_AGE_MS]
     * or when [refresh] is set; if that fails, an older list is better than none.
     */
    fun vehicles(refresh: Boolean = false): List<ObdbVehicle> {
        val cached = readVehicleList()
        val fresh = cached != null && now() - vehicleList.lastModified() < VEHICLE_LIST_MAX_AGE_MS
        if (cached != null && fresh && !refresh) return cached
        val downloaded = try {
            downloadVehicleList()
        } catch (e: IOException) {
            if (cached != null && !refresh) return cached
            throw e
        }
        writeAtomically(vehicleList, downloaded.joinToString("\n") { it.repo })
        return downloaded
    }

    private fun readVehicleList(): List<ObdbVehicle>? {
        if (!vehicleList.isFile) return null
        return vehicleList.readLines().mapNotNull { vehicleFromRepo(it.trim()) }.takeIf { it.isNotEmpty() }
    }

    private fun downloadVehicleList(): List<ObdbVehicle> {
        val found = mutableListOf<ObdbVehicle>()
        for (page in 1..MAX_PAGES) {
            val json = http.get("$API/orgs/OBDb/repos?type=public&per_page=$PAGE_SIZE&page=$page")
            val repos = try {
                parseRepoPage(json)
            } catch (e: IllegalArgumentException) {
                throw IOException("GitHub sent an unexpected repository list", e)
            }
            found += repos.vehicles
            if (repos.repoCount < PAGE_SIZE) break
        }
        if (found.isEmpty()) throw IOException("GitHub listed no OBDb cars")
        return sortVehicles(found)
    }

    /** The JSON text of [vehicle]'s signal set downloaded earlier, or null. */
    fun cachedSignalSet(vehicle: ObdbVehicle): String? = signalSetFile(vehicle).takeIf { it.isFile }?.readText()

    /** When [vehicle]'s signal set was downloaded (epoch ms), or null if it wasn't. */
    fun downloadedAt(vehicle: ObdbVehicle): Long? = signalSetFile(vehicle).takeIf { it.isFile }?.lastModified()

    /**
     * Downloads [vehicle]'s signal set, replacing the one kept, and returns it. It is checked to be
     * one before it is kept, so a broken download never replaces a working file.
     *
     * @throws HttpStatusException with 404 if the OBDb has no signal set for this car.
     * @throws IllegalArgumentException if the file isn't a signal set this app can read.
     */
    fun downloadSignalSet(vehicle: ObdbVehicle): Pair<String, SignalSet> {
        val json = http.get("$RAW/OBDb/${vehicle.repo}/HEAD/signalsets/v3/default.json")
        val set = SignalSet.parse(json)
        writeAtomically(signalSetFile(vehicle), json)
        return json to set
    }

    /** How much space the downloaded data takes, in bytes. */
    fun sizeBytes(): Long = dir.walkBottomUp().filter { it.isFile }.sumOf { it.length() }

    /** Deletes everything downloaded; it is downloaded again when the user next asks for it. */
    fun deleteAll() {
        if (dir.exists() && !dir.deleteRecursively()) throw IOException("Can't delete $dir")
    }

    private fun signalSetFile(vehicle: ObdbVehicle): File {
        // The name comes from GitHub or from storage: never let it leave the folder.
        require(isVehicleRepo(vehicle.repo)) { "Not an OBDb car: ${vehicle.repo}" }
        return File(signalSets, "${vehicle.repo}.json")
    }

    private fun writeAtomically(file: File, text: String) {
        val parent = file.parentFile ?: throw IOException("No folder for $file")
        if (!parent.isDirectory && !parent.mkdirs()) throw IOException("Can't create $parent")
        val temporary = File(parent, "${file.name}.part")
        temporary.writeText(text)
        if (!temporary.renameTo(file)) {
            file.delete()
            if (!temporary.renameTo(file)) throw IOException("Can't write $file")
        }
    }

    companion object {
        /** The car list changes slowly: a few new cars a week. */
        const val VEHICLE_LIST_MAX_AGE_MS = 7L * 24 * 60 * 60 * 1000

        private const val API = "https://api.github.com"
        private const val RAW = "https://raw.githubusercontent.com"
        private const val PAGE_SIZE = 100

        /** About 10 pages today; the cap keeps a misbehaving server from looping forever. */
        private const val MAX_PAGES = 30
    }
}
