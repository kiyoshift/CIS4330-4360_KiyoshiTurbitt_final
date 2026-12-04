package com.kiyoshift.wanderlog

import com.kiyoshift.wanderlog.data.Place
import com.kiyoshift.wanderlog.data.PlacesFile
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PlacesFileTest {
    @get:Rule
    val folder = TemporaryFolder()

    @Test
    fun writesAndReadsBackIncludingCommasInNames() {
        val file = File(folder.root, PlacesFile.FILE_NAME)
        val places = listOf(
            Place(1L, "Giant", 39.97, -75.14, 60.0),
            Place(2L, "El Sazón, the small one", 39.9702, -75.1403, 12.5),
        )
        PlacesFile.write(file, places)
        assertEquals(places, PlacesFile.read(file))

        PlacesFile.write(file, places.take(1)) // replacing works too
        assertEquals(places.take(1), PlacesFile.read(file))
    }

    @Test
    fun skipsBrokenRowsAndAMissingFile() {
        val file = File(folder.root, PlacesFile.FILE_NAME)
        assertEquals(emptyList<Place>(), PlacesFile.read(file))
        file.writeText(
            "schema_version,created_ms,latitude,longitude,radius_m,name\n" +
                "1,5,39.9,-75.1,30.0,Home\n1,x,39.9,-75.1,30.0,Bad\n1,6,39.9\n",
        )
        assertEquals(listOf(Place(5L, "Home", 39.9, -75.1, 30.0)), PlacesFile.read(file))
    }

    @Test
    fun keepsNamesOnOneLine() {
        assertEquals("Indy Hall", PlacesFile.cleanName("  Indy\nHall "))
    }
}
