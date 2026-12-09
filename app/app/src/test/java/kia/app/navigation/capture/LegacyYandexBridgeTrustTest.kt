package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class LegacyYandexBridgeTrustTest {
    private val hash = "4933982fff578e64fe7b2d31a67dd0346afa167a27004fcc70e9c0f7646c72b8"
    @Test fun knownInstalledReleaseAndExpectedPermission() {
        assertTrue(LegacyYandexBridgeTrust.accepts(hash, LegacyYandexBridgeTrust.PACKAGE, 2, 0, true, -1, 12345))
        assertTrue(LegacyYandexBridgeTrust.accepts(hash, LegacyYandexBridgeTrust.PACKAGE, 2, 0, true, 12345, 12345))
    }
    @Test fun rejectsWrongApkOwnerFlagsGrantOrReportedUid() {
        val p = LegacyYandexBridgeTrust.PACKAGE
        assertFalse(LegacyYandexBridgeTrust.accepts("unknown",p,2,0,true,-1,123))
        assertFalse(LegacyYandexBridgeTrust.accepts(hash,"other",2,0,true,-1,123))
        assertFalse(LegacyYandexBridgeTrust.accepts(hash,p,0,0,true,-1,123))
        assertFalse(LegacyYandexBridgeTrust.accepts(hash,p,2,16,true,-1,123))
        assertFalse(LegacyYandexBridgeTrust.accepts(hash,p,2,0,false,-1,123))
        assertFalse(LegacyYandexBridgeTrust.accepts(hash,p,2,0,true,124,123))
    }
}
