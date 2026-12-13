package kia.app.maps

import java.io.File
import kotlin.math.floor
import org.junit.Assert.*
import org.junit.Test

class MapCoverageTest {
    private val file = File("src/main/assets/junction_coverage.bin")
    private val index by lazy { requireNotNull(MapCoverage.decode(file.readBytes())) }

    private fun expect(id: String?, lat: Double, lon: Double) {
        assertEquals("$lat, $lon", id, index.lookup(lat, lon)?.id)
        // YNK sends the centre of a coverage cell, not the precise GPS point.
        fun centre(value: Double) = (floor(value * 40.0) + 0.5) / 40.0
        assertEquals("centre of $lat, $lon", id, index.lookup(centre(lat), centre(lon))?.id)
    }

    @Test fun actualPackageIdsAndRoundedPositions() {
        expect("kz", 47.10, 51.92)
        expect("kz", 47.116, 51.88)
        expect("kz", 51.16, 71.43)
        expect("kz", 43.25, 76.92)
        expect("kz", 50.28, 57.17)
        expect("ru-central", 55.74, 37.61) // Moscow
        expect("ru-central", 55.75, 37.63)
        expect("ru-south", 46.35, 48.04) // Astrakhan
        expect("ru-south", 47.23, 39.72)
        expect("ru-south", 44.95, 34.10)
        expect("ru-volga", 55.79, 49.11) // Kazan
        expect("ru-volga", 53.20, 50.15)
        expect("ru-ural", 56.84, 60.61) // Yekaterinburg
        expect("ru-siberia", 55.03, 82.92) // Novosibirsk
        expect("ru-northwest", 59.94, 30.32) // Saint Petersburg
        expect("ru-northwest", 54.71, 20.51)
        expect("ru-caucasus", 44.04, 43.06) // Pyatigorsk
        expect("ru-fareast", 43.12, 131.89) // Vladivostok
    }

    @Test fun noCountryGuessForSparseEmptyOrCompetingCells() {
        expect("kz", 47.1375, 51.8375) // Three junctions
        expect(null, 46.9375, 51.7375) // Two junctions
        expect(null, 55.7558, 37.6173) // One junction in the central Moscow cell
        expect(null, 53.884918, 75.06931) // Both KZ and Siberia in this cell
        expect(null, 48.8125, 46.7875) // Only KZ here, another package next door
        expect(null, 47.40, 51.50)
        expect(null, 0.0, 0.0)
        expect(null, 48.8583, 2.2945)
        expect(null, -33.86, 151.21)
    }

    @Test fun invalidOrPolarPositionsNeverMatch() {
        for (v in listOf(Double.NaN, Double.NEGATIVE_INFINITY, Double.POSITIVE_INFINITY, -181.0, 181.0)) {
            assertNull(index.lookup(v, 51.92))
            assertNull(index.lookup(47.10, v))
        }
        assertNull(index.lookup(90.0, 0.0))
        assertNull(index.lookup(-90.0, 180.0))
    }

    @Test fun truncatedCorruptAndWrongFormatAssetsAreIgnored() {
        val bytes = file.readBytes()
        assertNull(MapCoverage.decode(byteArrayOf()))
        assertNull(MapCoverage.decode(bytes.copyOf(5)))
        assertNull(MapCoverage.decode(bytes.copyOf(bytes.size - 4)))
        assertNull(MapCoverage.decode(bytes.clone().apply { this[0] = 0 }))
        assertNull(MapCoverage.decode(bytes.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() }))
    }
}
