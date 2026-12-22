package io.github.al0new0lf.carscanner.obdb

import io.github.al0new0lf.carscanner.R
import io.github.al0new0lf.carscanner.ui.UiText
import io.github.al0new0lf.carscanner.ui.rawText
import io.github.al0new0lf.carscanner.ui.uiText
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.util.Locale

/**
 * A car in the OBDb: one GitHub repository of the OBDb organisation, named Make-Model
 * ("Seat-Ibiza"), or a make alone ("SEAT"), whose definitions serve that make's models that have
 * none of their own.
 */
data class ObdbVehicle(val repo: String) {
    /** True for a make's shared definitions rather than one model's. */
    val makeWide: Boolean get() = '-' !in repo

    /** "Seat Ibiza", "Land Rover Range Rover", "SEAT (any model)": for searching and sorting. */
    val displayName: String
        get() = if (makeWide) "$repo (any model)" else repo.replace('-', ' ')

    /** [displayName] as shown, in the user's language. */
    fun label(): UiText =
        if (makeWide) uiText(R.string.vehicle_any_model, repo) else rawText(displayName)
}

/** Repositories of the organisation that hold no car: the standard PIDs (built into the app) and tools. */
private val NOT_VEHICLES = setOf("SAEJ1979", "vscode-obdb")

/** What GitHub allows in a repository name; checked again before a name becomes a file name. */
private val REPO_NAME = Regex("""[A-Za-z0-9][A-Za-z0-9_.-]*""")

/**
 * The car behind an OBDb repository, or null for one that isn't a car: templates and other
 * repositories starting with a dot, the community web tools (their names contain dots), the
 * standard PIDs and archived cars.
 */
fun vehicleFromRepo(name: String, archived: Boolean = false, template: Boolean = false): ObdbVehicle? {
    if (archived || template || name in NOT_VEHICLES) return null
    if (!REPO_NAME.matches(name) || '.' in name) return null
    return ObdbVehicle(name)
}

/** Whether [name] can be an OBDb car, e.g. one read back from storage. */
fun isVehicleRepo(name: String): Boolean = vehicleFromRepo(name) != null

/** One page of GitHub's repository list: how many repositories it held, and which of them are cars. */
data class RepoPage(val repoCount: Int, val vehicles: List<ObdbVehicle>)

/**
 * Reads one page of GitHub's repository list (`GET /orgs/OBDb/repos`).
 *
 * @throws IllegalArgumentException if [json] isn't such a list.
 */
fun parseRepoPage(json: String): RepoPage {
    val repos = Json.parseToJsonElement(json) as? JsonArray
        ?: throw IllegalArgumentException("Not a repository list")
    val vehicles = repos.mapNotNull { element ->
        val repo = element as? JsonObject ?: return@mapNotNull null
        val name = (repo["name"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
        vehicleFromRepo(
            name,
            archived = (repo["archived"] as? JsonPrimitive)?.booleanOrNull == true,
            template = (repo["is_template"] as? JsonPrimitive)?.booleanOrNull == true,
        )
    }
    return RepoPage(repos.size, vehicles)
}

/** Alphabetical, ignoring case, so "SEAT (any model)" comes just before "Seat Altea". */
fun sortVehicles(vehicles: Collection<ObdbVehicle>): List<ObdbVehicle> =
    vehicles.distinct().sortedBy { it.displayName.lowercase(Locale.ROOT) }

/** Every word of [query] appears in the car's name: "ibiza seat", "range rover", "golf". */
fun ObdbVehicle.matches(query: String): Boolean {
    val name = displayName.lowercase(Locale.ROOT)
    return query.lowercase(Locale.ROOT).replace('-', ' ').split(' ').filter { it.isNotBlank() }.all { it in name }
}

/** The model-year letters and digits in a VIN's 10th place, from 1980 (A) to 2009 (9); then they repeat. */
private const val MODEL_YEAR_CODES = "ABCDEFGHJKLMNPRSTVWXY123456789"

/**
 * The model year coded in a VIN's 10th character, taking the most recent year up to [latest] (the
 * code repeats every 30 years). Only a guess for the user to check: outside North America the 10th
 * character doesn't have to be the model year, although most makers use it that way.
 */
fun modelYearFromVin(vin: String?, latest: Int): Int? {
    if (vin == null || vin.length != 17) return null
    val index = MODEL_YEAR_CODES.indexOf(vin[9].uppercaseChar())
    if (index < 0) return null
    var year = 1980 + index
    while (year + 30 <= latest) year += 30
    return year.takeIf { it <= latest }
}
