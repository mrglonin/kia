package kia.app.sunroof

import org.junit.Assert.*
import org.junit.Test

class SunroofOptionsTest {
    @Test fun masterOffNeverEnablesMigratedFeatures() {
        for (w in listOf(false,true)) for (m in listOf(false,true))
            assertEquals(SunroofOptions(false,false), SunroofOptions.fromLegacy(false,w,m))
        for (w in listOf(false,true)) for (m in listOf(false,true))
            assertEquals(SunroofOptions(w,m), SunroofOptions.fromLegacy(true,w,m))
    }
    @Test fun parkingAloneIsSilentAndDoesNotShowMotion() {
        for (w in listOf(false,true)) for (m in listOf(false,true)) {
            val o = SunroofOptions(w,m)
            assertEquals(w || m,o.enabled)
            assertEquals(w,o.shows(SunroofAlertPolicy.Kind.PARKING_WARNING))
            assertEquals(w && m,o.plays(SunroofAlertPolicy.Kind.PARKING_WARNING))
            for (k in listOf(SunroofAlertPolicy.Kind.OPENING,SunroofAlertPolicy.Kind.CLOSING)) {
                assertEquals(m,o.shows(k)); assertEquals(m,o.plays(k))
            }
        }
    }
    @Test fun settingsNeverClaimRoofPositionWithoutCurrentLiveInput() {
        for (open in listOf(false,true)) {
            assertNull(SunroofOptions.position(false,true,true,true,open))
            assertNull(SunroofOptions.position(true,false,true,true,open))
            assertNull(SunroofOptions.position(true,true,false,true,open))
            assertNull(SunroofOptions.position(true,true,true,false,open))
            assertEquals(open, SunroofOptions.position(true,true,true,true,open))
        }
    }
}
