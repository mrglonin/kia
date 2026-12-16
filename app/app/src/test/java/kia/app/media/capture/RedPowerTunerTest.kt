package kia.app.media.capture

import org.junit.Assert.*
import org.junit.Test

class RedPowerTunerTest {
    private val radio = RedPowerTuner()
    private fun current() = radio.current(false, false, false)

    @Test fun readsOnlyFrequencyFromOngoingTunerAndDropsItOnRemovalOrReplacement() {
        radio.posted("fm", false, listOf("101.4"))
        assertNull(current())
        radio.posted("fm", true, listOf("Предыдущий трек", "FM1 101,4 МГц"))
        assertEquals("101.4", current()?.frequency)
        assertNull(current()?.name)
        radio.clear("other")
        assertNotNull(current())
        radio.posted("fm", true, listOf("Нет сигнала"))
        assertNull(current())
        radio.posted("fm", true, listOf("FM 99.5"))
        radio.clear("fm")
        assertNull(current())
    }

    @Test fun returnToMusicPauseOrBlockRequiresANewTunerEvent() {
        repeat(3) {
            radio.posted("fm", true, listOf(null, "101400 кГц"))
            assertEquals("101.4", current()?.frequency)
            assertNull(radio.current(it == 0, it == 1, it == 2))
            assertNull(current())
        }
    }
}
