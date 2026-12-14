package kia.app.core.audio

import org.junit.Assert.*
import org.junit.Test

class AlertGainTest {
    private class Effect : AlertGain.Boost {
        val targets = mutableListOf<Int>()
        var releases = 0
        var broken = false
        override fun target(millibels: Int) {
            if (broken) error("unavailable")
            targets += millibels
        }
        override fun release() { releases++ }
    }

    @Test fun unityIsUntouchedAndQuieterVolumeNeedsNoEffect() {
        val levels = mutableListOf<Float>()
        val gain = AlertGain({ levels.add(it) }, { error("unexpected boost") }, { throw it })
        gain.apply(100)
        assertTrue(levels.isEmpty())
        gain.apply(0)
        gain.apply(65)
        gain.apply(65)
        gain.apply(100)
        assertEquals(listOf(.25f, .65f, 1f), levels)
    }

    @Test fun boostIsLocalBoundedReusedAndReleasedOnResetOrStop() {
        val effects = mutableListOf<Effect>()
        val levels = mutableListOf<Float>()
        val gain = AlertGain({ levels.add(it) }, { Effect().also { effects.add(it) } }, { throw it })
        gain.apply(50)
        gain.apply(200)
        gain.apply(200)
        gain.apply(999)
        assertEquals(listOf(.5f, 1f), levels)
        assertEquals(listOf(602, 954), effects.single().targets)
        gain.apply(100)
        assertEquals(1, effects.single().releases)
        gain.apply(125)
        gain.close()
        gain.close()
        assertEquals(2, effects.size)
        assertEquals(listOf(194), effects.last().targets)
        assertTrue(effects.all { it.releases == 1 })
    }

    @Test fun failedBoostIsReleasedWithoutRetryingOrMutingTheWarning() {
        val effect = Effect().apply { broken = true }
        val levels = mutableListOf<Float>()
        var failures = 0
        val gain = AlertGain({ levels.add(it) }, { effect }, { failures++ })
        gain.apply(50)
        gain.apply(200)
        gain.apply(250)
        gain.apply(300)
        gain.apply(75)
        gain.close()
        assertEquals(1, effect.releases)
        assertEquals(1, failures)
        assertEquals(listOf(.5f, 1f, .75f), levels)
    }

    @Test fun missingSessionKeepsOriginalLevels() {
        var failures = 0
        val gain = AlertGain({ fail("unexpected attenuation") }, { error("unsupported") }, { failures++ })
        gain.apply(300)
        gain.apply(200)
        gain.apply(100)
        gain.close()
        assertEquals(1, failures)
    }

    @Test fun warningsCancelSamplesAndBlockNewSamplesUntilBothHaveEnded() {
        val gate = AlertPreviewGate()
        val rear = Any()
        val roof = Any()
        var cancelled = 0
        val first = Runnable { cancelled++ }
        val second = Runnable { cancelled += 10 }
        assertTrue(gate.begin(first))
        assertTrue(gate.begin(second))
        gate.end(first) // a stale callback cannot cancel ownership of the new sample
        assertEquals(1, cancelled)
        gate.warningStarted(rear)
        gate.warningStarted(rear)
        gate.warningStarted(roof)
        assertEquals(11, cancelled)
        assertFalse(gate.begin(first))
        gate.warningStopped(rear)
        assertFalse(gate.begin(first))
        gate.warningStopped(roof)
        assertTrue(gate.begin(first))
        gate.end(first)
        gate.warningStarted(rear)
        assertEquals(11, cancelled)
    }
}
