package kia.app.navigation.capture;

import static org.junit.Assert.*;
import org.junit.Test;

public final class NavigationSourcePolicyTest {
    @Test public void oldAutoLoadsAsYandex() {
        assertEquals(NavigationSourcePolicy.MODE_YANDEX, NavigationSourcePolicy.normalizeStoredMode(0));
    }
    @Test public void preservesAllPreviouslyExplicitChoices() {
        for (int i = 1; i <= 3; ++i) assertEquals(i, NavigationSourcePolicy.normalizeStoredMode(i));
    }
    @Test public void invalidImportedModeGetsTheDefault() {
        for (int mode : new int[]{-1, 4, Integer.MAX_VALUE})
            assertEquals(NavigationSourcePolicy.MODE_YANDEX, NavigationSourcePolicy.normalizeStoredMode(mode));
    }
    @Test public void exactlyOneSourceCanWrite() {
        for (int mode = 1; mode <= 3; ++mode) for (int source = 1; source <= 3; ++source) {
            assertEquals(mode == source, NavigationSourcePolicy.ingressAllowed(true, mode, source));
            assertFalse(NavigationSourcePolicy.ingressAllowed(false, mode, source));
        }
    }
    @Test public void unselectedOrRemovedModeCannotReceive() {
        for (int incoming = 0; incoming <= 3; ++incoming) {
            assertFalse(NavigationSourcePolicy.ingressAllowed(true, 0, incoming));
            assertFalse(NavigationSourcePolicy.ingressAllowed(true, -1, incoming));
        }
        assertFalse(NavigationSourcePolicy.ingressAllowed(true, 2, 0));
    }
    @Test public void passiveAndLifecycleDecisionsStayDistinct() {
        assertEquals(NavigationSourcePolicy.DECISION_ALLOW, NavigationSourcePolicy.decide(true, 1, 1, 0));
        assertEquals(NavigationSourcePolicy.DECISION_ALLOW_CLAIM, NavigationSourcePolicy.decide(true, 1, 1, 1));
        assertEquals(NavigationSourcePolicy.DECISION_ALLOW_RELEASE, NavigationSourcePolicy.decide(true, 1, 1, 2));
        assertEquals(NavigationSourcePolicy.DECISION_DENY_SELECTED_SOURCE, NavigationSourcePolicy.decide(true, 2, 1, 0));
        assertEquals(NavigationSourcePolicy.DECISION_DENY_DISABLED, NavigationSourcePolicy.decide(false, 1, 1, 1));
    }
}
