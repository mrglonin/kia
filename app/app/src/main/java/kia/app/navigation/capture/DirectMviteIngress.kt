package kia.app.navigation.capture

import android.content.Context
import android.os.BadParcelableException
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.concurrent.atomic.AtomicInteger
import kia.app.core.settings.AppSettings
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.MviteRouteSession
import org.json.JSONObject
import org.json.JSONTokener

/** Retains only normalized display strings for the current session. Wire data stays inside one call. */
internal class DirectMviteHistory<G : Any> {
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
        if (fields.isEmpty()) return "В этом подключении ещё нет событий mVite."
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

internal object DirectMviteIngress {
    private val history = DirectMviteHistory<MviteRouteSession>()
    private val main by lazy { Handler(Looper.getMainLooper()) }
    private val queued = AtomicInteger()
    private fun enabled(ctx: Context): Boolean = NavigationSourcePolicy.ingressAllowed(
        AppSettings.navigationEnabled(ctx), AppSettings.navSourceMode(ctx), NavigationSourcePolicy.SOURCE_MVITE)
    internal fun clear() {
        history.clear()
    }
    fun diagnostics(context: Context): String {
        if (!enabled(context)) { clear(); return "mVite · навигация Kia выключена" }
        val gateway = AdapterGateway.get(context)
        val session = gateway.mviteRouteSession()
        val now = SystemClock.elapsedRealtime()
        val state = if (gateway.usbReady()) "адаптер подключён" else "адаптер не подключён"
        val status = mutableListOf("mVite · $state", history.text(session, now))
        return status.joinToString("\n")
    }

    /** Do not access extras/ContentValues before mVite is selected. */
    fun accept(ctx: Context, raw: () -> Any?): Boolean {
        if (!enabled(ctx)) return false
        val gateway = AdapterGateway.get(ctx)
        val stamp = SystemClock.elapsedRealtime()
        val session = gateway.mviteRouteSession() ?: return false
        val event = try { DirectMviteHistory.event(raw() as? String) }
            catch (_: BadParcelableException) { null } catch (_: ClassCastException) { null } ?: return false
        if (queued.incrementAndGet() > 32) { queued.decrementAndGet(); return false }
        val task = Runnable {
            try {
                if (!enabled(ctx) || SystemClock.elapsedRealtime() - stamp > 2500L) return@Runnable
                if (gateway.mviteRouteSession() !== session) return@Runnable
                val update = MviteDecoder.read(event.raw)
                val routeEnded = update?.base?.let { it.kind == MviteNavigationMessage.Kind.ROUTE_ACTIVE && !it.active } == true
                val entry = if (update == null) DirectMviteHistory.Event("Прочие сообщения", "получено событие без отображения")
                    else DirectMviteHistory.Event(update.label, update.diagnosticDescription)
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
