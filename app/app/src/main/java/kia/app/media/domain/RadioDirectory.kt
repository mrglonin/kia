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
import java.util.concurrent.atomic.AtomicBoolean
import kia.app.core.AppLog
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
    private const val RETRY_MS = 2 * 60_000L
    private const val KEEP_MS = 14 * 24 * 60 * 60_000L
    private const val MAX_BYTES = 2 * 1024 * 1024

    private class Snapshot(val city: String, val page: String, val names: Map<String, String>)

    private val worker = Executors.newSingleThreadExecutor { Thread(it, "KiaRadioDirectory").apply { isDaemon = true } }
    private val busy = AtomicBoolean()
    @Volatile private var snapshot = Snapshot("", "", emptyMap())
    @Volatile private var checkedAt = 0L
    private var loaded = false
    private var triedAt = 0L
    private var triedPage = ""
    private var cities: List<RadioCity> = emptyList()

    val city: String get() = snapshot.city

    /** Станции города: частота «101.4» → название. */
    fun stations(): Map<String, String> = snapshot.names

    fun name(band: String?, frequency: String?): String =
        if (band == "FM") snapshot.names[frequency].orEmpty() else ""

    /** Можно звать часто: город проверяется раз в 30 с, сеть нужна при смене города и раз в две недели. */
    fun refresh(context: Context) {
        val now = SystemClock.elapsedRealtime()
        if (checkedAt != 0L && now - checkedAt < CHECK_MS || !busy.compareAndSet(false, true)) return
        checkedAt = now
        val app = context.applicationContext ?: context
        worker.execute {
            try { update(app) }
            catch (e: Exception) { AppLog.line(app, "Radio directory: ${e.javaClass.simpleName}") }
            finally { busy.set(false) }
        }
    }

    private fun update(app: Context) {
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (!loaded) {
            cities = RadioDirectoryParser.cities(app.assets.open("radio_cities.tsv").bufferedReader().use { it.readText() })
            publish(app, Snapshot(prefs.getString("city", "").orEmpty(), prefs.getString("page", "").orEmpty(),
                decode(prefs.getString("names", ""))))
            loaded = true
        }
        val here = location(app)
        // Без координат остаётся последний известный город: машина чаще всего там же.
        val target = if (here == null) cities.firstOrNull { it.page == snapshot.page }
        else RadioDirectoryParser.nearest(cities, here.latitude, here.longitude, snapshot.page)
        if (target == null) {
            if (here != null && snapshot.page.isNotEmpty()) publish(app, Snapshot("", "", emptyMap()))
            return
        }
        val saved = prefs.getString("page", "") == target.page
        if (target.page != snapshot.page) {
            publish(app, Snapshot(target.name, target.page, if (saved) decode(prefs.getString("names", "")) else emptyMap()))
        }
        val age = System.currentTimeMillis() - prefs.getLong("at", 0L)
        if (saved && snapshot.names.isNotEmpty() && age in 0..KEEP_MS) return
        val now = SystemClock.elapsedRealtime()
        if (triedPage == target.page && now - triedAt < RETRY_MS) return
        triedPage = target.page
        triedAt = now
        val names = RadioDirectoryParser.stations(download(target.page))
        if (names.isEmpty()) throw IOException("Empty station table")
        prefs.edit().putString("city", target.name).putString("page", target.page)
            .putString("names", JSONObject(names).toString()).putLong("at", System.currentTimeMillis()).apply()
        publish(app, Snapshot(target.name, target.page, names))
        AppLog.line(app, "Radio directory: stations=${names.size}")
    }

    private fun publish(app: Context, next: Snapshot) {
        val old = snapshot
        snapshot = next
        if (old.names == next.names) return
        Handler(Looper.getMainLooper()).post { MediaFeature.get(app).onRadioDirectoryChanged(old.names) }
    }

    private fun decode(json: String?): Map<String, String> {
        if (json.isNullOrEmpty()) return emptyMap()
        val value = JSONObject(json)
        return value.keys().asSequence().associateWith { value.getString(it) }
    }

    private fun location(app: Context): Location? {
        if (app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED &&
            app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
        val manager = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        return manager.allProviders.mapNotNull {
            try { manager.getLastKnownLocation(it) } catch (_: SecurityException) { null }
        }.filter { it.latitude != 0.0 || it.longitude != 0.0 }.maxByOrNull { it.elapsedRealtimeNanos }
    }

    private fun download(page: String): String {
        val connection = URL(API + URLEncoder.encode(page, "UTF-8")).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 8000
            connection.readTimeout = 15000
            connection.setRequestProperty("User-Agent", "KiaRadioDirectory")
            if (connection.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${connection.responseCode}")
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
