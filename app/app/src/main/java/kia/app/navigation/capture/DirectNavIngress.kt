package kia.app.navigation.capture

import android.content.Context
import android.os.BadParcelableException
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kia.app.core.StateStore
import kia.app.core.model.NavigationState
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationFeature
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.DirectReconnectStatus
import kia.app.protocol.adapter.DirectRouteSession
import org.json.JSONObject
import org.json.JSONTokener

/** Retains only normalized display strings for the current session. Wire data stays inside one call. */
internal class DirectNavHistory<G : Any> {
    data class Event(val name: String, val raw: String)
    private var owner: G? = null
    private var total = 0L
    private var lastAt = 0L
    private val fields = LinkedHashMap<String, String>()
    @Synchronized fun clear() { owner = null; total = 0; lastAt = 0; fields.clear() }
    @Synchronized fun keep(session: G, event: Event, now: Long = 0L) {
        if (owner != session) clear()
        owner = session
        total++
        lastAt = now
        fields.remove(event.name)
        if (fields.size >= 32) fields.remove(fields.keys.first())
        fields[event.name] = event.raw.take(2048).ifBlank { "нет" }
    }
    @Synchronized fun text(session: G?, now: Long = 0L): String {
        if (owner != session || session == null) clear()
        if (fields.isEmpty()) return "В этом подключении ещё нет событий."
        return "Принято: $total · последнее ${age(lastAt, now)}\n" + fields.entries.toList().asReversed().joinToString("\n") { (k,v) -> "$k — $v" }
    }
    companion object {
        const val LIMIT = 65_536
        internal fun age(at: Long, now: Long): String = "${((now - at).coerceAtLeast(0L)) / 1000L} с назад"
        fun event(raw: String?): Event? {
            if (raw.isNullOrEmpty() || raw.length > LIMIT || raw.indexOf('\u0000') >= 0) return null
            var depth = 0
            var quoted = false
            var escaped = false
            for (c in raw) {
                if (quoted) {
                    if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') quoted = false
                } else when (c) {
                    '"' -> quoted = true
                    '{', '[' -> if (++depth > 32) return null
                    '}', ']' -> if (--depth < 0) return null
                }
            }
            if (depth != 0 || quoted) return null
            return try {
                val t = JSONTokener(raw)
                val obj = t.nextValue() as? JSONObject ?: return null
                if (t.nextClean() != '\u0000') return null
                val name = obj.opt("event") as? String ?: return null
                if (!name.matches(Regex("[A-Za-z][A-Za-z0-9_.-]{0,95}"))) return null
                Event(name, raw)
            } catch (_: org.json.JSONException) { null }
        }
    }
}

/** Handles a provider callback overtaken by a watchdog reopen while waiting for the main thread. */
internal class DirectNavQueuedEnd {
    private val next = AtomicLong()
    private var newestDelivered = 0L // Only the main thread calls delivered and mayEnd.
    fun admit() = next.incrementAndGet()
    fun delivered(order: Long) { newestDelivered = maxOf(newestDelivered, order) }
    fun mayEnd(order: Long, capturedRoute: Any?, currentRoute: Any?, ended: Boolean,
               reconnect: DirectReconnectStatus): Boolean =
        ended && capturedRoute != null && capturedRoute === currentRoute && order >= newestDelivered &&
            reconnect != DirectReconnectStatus.NONE
}

internal object DirectNavIngress {
    private val history = DirectNavHistory<DirectRouteSession>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val queued = AtomicInteger()
    private val queueOrder = DirectNavQueuedEnd()

    private fun selected(ctx: Context, profile: DirectNavProfile): Boolean = profile.accepts(
        AppSettings.navigationEnabled(ctx), AppSettings.navSourceMode(ctx), AppSettings.ynkProfile(ctx)
    )

    internal fun clear() {
        history.clear()
    }

    fun diagnostics(context: Context): String {
        val source = AppSettings.navSourceLabel(context)
        if (!AppSettings.navigationEnabled(context)) { clear(); return "$source · навигация Kia выключена" }
        val gateway = AdapterGateway.get(context)
        val session = gateway.directRouteSession()
        val now = SystemClock.elapsedRealtime()
        val state = when {
            !gateway.usbReady() -> "нет USB, вывод на приборку недоступен"
            session == null -> "адаптер подключён, передача приостановлена"
            else -> "адаптер подключён, сеанс передачи открыт"
        }
        return "$source · $state\n${history.text(session, now)}"
    }

    /** Проверяем вход до чтения payload и повторно в очереди после возможной смены профиля. */
    fun accept(ctx: Context, profile: DirectNavProfile, raw: () -> Any?): Boolean {
        if (!selected(ctx, profile)) return false
        val gateway = AdapterGateway.get(ctx)
        val stamp = SystemClock.elapsedRealtime()
        val session = gateway.directRouteSession()?.takeIf(profile::owns) ?: return false
        val order = queueOrder.admit()
        val event = try { DirectNavHistory.event(raw() as? String) }
            catch (_: BadParcelableException) { null } catch (_: ClassCastException) { null } ?: return false
        val activeRoute = if (event.name == "RouteActive") StateStore.navigation().takeIf {
            it.active && it.source == NavigationState.DIRECT_SOURCE
        } else null
        if (queued.incrementAndGet() > 32) { queued.decrementAndGet(); return false }
        val task = Runnable {
            try {
                if (!selected(ctx, profile) || SystemClock.elapsedRealtime() - stamp > 2500L) return@Runnable
                val current = gateway.directRouteSession()?.takeIf(profile::owns) ?: return@Runnable
                if (current !== session && activeRoute == null) return@Runnable
                val update = profile.decoder.read(event.raw)
                val routeEnded = update?.base?.let { it.kind == DirectNavigationMessage.Kind.ROUTE_ACTIVE && !it.active } == true
                if (current !== session) {
                    // Only the explicit stop of the unchanged route may survive this race.
                    // Never forward old metadata, maneuvers or commands to the new session.
                    if (!routeEnded || !queueOrder.mayEnd(order, activeRoute, StateStore.navigation(), routeEnded,
                            gateway.directReconnectStatus(session, current))) return@Runnable
                    queueOrder.delivered(order)
                    history.clear()
                    NavigationFeature.get(ctx).handleDirect(requireNotNull(update?.base), current)
                    return@Runnable
                }
                if (update != null) queueOrder.delivered(order)
                val entry = if (update == null) DirectNavHistory.Event("Прочие сообщения", "получено событие без отображения")
                    else DirectNavHistory.Event(update.label, update.diagnosticDescription)
                if (routeEnded) history.clear()
                history.keep(session, entry, stamp)
                if (update != null) NavBroadcastReceiver.receiveDirect(ctx, update, session)
            } finally { queued.decrementAndGet() }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) task.run()
        else if (!main.post(task)) { queued.decrementAndGet(); return false }
        return true
    }
}
