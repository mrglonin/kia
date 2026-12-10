package kia.app.diagnostics;

import org.junit.Test;
import kia.app.transport.usb.UsbReceiveState;
import kia.app.protocol.adapter.AdapterProtocol;
import static kia.app.diagnostics.UsbConnectionHealthPolicy.Action.*;
import static org.junit.Assert.*;

public final class UsbConnectionHealthPolicyTest {
    private final UsbConnectionHealthPolicy monitor = new UsbConnectionHealthPolicy();
    private UsbReceiveState port(long epoch, long connected, long rx, long start, long end, long count) {
        return new UsbReceiveState(epoch, connected, rx, start, end, count, epoch);
    }

    @Test public void healthySilentUsbStaysOpenThroughTwentyTwoFormerReconnectIntervals() {
        // Model a continuously attached port with successful writes, no incoming frame after the
        // version reply at startup, and a normally completing 500ms read even when it returns 0.
        int quietProbes = 0;
        long lastProbe = -1;
        for (long now = 1000; now <= 1000 + 22 * 19000; now += 750) {
            long readCount = (now - 1000) / 500;
            long readStart = 1000 + readCount * 500;
            UsbReceiveState s = port(1, 1000, 1000, readStart, readStart, readCount);
            UsbConnectionHealthPolicy.Action action = monitor.decide(s, now, now, false);
            if (action == PROBE_VERSION) {
                assertTrue(lastProbe < 0 || now - lastProbe >= 30000);
                byte[] query = AdapterProtocol.requestAdapterVersion();
                assertEquals(0x56, query[4] & 255);
                assertEquals(0x02, query[5] & 255);
                quietProbes++;
                lastProbe = now;
            } else assertEquals(POLL, action);
        }
        assertEquals(14, quietProbes);
    }

    @Test public void noInitialReplyProbesAfterGraceAndNeverRestartsAnIdlePort() {
        assertEquals(POLL, monitor.decide(port(1, 1000, 0, 0, 20000, 38), 20999, 20999, false));
        assertEquals(PROBE_VERSION, monitor.decide(port(1, 1000, 0, 21000, 21000, 40), 21000, 21000, false));
        assertEquals(POLL, monitor.decide(port(1, 1000, 0, 49000, 49000, 96), 49001, 49001, false));
        assertEquals(PROBE_VERSION, monitor.decide(port(1, 1000, 0, 51000, 51000, 100), 51000, 51000, false));
    }

    @Test public void aFreshResponseStopsProbingWithoutRapidlyRearmingTheProbe() {
        assertEquals(PROBE_VERSION, monitor.decide(port(1, 1000, 1200, 16200, 16200, 30), 16200, 16200, false));
        assertEquals(POLL, monitor.decide(port(1, 1000, 16225, 16500, 16500, 31), 16500, 16500, false));
        assertEquals(POLL, monitor.decide(port(1, 1000, 16225, 31600, 31600, 61), 31600, 31600, false));
        assertEquals(POLL, monitor.decide(port(1, 1000, 46000, 46500, 46500, 90), 46500, 46500, false));
        assertEquals(PROBE_VERSION, monitor.decide(port(1, 1000, 46000, 61000, 61000, 120), 61000, 61000, false));
    }

    @Test public void onlyAnActualDriverReadStuckWhileAwakeCanTriggerRecovery() {
        UsbReceiveState stuck = port(1, 1000, 1500, 2000, 2000, 2);
        assertNotEquals(REOPEN_READER, monitor.decide(stuck, 21999, 21999, false));
        assertEquals(REOPEN_READER, monitor.decide(stuck, 22000, 22000, false));
        assertNotEquals(REOPEN_READER, monitor.decide(port(1, 1000, 1500, 0, 22000, 3), 100000, 100000, false));
        assertNotEquals(REOPEN_READER, monitor.decide(port(1, 1000, 1500, 100000, 99999, 4), 100000, 100000, false));
    }

    @Test public void hoursOfDeviceSleepAreNotTimeSpentHungInTheDriver() {
        UsbReceiveState reader = port(1, 1000, 1500, 2000, 1999, 2);
        assertEquals(POLL, monitor.decide(reader, 2100, 2100, false));
        assertEquals(PROBE_VERSION, monitor.decide(reader, 3_602_150, 2150, false));
        assertEquals(POLL, monitor.decide(port(1, 1000, 1500, 2200, 2200, 3), 3_602_250, 2250, false));
    }

    @Test public void exclusiveFirmwareAndDisconnectedStatesSuppressProbesAndRecovery() {
        UsbReceiveState stalled = port(1, 1000, 0, 1100, 0, 0);
        assertEquals(FIRMWARE, monitor.decide(stalled, 90000, 90000, true));
        assertEquals(FIRMWARE, monitor.decide(null, 90000, 90000, true));
        assertEquals(CONNECT, monitor.decide(null, 90000, 90000, false));
        assertEquals(POLL, monitor.decide(port(2, 90000, 0, 90100, 0, 0), 90200, 90200, false));
    }
}
