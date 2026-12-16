package kia.app.diagnostics

import kia.app.core.settings.AppSettings
import kia.app.diagnostics.MediaSupportTrace.Decision
import kia.app.protocol.adapter.AdapterSessionInfo
import kia.app.protocol.adapter.AdapterTxOutcome
import org.junit.Assert.*
import org.junit.Test

class MediaSupportTraceTest {
    @Test fun mediaHistoryReservesTheFirstChangesAndTheLatestWritesWithoutOverlap() {
        val history = MediaEventWindow()
        history.add("radio")
        history.add("player")
        assertEquals(listOf("start radio", "start player"), history.snapshot(150))
        repeat(500) { history.add("write $it") }
        val events = history.snapshot(110) // 40 manual facts leave 110 event slots.
        assertEquals(110, events.size)
        assertEquals("start radio", events.first())
        assertEquals("start player", events[1])
        assertEquals("write 499", events.last())
        assertEquals(110, events.distinct().size)
        assertEquals(150, history.snapshot(150).size)
    }

    @Test fun repeatedPollsAndUsbProbesCannotDisplaceMediaDecisions() {
        MediaSupportTrace.profile(AppSettings.MEDIA_PROFILE_UART_REAL)
        MediaSupportTrace.decision(Decision.USB_WAIT)
        MediaSupportTrace.decision(Decision.UART_RADIO)
        MediaSupportTrace.decision(Decision.USB_CHANGED)
        MediaSupportTrace.decision(Decision.UART_RELEASE)
        MediaSupportTrace.decision(Decision.ANDROID_PLAYING)
        MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, 2, "com.maxmpz.audioplayer", true, true)
        SupportEvents.tx("media text PRIVATE", 0x23, AdapterTxOutcome.BLOCKED)
        val before = SupportEvents.snapshot("media")
        repeat(250) {
            SupportEvents.usbQuietProbe(AdapterTxOutcome.WRITTEN)
            MediaSupportTrace.decision(Decision.ANDROID_PLAYING)
            MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, 2, "com.maxmpz.audioplayer", true, true)
        }
        assertEquals(before, SupportEvents.snapshot("media"))
        val facts = MediaSupportTrace.snapshot(extended = true)
        val report = SupportReport.assemble("media", "12345678-1234-43ab-b678-123456789abc",
            AdapterSessionInfo(false), "23.74 (428)", 35, true, false, facts)
        val events = report.getJSONArray("events")
        val text = events.toString()
        for (field in listOf("profile=uart", "decision=USB_CHANGED", "decision=UART_RELEASE",
                             "player=poweramp playing=true", "tx cmd=0x23 outcome=BLOCKED"))
            assertTrue(field, text.contains(field))
        for (value in listOf("PRIVATE", "com.maxmpz", "usb quiet")) assertFalse(text.contains(value))
        assertTrue(events.length() <= 150)
        for (i in 0 until events.length()) assertTrue(events.getString(i).length <= 150)
        assertTrue(report.toString().toByteArray().size <= SupportReport.MAX_BYTES)
        for (topic in listOf("general", "nav", "usb"))
            assertFalse(SupportEvents.snapshot(topic).any { "media decision=" in it || "media player=" in it })
        assertFalse(MediaSupportTrace.snapshot().any { "media decision=" in it || "media player=" in it })
    }

    @Test fun playerCodesAndTitleComparisonCannotLeakUserText() {
        for ((pkg, code) in listOf("ru.yandex.radio" to "yandex_radio", "ru.yandex.music" to "yandex_music",
            "com.nw.radio" to "redpower_radio", "com.redpower.radio" to "redpower_radio", "private.player" to "other")) {
            MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, 1, pkg, true, false)
            MediaSupportTrace.titles(pkg, true, "PRIVATE", "differs", "same")
            val facts = MediaSupportTrace.snapshot(extended = true)
            assertTrue(facts.any { it.endsWith("media player=$code playing=false") })
            assertTrue(facts.any { "queue_item=unknown queue=differs notification=same" in it })
            assertFalse(facts.any { pkg in it || "PRIVATE" in it })
        }
    }

    @Test fun readOutcomesDistinguishDeniedFromNoSessionsAndKeepUnknownPlayersPrivate() {
        MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.DENIED)
        assertTrue(MediaSupportTrace.snapshot().any { it.endsWith("media sessions DENIED") })
        MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, yandexSeen = false)
        assertTrue(MediaSupportTrace.snapshot().any { it.contains("count=0 yandex=false y_title=UNKNOWN pick=none") })
        MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, 10001, "private.player", true, true)
        val summary = MediaSupportTrace.snapshot()
        assertTrue(summary.any { it.contains("count=999 yandex=unknown y_title=UNKNOWN pick=other title=true") })
        assertFalse(summary.any { it.contains("private.player") })
        MediaSupportTrace.sessions(MediaSupportTrace.SessionRead.READ, 1, "ru.yandex.music", true, true, true,
            MediaSupportTrace.YandexTitle.PRESENT)
        assertTrue(MediaSupportTrace.snapshot().any { it.contains("y_title=PRESENT pick=yandex_music") })
    }

    @Test fun identicalPollsDoNotRepeatTransitionsAndSnapshotRetainsLastObservation() {
        MediaSupportTrace.widget(MediaSupportTrace.WidgetRead.FAILED)
        MediaSupportTrace.widget(MediaSupportTrace.WidgetRead.ROW, true, true)
        val once = SupportEvents.snapshot("media")
        repeat(200) { MediaSupportTrace.widget(MediaSupportTrace.WidgetRead.ROW, true, true) }
        assertEquals(once, SupportEvents.snapshot("media"))
        MediaSupportTrace.selected(MediaSupportTrace.Selection.TRACK, "com.teyes.music.widget", true)
        MediaSupportTrace.usbReady(false)
        val summary = MediaSupportTrace.snapshot()
        assertTrue(summary.any { it.endsWith("media widget ROW yandex=true title=true") })
        assertTrue(summary.any { it.endsWith("media selected TRACK source=teyes_widget title=true") })
        assertTrue(summary.any { it.endsWith("media teyes usb_gate=waiting") })
        assertTrue(summary.all { it.length <= 150 && it.all { c -> c in ' '..'~' } })
    }
}
