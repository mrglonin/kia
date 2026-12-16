package kia.app.media.domain

import java.io.File
import kia.app.media.domain.RadioCitySelection.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioCitySelectionTest {
    private val cities = RadioDirectoryParser.cities(File("src/main/assets/radio_cities.tsv").readText())
    private val selection = RadioCitySelection()

    @Test fun ynkCanSupplyTheCityWithoutAnAndroidFix() {
        selection.restore(cities, "")
        assertEquals(Source.NONE, selection.source)
        assertTrue(selection.accept(cities, 47.1167, 51.8833, Float.NaN, Source.YNK, 1000, 1000))
        assertEquals("Атырау", selection.city?.name)
        assertEquals(Source.YNK, selection.source)
    }

    @Test fun freshYnkOverridesTheCacheAndStaleAndroidCannotBringItBack() {
        selection.restore(cities, cities.first { it.name == "Москва" }.page)
        assertEquals(Source.CACHE, selection.source)
        assertTrue(selection.accept(cities, 47.1167, 51.8833, 10f, Source.YNK, 1000, 1000))
        assertFalse(selection.accept(cities, 55.75, 37.61, 50f, Source.ANDROID, 2000, 2000))
        assertFalse(selection.accept(cities, 55.75, 37.61, 50f, Source.ANDROID, 900, 100000))
        assertEquals("Атырау", selection.city?.name)
        assertTrue(selection.accept(cities, 55.75, 37.61, 50f, Source.ANDROID, 100000, 100000))
        assertEquals("Москва", selection.city?.name)
    }

    @Test fun invalidOrStaleLocationsDoNotOverrideTheCacheButLeavingCoverageDoes() {
        selection.restore(cities, cities.first { it.name == "Москва" }.page)
        assertFalse(selection.accept(cities, 0.0, 0.0, 10f, Source.YNK, 1000, 1000))
        assertFalse(selection.accept(cities, Double.NaN, 51.88, 10f, Source.YNK, 1000, 1000))
        assertFalse(selection.accept(cities, 47.11, 51.88, 40_000f, Source.YNK, 1000, 1000))
        assertFalse(selection.accept(cities, 47.11, 51.88, 10f, Source.ANDROID, 1000, 400000))
        assertEquals("Москва", selection.city?.name)
        assertTrue(selection.accept(cities, 48.0, 70.0, 10f, Source.YNK, 400000, 400000))
        assertNull(selection.city)
        assertEquals(Source.YNK, selection.source)
    }
}
