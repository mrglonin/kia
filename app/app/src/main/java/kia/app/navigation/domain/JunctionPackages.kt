package kia.app.navigation.domain

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.min
import kotlin.math.round

/** KJX1. Полная проверка при установке, при построении читаются только страницы вдоль маршрута. */
internal object JunctionPackages {
    private const val MAGIC = 0x31584A4B // KJX1 little-endian
    private const val HEADER = 16
    private const val INDEX_ENTRY = 12
    private const val NODE = 10
    private const val CELL = 50_000 // микроградусы
    private const val MAX_SELECTED = 16_384
    private const val NO_ARM = 4095

    private fun cellId(y: Int, x: Int) = y * 10_000 + x

    /** Файл открыт один раз, поэтому при атомарной замене индекс и данные относятся к одной версии. */
    fun validate(file: File): Int = RandomAccessFile(file, "r").use { input ->
        try {
            Layer(input).validate()
        } catch (bad: IllegalArgumentException) {
            throw IOException("Некорректная структура карты перекрёстков", bad)
        }
    }

    fun match(files: List<File>, points: List<OfflinePoint>, fallback: () -> OfflineJunctions): OfflineRoute {
        if (files.isEmpty()) return fallback().match(points)
        val fine = HashSet<Long>()
        val tiles = sortedSetOf<Int>()
        OfflineJunctions.routeCells(points) { y, x ->
            fine.add(OfflineJunctions.key(y, x))
            tiles.add(cellId(Math.floorDiv(y, CELL / 1000), Math.floorDiv(x, CELL / 1000)))
        }
        val nodes = HashMap<OfflinePoint, List<Double>>()
        fun merge(p: OfflinePoint, arms: List<Double>) {
            // Соседние пакеты могут пересекаться. При конфликте направлений пропускаем узел.
            val existing = nodes[p]
            nodes[p] = if (existing == null || existing == arms) arms else emptyList()
        }
        var hasKz = false
        for (file in files) {
            val batch = Batch(fine)
            try {
                RandomAccessFile(file, "r").use { input ->
                    val layer = Layer(input)
                    for (id in tiles) {
                        val tile = layer.find(id) ?: continue
                        layer.read(tile, batch)
                    }
                }
            } catch (_: IOException) {
                continue // Удаление либо недоступное хранилище.
            } catch (_: IllegalArgumentException) {
                continue // Не оставляем даже те узлы повреждённого пакета, которые успели прочитать.
            }
            if (file.name == "kz.bin") hasKz = true
            for ((point, arms) in batch.nodes) {
                merge(point, arms)
                if (nodes.size > MAX_SELECTED) return OfflineJunctions.fromNodes(emptyMap()).match(points)
            }
        }
        if (!hasKz) {
            val base = fallback()
            if (nodes.isEmpty()) return base.match(points)
            base.forCells(fine) { point, arms ->
                val rounded = OfflinePoint(round(point.lat * 1e6) / 1e6, round(point.lon * 1e6) / 1e6)
                merge(rounded, arms)
            }
        }
        return OfflineJunctions.fromNodes(nodes).match(points)
    }

    /** Сохраняем только узлы нужных тысячных долей градуса, даже в плотной городской ячейке. */
    private class Batch(private val fine: Set<Long>) {
        val nodes = HashMap<OfflinePoint, List<Double>>()

        fun offer(lat: Int, lon: Int, a: Int, b: Int, c: Int, d: Int) {
            val point = OfflinePoint(lat / 1e6, lon / 1e6)
            if (OfflineJunctions.key(point) !in fine) return
            require(nodes.size < MAX_SELECTED)
            nodes[point] = if (d == NO_ARM) listOf(a / 10.0, b / 10.0, c / 10.0)
                else listOf(a / 10.0, b / 10.0, c / 10.0, d / 10.0)
        }
    }

    /** Буфер на одну страницу, без выделения массива размером с пакет или его индекс. */
    private class Page(
        private val input: RandomAccessFile,
        private val start: Long,
        private val width: Int,
        private val count: Int,
    ) {
        private val size = 1024
        private val data = ByteBuffer.allocate(width * size).order(ByteOrder.LITTLE_ENDIAN)
        private var first = -size

        operator fun get(i: Int): ByteBuffer {
            require(i in 0 until count)
            if (i < first || i >= first + size) {
                first = (i / size) * size
                input.seek(start + first.toLong() * width)
                input.readFully(data.array(), 0, min(size, count - first) * width)
            }
            data.position((i - first) * width)
            return data
        }
    }

    private class Tile(val y: Int, val x: Int, val first: Int, val end: Int) {
        val id = cellId(y, x)
    }

    private class Layer(input: RandomAccessFile) {
        private val cells: Int
        private val total: Int
        private val index: Page
        private val nodes: Page

        init {
            val header = ByteBuffer.allocate(HEADER).order(ByteOrder.LITTLE_ENDIAN)
            input.readFully(header.array())
            require(header.int == MAGIC && header.int == CELL)
            cells = header.int
            total = header.int
            require(cells in 1..total && cells <= 3401 * 7200)
            val payload = HEADER + cells.toLong() * INDEX_ENTRY
            require(input.length() == payload + total.toLong() * NODE)
            index = Page(input, HEADER.toLong(), INDEX_ENTRY, cells)
            nodes = Page(input, payload, NODE, total)
        }

        private fun tile(i: Int): Tile {
            val entry = index[i]
            val y = entry.short.toInt()
            val x = entry.short.toInt()
            val first = entry.int
            val count = entry.int
            require(y in -1700..1700 && x in -3600..3599)
            require(count in 1..65_536 && first in 0..(total - count))
            require(i != 0 || first == 0)
            require(i != cells - 1 || first + count == total)
            return Tile(y, x, first, first + count)
        }

        private fun adjacent(a: Tile, b: Tile) {
            require(a.id < b.id && a.end == b.first)
        }

        fun validate(): Int {
            var previous: Tile? = null
            for (i in 0 until cells) {
                val t = tile(i)
                if (previous != null) adjacent(previous, t)
                read(t, null)
                previous = t
            }
            return total
        }

        /** Бинарный поиск по знаковым индексам ячеек, включая западное полушарие. */
        fun find(id: Int): Tile? {
            var from = 0
            var to = cells
            while (from < to) {
                val mid = (from + to) ushr 1
                val t = tile(mid)
                when {
                    t.id < id -> from = mid + 1
                    t.id > id -> to = mid
                    else -> {
                        if (mid > 0) adjacent(tile(mid - 1), t)
                        if (mid < cells - 1) adjacent(t, tile(mid + 1))
                        return t
                    }
                }
            }
            return null
        }

        fun read(t: Tile, batch: Batch?) {
            var previous = -1L
            for (i in t.first until t.end) {
                val row = nodes[i]
                val dy = row.short.toInt() and 0xffff
                val dx = row.short.toInt() and 0xffff
                val order = dy.toLong() * CELL + dx
                require(dy < CELL && dx < CELL && order > previous)
                previous = order
                val lat = t.y * CELL + dy
                val lon = t.x * CELL + dx
                require(lat in -85_000_000..85_000_000)
                val packed = (row.int.toLong() and 0xffffffffL) or ((row.short.toLong() and 0xffffL) shl 32)
                val a = (packed and 4095).toInt()
                val b = ((packed ushr 12) and 4095).toInt()
                val c = ((packed ushr 24) and 4095).toInt()
                val d = (packed ushr 36).toInt()
                require(a < b && b < c && c < 3600 && (d == NO_ARM || d in (c + 1)..3599))
                batch?.offer(lat, lon, a, b, c, d)
            }
        }
    }
}
