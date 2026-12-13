package kia.app.navigation.domain

import kia.app.navigation.capture.YnkLaneSign
import org.junit.Assert.*
import org.junit.Test

class YnkLaneGuideTest {
    private fun sign(meters: Int, atManeuver: Boolean = false, maneuver: String = "context_ra_forward") =
        YnkLaneSign(maneuver, "context_ra_gray_straight_left", meters, atManeuver)
    private fun guide(sign: YnkLaneSign?) = YnkLaneGuide().apply { update(sign, 1_000) }

    @Test fun appearsOnlyWithinTheChosenDistance() {
        assertNull(guide(sign(120)).hint(700f, 100, 1_000))
        val hint = guide(sign(90)).hint(700f, 100, 1_000)!!
        assertEquals("context_ra_forward", hint.maneuver)
        assertEquals(90, hint.meters)
        assertNotNull(guide(sign(120)).hint(700f, 150, 1_000))
    }

    @Test fun theRealManeuverWinsWhenItIsCloserOrAtTheSameJunction() {
        assertNull(guide(sign(90)).hint(60f, 100, 1_000))
        assertNull(guide(sign(90)).hint(100f, 100, 1_000))
        assertNull(guide(sign(90, atManeuver = true)).hint(250f, 100, 1_000))
        assertNull(guide(sign(90)).hint(0f, 100, 1_000))
        assertNull(guide(sign(90)).hint(Float.NaN, 100, 1_000))
    }

    @Test fun doesNotBlinkAtTheBorder() {
        val guide = guide(sign(99))
        assertNotNull(guide.hint(700f, 100, 1_000))
        guide.update(sign(108), 2_000)
        assertNotNull(guide.hint(700f, 100, 2_000))
        guide.update(sign(125), 3_000)
        assertNull(guide.hint(700f, 100, 3_000))
        guide.update(sign(108), 4_000)
        assertNull(guide.hint(700f, 100, 4_000))
    }

    @Test fun disappearsAfterTheJunctionAndWhenDataStops() {
        val guide = guide(sign(40))
        assertNotNull(guide.hint(700f, 100, 1_000 + YnkLaneGuide.FRESH_MS))
        assertNull(guide.hint(700f, 100, 1_001 + YnkLaneGuide.FRESH_MS))
        guide.update(null, 50_000)
        assertNull(guide.hint(700f, 100, 50_000))
    }

    @Test fun aConflictingSignAtTheSignalBlocksStraightEvenWithoutAnIntermediateArrow() {
        val guide = guide(sign(85, atManeuver = true, maneuver = "context_ra_turn_left"))
        assertNull(guide.hint(145f, 150, 1000))
        assertTrue(guide.blocksStraightAt(85, 1000))
        assertFalse(guide.blocksStraightAt(140, 1000))
        guide.update(null, 1001, hasItems = true)
        assertTrue(guide.blocksStraightAt(85, 1001))
        guide.update(null, 1002)
        assertFalse(guide.blocksStraightAt(85, 1002))
    }

    @Test fun progressShrinksTowardsTheJunction() {
        val values = listOf(100, 60, 30, 10).map { guide(sign(it)).hint(700f, 100, 1_000)!!.progress }
        assertEquals(values.sortedDescending(), values)
        assertEquals(9, values.first()); assertEquals(0, values.last())
    }
}
