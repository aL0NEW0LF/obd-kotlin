package io.github.al0new0lf.carscanner.obdb

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ObdbCatalogTest {

    @Test
    fun keepsOnlyRepositoriesThatAreCars() {
        val page = parseRepoPage(
            """
            [
              {"name": "Seat-Ibiza", "archived": false, "is_template": false},
              {"name": "SEAT", "archived": false, "is_template": false},
              {"name": "Land-Rover-Range-Rover", "archived": false},
              {"name": ".vehicle-template", "archived": false, "is_template": true},
              {"name": ".schemas", "archived": false},
              {"name": "SAEJ1979", "archived": false},
              {"name": "vscode-obdb", "archived": false},
              {"name": "editor.obdb.community", "archived": false},
              {"name": "MINI-Cooper-S", "archived": true},
              {"name": "Volkswagen-ID.4", "archived": false},
              {"name": "Fake-Template", "is_template": true},
              {"no_name": true}
            ]
            """.trimIndent(),
        )
        assertEquals(12, page.repoCount)
        assertEquals(listOf("Seat-Ibiza", "SEAT", "Land-Rover-Range-Rover"), page.vehicles.map { it.repo })
    }

    @Test(expected = IllegalArgumentException::class)
    fun refusesWhatIsNotARepositoryList() {
        parseRepoPage("""{"message": "API rate limit exceeded"}""")
    }

    @Test
    fun namesCarsAndMakesForPeople() {
        assertEquals("Land Rover Range Rover", ObdbVehicle("Land-Rover-Range-Rover").displayName)
        assertEquals("SEAT (any model)", ObdbVehicle("SEAT").displayName)
        assertTrue(ObdbVehicle("SEAT").makeWide)
        assertFalse(ObdbVehicle("Seat-Ibiza").makeWide)
    }

    @Test
    fun sortsAMakeJustBeforeItsModels() {
        val sorted = sortVehicles(listOf(ObdbVehicle("Seat-Leon"), ObdbVehicle("Renault-Clio"), ObdbVehicle("SEAT"), ObdbVehicle("Seat-Ibiza")))
        assertEquals(listOf("Renault-Clio", "SEAT", "Seat-Ibiza", "Seat-Leon"), sorted.map { it.repo })
    }

    @Test
    fun searchMatchesEveryWordInAnyOrder() {
        val ibiza = ObdbVehicle("Seat-Ibiza")
        assertTrue(ibiza.matches(""))
        assertTrue(ibiza.matches("ibiza"))
        assertTrue(ibiza.matches("IBIZA seat"))
        assertTrue(ibiza.matches("seat-ibiza"))
        assertFalse(ibiza.matches("seat leon"))
        assertTrue(ObdbVehicle("Land-Rover-Range-Rover").matches("range rover"))
    }

    @Test
    fun refusesNamesThatCouldLeaveTheFolder() {
        assertNull(vehicleFromRepo("../secrets"))
        assertNull(vehicleFromRepo("a/b"))
        assertNull(vehicleFromRepo(""))
    }

    @Test
    fun guessesTheModelYearFromTheVin() {
        // Synthetic VINs: only the 10th character matters.
        fun vin(code: Char) = "XXXXXXXXX${code}XXXXXXX"
        assertEquals(2012, modelYearFromVin(vin('C'), latest = 2027))
        assertEquals(2009, modelYearFromVin(vin('9'), latest = 2027))
        assertEquals(2001, modelYearFromVin(vin('1'), latest = 2027))
        assertEquals(2026, modelYearFromVin(vin('T'), latest = 2027))
        // S is 1995 or 2025: the most recent year that isn't in the future.
        assertEquals(2025, modelYearFromVin(vin('S'), latest = 2027))
        assertEquals(1999, modelYearFromVin(vin('X'), latest = 2027))
        assertEquals(2029, modelYearFromVin(vin('X'), latest = 2030))
        assertEquals(2012, modelYearFromVin(vin('c'), latest = 2027))
    }

    @Test
    fun noModelYearFromWhatIsNotAVin() {
        assertNull(modelYearFromVin(null, latest = 2027))
        assertNull(modelYearFromVin("TOO-SHORT", latest = 2027))
        // I, O, Q, U, Z and 0 are never model years.
        for (code in "IOQUZ0") assertNull(modelYearFromVin("XXXXXXXXX${code}XXXXXXX", latest = 2027))
    }
}
