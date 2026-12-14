package kia.app.navigation.cluster

import android.content.Context
import android.os.SystemClock
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationFeature
import kia.app.navigation.domain.NavigationMotionPolicy
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.DirectRouteSession

/** Manual display checks never change the production output profile or persist a route. */
internal class ClusterChecks(context: Context) {
    private val app = context.applicationContext
    private val nav = NavigationFeature.get(app)
    private val gateway = AdapterGateway.get(app)
    private val token = Any()
    private var run: CheckRun? = null
    private var session: DirectRouteSession? = null
    val running get() = run != null
    val remaining get() = run?.remaining ?: 0L

    fun unavailable(): String? = when {
        gateway.exclusiveUpdateMode() || StateStore.updates().firmwareFlashing -> "Дождитесь конца обновления адаптера."
        !gateway.usbReady() -> "Для показа на приборке подключите USB-адаптер Kia."
        !AppSettings.navigationEnabled(app) || !AppSettings.ynkProfile(app) ->
            "Включите навигацию в Kia и выберите источник YNK."
        nav.active() -> "Завершите маршрут и закройте выбор маршрута."
        StateStore.rcta().active() -> "Дождитесь окончания предупреждения RCTA."
        run != null && (!owns() || owner !== token) -> "Проверка прервана. Условия изменились."
        owner != null && owner !== token -> "Уже идёт другая проверка."
        else -> when (nav.freshMotionState(0)) {
            NavigationMotionPolicy.State.MOVING -> "Остановите автомобиль."
            NavigationMotionPolicy.State.UNKNOWN -> "Ожидание нулевой скорости. Проверьте GPS и доступ Kia к местоположению."
            NavigationMotionPolicy.State.STATIONARY -> null
        }
    }

    private fun owns() = !nav.active() && session != null && session === gateway.directRouteSession()

    fun start(check: ClusterCheck, parked: Boolean): Boolean = synchronized(nav) {
        if (!parked || run != null || unavailable() != null) return false
        val link = gateway.directRouteSession()?.takeIf { it.ynkProfile && it.usbEpoch > 0 } ?: return false
        session = link
        owner = token
        val attempt = CheckRun({ gateway.sendDirectNavigation(it, link) },
            { unavailable() == null && owns() }, { owner === token && owns() }, SystemClock::elapsedRealtime)
        run = attempt
        if (attempt.start(check)) return true
        stop()
        false
    }

    fun stop(): Boolean = synchronized(nav) {
        val cleared = run?.stop() ?: true
        run = null
        session = null
        if (owner === token) owner = null
        cleared
    }

    companion object {
        @Volatile private var owner: Any? = null
        val showing get() = owner != null

        /** Called with NavigationFeature's monitor held. Relinquish the display before real guidance. */
        fun routeStarted() { owner = null }

        private fun prefs(c: Context) = c.getSharedPreferences("kia.cluster.checks.v1", Context.MODE_PRIVATE)
        fun result(c: Context, test: ClusterCheck): CheckResult? {
            val value = prefs(c).getString(test.name, null) ?: return null
            return CheckResult.entries.firstOrNull { it.name == value }
        }
        fun save(c: Context, test: ClusterCheck, value: CheckResult?) {
            prefs(c).edit().putString(test.name, value?.name).apply()
        }

        fun results(c: Context) = report(ClusterCheck.entries.mapNotNull { check ->
            result(c, check)?.let { check to it }
        }.toMap())

        // A compact, allowlisted projection fits even when all examples were checked.
        fun report(saved: Map<ClusterCheck, CheckResult>): List<String> =
            ClusterCheck.entries.filter { it in saved }.chunked(5).map { batch ->
                batch.joinToString(" ", prefix = "nav display v1 ") { it.name + "=" + saved.getValue(it).name }
            }
    }
}
