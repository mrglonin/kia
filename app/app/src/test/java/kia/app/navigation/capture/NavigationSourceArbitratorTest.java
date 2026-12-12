package kia.app.navigation.capture;

import static org.junit.Assert.*;
import org.junit.Test;

public final class NavigationSourceArbitratorTest {
    @Test public void chosenOwnerSurvivesOtherSourcesAndTheirRouteEnd() {
        NavigationSourceArbitrator arbiter = new NavigationSourceArbitrator();
        for (int selected = 1; selected <= 3; ++selected) {
            assertTrue(arbiter.accept(true, selected, selected, 1).claimedOwner());
            for (int source = 1; source <= 3; ++source) if (source != selected)
                for (int event = 0; event <= 2; ++event) {
                    assertFalse(arbiter.accept(true, selected, source, event).accepted);
                    assertEquals(selected, arbiter.ownerSource());
                }
            assertTrue(arbiter.accept(true, selected, selected, 2).accepted);
            assertEquals(NavigationSourcePolicy.SOURCE_NONE, arbiter.ownerSource());
        }
    }
    @Test public void changingExplicitSelectionCanChangeOwner() {
        NavigationSourceArbitrator a = new NavigationSourceArbitrator();
        a.seed(1);
        NavigationSourceArbitrator.Result switchToDirect = a.accept(true, 3, 3, 1);
        assertTrue(switchToDirect.switchedOwner);
        assertEquals(1, switchToDirect.previousOwner);
        assertEquals(3, switchToDirect.owner);
    }
    @Test public void releaseAndResetDoNotEnableFallback() {
        NavigationSourceArbitrator a = new NavigationSourceArbitrator();
        a.seed(2); a.release(1); assertEquals(2, a.ownerSource());
        a.release(2); assertEquals(0, a.ownerSource());
        assertFalse(a.accept(true, 2, 1, 1).accepted);
        a.seed(-1); assertEquals(0, a.ownerSource());
    }
    @Test public void disabledNavigationDoesNotChangeOwner() {
        NavigationSourceArbitrator a = new NavigationSourceArbitrator(); a.seed(2);
        assertFalse(a.accept(false, 3, 3, 1).accepted);
        assertEquals(2, a.ownerSource());
    }
}
