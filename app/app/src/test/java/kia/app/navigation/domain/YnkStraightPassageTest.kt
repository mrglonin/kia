package kia.app.navigation.domain

import org.junit.Assert.*
import org.junit.Test

class YnkStraightPassageTest {
    private val guide = YnkStraightPassage()
    private val left = "context_ra_turn_left"
    private val right = "context_ra_turn_right"
    private val forward = "context_ra_forward"
    private fun straight(m: Int) = YnkLaneHint(forward, "context_ra_gray_straight_left", m, 0)
    private fun hint(t: Long, next: YnkLaneHint? = null, main: Float = 640f, limit: Int = 150) =
        guide.select(next, left, main, limit, t)

    @Test fun exactTurnAloneDoesNotInventAnIntersection() {
        assertEquals("context_ra_gray_left", ynkTurnBackground(left))
        assertEquals("context_ra_gray_right", ynkTurnBackground(right))
        for (name in listOf("forward", "take_left", "hard_turn_right", "uturn_left", "finish",
            "enter_circular_movement", "exit_right", ""))
            assertNull(ynkTurnBackground("context_ra_$name"))
    }

    @Test fun lightHasNoLateralBranchesAndCannotBorrowFromADistantCrossing() {
        guide.updateLight(85, 100)
        assertEquals(YnkLaneHint(forward, "context_ra_gray_straight", 85, 5), hint(101))
        guide.clear()
        guide.updateLight(85, 102)
        assertEquals(straight(25), hint(102, straight(25)))
        assertEquals(85, hint(103)!!.meters)
        guide.clear()
        guide.updateLight(85, 104)
        assertEquals(straight(125), hint(104, straight(125)))
        assertEquals(85, hint(105)!!.meters)
    }

    @Test fun zeroSpecialManeuversAndConflictingSignsDoNotStartAnArrow() {
        guide.updateLight(0, 10)
        assertNull(hint(11))
        guide.updateLight(70, 20)
        for (special in listOf("finish", "take_right", "turn_back_left", "exit_left"))
            assertNull(guide.select(null, "context_ra_$special", 350f, 150, 21))
        assertNull(guide.select(null, left, 350f, 150, 21, blocked = true))
        assertEquals(70, hint(22)!!.meters)
        assertNull(guide.select(null, left, 350f, 150, 23, blocked = true))
    }

    @Test fun followsDistanceToSignalEvenIfTheSignDisappears() {
        guide.updateLight(75, 100)
        assertEquals(75, hint(101, straight(50))!!.meters)
        assertEquals(straight(5).grayRoad, hint(102, straight(5))!!.grayRoad)
        assertTrue(guide.updateLight(30, 103))
        assertEquals(YnkLaneHint(forward, "context_ra_gray_straight", 30, 2), hint(104))
        guide.updateLight(10, 105)
        assertEquals(10, hint(106)!!.meters)
        guide.updateLight(0, 107)
        assertEquals(0, hint(108)!!.progress)
        assertTrue(guide.updateLight(null, 109))
        assertNull(hint(110))
    }

    @Test fun longRedLightWithFreshUpdatesThenNextIntersection() {
        guide.updateLight(30, 0)
        assertNotNull(hint(1, straight(8)))
        for (t in 15_000L..120_000L step 15_000L) {
            assertTrue(guide.updateLight(25, t))
            assertEquals(25, hint(t + 1)!!.meters)
        }
        guide.updateLight(1, 121_000)
        assertNotNull(hint(121_001))
        guide.updateLight(105, 122_000)
        assertEquals(105, hint(122_001)!!.meters)
        guide.updateLight(180, 122_300)
        assertNull(hint(122_301))
    }

    @Test fun expireOnMissingStateResetRouteOrDisableAssistant() {
        fun attach() {
            guide.clear()
            guide.updateLight(30, 100)
            assertNotNull(hint(110, straight(20)))
        }
        attach()
        assertNull(hint(100 + YnkStraightPassage.FRESH_MS))
        attach()
        guide.clear()
        assertNull(hint(111))
        attach()
        assertNull(hint(111, limit = 0))
        assertEquals(30, hint(112)!!.meters)
        attach()
        assertNull(guide.select(null, right, 640f, 150, 111))
    }

    @Test fun neverHideCloseActualTurnOrAnotherLaneDirection() {
        guide.updateLight(35, 100)
        assertNotNull(hint(101, straight(30)))
        assertNull(hint(102, main = 65f))
        assertNotNull(hint(103, straight(20)))
        val change = YnkLaneHint(right, "", 20, 0)
        assertEquals(change, hint(104, change))
        assertNull(guide.select(null, left, 640f, 150, 105, blocked = true))
    }
}
