package kia.app.entry

import kia.app.maps.MapEdition
import kia.app.maps.MapRegion
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class JunctionMapSearchTest {
    private fun find(query: String) = MapRegion.all.filter { it.matches(query) }.map { it.id }

    @Test fun areaNamesSelectTheActualDownload() {
        for (alias in listOf("Атырау", "Атырауская область", "Актобе", "АТЫРАУ", "Atyrau")) {
            assertEquals(listOf("kz"), find(alias))
        }
        assertEquals(listOf("ru-northwest"), find("Санкт Петербург"))
        assertEquals(listOf("ru-central"), find("орел"))
        assertEquals(listOf("ru-south"), find("Астрахань"))
        assertEquals(8, find("рф").size)
        assertTrue(find("антарктида").isEmpty())
    }

    @Test fun typedCityAppearsInMatchingRow() {
        assertEquals("Петропавловск", MapRegion.all.first().cities("петропавл"))
        assertEquals(3, MapRegion.all.first().cities("").split(", ").size)
    }

    @Test fun noNetworkCatalogContainsAllDownloadSizes() {
        val catalog = MapEdition.catalog(File("src/main/assets/junction_catalog.json").readText())
        assertEquals(MapRegion.all.toSet(), catalog.keys)
        assertTrue(catalog.values.all { it.bytes > 0 && it.count > 0 })
        assertTrue(MapRegion.all.all { it.cities("").isNotBlank() })
    }
}
