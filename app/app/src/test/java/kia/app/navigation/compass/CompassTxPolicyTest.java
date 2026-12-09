package kia.app.navigation.compass;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public final class CompassTxPolicyTest {
    @Test
    public void startupGraceExitReassertsStoredStep() {
        assertFalse(CompassTxPolicy.shouldReassert(false, false, true, 4L, 4L));
        assertTrue(CompassTxPolicy.shouldReassert(true, false, true, 4L, 4L));
    }

    @Test
    public void navigationActiveToInactiveReassertsEvenWithSameHeading() {
        assertFalse(CompassTxPolicy.shouldReassert(false, true, true, 4L, 4L));
        assertTrue(CompassTxPolicy.shouldReassert(true, false, true, 4L, 4L));
    }

    @Test
    public void newUsbConnectionEpochReassertsWithoutHeadingChange() {
        assertTrue(CompassTxPolicy.shouldReassert(true, true, true, 5L, 4L));
        assertFalse(CompassTxPolicy.shouldReassert(true, true, true, 5L, 5L));
        assertFalse(CompassTxPolicy.shouldReassert(true, true, false, 5L, 4L));
    }

    @Test
    public void keepAliveIsBoundedAndRequiresCurrentCompassOwnership() {
        assertFalse(CompassTxPolicy.shouldKeepAlive(
                true, true, 14_999L, 10_000L, 5000L));
        assertTrue(CompassTxPolicy.shouldKeepAlive(
                true, true, 15_000L, 10_000L, 5000L));
        assertFalse(CompassTxPolicy.shouldKeepAlive(
                false, true, 20_000L, 10_000L, 5000L));
        assertFalse(CompassTxPolicy.shouldKeepAlive(
                true, false, 20_000L, 10_000L, 5000L));
        assertFalse(CompassTxPolicy.shouldKeepAlive(
                true, true, 20_000L, 0L, 5000L));
    }

    @Test
    public void failedSameStepRetryIsRateLimitedButNewStepIsImmediate() {
        assertFalse(CompassTxPolicy.retryAllowed(
                12, 12, 10_999L, 10_000L, 1000L));
        assertTrue(CompassTxPolicy.retryAllowed(
                12, 12, 11_000L, 10_000L, 1000L));
        assertTrue(CompassTxPolicy.retryAllowed(
                15, 12, 10_001L, 10_000L, 1000L));
    }

    @Test
    public void restoreUsesOnlyTheLastDeliveredCompassFrame() {
        String legacy = "compass step=27 bytes=legacy outcome=WRITTEN";
        String kiaNavi = "compass step=36 format=kia-navi bytes=kia-navi outcome=WRITTEN";
        String blocked = "compass step=12 bytes=legacy outcome=BLOCKED";
        assertEquals(-1, CompassTxPolicy.storedStep(legacy));
        assertEquals(36, CompassTxPolicy.storedStep(legacy + "\n" + kiaNavi + "\n" + blocked));
        assertEquals(-1, CompassTxPolicy.storedStep(kiaNavi + "\n" + legacy));
        assertEquals(-1, CompassTxPolicy.storedStep("maneuver right"));
        for (String invalid : new String[] {"bad", "-3", "1", "48"}) {
            assertEquals(-1, CompassTxPolicy.storedStep(
                    kiaNavi + "\ncompass step=" + invalid + " format=kia-navi bytes=x outcome=WRITTEN"));
        }
    }

    @Test
    public void sectorRoundingUsesSixteenDirectionsAndWrapsAtNorth() {
        assertEquals(3, CompassTxPolicy.headingStep(12f));
        assertEquals(0, CompassTxPolicy.headingStep(11.24f));
        assertEquals(3, CompassTxPolicy.headingStep(11.25f));
        assertEquals(45, CompassTxPolicy.headingStep(-22.5f));
        assertEquals(0, CompassTxPolicy.headingStep(359f));
        for (int sector = 0; sector < 16; sector++) {
            assertEquals(sector * 3, CompassTxPolicy.headingStep(sector * 22.5f));
        }
    }
}
