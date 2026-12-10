package kia.app.navigation.domain

import kia.app.navigation.capture.MviteNavigationMessage
import kia.app.navigation.capture.MviteNavigationMessage.Kind
import kia.app.protocol.adapter.MviteRouteSession

/** mVite may emit a route's initial metrics shortly before notifying Kia that the route is active. */
internal class MvitePendingMetrics {
    private data class Sample(val message: MviteNavigationMessage, val receivedAt: Long)

    private var session: MviteRouteSession? = null
    private val samples = linkedMapOf<Kind, Sample>()

    fun keep(currentSession: MviteRouteSession, message: MviteNavigationMessage, receivedAt: Long) {
        val kind = message.kind ?: return
        when (kind) {
            Kind.ROUTE_DISTANCE, Kind.REMAINING_TIME, Kind.ARRIVAL_TIME -> Unit
            else -> return
        }
        if (session !== currentSession) clear()
        session = currentSession
        samples.remove(kind)
        samples[kind] = Sample(message, receivedAt)
    }

    fun hasRouteEvidence(currentSession: MviteRouteSession, now: Long): Boolean =
        currentSession === session && samples.values.any { (message, receivedAt) ->
            now - receivedAt in 0L..STARTUP_WINDOW_MS && when (message.kind) {
                Kind.ROUTE_DISTANCE -> message.distanceMeters > 0.0
                Kind.REMAINING_TIME -> message.value > 0 ||
                    (message.value < 0 && message.text.orEmpty().any { it in '1'..'9' })
                Kind.ARRIVAL_TIME -> !message.text.isNullOrBlank()
                else -> false
            }
        }

    fun take(currentSession: MviteRouteSession, now: Long): List<MviteNavigationMessage> {
        val fresh = if (session === currentSession) {
            samples.values.filter { now - it.receivedAt in 0L..STARTUP_WINDOW_MS }.map { it.message }
        } else {
            emptyList()
        }
        clear()
        return fresh
    }

    fun clear() {
        session = null
        samples.clear()
    }

    private companion object {
        const val STARTUP_WINDOW_MS = 5000L
    }
}
