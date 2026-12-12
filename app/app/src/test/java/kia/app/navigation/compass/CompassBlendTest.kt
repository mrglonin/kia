package kia.app.navigation.compass

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CompassBlendTest {
    @Test fun rarerSamplesTurnTheArrowAtTheSameSpeed() {
        var fast = 0.0
        repeat(12) { fast += (90 - fast) * CompassLocationPolicy.blendWeight(0.18f, 20L) }
        var slow = 0.0
        repeat(4) { slow += (90 - slow) * CompassLocationPolicy.blendWeight(0.18f, 60L) }
        assertEquals(fast, slow, 0.01)
    }

    @Test fun strangePausesStayInRange() {
        for (ms in listOf(-5L, 0L, 20L)) assertEquals(0.32f, CompassLocationPolicy.blendWeight(0.32f, ms), 0.0001f)
        assertTrue(CompassLocationPolicy.blendWeight(0.32f, Long.MAX_VALUE) in 0.99f..1f)
    }
}
