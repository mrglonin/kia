package kia.app.navigation.domain

import kia.app.navigation.capture.YnkLight
import kia.app.navigation.capture.YnkRoadEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YnkTextGuideTest {
    private val all = YnkTextOptions(lights = true, lightMeters = 100, events = true, jams = true, intervalSeconds = 30)
    private val lights = all.copy(events = false, jams = false)

    private fun light(meters: Int, color: String = "", seconds: Int? = null) =
        YnkTextGuide().apply { updateLight(YnkLight(meters, color, seconds), 0L) }

    @Test fun cameraUsesTheSameStepWithoutChangingTheDecodedReading() {
        assertEquals("420 м", YnkTextGuide.cameraDistance(424.9, "424,9 м"))
        assertEquals("430 м", YnkTextGuide.cameraDistance(425.0, "425 m"))
        assertEquals("40 м", YnkTextGuide.cameraDistance(43.0, "0.043 km"))
        assertEquals("10 м", YnkTextGuide.cameraDistance(0.1, "0,1 м"))
        assertEquals("0 м", YnkTextGuide.cameraDistance(0.0, "0 м"))
        assertEquals("1,2 км", YnkTextGuide.cameraDistance(1200.0, "1,2 км"))
    }

    @Test fun distancesRoundToTensAndPositiveValuesNeverBecomeZero() {
        for ((meters, expected) in listOf(0 to 0, 1 to 10, 4 to 10, 14 to 10, 15 to 20,
            43 to 40, 99 to 100, 105 to 110, 423 to 420, 425 to 430, 999 to 1000)) {
            assertEquals("$meters м", expected, YnkTextGuide.roundMeters(meters))
        }
    }

    @Test fun thresholdsAndClosestEventUseUnroundedDistances() {
        assertNull(light(101).text(lights, 0L))
        assertEquals("Светофор", light(14).text(lights, 0L))
        assertEquals("Светофор 20 м", light(15).text(lights, 0L))
        assertEquals("Светофор 140 м", light(143).text(lights.copy(lightMeters = 150), 0L))
        val guide = YnkTextGuide()
        guide.updateEvents(listOf(YnkRoadEvent("Школа", 424), YnkRoadEvent("Камера", 423)), 0L)
        assertEquals("Камера 420 м", guide.text(all, 0L))
        guide.updateEvents(listOf(YnkRoadEvent("Камера", 0), YnkRoadEvent("ДТП", 1001)), 1L)
        assertNull(guide.text(all, 1L))
    }

    @Test fun lightAppearsWithinTheChosenDistanceAndLeavesAfterPassing() {
        val guide = light(130)
        assertNull(guide.text(lights, 0L))
        guide.updateLight(YnkLight(96, "", null), 1000L)
        assertEquals("Светофор 100 м", guide.text(lights, 1000L))
        guide.updateLight(YnkLight(8, "", null), 9000L)
        assertEquals("Светофор", guide.text(lights, 9000L))
        guide.updateLight(YnkLight(400, "", null), 10_000L)
        assertNull(guide.text(lights, 10_000L))
        assertNull(light(50).text(lights.copy(lights = false), 0L))
    }

    @Test fun distanceJitterAtTheBorderDoesNotBlink() {
        val guide = light(100)
        assertEquals("Светофор 100 м", guide.text(lights, 0L))
        guide.updateLight(YnkLight(112, "", null), 1000L)
        assertEquals("Светофор 110 м", guide.text(lights, 1000L))
        guide.updateLight(YnkLight(121, "", null), 2000L)
        assertNull(guide.text(lights, 2000L))
        guide.updateLight(YnkLight(112, "", null), 3000L)
        assertNull(guide.text(lights, 3000L))
    }

    @Test fun secondsCountDownAndAnOldColourIsNotShown() {
        val guide = light(60, "красный", 12)
        assertEquals("Светофор 60 м красный 12 с", guide.text(lights, 0L))
        assertEquals("Светофор 60 м красный 5 с", guide.text(lights, 7000L))
        assertEquals("Светофор 60 м", guide.text(lights, 12_000L))
        assertEquals("Светофор 60 м зелёный", light(60, "зелёный").text(lights, 20_000L))
        assertEquals("Светофор 60 м", light(60, "зелёный").text(lights, 20_001L))
        assertNull(light(60, "зелёный").text(lights, 40_001L))
    }

    @Test fun longestTextFitsTheCluster() {
        assertTrue(light(300, "красный", 120).text(lights.copy(lightMeters = 300), 0L)!!.length <= 28)
    }

    @Test fun eventsAndJamsTakeTurnsAndThenTheStreetReturns() {
        val guide = YnkTextGuide().apply {
            updateEvents(listOf(YnkRoadEvent("Школа", 1200), YnkRoadEvent("Камера", 320)), 0L)
            updateJam(8, 0L)
        }
        assertEquals("Камера 320 м", guide.text(all, 0L))
        assertEquals("Пробки 8 баллов", guide.text(all, 5000L))
        assertNull(guide.text(all, 10_000L))
        assertNull(guide.text(all, 29_999L))
        assertEquals("Камера 320 м", guide.text(all, 30_000L))
    }

    @Test fun aLightIsMoreImportantThanEvents() {
        val guide = light(60).apply { updateEvents(listOf(YnkRoadEvent("ДТП", 300)), 0L) }
        assertEquals("Светофор 60 м", guide.text(all, 0L))
        guide.updateLight(null, 1000L)
        assertEquals("ДТП 300 м", guide.text(all, 1000L))
    }

    @Test fun staleOrUnknownDataIsSilentAndANewRouteForgetsTheOldOne() {
        val guide = light(60).apply { updateEvents(listOf(YnkRoadEvent("ДТП", 300)), 0L); updateJam(null, 0L) }
        guide.clearRoute()
        assertNull(guide.text(all, 0L))
        guide.updateJam(1, 0L)
        assertEquals("Пробки 1 балл", guide.text(all, 1_800_000L))
        assertNull(guide.text(all, 1_800_001L))
        guide.updateJam(3, 2_000_000L)
        assertEquals("Пробки 3 балла", guide.text(all, 2_000_000L))
    }
}
