package kia.app.entry

import kia.app.navigation.domain.NavigationOutputMode
import org.junit.Assert.*
import org.junit.Test

class NavigationQuickSetupTest {
    private val initial = NavigationDraft(
        source = SetupSource.YNK, enabled = true,
        generalMode = NavigationOutputMode.NORMAL, mviteMode = NavigationOutputMode.TBT, compass = true,
        assist = true, distance = 150, straight = false, street = 0, lights = false, events = false,
        jams = false, remaining = false, routeOnly = false, repeat = false, overspeed = false
    )

    @Test fun initiallySelectedSourceSurvivesWithoutEditing() {
        for (source in SetupSource.entries) {
            val current = initial.copy(source = source)
            assertEquals(current, current.applicable(current))
            assertEquals(SetupPage.SOURCE, current.pages.first())
            assertEquals(SetupPage.REVIEW, current.pages.last())
        }
    }

    @Test fun onlyNormalYnkHasAssistantAndOnlyNormalHasStreet() {
        for (source in SetupSource.entries) {
            val normal = initial.copy(source = source).selectMode(NavigationOutputMode.NORMAL)
            assertEquals(source == SetupSource.YNK, SetupPage.ASSIST in normal.pages)
            assertTrue(SetupPage.STREET in normal.pages)
            val tbt = normal.selectMode(NavigationOutputMode.TBT)
            assertFalse(SetupPage.ASSIST in tbt.pages)
            assertFalse(SetupPage.STREET in tbt.pages)
        }
    }

    @Test fun switchingToMvitePreservesItsOwnModeAndDoesNotSaveInactiveChoices() {
        val draft = initial.copy(street = 2, lights = true, assist = false, compass = false)
            .selectMode(NavigationOutputMode.FINISH_DIRECTION).copy(source = SetupSource.MVITE)
        assertEquals(NavigationOutputMode.TBT, draft.mode)
        assertEquals(draft, draft.selectMode(NavigationOutputMode.FINISH_DIRECTION))
        assertEquals(initial.copy(source = SetupSource.MVITE), draft.applicable(initial))
    }

    @Test fun onlyActiveProfileModeIsCommitted() {
        val changed = initial.copy(source = SetupSource.MVITE).selectMode(NavigationOutputMode.NORMAL)
        assertEquals(changed, changed.applicable(initial))
        assertEquals(initial, changed.copy(source = SetupSource.YNK).applicable(initial))
    }

    @Test fun goingBackThenSkippingRevertsOnlyThatStep() {
        val changed = initial.copy(street = 1, events = true, assist = false, remaining = true, repeat = true)
        val kept = changed.skip(SetupPage.ASSIST, initial).skip(SetupPage.TRIP, initial)
        assertEquals(initial.copy(street = 1, events = true), kept)
        assertEquals(initial, kept.skip(SetupPage.STREET, initial))
    }

    @Test fun hiddenSettingsAreNotWrittenAfterChangingModes() {
        val changed = initial.copy(distance = 300, assist = false, street = 2, overspeed = true, remaining = true,
            lights = true, jams = true, compass = false).selectMode(NavigationOutputMode.FINISH_DIRECTION)
        assertEquals(initial.copy(generalMode = NavigationOutputMode.FINISH_DIRECTION), changed.applicable(initial))
        assertEquals(initial.copy(assist = false), initial.copy(distance = 300, assist = false).applicable(initial))
    }

    @Test fun switchingToDgisDropsYnkOnlyChanges() {
        val changed = initial.copy(source = SetupSource.DGIS, street = 1, events = true, straight = true, routeOnly = true)
        assertEquals(initial.copy(source = SetupSource.DGIS, street = 1, routeOnly = true), changed.applicable(initial))
    }
}
