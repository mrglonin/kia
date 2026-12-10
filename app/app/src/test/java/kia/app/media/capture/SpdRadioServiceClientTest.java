package kia.app.media.capture;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SpdRadioServiceClientTest {
    @Test
    public void universalStationNameRejectsPreviousStationsPsDuringAndAfterRetune() {
        SpdRadioServiceClient.UniversalStationNames names =
                new SpdRadioServiceClient.UniversalStationNames();

        assertEquals("First", names.read("FM", 99500, false, "First", "FIRST", "First"));
        assertEquals("", names.read("FM", 99800, true, "", "FIRST", "First"));
        assertEquals("", names.read("FM", 99800, false, "", "FIRST", "First"));
        assertEquals("", names.read("FM", 99800, false, "", "FIRST", "First"));
        assertEquals("", names.read("FM", 99800, false, "", "Second", "First"));
        assertEquals("Second", names.read("FM", 99800, false, "", "Second", "First"));
        assertEquals("Second", names.read("FM", 99800, false, "", "", ""));
    }

    @Test
    public void exactTunerListEntryIsImmediateAndOutranksUnscopedPs() {
        SpdRadioServiceClient.UniversalStationNames names =
                new SpdRadioServiceClient.UniversalStationNames();

        assertEquals("First", names.read("FM", 99500, false, "First", "", ""));
        assertEquals("First", names.read("FM", 99800, false, "First", "Stale", "Stale"));
        assertEquals("First", names.read("FM", 99800, false, "", "Stale", "Stale"));
        assertEquals("AM station", names.read("AM", 1584, false, "AM station", "", ""));
    }

    @Test
    public void tuningBackCanConfirmThePreviousStationAgain() {
        SpdRadioServiceClient.UniversalStationNames names =
                new SpdRadioServiceClient.UniversalStationNames();

        assertEquals("First", names.read("FM", 99500, false, "First", "First", "First"));
        assertEquals("", names.read("FM", 99800, false, "", "First", "First"));
        assertEquals("", names.read("FM", 99500, false, "", "First", "First"));
        assertEquals("First", names.read("FM", 99500, false, "", "First", "First"));
    }

    @Test
    public void staleSpdFrequencyCannotOverrideRealUartRadioFrequency() {
        assertTrue(UniversalMediaCapture.matchesRealRadioFrequency(
                "FM", "101.2", "101.2"));
        assertFalse(UniversalMediaCapture.matchesRealRadioFrequency(
                "FM", "101.2", "102.4"));
        assertTrue(UniversalMediaCapture.matchesRealRadioFrequency(
                "AM", "1584", "1584"));
        assertFalse(UniversalMediaCapture.matchesRealRadioFrequency(
                "AM", "1584", "1602"));
    }
}
