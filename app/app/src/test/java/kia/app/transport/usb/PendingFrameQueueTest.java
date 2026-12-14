package kia.app.transport.usb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;

import java.util.List;

import org.junit.Test;

import kia.app.protocol.adapter.AdapterProtocol;

public final class PendingFrameQueueTest {
    @Test
    public void queueNeverExceedsConfiguredLimit() {
        PendingFrameQueue queue = new PendingFrameQueue(3);

        queue.offer(frame(0x30, 1));
        queue.offer(frame(0x31, 2));
        queue.offer(frame(0x32, 3));
        queue.offer(frame(0x33, 4));

        assertEquals(3, queue.size());
        assertEquals(0x31, command(queue.poll()));
    }

    @Test
    public void navigationFramesAreLatestOnlyPerCommand() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 1));
        queue.offer(frame(AdapterProtocol.CMD_ETA, 2));
        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 3));

        List<byte[]> frames = queue.snapshot();
        assertEquals(2, frames.size());
        assertEquals(AdapterProtocol.CMD_ETA, command(frames.get(0)));
        assertEquals(AdapterProtocol.CMD_MANEUVER, command(frames.get(1)));
        assertEquals(3, frames.get(1)[5] & 0xff);
    }

    @Test
    public void fullProgressResetReplacesQueuedHalfProgressManeuver() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(AdapterProtocol.maneuver(
                "context_ra_turn_right", 300f, false, false, 5));
        queue.offer(AdapterProtocol.maneuver(
                "context_ra_turn_right", 300f, false, false, 9));

        List<byte[]> frames = queue.snapshot();
        assertEquals(1, frames.size());
        assertEquals(AdapterProtocol.CMD_MANEUVER, command(frames.get(0)));
        assertEquals(0x90, frames.get(0)[12] & 0xf0);
    }

    @Test
    public void navigationOffInvalidatesStaleNavigationButKeepsOtherTraffic() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(frame(0x30, 9));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 1));
        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 4));
        queue.offer(frame(AdapterProtocol.CMD_ETA, 5));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 0));

        List<byte[]> frames = queue.snapshot();
        assertEquals(2, frames.size());
        assertEquals(0x30, command(frames.get(0)));
        assertEquals(AdapterProtocol.CMD_NAV_ON, command(frames.get(1)));
        assertEquals(0, frames.get(1)[5] & 0xff);
    }

    @Test
    public void reconnectFlushStartsWithNavigationStateThenLatestVisual() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(frame(AdapterProtocol.CMD_ETA, 5));
        queue.offer(frame(AdapterProtocol.CMD_NAV_TEXT, 6));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 1));
        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 7));

        assertEquals(AdapterProtocol.CMD_NAV_ON, command(queue.poll()));
        assertEquals(AdapterProtocol.CMD_MANEUVER, command(queue.poll()));
        assertEquals(AdapterProtocol.CMD_ETA, command(queue.poll()));
        assertEquals(AdapterProtocol.CMD_NAV_TEXT, command(queue.poll()));
    }

    @Test
    public void reconnectUnderLoadPreservesOnAndLatestArrivalInWireOrder() {
        PendingFrameQueue queue = new PendingFrameQueue(80);
        queue.offer(AdapterProtocol.navOn(true));
        queue.offer(AdapterProtocol.etaTime(0, 24));
        queue.offer(AdapterProtocol.navText("Абая"));
        queue.offer(AdapterProtocol.etaDistance(278.4f, true));
        queue.offer(AdapterProtocol.maneuver("context_ra_turn_right", 120f, false, false, 3));
        queue.offer(AdapterProtocol.etaTime(18, 30));
        for (int i = 0; i < 80; i++) queue.offer(frame(0x30, i));

        assertEquals(80, queue.size());
        assertEquals("BB 41 A1 07 48 01 ED", AdapterProtocol.hex(queue.poll()));
        assertEquals("BB 41 A1 0E 45 0D 00 00 0C 00 78 00 30 B1", AdapterProtocol.hex(queue.poll()));
        assertEquals("BB 41 A1 0B 47 00 01 16 04 01 0B", AdapterProtocol.hex(queue.poll()));
        assertEquals("BB 41 A1 09 49 12 1E 09 28", AdapterProtocol.hex(queue.poll()));
        assertEquals("BB 41 A1 0F 4A F0 10 04 31 04 30 04 4F 04 B6", AdapterProtocol.hex(queue.poll()));
        for (int i = 5; i < 80; i++) assertEquals(i, queue.poll()[5] & 0xff);
        assertNull(queue.poll());
    }

    @Test
    public void offSurvivesOverflowAndDiscardsEveryFieldOfTheOldRoute() {
        PendingFrameQueue queue = new PendingFrameQueue(80);
        queue.offer(AdapterProtocol.navOn(true));
        queue.offer(AdapterProtocol.etaTime(18, 30));
        queue.offer(AdapterProtocol.navText("Абая"));
        queue.offer(AdapterProtocol.etaDistance(250f, false));
        queue.offer(AdapterProtocol.directionToFinish(6, 120f, false));
        queue.offer(AdapterProtocol.navOn(false));
        assertEquals(1, queue.size());
        for (int i = 0; i < 80; i++) queue.offer(frame(0x30, i));

        assertEquals("BB 41 A1 07 48 00 EC", AdapterProtocol.hex(queue.poll()));
        for (int i = 1; i < 80; i++) assertEquals(i, queue.poll()[5] & 0xff);
        assertNull(queue.poll());
    }

    @Test
    public void offlineSpeedLimitChangesAreNeverReplayed() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        assertFalse(queue.offer(AdapterProtocol.speedLimit(20)));
        assertFalse(queue.offer(AdapterProtocol.speedLimit(40)));
        assertFalse(queue.offer(AdapterProtocol.speedLimit(0)));

        assertEquals(0, queue.size());
        assertNull(queue.poll());
    }

    @Test
    public void routeEndingWhileOfflineCannotReplayAnOldSpeedLimit() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(frame(0x30, 9));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 1));
        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 4));
        assertFalse(queue.offer(AdapterProtocol.speedLimit(60)));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 0));

        assertEquals(2, queue.size());
        byte[] off = queue.poll();
        assertEquals(AdapterProtocol.CMD_NAV_ON, command(off));
        assertEquals(0, off[5] & 0xff);
        assertEquals(0x30, command(queue.poll()));
        assertNull(queue.poll());
    }

    @Test
    public void speedLimitCannotReenterQueueAfterRouteInvalidation() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        assertFalse(queue.offer(AdapterProtocol.speedLimit(60)));
        queue.offer(frame(AdapterProtocol.CMD_MANEUVER, 4));
        queue.invalidateNavigation();
        assertFalse(queue.offer(AdapterProtocol.speedLimit(80)));

        assertEquals(0, queue.size());
        assertNull(queue.poll());
    }

    @Test
    public void acknowledgementOwnedActionsAreNeverReplayed() {
        PendingFrameQueue queue = new PendingFrameQueue(80);

        queue.offer(frame(AdapterProtocol.CMD_FIRMWARE, 1));
        queue.offer(frame(AdapterProtocol.CMD_RAW_CAN_TX, 2));
        queue.offer(frame(AdapterProtocol.CMD_NAV_ON, 1));

        assertEquals(1, queue.size());
        assertEquals(AdapterProtocol.CMD_NAV_ON, command(queue.poll()));
    }

    private static byte[] frame(int command, int value) {
        return new byte[]{(byte) 0xBB, 0x41, (byte) 0xA1, 7,
                (byte) command, (byte) value, 0};
    }

    private static int command(byte[] frame) {
        return frame[4] & 0xff;
    }
}
