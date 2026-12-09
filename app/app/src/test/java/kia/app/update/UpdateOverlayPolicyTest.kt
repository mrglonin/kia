package kia.app.update

import kia.app.navigation.domain.NavigationMotionPolicy.State
import org.junit.Assert.*
import org.junit.Test

class UpdateOverlayPolicyTest {
    private val ok=UpdateOverlayPolicy.Conditions(true,true,true,true,true,false,false,false,false,true,State.STATIONARY)
    @Test fun optInAndDeviceConsent() {
        assertTrue(UpdateOverlayPolicy.allows(ok))
        for (c in listOf(ok.copy(enabled=false),ok.copy(overlayGranted=false),ok.copy(notificationGranted=false),
                         ok.copy(interactive=false),ok.copy(unlocked=false),ok.copy(kiaVisible=true),
                         ok.copy(systemHandoff=true),ok.copy(navigating=true),ok.copy(warning=true)))
            assertFalse(UpdateOverlayPolicy.allows(c))
    }
    @Test fun motionAndDisconnectedTablet() {
        assertFalse(UpdateOverlayPolicy.allows(ok.copy(motion=State.MOVING)))
        assertFalse(UpdateOverlayPolicy.allows(ok.copy(motion=State.UNKNOWN)))
        assertFalse(UpdateOverlayPolicy.allows(ok.copy(adapterConnected=false,motion=State.MOVING)))
        assertTrue(UpdateOverlayPolicy.allows(ok.copy(adapterConnected=false,motion=State.UNKNOWN)))
    }
    @Test fun expiryAndTitlesDoNotExposePrivateInput() {
        assertTrue(UpdateOverlayPolicy.active(4099,100))
        assertFalse(UpdateOverlayPolicy.active(4100,100))
        assertFalse(UpdateOverlayPolicy.active(34,100))
        assertEquals("Открыто окно Kia",UpdateOverlayPolicy.title("Мой пароль, адрес или имя APK"))
        assertEquals("Настройка mVite",UpdateOverlayPolicy.title("Навигация mVite"))
    }
}
