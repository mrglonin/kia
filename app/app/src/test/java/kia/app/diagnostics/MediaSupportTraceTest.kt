package kia.app.diagnostics

import org.junit.Assert.*
import org.junit.Test

class MediaSupportTraceTest {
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
