package kia.app.update.mvite

import org.junit.Assert.*
import org.junit.Test

class NavigatorPanelTest {
    @Test fun managementRequiresTheCurrentMviteSigner() {
        assertEquals(
            MviteNavigatorInstallation.VERIFIED,
            MviteNavigatorInstallation.fromSigner(MviteNavigatorCatalog.TRUSTED_SIGNER),
        )
        assertEquals(MviteNavigatorInstallation.OTHER, MviteNavigatorInstallation.fromSigner("aa".repeat(32)))
        assertEquals(MviteNavigatorInstallation.UNKNOWN, MviteNavigatorInstallation.fromSigner(null))
    }

    @Test fun modVersionIsNotInferredFromNavigatorVersion() {
        assertEquals("Не установлен", NavigatorPanel.installationLabel(InstalledApkInfo(false,"",""),null))
        val reference = InstalledApkInfo(true, "28.5.1", MviteNavigatorCatalog.REFERENCE_SHA)
        assertTrue(NavigatorPanel.installationLabel(reference, null).contains("mVite 1.4-i"))
        val unknown = reference.copy(sourceSha256="ee".repeat(32))
        assertTrue(NavigatorPanel.installationLabel(unknown,null).contains("неизвестна"))
        assertTrue(NavigatorPanel.installationLabel(unknown,"YNavi_MVite_2.apk").contains("mVite 2"))
        assertEquals("28.5.1 · mVite 2.3-i", NavigatorPanel.installationLabel(unknown,"YNavi_28_5_MVite_2_3-i_arm64-v8a.apk"))
        assertFalse(NavigatorPanel.installationLabel(unknown.copy(sourceSha256=""),"YNavi_MVite_2.apk").contains("mVite 2"))
    }
}
