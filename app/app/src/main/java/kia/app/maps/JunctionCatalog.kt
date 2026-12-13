package kia.app.maps

import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.time.LocalDate
import kia.app.navigation.domain.JunctionPackages
import org.json.JSONObject

internal data class MapRegion(val id: String, val name: String) {
    companion object {
        val all = listOf(
            MapRegion("kz", "Казахстан"),
            MapRegion("ru-central", "Центральный округ"),
            MapRegion("ru-south", "Южный округ"),
            MapRegion("ru-volga", "Приволжский округ"),
            MapRegion("ru-ural", "Уральский округ"),
            MapRegion("ru-siberia", "Сибирский округ"),
            MapRegion("ru-northwest", "Северо-Западный округ"),
            MapRegion("ru-caucasus", "Северо-Кавказский округ"),
            MapRegion("ru-fareast", "Дальневосточный округ"),
        )
    }
}

internal data class MapEdition(val region: MapRegion, val date: LocalDate, val bytes: Long, val count: Int, val sha: String) {
    val filename get() = region.id + "-" + sha.take(16) + ".bin"

    fun json(): JSONObject = JSONObject().put("id", region.id).put("date", date.toString())
        .put("size", bytes).put("count", count).put("sha256", sha)

    companion object {
        fun parse(obj: JSONObject): MapEdition {
            val region = MapRegion.all.single { it.id == obj.getString("id") }
            val bytes = obj.getLong("size")
            val count = obj.getInt("count")
            val sha = obj.getString("sha256")
            require(count > 0 && bytes in 16L + 12 + count * 10L..64L * 1024 * 1024)
            require(sha.matches(Regex("[0-9a-f]{64}")))
            return MapEdition(region, LocalDate.parse(obj.getString("date")), bytes, count, sha)
        }

        /** Cached metadata only. A download always rechecks the server catalog. */
        fun localCatalog(context: android.content.Context): Map<MapRegion, MapEdition> {
            val prefs = context.createDeviceProtectedStorageContext().getSharedPreferences("junctions", android.content.Context.MODE_PRIVATE)
            val cached = prefs.getString("catalog", null)
            return cached?.let { runCatching { catalog(it) }.getOrNull() } ?: runCatching {
                context.assets.open("junction_catalog.json").bufferedReader().use { catalog(it.readText()) }
            }.getOrDefault(emptyMap())
        }

        fun catalog(raw: String): Map<MapRegion, MapEdition> {
            val obj = JSONObject(raw)
            require(obj.getInt("format") == 1)
            val list = obj.getJSONArray("packages")
            require(list.length() in 1..MapRegion.all.size)
            return (0 until list.length()).map { parse(list.getJSONObject(it)) }.associateBy { it.region }
                .also { require(it.size == list.length()) }
        }
    }
}

/** A single writer stages in the destination directory. Existing readers can finish on the old inode. */
internal class MapStore(private val directory: File) {
    fun file(region: MapRegion) = File(directory, region.id + ".bin")
    fun installed() = MapRegion.all.map(::file).filter { it.isFile }

    fun install(edition: MapEdition, input: InputStream, progress: (Long) -> Unit) {
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Не удалось открыть папку карт")
        val staged = File(directory, "incoming.part")
        try {
            if (staged.exists() && !staged.delete()) throw IOException("Не удалось очистить временный файл")
            if (directory.usableSpace < edition.bytes + 1024 * 1024) throw IOException("Недостаточно места для карты")
            val hash = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            staged.outputStream().use { out ->
                while (true) {
                    val n = input.read(buffer)
                    if (n == -1) break
                    total += n
                    if (total > edition.bytes) throw IOException("Размер карты не совпал")
                    out.write(buffer, 0, n)
                    hash.update(buffer, 0, n)
                    progress(total)
                }
                out.fd.sync()
            }
            val digest = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            if (total != edition.bytes || digest != edition.sha || JunctionPackages.validate(staged) != edition.count)
                throw IOException("Файл карты не прошёл проверку")
            progress(total)
            if (!staged.renameTo(file(edition.region))) throw IOException("Не удалось заменить карту")
        } finally {
            staged.delete()
        }
    }
}
