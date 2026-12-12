package kia.app.navigation.domain

import kia.app.navigation.capture.DirectNavigationMessage
import kia.app.navigation.capture.DirectNavigationMessage.Kind
import kia.app.protocol.adapter.DirectRouteSession

/** A direct source may emit a route's initial metrics shortly before notifying Kia that the route is active. */
internal class DirectPendingMetrics {
    private data class Sample(val message: DirectNavigationMessage, val receivedAt: Long)

    private var session: DirectRouteSession? = null
    private val samples = linkedMapOf<Kind, Sample>()

    fun keep(currentSession: DirectRouteSession, message: DirectNavigationMessage, receivedAt: Long) {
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

    fun take(currentSession: DirectRouteSession, now: Long): List<DirectNavigationMessage> {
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
