package kia.app.diagnostics

import kia.app.core.settings.AppSettings
import org.junit.Assert.*
import org.junit.Test

class AndroidSupportSnapshotTest {
    @Test fun collectsOnlyPackagesForSelectedProfiles() {
        assertEquals(listOf("ru.yandex.music", "ru.yandex.radio", "com.teyes.music.widget", "com.spd.media",
            "com.spd.home", "ru.yandex.yandexnavi"),
            AndroidSupportSnapshot.packages(AppSettings.MEDIA_PROFILE_TEYES, AppSettings.NAV_SOURCE_DIRECT))
        assertEquals(listOf("ru.dublgis.dgismobile", "ru.dublgis.dgismobile4preview"),
            AndroidSupportSnapshot.packages(AppSettings.MEDIA_PROFILE_OFF, AppSettings.NAV_SOURCE_2GIS))
        assertFalse(AndroidSupportSnapshot.packages(AppSettings.MEDIA_PROFILE_UNIVERSAL_ANDROID, null)
            .contains("com.teyes.music.widget"))
        for (profile in listOf(AppSettings.MEDIA_PROFILE_UNIVERSAL_ANDROID, AppSettings.MEDIA_PROFILE_UART_REAL)) {
            assertTrue("com.nw.radio" in AndroidSupportSnapshot.packages(profile, null))
        }
        assertTrue(AndroidSupportSnapshot.packages(null, null).isEmpty())
    }

    @Test fun deviceAndVersionLabelsArePrintableBoundedSingleFields() {
        assertEquals("TEYES CC4 Pro", AndroidSupportSnapshot.label("TEYES CC4 Pro", 48))
        assertEquals("23.45-beta (7)", AndroidSupportSnapshot.label("23.45-beta (7)", 42))
        for (invalid in listOf("FAKE\nnav tx cmd=0x48", "before\u202Eafter", "a".repeat(49), "", null))
            assertEquals("unknown", AndroidSupportSnapshot.label(invalid, 48))
    }
}
