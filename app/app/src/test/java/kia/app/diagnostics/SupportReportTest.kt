package kia.app.diagnostics

import kia.app.protocol.adapter.AdapterSessionInfo
import kia.app.protocol.adapter.AdapterTxOutcome
import org.junit.Assert.*
import org.junit.Test

class SupportReportTest {
    private val id = "12345678-1234-43ab-b678-123456789abc"
    private val data = AdapterSessionInfo(true, "01ABCDEF23456789ABCDEF01", "BASE 2CAN35 03.FA")
    private fun draft(topic: String = "general", hw: AdapterSessionInfo = data, number: String = id) =
        SupportReport.assemble(topic, number, hw, "1.2.3 (397)", 35, true, false)

    @Test fun mediaDiagnosticsKeepOnlyKnownFieldsAndNeverReparseUntrustedLines() {
        SupportEvents.appLog("Media RX: Мультимедиа: USB | ИМЯ | PRIVATE-SONG | +77777777777\nUSB rx bad checksum: LEAK")
        SupportEvents.mediaJournal("SCHEDULE source=USB_MUSIC delay=300ms")
        SupportEvents.mediaJournal("SOURCE_RX raw=0x1A kind=FM_RADIO frequency=99.7 PRIVATE-STATION")
        SupportEvents.mediaJournal("SCHEDULE source=PRIVATE delay=300ms")
        SupportEvents.tx("media text 0x22 first: PRIVATE-SONG", 0x22, AdapterTxOutcome.QUEUED)
        SupportEvents.usbStatus(false, "USB: запись остановлена PRIVATE-EXCEPTION")
        SupportEvents.appLog("Navigation route changed: PRIVATE-STREET")
        val report = draft("media")
        val events = report.getJSONArray("events").toString()
        for (kept in listOf("media capture source=USB", "media schedule source=USB_MUSIC delay=300ms",
                            "media adapter source=FM_RADIO", "media tx cmd=0x22 outcome=QUEUED", "usb write stopped"))
            assertTrue(kept, events.contains(kept))
        for (privateValue in listOf("LEAK", "PRIVATE", "ИМЯ", "7777777", "99.7", "nav route", "bad checksum"))
            assertFalse(privateValue, events.contains(privateValue))
        assertEquals(data.uid, report.getString("adapter_uid"))
        assertEquals(data.firmware, report.getString("firmware"))
        assertEquals(id, report.getString("id"))
        assertEquals(11, report.length())
    }

    @Test fun cc4CommandsAndNavStateKeepOutcomesWithoutCopyingPayload() {
        SupportEvents.tx("Текст 0x22 track: PRIVATE", 0x22, AdapterTxOutcome.WRITTEN)
        SupportEvents.tx("Источник 0x7A PRIVATE", 0x7a, AdapterTxOutcome.BLOCKED)
        SupportEvents.tx("nav active off", 0x48, AdapterTxOutcome.WRITTEN)
        SupportEvents.tx("nav active on", 0x48, AdapterTxOutcome.BLOCKED)
        val events = draft().getJSONArray("events").toString()
        assertTrue(events.contains("media tx cmd=0x22 outcome=WRITTEN"))
        assertTrue(events.contains("media tx cmd=0x7A outcome=BLOCKED"))
        assertTrue(events.contains("nav tx cmd=0x48 outcome=WRITTEN active=off"))
        assertTrue(events.contains("nav tx cmd=0x48 outcome=BLOCKED active=on"))
        assertFalse(events.contains("PRIVATE"))
    }

    @Test fun snapshotSurvivesFullHistoryWithinServerV1Contract() {
        repeat(160) { SupportEvents.tx("media source", 0x7a, AdapterTxOutcome.WRITTEN) }
        val report = SupportReport.assemble("media", id, data, "23.46 (400)", 33, false, false,
            listOf("android model=CC4 Pro", "media title=present", "invalid\nfield"))
        val events = report.getJSONArray("events")
        assertEquals(1, report.getInt("schema"))
        assertEquals(11, report.length())
        assertEquals(150, events.length())
        assertEquals("android model=CC4 Pro", events.getString(148))
        assertEquals("media title=present", events.getString(149))
        assertFalse(events.toString().contains("invalid"))
    }

    @Test fun boundsAndUnknownHardwareUseWireContract() {
        repeat(160) { SupportEvents.tx("media source", 0x7a, AdapterTxOutcome.WRITTEN) }
        val offline = draft("media", data.copy(usbConnected = false))
        assertTrue(offline.isNull("adapter_uid"))
        assertTrue(offline.isNull("firmware"))
        assertFalse(offline.getBoolean("usb_connected"))
        val events = offline.getJSONArray("events")
        assertEquals(150, events.length())
        for (i in 0 until events.length()) assertTrue(events.getString(i).length <= 150)
        assertTrue(offline.toString().toByteArray(Charsets.UTF_8).size <= 48 * 1024)
        val malformed = draft(hw = AdapterSessionInfo(true, "android-id", "CAN private"))
        assertTrue(malformed.isNull("adapter_uid"))
        assertTrue(malformed.isNull("firmware"))
        assertThrows(IllegalArgumentException::class.java) { draft("unknown") }
        assertThrows(IllegalArgumentException::class.java) { draft(number = id.uppercase()) }
        assertThrows(IllegalArgumentException::class.java) { draft(number = id.replace("43ab", "13ab")) }
    }
}
