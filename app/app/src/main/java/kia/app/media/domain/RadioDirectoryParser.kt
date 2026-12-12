package kia.app.media.domain

import java.util.Locale
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot

/** Город справочника: [page] — его страница в Радиопедии. */
internal data class RadioCity(val name: String, val lat: Double, val lon: Double, val page: String)

/** Выбор города и разбор вики-таблицы «частота — станция». Без Android, чтобы проверять обычными тестами. */
internal object RadioDirectoryParser {
    /** Дальше городской передатчик уже не слышно, а на той же частоте может быть другая станция. */
    private const val MAX_KM = 70.0
    /** Между соседними городами список не должен переключаться туда-сюда. */
    private const val SWITCH_MARGIN_KM = 5.0
    private const val KM_PER_DEGREE = 111.2
    private const val MIN_MHZ = 87.0
    private const val MAX_MHZ = 108.5

    private val FREQUENCY = Regex("""^(\d{2,3}[.,]\d{1,2})(?!\d)""")
    private val SPAN = Regex("""rowspan\s*=\s*"?\s*(\d{1,2})""", RegexOption.IGNORE_CASE)

    fun cities(tsv: String): List<RadioCity> = tsv.lineSequence().mapNotNull { line ->
        val f = line.split('\t')
        val lat = f.getOrNull(1)?.toDoubleOrNull()
        val lon = f.getOrNull(2)?.toDoubleOrNull()
        if (f.size != 4 || lat == null || lon == null) null else RadioCity(f[0], lat, lon, f[3])
    }.toList()

    fun nearest(cities: List<RadioCity>, lat: Double, lon: Double, currentPage: String?): RadioCity? {
        val best = cities.minByOrNull { km(it, lat, lon) }?.takeIf { km(it, lat, lon) <= MAX_KM } ?: return null
        val current = cities.firstOrNull { it.page == currentPage } ?: return best
        return if (km(current, lat, lon) <= km(best, lat, lon) + SWITCH_MARGIN_KM) current else best
    }

    private fun km(city: RadioCity, lat: Double, lon: Double): Double = KM_PER_DEGREE *
        hypot(city.lat - lat, (city.lon - lon) * cos((city.lat + lat) / 2 * PI / 180))

    /** Частота вида «101.4» → название. Частоты без действующей станции пропускаются. */
    fun stations(wikitext: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        val text = plain(wikitext)
        var at = text.indexOf("{|")
        while (at >= 0) {
            val end = text.indexOf("\n|}", at).let { if (it < 0) text.length else it }
            table(text.substring(at, end), out)
            at = text.indexOf("{|", end)
        }
        return out
    }

    private fun table(text: String, out: MutableMap<String, String>) {
        var frequencyColumn = -1
        var nameColumn = -1
        val spans = HashMap<Int, Pair<Int, String>>()
        for (row in text.split(Regex("""\n\|-[^\n]*"""))) {
            val cells = cells(row)
            if (cells.isEmpty()) continue
            if (cells.any { it.header }) {
                val names = cells.map { clean(it.text).lowercase(Locale.ROOT) }
                val frequency = names.indexOfFirst { it.startsWith("частота") }
                val name = names.indexOf("название")
                if (frequency >= 0 && name >= 0) { frequencyColumn = frequency; nameColumn = name; spans.clear() }
                continue
            }
            if (frequencyColumn < 0) continue
            val columns = columns(cells, spans)
            val mhz = FREQUENCY.find(clean(columns[frequencyColumn].orEmpty()))?.groupValues?.get(1)
                ?.replace(',', '.')?.toDoubleOrNull() ?: continue
            val name = stationName(clean(columns[nameColumn].orEmpty()))
            if (mhz < MIN_MHZ || mhz > MAX_MHZ || name.none(Char::isLetter)) continue
            out.putIfAbsent(String.format(Locale.US, "%.1f", mhz), name)
        }
    }

    /** Раскладывает ячейки по столбцам с учётом rowspan из строк выше. */
    private fun columns(cells: List<Cell>, spans: MutableMap<Int, Pair<Int, String>>): Map<Int, String> {
        val out = HashMap<Int, String>()
        val queue = ArrayDeque(cells)
        var column = 0
        while (queue.isNotEmpty() || spans.keys.any { it >= column }) {
            val held = spans[column]
            if (held != null) {
                out[column] = held.second
                if (held.first <= 1) spans.remove(column) else spans[column] = held.first - 1 to held.second
            } else if (queue.isNotEmpty()) {
                val cell = queue.removeFirst()
                out[column] = cell.text
                if (cell.rows > 1) spans[column] = cell.rows - 1 to cell.text
            }
            column++
        }
        return out
    }

    private class Cell(val header: Boolean, val text: String, val rows: Int)

    private fun cells(row: String): List<Cell> {
        val raw = ArrayList<Pair<Boolean, StringBuilder>>()
        for (line in row.lineSequence()) {
            val header = line.startsWith("!")
            if (header || (line.startsWith("|") && !line.startsWith("|+"))) {
                line.substring(1).split(if (header) "!!" else "||").forEach { raw.add(header to StringBuilder(it)) }
            } else raw.lastOrNull()?.second?.append(' ')?.append(line)
        }
        return raw.map { (header, value) ->
            val bar = value.indexOf("|")
            val attributes = if (bar < 0) "" else value.substring(0, bar)
            Cell(header, value.substring(bar + 1), SPAN.find(attributes)?.groupValues?.get(1)?.toIntOrNull() ?: 1)
        }
    }

    /** Убирает шаблоны, сноски и ссылки: внутри них бывает «|», который путается с границей ячейки. */
    private fun plain(text: String): String {
        var out = text.replace(Regex("""(?s)<!--.*?-->"""), "")
            .replace(Regex("""(?s)<ref[^>]*/>|<ref.*?</ref>"""), "")
        val template = Regex("""\{\{[^{}]*\}\}""")
        while (template.containsMatchIn(out)) out = template.replace(out, "")
        return out.replace(Regex("""\[\[(?:Файл|File|Изображение):[^\[\]]*]]""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\[\[(?:[^\[\]|]*\|)?([^\[\]|]*)]]"""), "$1")
            .replace(Regex("""\[https?://\S+\s*([^\]]*)]"""), "$1")
    }

    /** «Радио России / ГТРК Кубань» → «Радио России»: второе имя относится к местным включениям. */
    private fun stationName(value: String): String = value.substringBefore("/").replace("*", "").replace("]]", "")
        .removeSuffix(" Казахстан").replace('ı', 'i').trim()

    private fun clean(value: String): String = value
        .replace(Regex("""(?i)<br\s*/?>"""), " ")
        .replace(Regex("""<[^>]*>|'{2,}|[\x{200B}-\x{200F}\x{FEFF}]"""), "")
        .replace("&nbsp;", " ").replace('\u00A0', ' ').replace("&amp;", "&")
        .replace(Regex("""\s*\([^()]*\)"""), "")
        .replace(Regex("""\s+"""), " ").trim()
}
