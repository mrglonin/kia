package kia.app.navigation.domain

import org.junit.Assert.*
import org.junit.Test

class YnkOfflineGuideTest {
    private val start = OfflinePoint(47.11, 51.9)
    private val left = "context_ra_turn_left"
    private val main = YnkOfflineGuide.Hint(3)
    private val early = YnkOfflineGuide.Hint(5, 110)
    private val guide = YnkOfflineGuide()
    private fun prepare(vararg crossings: OfflineCrossing = arrayOf(
        OfflineCrossing(110.0, 5, 1), OfflineCrossing(420.0, 3, 2))) {
        guide.position(start, 0f, 30, 3f, 500)
        guide.maneuver(1000)
        guide.install(OfflineRoute(listOf(start, start.copy(lat = 47.111)), doubleArrayOf(0.0, 111.18), crossings.toList()))
    }

    @Test fun onlyAnUnambiguousOfficialTurnCanAcquireAGrayBackground() {
        prepare()
        guide.lanes(false)
        assertEquals(main, guide.hint(left, 420f, 0, 1100))
        assertNull(guide.hint(left, 390f, 0, 1100))
        for (sign in listOf("take_left", "hard_turn_left", "finish", "out_circular_movement"))
            assertNull(guide.hint("context_ra_$sign", 420f, 150, 1100))
        assertNull(guide.hint("context_ra_turn_right", 420f, 0, 1100))
        assertNull(guide.hint("context_ra_turn_right", 420f, 150, 1100))
        prepare(OfflineCrossing(590.0, 3, 2), OfflineCrossing(622.0, 7, 2))
        assertNull(guide.hint(left, 606f, 0, 1150))
    }

    @Test fun onlyStraightCanPrecedeTheMainTurnAndOnlyWithAssistant() {
        prepare()
        guide.lanes(false)
        assertEquals(main, guide.hint(left, 420f, 100, 1100))
        assertEquals(early, guide.hint(left, 420f, 150, 1100))
        assertEquals(main, guide.hint(left, 420f, 0, 1100))
        assertNull(guide.hint(left, 150f, 150, 1100))
        guide.position(start.copy(lat = 47.11095), 0f, 30, 4f, 1250)
        assertEquals(main, guide.hint(left, 314f, 150, 1250))
        prepare(OfflineCrossing(110.0, 3, 2))
        assertNull(guide.hint(left, 420f, 150, 1300))
    }

    @Test fun keepTheApproachThroughTheLastMetersAndSwitchAtTheCrossing() {
        prepare(OfflineCrossing(90.0, 5, 1), OfflineCrossing(195.0, 3, 1), OfflineCrossing(420.0, 3, 2))
        guide.lanes(false)
        assertEquals(YnkOfflineGuide.Hint(5, 90), guide.hint(left, 420f, 150, 1100))
        guide.position(start.copy(lat = 47.11075), 0f, 40, 3f, 1200)
        assertEquals(YnkOfflineGuide.Hint(5, 7), guide.hint(left, 337f, 150, 1200))
        guide.position(start.copy(lat = 47.11090), 0f, 40, 3f, 1300)
        assertEquals(YnkOfflineGuide.Hint(3, 95), guide.hint(left, 320f, 150, 1300))
    }

    @Test fun waitForLanesAndPreferEvenUninterpretableSigns() {
        prepare()
        assertNull(guide.hint(left, 420f, 150, 2199))
        guide.maneuver(2100)
        assertEquals(early, guide.hint(left, 420f, 150, 2200))
        guide.lanes(true)
        assertNull(guide.hint(left, 420f, 150, 2300))
        guide.lanes(false)
        assertEquals(early, guide.hint(left, 420f, 150, 2300))
    }

    @Test fun earlierSignOnlyUnlocksTheMainTurnAndNeverAnotherIntermediateHint() {
        prepare()
        guide.lanes(true, onlyEarlierLanes = true)
        assertEquals(main, guide.hint(left, 420f, 150, 1100))
        assertNull(guide.hint(left, 500f, 150, 1100))
        assertNull(guide.hint("context_ra_forward", 110f, 150, 1100))
        guide.lanes(true)
        assertNull(guide.hint(left, 420f, 150, 1100))
        guide.lanes(false)
        assertEquals(early, guide.hint(left, 420f, 150, 1100))
    }

    @Test fun roundedKilometresRequireOneMatchingTurnAcrossTheEntireInterval() {
        guide.lanes(false)
        prepare(OfflineCrossing(1049.5, 3, 2))
        assertEquals(main, guide.hint(left, 1000f, 0, 1100))
        assertNull(guide.hint(left, 999f, 0, 1100))
        assertNull(guide.hint(left, 1010f, 0, 1100))
        assertNull(guide.hint("context_ra_turn_right", 1000f, 0, 1100))
        prepare(OfflineCrossing(1150.0, 5, 4))
        assertEquals(YnkOfflineGuide.Hint(5), guide.hint("context_ra_turn_right", 1200f, 0, 1100))
        prepare(OfflineCrossing(1050.1, 3, 2))
        assertNull(guide.hint(left, 1000f, 0, 1100))
        prepare(OfflineCrossing(1000.0, 3, 2), OfflineCrossing(1045.0, 7, 1))
        assertNull(guide.hint(left, 1000f, 0, 1100))
        prepare(OfflineCrossing(110.0, 5, 1), OfflineCrossing(1000.0, 3, 2), OfflineCrossing(1045.0, 7, 1))
        assertEquals(early, guide.hint(left, 1000f, 150, 1100))
        prepare(OfflineCrossing(1040.0, 7, 1))
        assertNull(guide.hint(left, 1000f, 0, 1100))
        assertNull(guide.hint("context_ra_forward", 1000f, 0, 1100))
    }

    @Test fun stalePositionOrManeuverOrReplacedRouteCannotKeepTheOverlay() {
        prepare()
        assertEquals(main, guide.hint(left, 420f, 0, 20499))
        assertNull(guide.hint(left, 420f, 0, 20500))
        guide.position(start, 0f, 10, Float.NaN, 20700)
        assertEquals(main, guide.hint(left, 420f, 0, 20700))
        assertNull(guide.hint(left, 420f, 0, 21000))
        guide.maneuver(22000)
        guide.position(start, 0f, 30, 25f, 22000)
        assertNull(guide.hint(left, 420f, 0, 22000))
        guide.clear()
        assertFalse(guide.matched)
        assertNull(guide.hint(left, 420f, 0, 22000))
    }
}
