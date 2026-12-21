package kia.app.media.capture

import kia.app.diagnostics.MediaSupportTrace.Nwd
import kia.app.media.capture.RedPowerProtocol.Endpoint
import kia.app.media.domain.RadioStationStore.Tuning
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RedPowerProtocolTest {
    @Test fun playerVersionCanChangeIndependentlyOfTheFirmware() {
        for (version in listOf(1210L, 1219L, 1220L)) {
            assertTrue("player version $version", Endpoint.MUSIC.acceptsVersion(version))
        }
    }

    @Test fun tunerAndBluetoothStillRequireTheirExactFirmwareVersions() {
        for (version in listOf(110L, 111L, 112L, 138L, 139L, 140L, 1219L)) {
            assertEquals("tuner version $version", version == 111L, Endpoint.TUNER.acceptsVersion(version))
            assertEquals("Bluetooth version $version", version == 139L, Endpoint.BT.acceptsVersion(version))
        }
    }

    @Test fun playerRequiresExactPackageServiceAndBinderDescriptor() {
        val pkg = "com.nwd.android.music.ui"
        val service = "$pkg.MediaPlaybackService"
        val descriptor = "com.nwd.music.aidl.MusicFeature"
        val music = Endpoint.MUSIC
        assertTrue(music.matchesService(pkg, service, descriptor))
        assertFalse(music.matchesService("$pkg.other", service, descriptor))
        assertFalse(music.matchesService(pkg, "${service}2", descriptor))
        assertFalse(music.matchesService(pkg, service, "${descriptor}2"))
        assertFalse(music.matchesService(pkg, service, null))
    }

    @Test fun mapsBothSignedAndUnsignedMcuSources() {
        assertEquals(Nwd.RADIO, RedPowerProtocol.source(4))
        for (id in listOf(-128, 128)) assertEquals(Nwd.MUSIC, RedPowerProtocol.source(id))
        for (id in listOf(0, -18, 238)) assertEquals(Nwd.ANDROID, RedPowerProtocol.source(id))
        for (id in listOf(21, -22, 234)) assertEquals(Nwd.BLUETOOTH, RedPowerProtocol.source(id))
        assertEquals(Nwd.UNKNOWN, RedPowerProtocol.source(null))
        assertEquals(Nwd.OTHER, RedPowerProtocol.source(99))
    }

    @Test fun cleansPaddedMetadataAndRejectsMissingOrCorruptText() {
        assertEquals("Трек № 1", RedPowerProtocol.text("  Трек № 1\u0000 "))
        assertEquals("A".repeat(160), RedPowerProtocol.text("A".repeat(161)))
        for (value in listOf(null, "  ", "<UNKNOWN>", "Unknown", "NULL", "nwd_id3", "???", "A\u0000B", "AB\uFFFD")) {
            assertEquals("", RedPowerProtocol.text(value))
        }
    }

    @Test fun decodesFmHundredthsAndAmKilohertzAcrossPresetBanks() {
        for (band in 0..2) {
            assertEquals(Tuning("FM", "65.0", null), RedPowerProtocol.tuning(band, 6500, null, null))
            assertEquals(Tuning("FM", "108.0", null), RedPowerProtocol.tuning(band, 10800, null, null))
        }
        for (band in 3..5) {
            assertEquals(Tuning("AM", "100", null), RedPowerProtocol.tuning(band, 100, null, null))
            assertEquals(Tuning("AM", "9999", null), RedPowerProtocol.tuning(band, 9999, null, null))
        }
        for ((band, raw) in listOf(-1 to 9000, 6 to 810, 0 to 6499, 2 to 10801, 3 to 99, 5 to 10000)) {
            assertNull(RedPowerProtocol.tuning(band, raw, "Radio", null))
        }
    }

    @Test fun prefersCustomStationThenRdsAndLeavesRoomForDirectoryLookup() {
        assertEquals(Tuning("FM", "101.4", "Моя станция"),
            RedPowerProtocol.tuning(1, 10140, "Radio", " Моя станция "))
        for (custom in listOf(null, "FM2", "101,4 МГц", "FM 101.4 MHz", "no rds", "???", "---")) {
            assertEquals(Tuning("FM", "101.4", "Радио 7"),
                RedPowerProtocol.tuning(1, 10140, " Радио 7 ", custom))
        }
        assertEquals(Tuning("AM", "810", null), RedPowerProtocol.tuning(3, 810, "810 kHz", "AM1"))
        assertEquals(Tuning("FM", "101.4", null), RedPowerProtocol.tuning(0, 10140, "RDS", "101.4"))
    }

    @Test fun validPhoneStatusOverridesConflictingBluetoothKeyEvenAtHangup() {
        for ((phone, expected) in listOf(0, 2, 1, 3).withIndex()) {
            assertEquals(expected, RedPowerProtocol.callStatus(phone, null))
            for (key in 0..5) assertEquals(expected, RedPowerProtocol.callStatus(phone, key))
        }
    }

    @Test fun missingOrInvalidPhoneStatusFallsBackToBluetoothKey() {
        for (phone in listOf(null, -1, 4)) {
            for ((key, expected) in listOf(0, 0, 0, 2, 1, 3).withIndex()) {
                assertEquals(expected, RedPowerProtocol.callStatus(phone, key))
            }
            for (key in listOf(null, -1, 6)) assertNull(RedPowerProtocol.callStatus(phone, key))
        }
    }

    @Test fun callerNameKeepsContactNamesButNeverUsesJustTheNumber() {
        for (value in listOf(null, "", "unknown", "<unknown>", "???", "12025550123", "+1 (202) 555-0123")) {
            assertEquals("", RedPowerProtocol.callerName(value))
        }
        assertEquals("Тестовый контакт", RedPowerProtocol.callerName(" Тестовый контакт "))
    }
}
