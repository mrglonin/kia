package kia.app.protocol.adapter;

import static org.junit.Assert.*;
import org.junit.Test;

public final class MviteSubscriptionProbeTest {
    @Test
    public void deniesQueuedNavigationAfterRevocationOrReconnection() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertTrue(probe.begin(1, true, 100));
        assertNull(probe.grant(1));
        probe.observe(reply(1), 1, 150);
        MviteSubscriptionGrant first = probe.grant(1);
        assertNotNull(first);
        assertNull(probe.grant(0));
        assertNull(probe.grant(2));
        assertEquals(AdapterTxOutcome.WRITTEN, probe.withGrant(first, () -> AdapterTxOutcome.WRITTEN));
        probe.observe(reply(0), 1, 8000);
        assertEquals(Boolean.FALSE, probe.status(1));
        assertNull(probe.grant(1));
        probe.observe(reply(1), 1, 8100);
        assertNull(probe.grant(1));
        assertTrue(probe.begin(2, true, 8200));
        probe.observe(reply(1), 2, 8300);
        MviteSubscriptionGrant second = probe.grant(2);
        assertNotNull(second);
        assertNotSame(first, second);
        assertEquals(AdapterTxOutcome.BLOCKED, probe.withGrant(first, () -> {
            throw new AssertionError("Old route attempted a USB write");
        }));
        probe.observe(reply(2), 2, 8400);
        assertNull(probe.status(2));
        assertNull(probe.grant(2));
    }

    @Test
    public void aTabletOnlyTokenCannotSendAfterTheAdapterConfirmsItsLicense() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        MviteSubscriptionGrant tablet = new MviteSubscriptionGrant(0);
        assertTrue(probe.begin(6, true, 100));
        probe.observe(reply(1), 6, 150);
        MviteSubscriptionGrant granted = probe.grant(6);
        assertNotNull(granted);
        assertEquals(AdapterTxOutcome.BLOCKED, probe.withGrant(tablet, () -> {
            throw new AssertionError("Tablet route attempted a USB write");
        }));
        assertEquals(AdapterTxOutcome.WRITTEN, probe.withGrant(granted, () -> AdapterTxOutcome.WRITTEN));
    }

    @Test
    public void reselectingOnTheSamePortDoesNotRestoreThePreviousGrant() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertTrue(probe.begin(7, true, 1000));
        probe.observe(reply(1), 7, 1100);
        MviteSubscriptionGrant previous = probe.grant(7);
        assertNotNull(previous);
        assertFalse(probe.begin(7, false, 2000));
        assertNull(probe.grant(7));
        assertTrue(probe.begin(7, true, 8000));
        probe.observe(reply(1), 7, 8100);
        assertNotNull(probe.grant(7));
        assertNotSame(previous, probe.grant(7));
        assertEquals(AdapterTxOutcome.BLOCKED, probe.withGrant(previous, () -> {
            throw new AssertionError("Old selection attempted a USB write");
        }));
    }

    @Test
    public void viewingHardwareStatusNeverGrantsNavigation() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertTrue(probe.inspect(3, 100));
        assertFalse(probe.begin(3, false, 200)); // idle navigation scheduler
        probe.observe(reply(1), 3, 300);
        assertEquals(Boolean.TRUE, probe.status(3));
        assertNull(probe.grant(3));
        probe.observe(reply(0), 3, 7000);
        assertEquals(Boolean.FALSE, probe.status(3));
        assertTrue(probe.begin(3, true, 8000));
        assertNull(probe.status(3));
        probe.observe(reply(1), 3, 8050);
        assertNotNull(probe.grant(3));
        assertTrue(probe.inspect(4, 8150)); // another adapter
        assertNull(probe.status(4));
        assertNull(probe.grant(4));
    }

    @Test
    public void retriesUnansweredReadsWithoutRapidlyPollingOrReusingTheOldReply() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertTrue(probe.inspect(3, 100));
        assertFalse(probe.readTimedOut(3, 5000));
        assertTrue(probe.readTimedOut(3, 5100));
        assertFalse(probe.inspect(3, 5200));
        assertTrue(probe.inspect(3, 30100));
        assertFalse(probe.readTimedOut(3, 30110));
        probe.observe(reply(1), 3, 5101); // delayed callback with original RX timestamp
        assertNull(probe.status(3));
        probe.observe(reply(1), 3, 30150);
        assertEquals(Boolean.TRUE, probe.status(3));
        assertNull(probe.grant(3));
    }

    private static byte[] reply(int value) {
        byte[] frame = AdapterProtocol.frame(AdapterProtocol.CMD_MVITE_SUBSCRIPTION, value);
        frame[1] = (byte) 0xA1;
        frame[2] = 0x41;
        return AdapterProtocol.checksum(frame);
    }

    @Test
    public void acceptsOnlyExplicitStatusFromTheQueriedAdapter() {
        for (int value : new int[]{0, 1}) {
            MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
            probe.observe(reply(value), 2, 100);
            assertNull(probe.status(2));
            assertTrue(probe.begin(2, true, 150));
            probe.observe(reply(value), 1, 200);
            assertNull(probe.status(2));
            probe.observe(reply(value), 2, 140);
            assertNull(probe.status(2));
            probe.observe(reply(value), 2, 200);
            assertEquals(Boolean.valueOf(value == 1), probe.status(2));
            assertNull(probe.status(0));
            assertNull(probe.status(3));
        }
    }

    @Test
    public void ignoresEchoMalformedUnsupportedAndLateFrames() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertTrue(probe.begin(1, true, 0));
        byte[] query = AdapterProtocol.frame(AdapterProtocol.CMD_MVITE_SUBSCRIPTION, 0);
        assertEquals("BB 41 A1 07 43 00 E7", AdapterProtocol.hex(query));
        probe.observe(query, 1, 50);
        probe.observe(reply(2), 1, 75);
        byte[] damaged = reply(1);
        damaged[damaged.length - 1]++;
        probe.observe(damaged, 1, 100);
        byte[] wrongLength = reply(1);
        wrongLength[3]--;
        probe.observe(wrongLength, 1, 130);
        probe.observe(new byte[6], 1, 150);
        assertNull(probe.status(1));
        probe.observe(reply(1), 1, 6000);
        assertNull(probe.status(1));
        assertFalse(probe.begin(1, true, 7000));
    }

    @Test
    public void stopsOnDeselectAndDiscardsResponsesFromPreviousRequests() {
        MviteSubscriptionProbe probe = new MviteSubscriptionProbe();
        assertFalse(probe.begin(0, true, 0));
        assertFalse(probe.begin(1, false, 0));
        assertTrue(probe.begin(1, true, 100));
        assertFalse(probe.begin(1, true, 120));
        assertFalse(probe.begin(1, false, 130));
        probe.observe(reply(1), 1, 140);
        assertNull(probe.status(1));
        assertFalse(probe.begin(1, true, 150));
        assertTrue(probe.begin(1, true, 6000));
        probe.writeFailed(1, 100);
        probe.observe(reply(0), 1, 7000);
        assertEquals(Boolean.FALSE, probe.status(1));
        assertTrue(probe.begin(2, true, 7050));
        assertFalse(probe.begin(1, false, 7100));
        probe.observe(reply(1), 1, 7100);
        assertNull(probe.status(2));
        probe.writeFailed(2, 7050);
        probe.observe(reply(1), 2, 7200);
        assertNull(probe.status(2));
    }
}
