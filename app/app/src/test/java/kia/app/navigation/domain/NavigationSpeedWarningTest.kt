package kia.app.navigation.domain

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavigationSpeedWarningTest {
    private val warning = NavigationSpeedWarning()

    @Test fun signsAndGpsCannotOverrideYnkTolerance() {
        warning.onYnkLimit(60)
        // Пока Яндекс не прислал Alarm, не выводим старое предупреждение при старте.
        assertFalse(warning.exceeded(true, 61, 60, fallback = true))
        warning.onDirectAlarm(ynk = true, active = false)
        for (speed in listOf(61, 75, null)) {
            warning.onYnkLimit(60)
            assertFalse(warning.exceeded(true, speed, 60, fallback = true))
        }
        warning.onDirectAlarm(ynk = true, active = true)
        assertTrue(warning.exceeded(true, 76, 60, fallback = false))
        warning.onYnkLimit(60)
        assertTrue(warning.exceeded(true, null, 60, fallback = false))
        // Смена настройки в Яндексе при той же скорости.
        warning.onDirectAlarm(ynk = true, active = false)
        assertFalse(warning.exceeded(true, 76, 60, fallback = true))
    }

    @Test fun newSignCannotReusePreviousWarningEvenWhenSpeedIsStillHigher() {
        warning.onYnkLimit(60)
        warning.onDirectAlarm(ynk = true, active = true)
        warning.onYnkLimit(70)
        assertFalse(warning.directAlarm)
        assertFalse(warning.exceeded(true, 80, 70, fallback = true))
        warning.onDirectAlarm(ynk = true, active = true)
        assertTrue(warning.exceeded(true, 80, 70, fallback = false))
    }

    @Test fun zeroLimitClearsAlarmEvenWhileOldSignIsHeldOnScreen() {
        warning.onYnkLimit(60)
        warning.onDirectAlarm(ynk = true, active = true)
        warning.onYnkLimit(0)
        warning.onDirectAlarm(ynk = true, active = true)
        assertFalse(warning.directAlarm)
        assertFalse(warning.exceeded(true, 80, 60, fallback = true))
        warning.onYnkLimit(60)
        assertFalse(warning.exceeded(true, 80, 60, fallback = true))
    }

    @Test fun expiredSignOrDisconnectedSessionClearsCameraAndSpeedWarning() {
        warning.onYnkLimit(60)
        warning.onDirectAlarm(ynk = true, active = true)
        warning.reset()
        assertFalse(warning.directAlarm)
        assertFalse(warning.exceeded(true, 80, 60, fallback = true))
    }

    @Test fun otherProfilesKeepCurrentSpeedComparisonAndPartialPacketFallback() {
        warning.onDirectAlarm(ynk = false, active = true)
        assertTrue(warning.directAlarm)
        assertFalse(warning.exceeded(false, 60, 60, fallback = true))
        warning.onDirectAlarm(ynk = false, active = false)
        assertTrue(warning.exceeded(false, 61, 60, fallback = false))
        assertTrue(warning.exceeded(false, null, 60, fallback = true))
        assertFalse(warning.exceeded(false, 61, null, fallback = false))
    }
}
