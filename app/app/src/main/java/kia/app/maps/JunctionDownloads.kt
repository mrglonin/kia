package kia.app.maps

import android.app.Application
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kia.app.navigation.domain.NavigationFeature
import org.json.JSONObject

/** Neither the route nor location are needed to obtain a package. Only user-selected files are fetched. */
internal class JunctionDownloads private constructor(private val app: Application) {
    companion object {
        private const val BASE = "https://glonin.kz/kia/maps/"
        private var instance: JunctionDownloads? = null
        @Synchronized fun get(app: Application) = instance ?: JunctionDownloads(app).also { instance = it }
        fun store(ctx: Context) = MapStore(File(ctx.createDeviceProtectedStorageContext().filesDir, "junctions"))
    }

    private val disk = store(app)
    private val prefs = app.createDeviceProtectedStorageContext().getSharedPreferences("junctions", Context.MODE_PRIVATE)
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var observer: (() -> Unit)? = null
    private var operation: AtomicBoolean? = null
    private var background = false
    val busy get() = operation != null
    var status = ""
        private set
    var activeRegion: MapRegion? = null
        private set
    var percent = -1
        private set
    var catalog = runCatching { MapEdition.catalog(prefs.getString("catalog", "")!!) }.getOrDefault(emptyMap())
        private set
    var installed = readInstalled()
        private set

    fun observe(callback: (() -> Unit)?) { observer = callback }
    fun removeObserver(callback: () -> Unit) { if (observer === callback) observer = null }
    private fun readInstalled() = disk.installed().associate { file ->
        val region = MapRegion.all.single { it.id == file.nameWithoutExtension }
        region to runCatching { MapEdition.parse(JSONObject(prefs.getString(region.id, "")!!)) }
            .getOrNull()?.takeIf { it.region == region && file.length() == it.bytes }
    }

    fun cancel(automaticOnly: Boolean = false) {
        if (!automaticOnly || background) {
            operation?.set(true)
            if (busy) {
                status = "Останавливаем загрузку…"
                observer?.invoke()
            }
        }
    }

    private fun launch(automatic: Boolean, finished: (Boolean) -> Unit, task: (AtomicBoolean) -> String): Boolean {
        if (busy) return false
        val token = AtomicBoolean()
        operation = token
        background = automatic
        status = "Проверяем карты…"
        percent = -1
        observer?.invoke()
        worker.execute {
            var success = false
            val message = try {
                task(token).also { success = true }
            } catch (_: InterruptedException) {
                "Загрузка остановлена"
            } catch (_: Exception) {
                "Не удалось обновить карты. Проверьте подключение и свободное место."
            }
            val local = readInstalled()
            main.post {
                installed = local
                operation = null
                activeRegion = null
                status = message
                percent = -1
                observer?.invoke()
                finished(success)
            }
        }
        return true
    }

    private fun <T> fetch(name: String, network: Network?, block: (InputStream) -> T): T {
        val url = URL(BASE + name)
        val conn = (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
        try {
            conn.connectTimeout = 15_000
            conn.readTimeout = 25_000
            conn.instanceFollowRedirects = false
            conn.useCaches = false
            conn.setRequestProperty("Accept-Encoding", "identity")
            conn.setRequestProperty("User-Agent", "KiaMaps/1")
            if (conn.responseCode != 200) throw IOException("HTTP " + conn.responseCode)
            return conn.inputStream.buffered().use(block)
        } finally { conn.disconnect() }
    }

    private fun refresh(network: Network?): Map<MapRegion, MapEdition> {
        val raw = fetch("latest.json", network) { input ->
            val bytes = ByteArray(64 * 1024)
            var n = 0
            while (n < bytes.size) {
                val next = input.read(bytes, n, bytes.size - n)
                if (next == -1) break
                n += next
            }
            require(n < bytes.size)
            String(bytes, 0, n, Charsets.UTF_8)
        }
        val fresh = MapEdition.catalog(raw)
        prefs.edit().putString("catalog", raw).apply()
        main.post { catalog = fresh }
        return fresh
    }

    private fun changed() {
        val latest = readInstalled()
        main.post {
            installed = latest
            NavigationFeature.get(app).junctionMapsChanged()
            observer?.invoke()
        }
    }

    fun remove(region: MapRegion) = launch(false, {}) {
        val file = disk.file(region)
        if (file.exists() && !file.delete()) throw IOException()
        prefs.edit().remove(region.id).apply()
        changed()
        "Удалено · " + region.name
    }

    /** Empty selection means a catalog check only. Auto-update always takes a snapshot of installed IDs. */
    fun request(selection: Collection<MapRegion>, automatic: Network? = null, finished: (Boolean) -> Unit = {}): Boolean {
        val selected = selection.toSet()
        return launch(automatic != null, finished) { token ->
            val online = refresh(automatic)
            if (token.get()) throw InterruptedException()
            if (selected.isEmpty()) return@launch "Каталог обновлён"
            val local = readInstalled()
            val plan = selected.mapNotNull { region ->
                val next = online[region] ?: return@mapNotNull null
                val prior = local[region]
                next.takeIf { (automatic == null || local.containsKey(region)) &&
                    (prior == null || (prior.date <= it.date && prior.sha != it.sha)) }
            }
            var bad = selected.count { it !in online }
            var ok = 0
            var last = 0L
            for ((index, edition) in plan.withIndex()) {
                if (token.get()) throw InterruptedException()
                val label = "${index + 1}/${plan.size} · " + edition.region.name
                main.post { activeRegion = edition.region; status = label; percent = 0; observer?.invoke() }
                try {
                    fetch(edition.filename, automatic) { input ->
                        disk.install(edition, input) { n ->
                            if (token.get()) throw InterruptedException()
                            val now = SystemClock.elapsedRealtime()
                            if (now - last >= 200 || n == edition.bytes) {
                                last = now
                                main.post { percent = (n * 100 / edition.bytes).toInt(); observer?.invoke() }
                            }
                        }
                    }
                    prefs.edit().putString(edition.region.id, edition.json().toString()).apply()
                    ok++
                    changed()
                } catch (cancelled: InterruptedException) {
                    throw cancelled
                } catch (_: Exception) {
                    bad++
                }
            }
            when {
                token.get() -> "Загрузка остановлена"
                bad > 0 -> "Установлено $ok · не удалось скачать $bad. Повторите загрузку."
                ok > 0 -> "Установлено карт · $ok"
                else -> "Все выбранные карты актуальны"
            }
        }
    }

    val autoEnabled get() = prefs.getBoolean("wifi", false)

    fun setWifi(enabled: Boolean): Boolean {
        val scheduler = app.getSystemService(JobScheduler::class.java)
        val id = 41801
        if (enabled) {
            val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            val job = JobInfo.Builder(id, ComponentName(app, JunctionUpdateJob::class.java))
                .setPersisted(true).setRequiredNetwork(wifi).setPeriodic(7 * 86_400_000L).build()
            if (scheduler.schedule(job) != JobScheduler.RESULT_SUCCESS) return false
        } else {
            scheduler.cancel(id)
            cancel(automaticOnly = true)
        }
        prefs.edit().putBoolean("wifi", enabled).apply()
        return true
    }
}

class JunctionUpdateJob : JobService() {
    private var current: JobParameters? = null
    override fun onStartJob(params: JobParameters): Boolean {
        val maps = JunctionDownloads.get(application)
        val network = params.network ?: return false
        if (!maps.autoEnabled || maps.installed.isEmpty() || maps.busy) return false
        current = params
        return maps.request(maps.installed.keys, network) {
            if (current === params) {
                current = null
                jobFinished(params, false)
            }
        }
    }

    override fun onStopJob(params: JobParameters): Boolean {
        current = null
        JunctionDownloads.get(application).cancel(automaticOnly = true)
        return false
    }
}
