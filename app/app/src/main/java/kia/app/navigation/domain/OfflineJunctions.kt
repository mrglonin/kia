package kia.app.navigation.domain

import java.io.Reader
import kotlin.math.*

internal data class OfflinePoint(val lat: Double, val lon: Double)

/** Метры от начала маршрута. Прямо = 1, налево = 2, направо = 4. */
internal data class OfflineCrossing(val along: Double, val mask: Int, val direction: Int)

private const val RADIUS = 9.0
private const val MAX_STEP = 200.0 // На длинной хорде прореженного маршрута положение дороги неизвестно.
private const val NORTH = 111_180.0
private fun east(lat: Double) = 111_320.0 * cos(Math.toRadians(lat))
private fun OfflinePoint.valid() = lat in -85.0..85.0 && lon in -180.0..180.0
private fun OfflinePoint.dx(b: OfflinePoint) = (b.lon - lon) * east((lat + b.lat) / 2)
private fun OfflinePoint.dy(b: OfflinePoint) = (b.lat - lat) * NORTH
private fun angle(x: Double, y: Double) = Math.toDegrees(atan2(x, y))
private fun delta(a: Double, b: Double) = Math.IEEEremainder(a - b, 360.0)

private data class Hit(val along: Double, val offset: Double, val heading: Double)

private fun project(p: OfflinePoint, a: OfflinePoint, b: OfflinePoint, start: Double): Hit? {
    val x = a.dx(b)
    val y = a.dy(b)
    val px = (p.lon - a.lon) * east((a.lat + b.lat) / 2)
    val py = a.dy(p)
    val t = ((x * px + y * py) / (x * x + y * y)).coerceIn(0.0, 1.0)
    val offset = hypot(px - t * x, py - t * y)
    return if (offset <= RADIUS) Hit(start + t * hypot(x, y), offset, angle(x, y)) else null
}

internal class OfflineRoute(
    private val points: List<OfflinePoint>,
    private val at: DoubleArray,
    val crossings: List<OfflineCrossing>,
) {
    val length = at.lastOrNull() ?: 0.0

    /** На стоянке курс GPS ненадёжен. На петле нельзя выбирать первый проезд по умолчанию. */
    fun progress(position: OfflinePoint, heading: Float, speedKmh: Int): Double? {
        if (!position.valid() || (!heading.isNaN() && heading !in 0f..360f)) return null
        var best: Hit? = null
        var first = Double.POSITIVE_INFINITY
        var nearest = Double.POSITIVE_INFINITY
        for (i in 1 until points.size) {
            val hit = project(position, points[i - 1], points[i], at[i - 1]) ?: continue
            if (at[i] - at[i - 1] > MAX_STEP) return null
            nearest = min(nearest, hit.offset)
            if (speedKmh >= 5 && !heading.isNaN() && abs(delta(heading.toDouble(), hit.heading)) > 35) continue
            first = min(first, hit.along)
            if (hit.along - first > 2 * RADIUS) return null
            if (best == null || hit.offset < best.offset) best = hit
        }
        // Не перескакивать с ближайшей дороги на соседнюю из-за несовпадения курса.
        return best?.takeIf { it.offset <= nearest + 2.0 }?.along
    }
}

/** Только простые двусторонние перекрёстки. Лучи от узла, по часовой стрелке от севера. */
internal class OfflineJunctions private constructor(private val cells: Map<Long, List<Node>>) {
    private class Node(val point: OfflinePoint, val arms: List<Double>)

    companion object {
        private fun cell(degrees: Double) = floor(degrees * 1000).toInt()
        private fun key(y: Int, x: Int) = y * 1_000_000L + x

        fun read(reader: Reader): OfflineJunctions {
            val cells = HashMap<Long, MutableList<Node>>()
            reader.buffered().lineSequence().forEach { line ->
                if (line.isBlank() || line.trimStart().startsWith('#')) return@forEach
                val fields = line.split('\t')
                if (fields.size !in 5..6) return@forEach
                val values = fields.map { it.toDoubleOrNull() ?: return@forEach }
                val p = OfflinePoint(values[0], values[1])
                val arms = values.drop(2)
                if (!p.valid() || arms.any { it !in 0.0..<360.0 }) return@forEach
                cells.getOrPut(key(cell(p.lat), cell(p.lon))) { ArrayList() }.add(Node(p, arms))
            }
            return OfflineJunctions(cells)
        }
    }

    fun match(points: List<OfflinePoint>): OfflineRoute {
        val path = ArrayList<OfflinePoint>(points.size)
        for (p in points) {
            val prev = path.lastOrNull()
            if (!p.valid() || (prev != null && abs(p.lon - prev.lon) > 180)) {
                return OfflineRoute(emptyList(), doubleArrayOf(), emptyList())
            }
            if (prev == null || hypot(prev.dx(p), prev.dy(p)) > 0.01) path.add(p)
        }
        val at = DoubleArray(path.size)
        val hits = HashMap<Node, MutableList<Hit>>()
        for (i in 1 until path.size) {
            val a = path[i - 1]
            val b = path[i]
            val step = hypot(a.dx(b), a.dy(b))
            at[i] = at[i - 1] + step
            if (step > MAX_STEP) continue
            val h = RADIUS / NORTH
            val w = RADIUS / east((a.lat + b.lat) / 2)
            val cols = cell(min(a.lon, b.lon) - w)..cell(max(a.lon, b.lon) + w)
            for (y in cell(min(a.lat, b.lat) - h)..cell(max(a.lat, b.lat) + h)) {
                for (x in cols) for (node in cells[key(y, x)] ?: continue) {
                    val hit = project(node.point, a, b, at[i - 1]) ?: continue
                    hits.getOrPut(node) { ArrayList() }.add(hit)
                }
            }
        }

        // Соседние отрезки дают несколько проекций одного узла. Новый проезд считаем отдельно.
        val found = ArrayList<OfflineCrossing>()
        for ((node, visits) in hits) {
            val nearest = visits.minOf { it.offset }
            var start = 0
            while (start < visits.size) {
                var end = start + 1
                while (end < visits.size && visits[end].along - visits[end - 1].along <= 2 * RADIUS) end++
                val best = visits.subList(start, end).minBy { it.offset }
                if (best.offset <= nearest + 2.0) crossing(node, best.along, path, at)?.let(found::add)
                start = end
            }
        }
        found.sortBy { it.along }
        val unique = found.filterIndexed { i, c ->
            (i == 0 || c.along - found[i - 1].along > 2 * RADIUS) &&
                (i == found.lastIndex || found[i + 1].along - c.along > 2 * RADIUS)
        }
        return OfflineRoute(path, at, unique)
    }

    private fun crossing(node: Node, s: Double, path: List<OfflinePoint>, at: DoubleArray): OfflineCrossing? {
        fun sample(d: Double): OfflinePoint? {
            val index = at.binarySearch(d)
            if (index >= 0) return path[index]
            val i = -index - 1
            if (i == 0 || i == path.size || at[i] - at[i - 1] > MAX_STEP) return null
            val t = (d - at[i - 1]) / (at[i] - at[i - 1])
            val a = path[i - 1]
            val b = path[i]
            return OfflinePoint(a.lat + t * (b.lat - a.lat), a.lon + t * (b.lon - a.lon))
        }
        fun bearing(start: Double, end: Double): Double? {
            val a = sample(s + start) ?: return null
            val b = sample(s + end) ?: return null
            val x = a.dx(b)
            val y = a.dy(b)
            if (hypot(x, y) < 16) return null
            return angle(x, y)
        }
        val approach = bearing(-23.0, -5.0) ?: return null
        val departure = bearing(5.0, 23.0) ?: return null
        fun arm(course: Double) = node.arms.indices.singleOrNull { abs(delta(node.arms[it], course)) < 23 }
        val incoming = arm(approach + 180) ?: return null
        val outgoing = arm(departure) ?: return null
        if (incoming == outgoing) return null
        fun side(course: Double): Int {
            val turn = delta(course, approach)
            return when {
                abs(turn) < 28 -> 1
                turn < -42 && turn > -135 -> 2
                turn > 42 && turn < 135 -> 4
                else -> 0
            }
        }
        var mask = 0
        for (i in node.arms.indices) {
            if (i == incoming) continue
            val bit = side(node.arms[i])
            if (bit == 0 || (mask and bit) != 0) return null
            mask = mask or bit
        }
        val direction = side(node.arms[outgoing])
        if (side(departure) != direction) return null
        return OfflineCrossing(s, mask, direction)
    }
}
