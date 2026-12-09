package kia.app.entry

import kia.app.core.settings.AppSettings
import org.junit.Assert.assertEquals
import org.junit.Test

class MediaButtonOptionsTest {
    @Test fun sourceDelayCyclesAllSevenValuesAndWraps() {
        val values = listOf(0, 300, 600, 1000, 1500, 2000, 3000)
        assertEquals(values.drop(1) + 0, values.map(MediaButtonOptions::nextSource))
        assertEquals(values, MediaButtonOptions.sourceChoices(600))
    }
    @Test fun restoredCustomValueStaysVisibleAndCanBeChanged() {
        assertEquals("1125 мс", MediaButtonOptions.time(1125))
        assertEquals(listOf(0,300,600,1000,1125,1500,2000,3000), MediaButtonOptions.sourceChoices(1125))
        assertEquals(1500, MediaButtonOptions.nextSource(1125))
        assertEquals(5000, MediaButtonOptions.nextArtist(4200))
    }
    @Test fun formatAndArtistCycleIndependently() {
        assertEquals(listOf(2500, 5000, 8000, 0), listOf(0,2500,5000,8000).map(MediaButtonOptions::nextArtist))
        val first = AppSettings.MEDIA_TEXT_ARTIST_THEN_TRACK
        assertEquals(AppSettings.MEDIA_TEXT_TRACK_ONLY, MediaButtonOptions.nextFormat(first))
        assertEquals(first, MediaButtonOptions.nextFormat(MediaButtonOptions.nextFormat(first)))
        assertEquals("сразу трек", MediaButtonOptions.time(0, artist=true))
        assertEquals("без паузы", MediaButtonOptions.time(0))
        assertEquals("2,5 с", MediaButtonOptions.time(2500))
        assertEquals("3 с", MediaButtonOptions.time(3000))
    }
}
