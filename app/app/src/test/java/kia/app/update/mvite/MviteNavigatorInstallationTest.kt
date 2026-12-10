package kia.app.update.mvite

import org.junit.Assert.assertEquals
import org.junit.Test

class MviteNavigatorInstallationTest {
    @Test fun managementRequiresTheCurrentMviteSigner() {
        assertEquals(
            MviteNavigatorInstallation.VERIFIED,
            MviteNavigatorInstallation.fromSigner(MviteNavigatorCatalog.TRUSTED_SIGNER),
        )
        assertEquals(MviteNavigatorInstallation.OTHER, MviteNavigatorInstallation.fromSigner("aa".repeat(32)))
        assertEquals(MviteNavigatorInstallation.UNKNOWN, MviteNavigatorInstallation.fromSigner(null))
    }
}
