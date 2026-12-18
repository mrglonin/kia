package kia.app.media.domain

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class RadioDirectoryFallbackTest {
    private val rows = File("src/main/assets/radio_stations.tsv").readLines()
        .filterNot { it.startsWith('#') }

    @Test fun everySupportedCityHasAnAttributedFmTable() {
        val cities = RadioDirectoryParser.cities(File("src/main/assets/radio_cities.tsv").readText())
        assertEquals(cities.map { it.name }, rows.map { it.substringBefore('\t') })
        for (row in rows) {
            val cells = row.split('\t')
            val city = cells.first()
            assertTrue(city, cells[1].matches(Regex("https://radiopedia\\.fandom\\.com/ru/index\\.php\\?oldid=\\d+")))
            val stations = RadioDirectoryFallback(sequenceOf(row), city) { true }.stations(emptyMap())
            assertTrue(city, stations.isNotEmpty())
            assertEquals(city, cells.size - 2, stations.size)
            for ((frequency, station) in stations) {
                assertTrue(city, frequency.matches(Regex("\\d{2,3}\\.\\d")))
                assertTrue(city, station.any(Char::isLetter))
            }
        }
    }

    @Test fun aProfileChangeImmediatelyDisablesTheFallbackButKeepsDownloadedStations() {
        var enabled = true
        val fallback = RadioDirectoryFallback(rows.asSequence(), "Атырау") { enabled }
        val offline = fallback.stations(emptyMap())
        assertTrue(offline.isNotEmpty())
        val downloaded = mapOf("99.5" to "Новая станция")
        assertSame(downloaded, fallback.stations(downloaded))
        enabled = false
        assertTrue(fallback.stations(emptyMap()).isEmpty())
        assertSame(downloaded, fallback.stations(downloaded))
        enabled = true
        assertSame(offline, fallback.stations(emptyMap()))
    }

    @Test fun oneFrequencyCanBelongToDifferentStationsAndUnknownCitiesAreNeverGuessed() {
        val rows = listOf("Городок\tsource\t106.2=Первая", "Город\tsource\t106.2=Вторая")
        fun stations(city: String) = RadioDirectoryFallback(rows.asSequence(), city) { true }.stations(emptyMap())
        assertEquals("Первая", stations("Городок")["106.2"])
        assertEquals("Вторая", stations("Город")["106.2"])
        assertTrue(stations("Горо").isEmpty())
    }
}
