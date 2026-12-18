package kia.app.media.domain

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import kia.app.core.AppLog
import kia.app.core.settings.AppSettings
import kia.app.media.domain.RadioCitySelection.Source
import org.json.JSONException
import org.json.JSONObject

/**
 * Названия FM-станций по частоте для города, в котором стоит машина.
 *
 * Источник — Радиопедия (radiopedia.fandom.com, CC BY-SA). Город выбирается на устройстве по
 * таблице radio_cities.tsv; наружу уходит только название страницы города, координаты не передаются.
 */
internal object RadioDirectory {
    const val CREDIT = "Радиопедия, CC BY-SA"
    private const val API = "https://radiopedia.fandom.com/ru/api.php?action=query&format=json&prop=revisions" +
        "&rvprop=content&rvslots=main&redirects=1&titles="
    private const val PREFS = "kia_radio_directory"
    private const val CHECK_MS = 30_000L
    private val retriesMs = longArrayOf(15_000L, 60_000L, 120_000L)
    private const val KEEP_MS = 14 * 24 * 60 * 60_000L
    private const val MAX_BYTES = 2 * 1024 * 1024

    private class HttpError(val code: Int) : IOException("HTTP $code")

    private enum class Status(val text: String) {
        IDLE("Определяем город для FM…"),
        NO_PERMISSION("Нет геопозиции. Запустите YNK или разрешите Kia доступ к местоположению"),
        WAIT_LOCATION("Ждём актуальную геопозицию от YNK или Android"),
        OUTSIDE("В радиусе 70 км нет города из справочника FM"),
        LOADING("Загружаем названия FM…"),
        NETWORK_ERROR("Не удалось связаться с Радиопедией"),
        PAGE_ERROR("Радиопедия не вернула список станций"),
        ERROR("Не удалось открыть справочник FM"),
        READY(""),
    }

    private data class Snapshot(
        val city: String = "", val page: String = "", val names: Map<String, String> = emptyMap(),
        val status: Status = Status.IDLE, val source: Source = Source.NONE, val http: Int? = null,
        val fallback: RadioDirectoryFallback? = null,
    ) {
        val stations get() = fallback?.stations(names) ?: names
    }

    private val worker = Executors.newSingleThreadScheduledExecutor {
        Thread(it, "KiaRadioDirectory").apply { isDaemon = true }
    }
    @Volatile private var snapshot = Snapshot()
    private var checkedAt = -CHECK_MS
    private var lastRedPower = false
    private var ynkAt = -CHECK_MS
    private var cities: List<RadioCity> = emptyList()
    private val selection = RadioCitySelection()
    private var retry: ScheduledFuture<*>? = null
    private var failures = 0
    private var nextAttempt = 0L

    val city: String get() = snapshot.city

    fun statusText(): String {
        val state = snapshot
        val stations = state.stations
        return listOfNotNull(
            state.city.takeIf { it.isNotEmpty() },
            if (state.names.isEmpty() && stations.isNotEmpty()) "Встроенный список" else null,
            state.status.text.takeIf { it.isNotEmpty() },
            if (stations.isNotEmpty()) "FM: ${stations.size} · $CREDIT" else null,
        ).joinToString(" · ")
    }

    fun diagnostic(): String {
        val state = snapshot
        val stations = state.stations
        return "media directory=${state.status} source=${state.source} stations=${stations.size}" +
            (if (state.names.isEmpty() && stations.isNotEmpty()) " bundled=true" else "") +
            (state.http?.let { " http=$it" } ?: "")
    }

    /** Станции города: частота «101.4» → название. */
    fun stations(): Map<String, String> = snapshot.stations

    fun name(band: String?, frequency: String?): String =
        if (band == "FM") snapshot.stations[frequency].orEmpty() else ""

    private fun redPower(context: Context) =
        AppSettings.mediaProfile(context) == AppSettings.MEDIA_PROFILE_REDPOWER

    @Synchronized
    fun refresh(context: Context, userInitiated: Boolean = false) {
        val now = SystemClock.elapsedRealtime()
        val isRedPower = redPower(context)
        if (isRedPower == lastRedPower && now - checkedAt < (if (userInitiated) 2_000L else CHECK_MS)) return
        lastRedPower = isRedPower
        checkedAt = now
        val app = context.applicationContext ?: context
        worker.execute { update(app, userInitiated) }
    }

    /** Первая позиция YNK не должна теряться, даже если проверка Android уже идёт или недавно завершилась. */
    @Synchronized
    fun onYnkPosition(context: Context, latitude: Double, longitude: Double, accuracy: Float) {
        val now = SystemClock.elapsedRealtime()
        if (now - ynkAt < CHECK_MS || !RadioCitySelection.valid(latitude, longitude, accuracy)) return
        ynkAt = now
        val app = context.applicationContext ?: context
        worker.execute {
            update(app, false) {
                selection.accept(cities, latitude, longitude, accuracy, Source.YNK, now, SystemClock.elapsedRealtime())
            }
        }
    }

    private fun update(app: Context, userInitiated: Boolean, useYnk: (() -> Boolean)? = null) {
        try {
            val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            if (cities.isEmpty()) {
                cities = RadioDirectoryParser.cities(app.assets.open("radio_cities.tsv").bufferedReader().use { it.readText() })
                selection.restore(cities, prefs.getString("page", "").orEmpty())
            }
            if (useYnk?.invoke() != true) {
                location(app)?.let {
                    selection.accept(cities, it.latitude, it.longitude, it.accuracy, Source.ANDROID,
                        it.elapsedRealtimeNanos / 1_000_000L, SystemClock.elapsedRealtime())
                }
            }
            val target = selection.city
            if (target == null) {
                val status = when {
                    selection.source != Source.NONE -> Status.OUTSIDE
                    !permitted(app) -> Status.NO_PERMISSION
                    else -> Status.WAIT_LOCATION
                }
                if (snapshot.page.isNotEmpty()) resetRetry()
                publish(app, Snapshot(status = status, source = selection.source))
                if (status == Status.WAIT_LOCATION && retry == null && failures < retriesMs.size) scheduleRetry(app)
                return
            }
            val saved = prefs.getString("page", "") == target.page
            val changed = target.page != snapshot.page
            var next = snapshot
            if (changed) {
                resetRetry()
                val names = if (saved) decode(prefs.getString("names", "")) else emptyMap()
                next = Snapshot(target.name, target.page, names, Status.LOADING, selection.source)
            }
            // Показываем резерв до первого сетевого запроса. Он не попадает в кэш
            // и не блокирует обновление из Радиопедии, когда сеть появится.
            if (next.names.isEmpty() && next.fallback == null && redPower(app)) {
                val fallback = try {
                    app.assets.open("radio_stations.tsv").bufferedReader().useLines { rows ->
                        RadioDirectoryFallback(rows, target.name) { redPower(app) }
                    }
                } catch (_: IOException) { null }
                next = next.copy(fallback = fallback)
            }
            if (next !== snapshot) publish(app, next)
            val age = System.currentTimeMillis() - prefs.getLong("at", 0L)
            if (saved && snapshot.names.isNotEmpty() && age in 0..KEEP_MS) {
                snapshot = snapshot.copy(status = Status.READY, source = selection.source, http = null)
                return
            }
            if (!userInitiated && SystemClock.elapsedRealtime() < nextAttempt) {
                if (snapshot.source != selection.source) snapshot = snapshot.copy(source = selection.source)
                return
            }
            snapshot = snapshot.copy(status = Status.LOADING, source = selection.source, http = null)
            val names = RadioDirectoryParser.stations(download(target.page))
            if (names.isEmpty()) throw JSONException("Empty station table")
            prefs.edit().putString("city", target.name).putString("page", target.page)
                .putString("names", JSONObject(names).toString()).putLong("at", System.currentTimeMillis()).apply()
            resetRetry()
            publish(app, snapshot.copy(names = names, status = Status.READY, fallback = null))
            AppLog.line(app, diagnostic())
        } catch (e: Exception) {
            snapshot = snapshot.copy(status = when (e) {
                is JSONException -> Status.PAGE_ERROR
                is IOException -> Status.NETWORK_ERROR
                else -> Status.ERROR
            }, http = (e as? HttpError)?.code)
            AppLog.line(app, "${diagnostic()} error=${e.javaClass.simpleName}")
            scheduleRetry(app)
        }
    }

    private fun resetRetry() {
        retry?.cancel(false)
        retry = null
        failures = 0
        nextAttempt = 0L
    }

    /** После старта ГУ сеть и GPS появляются позже радио. Повторы ограничены даже при долгом отсутствии связи. */
    private fun scheduleRetry(app: Context) {
        retry?.cancel(false)
        retry = null
        val delay = retriesMs.getOrNull(failures++) ?: run {
            nextAttempt = SystemClock.elapsedRealtime() + 5 * 60_000L
            return
        }
        nextAttempt = SystemClock.elapsedRealtime() + delay
        retry = worker.schedule({
            retry = null
            if (AppSettings.mediaEnabled(app)) update(app, false)
        }, delay, TimeUnit.MILLISECONDS)
    }

    private fun publish(app: Context, next: Snapshot) {
        val oldStations = snapshot.stations
        snapshot = next
        if (oldStations == next.stations) return
        Handler(Looper.getMainLooper()).post { MediaFeature.get(app).onRadioDirectoryChanged(oldStations) }
    }

    private fun decode(json: String?): Map<String, String> {
        if (json.isNullOrEmpty()) return emptyMap()
        return try {
            val value = JSONObject(json)
            value.keys().asSequence().associateWith { value.getString(it) }
        } catch (_: JSONException) { emptyMap() }
    }

    private fun permitted(app: Context) =
        app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun location(app: Context): Location? {
        if (!permitted(app)) return null
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return manager.allProviders.mapNotNull {
            try {
                manager.getLastKnownLocation(it)
            } catch (_: SecurityException) {
                // Android can revoke access after the permission check.
                null
            } catch (_: IllegalArgumentException) {
                // A provider can disappear during a scan.
                null
            }
        }.filter { RadioCitySelection.valid(it.latitude, it.longitude, it.accuracy) }.maxByOrNull { it.elapsedRealtimeNanos }
    }

    private fun download(page: String): String {
        val connection = URL(API + URLEncoder.encode(page, "UTF-8")).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 15000
            connection.setRequestProperty("User-Agent", "KiaRadioDirectory")
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) throw HttpError(code)
            val body = connection.inputStream.use { input ->
                val out = ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    if (out.size() + count > MAX_BYTES) throw IOException("Oversized page")
                    out.write(buffer, 0, count)
                }
                out.toString("UTF-8")
            }
            val pages = JSONObject(body).getJSONObject("query").getJSONObject("pages")
            return pages.getJSONObject(pages.keys().next()).getJSONArray("revisions").getJSONObject(0)
                .getJSONObject("slots").getJSONObject("main").getString("*")
        } finally { connection.disconnect() }
    }
}
