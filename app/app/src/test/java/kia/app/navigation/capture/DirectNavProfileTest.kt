package kia.app.navigation.capture

import kia.app.protocol.adapter.DirectRouteSession
import org.junit.Assert.*
import org.junit.Test

class DirectNavProfileTest {
    @Test fun profileBindsItsOwnDecoderAndBroadcast() {
        assertSame(YnkDecoder, DirectNavProfile.YNK.decoder)
        assertSame(MviteDecoder, DirectNavProfile.MVITE.decoder)
        assertEquals("kia.ynk.NAVI_HOOK", YnkHookReceiver.ACTION)
        assertEquals("ssa.labs.monjaro.YN_HOOK", MviteDecoder.ACTION)
        assertEquals("direct", NavigationSourcePolicy.sourceName(NavigationSourcePolicy.SOURCE_DIRECT))
    }

    @Test fun profileChangeRejectsThePreviousInputEvenWhenModeIsUnchanged() {
        val mode = NavigationSourcePolicy.MODE_DIRECT
        for (incoming in DirectNavProfile.entries) {
            val selectedYnk = incoming == DirectNavProfile.YNK
            assertTrue(incoming.accepts(true, mode, selectedYnk))
            assertFalse(incoming.accepts(true, mode, !selectedYnk))
            assertFalse(incoming.accepts(false, mode, selectedYnk))
            assertFalse(incoming.accepts(true, NavigationSourcePolicy.MODE_DGIS, selectedYnk))
            assertFalse(incoming.accepts(true, NavigationSourcePolicy.MODE_YANDEX, selectedYnk))
        }
    }

    @Test fun queuedEventsCannotMoveToAnotherProfileOnTheSameUsbConnection() {
        val previous = DirectRouteSession(7L, ynkProfile = true)
        val next = DirectRouteSession(7L, ynkProfile = false)
        assertTrue(DirectNavProfile.YNK.owns(previous))
        assertFalse(DirectNavProfile.YNK.owns(next))
        assertFalse(DirectNavProfile.MVITE.owns(previous))
        assertTrue(DirectNavProfile.MVITE.owns(next))
    }

    @Test fun commonMessagesKeepTheirValuesAcrossBothProfiles() {
        val payload = """{"event":"SpeedLimit","value":60}"""
        val expected = requireNotNull(DirectNavDecoder.read(payload)?.base)
        assertEquals(DirectNavigationMessage.Kind.SPEED_LIMIT, expected.kind)
        assertEquals(60, expected.value)
        for (profile in DirectNavProfile.entries) {
            assertEquals(expected, profile.decoder.read(payload)?.base)
        }
    }
}
