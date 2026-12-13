package kia.app.protocol.adapter

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Golden frames from apk/tools/{navi_lane,finish_arrow_mapper}_server.py and media_serial_tester.py. */
class NavigationWireFramesTest {
    @Test fun etaUsesBinaryHoursAndMinutesIncludingMidnight() {
        frame("BB 41 A1 08 49 00 00 EE", AdapterProtocol.etaTime(0, 0))
        frame("BB 41 A1 08 49 12 1E 1E", AdapterProtocol.etaTime(18, 30))
        frame("BB 41 A1 08 49 17 3B 40", AdapterProtocol.etaTime(23, 59))
    }

    @Test fun distanceUsesBigEndianWholeTenthsAndUnits() {
        frame("BB 41 A1 0B 47 00 00 01 00 01 F1", AdapterProtocol.etaDistance(1f, true))
        frame("BB 41 A1 0B 47 00 01 16 04 01 0B", AdapterProtocol.etaDistance(278.4f, true))
        frame("BB 41 A1 0B 47 00 00 FA 00 00 E9", AdapterProtocol.etaDistance(250f, false))
    }

    @Test fun routeCalculationReplacesCompassWithoutHeadingDistanceOrProgress() {
        frame("BB 41 A1 0E 45 09 00 00 00 00 00 00 00 F9", AdapterProtocol.routeCalculation())
    }

    @Test fun rightTurnDiffersBetweenNormalGrayAndTbt() {
        val id = "context_ra_turn_right"
        val gray = "context_ra_gray_straight_right"
        frame("BB 41 A1 0E 45 0D 00 00 0C 00 78 00 30 B1", AdapterProtocol.maneuver(id, 120f, false, false, 3))
        frame("BB 41 A1 0E 45 0D 00 11 0C 00 78 00 30 C2",
            AdapterProtocol.maneuverWithGrayRoad(id, gray, 120f, false, false, 3))
        frame("BB 41 A1 0E 45 43 00 00 00 00 78 00 30 DB", AdapterProtocol.maneuver(id, 120f, false, true, 3))
        frame("BB 41 A1 0E 45 43 00 00 00 00 78 00 30 DB",
            AdapterProtocol.maneuverWithGrayRoad(id, gray, 120f, false, true, 3))
    }

    @Test fun streetUsesLittleEndianUtf16AndBlankClearsTheDisplay() {
        frame("BB 41 A1 0F 4A F0 10 04 31 04 30 04 4F 04 B6", AdapterProtocol.navText("  Абая "))
        for (blank in listOf(null, "", "  \t ")) {
            frame("BB 41 A1 09 4A F0 00 00 E0", AdapterProtocol.navText(blank))
        }
    }

    @Test fun truncatedStreetNeverEndsHalfwayThroughAUtf16Pair() {
        val fits = "а".repeat(26) + "🚗"
        val full = requireNotNull(AdapterProtocol.navText(fits + "Б"))
        assertEquals(63, full.size)
        assertEquals(fits, String(full, 6, full.size - 7, Charsets.UTF_16LE))
        val prefix = "а".repeat(27)
        assertArrayEquals(AdapterProtocol.navText(prefix), AdapterProtocol.navText(prefix + "🚗"))
    }

    private fun frame(expected: String, actual: ByteArray?) {
        val bytes = requireNotNull(actual)
        assertEquals(expected, AdapterProtocol.hex(bytes))
        assertEquals(bytes.size, bytes[3].toInt())
        assertTrue(AdapterProtocol.validChecksum(bytes))
    }
}
