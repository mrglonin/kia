package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class MviteRouteReceptionTest {
    private val history = MviteRouteReception<Any>()
    private val grant = Any()
    private fun send(raw: String, time: Long, live: Boolean = true, epoch: Long = 1, activeGrant: Any = grant) {
        history.envelope(epoch, time)
        history.valid(activeGrant, MviteNavigationMessage.parse(raw)!!, time, live)
    }

    @Test fun envelopeIsOnlyEvidenceBeforeGrantAndHasItsOwnAge() {
        assertEquals("Данные маршрута: в Kia ещё не поступали", history.text(0, null, 1000, false))
        history.envelope(0, 3000)
        val text = history.text(0, null, 6200, false)
        assertTrue(text.contains("Конверт в Kia: 3 с назад"))
        assertFalse(text.contains("Последнее событие"))
        assertFalse(text.contains("Манёвр:"))
        assertEquals("Данные маршрута: в Kia ещё не поступали", history.text(1, grant, 6200, true))
    }

    @Test fun fieldsAndLastEventAgeIndependentlyAndAreHiddenAfterRevocation() {
        send("""{"event":"Maneuver","sign":"turn_right","distance":0.25,"metric":"км"}""", 5000)
        send("""{"event":"Eta.ArrivalTime","hour":"10","minute":"31"}""", 7000)
        history.envelope(1, 8000) // An invalid envelope must not refresh the decoded fields.
        val text = history.text(1, grant, 10000, true)
        assertTrue(text, text.contains("Конверт в Kia: 2 с назад"))
        assertTrue(text, text.contains("Eta.ArrivalTime (3 с назад)"))
        assertTrue(text, text.contains("Манёвр: направо, 250 м (5 с назад)"))
        assertTrue(text, text.contains("Прибытие: 10:31 (3 с назад)"))
        assertFalse(history.text(1, null, 10000, true).contains("10:31"))
        assertFalse(history.text(1, Any(), 10000, true).contains("250 м"))
    }

    @Test fun endOfRouteNewGrantAndResetCannotResurrectEarlierManeuver() {
        send("""{"event":"Maneuver","sign":"turn_left","distance":150,"metric":"м"}""", 1000)
        send("""{"event":"RouteActive","value":false}""", 2000, live = false)
        val ended = history.text(1, grant, 3000, false)
        assertTrue(ended.contains("маршрут завершён"))
        assertFalse(ended.contains("150 м"))
        val next = Any()
        send("""{"event":"SpeedLimit","value":40}""", 4000, activeGrant = next)
        val now = history.text(1, next, 4000, true)
        assertTrue(now.contains("SpeedLimit"))
        assertFalse(now.contains("150 м"))
        history.reset()
        assertEquals("Данные маршрута: в Kia ещё не поступали", history.text(1, next, 6000, true))
    }
}
