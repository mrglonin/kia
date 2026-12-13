package kia.app.navigation.domain

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class OfflineJunctionsTest {
    private fun point(east: Int, north: Int) = OfflinePoint(north / 111_180.0, east / 111_320.0)
    private fun node(east: Int = 0, north: Int = 0, arms: String = "0 90 180 270"): String =
        with(point(east, north)) { "$lat\t$lon\t" + arms.replace(' ', '\t') }
    private fun map(vararg lines: String) = OfflineJunctions.read(lines.joinToString("\n").reader())
    private val south = point(0, -60)
    private val north = point(0, 60)
    private val center = point(0, 0)
    private val straight = listOf(south, north)

    @Test fun oppositeApproachesAndNorthWrap() {
        val junctions = map(node(arms = "359.5 90.5 180.5"))
        val route = junctions.match(straight)
        val cross = route.crossings.single()
        assertEquals(60.0, cross.along, 0.01)
        assertEquals(5, cross.mask)
        assertEquals(1, cross.direction)
        assertEquals(3, junctions.match(straight.reversed()).crossings.single().mask)
        assertEquals(60.0, route.progress(center, 359f, 40)!!, 0.01)
        assertNull(route.progress(center, 180f, 40))
        assertNotNull(route.progress(center, 180f, 0))
    }

    @Test fun turnsUseTheOutgoingArmAndDoNotInventAStraightBranch() {
        val junctions = map(node(arms = "90 180 270"))
        for (x in listOf(-50, 50)) {
            val route = junctions.match(listOf(south, center, center, point(x, 0)))
            val turn = route.crossings.single()
            assertEquals(110.0, route.length, 0.1)
            assertEquals(6, turn.mask)
            assertEquals(if (x < 0) 2 else 4, turn.direction)
            assertEquals(100.0, route.progress(point(x * 4 / 5, 1), if (x < 0) 270f else 90f, 20)!!, 0.1)
        }
        assertTrue(junctions.match(straight).crossings.isEmpty())
        assertTrue(map(node()).match(listOf(south, center, south)).crossings.isEmpty())
    }

    @Test fun ambiguousOrUnsupportedArmsAndNearbyNodesAreNotGuessed() {
        for (arms in listOf("0 10 180", "0 35 180", "0 90 110 180", "0 165 195")) {
            assertTrue(arms, map(node(arms = arms)).match(straight).crossings.isEmpty())
        }
        assertTrue(map(node(-4), node(4)).match(straight).crossings.isEmpty())
        assertTrue(map(node(north = 40), node(north = -40)).match(straight).crossings.isEmpty())
        assertTrue(map(node(10)).match(straight).crossings.isEmpty())
        assertEquals(1, map(node(-8)).match(straight).crossings.size)
    }

    @Test fun invalidPointsDoNotJoinTwoPartsAndSparseChordsCannotConfirmAPosition() {
        val invalid = OfflinePoint(Double.NaN, 0.0)
        val junctions = map("# test", "", "bad", "NaN\t0\t0\t90\t180", node(arms = "0 180 360"),
            node(arms = "0 90 NaN"), node(arms = "0 90 180 270 320"), node())
        val route = junctions.match(straight)
        assertEquals(1, route.crossings.size)
        assertNull(route.progress(invalid, 0f, 10))
        assertNull(route.progress(center, Float.POSITIVE_INFINITY, 10))
        assertNull(route.progress(point(10, 0), 0f, 10))
        assertNull(route.progress(point(0, 80), 0f, 10))
        for (path in listOf(emptyList(), listOf(south, south), listOf(south, invalid, north),
            listOf(point(0, -180), north))) {
            val bad = junctions.match(path)
            assertTrue(bad.crossings.isEmpty())
            assertNull(bad.progress(center, Float.NaN, 30))
        }
    }

    @Test fun repeatedVisitsRequireAnUnambiguousHeading() {
        val junctions = map(node())
        val back = junctions.match(listOf(south, north, south))
        assertEquals(2, back.crossings.size)
        assertNull(back.progress(center, Float.NaN, 20))
        assertNull(back.progress(center, 0f, 0))
        assertEquals(60.0, back.progress(center, 0f, 20)!!, 0.1)
        assertEquals(180.0, back.progress(center, 180f, 20)!!, 0.1)
        val loop = junctions.match(listOf(south, north, point(40, 60), point(40, -60), south, north))
        assertEquals(2, loop.crossings.size)
        assertNull(loop.progress(center, 0f, 20))
    }

    @Test fun aParallelReturnRoadDoesNotInheritTheIntersection() {
        val route = map(node()).match(listOf(south, north, point(7, 60), point(7, -60)))
        assertEquals(60.0, route.crossings.single().along, 0.1)
        assertNull(route.progress(point(3, 0), Float.NaN, 30))
        assertNull(route.progress(center, 180f, 30))
        assertEquals(187.0, route.progress(point(7, 0), 180f, 30)!!, 0.1)
    }

    @Test fun publicAtyrauExampleInBothDirections() {
        val junctions = File("src/main/assets/atyrau_junctions.tsv").bufferedReader().use { OfflineJunctions.read(it) }
        // Synthetic polyline interpolated on public roads. © OpenStreetMap contributors, ODbL 1.0
        // https://www.openstreetmap.org/copyright
        val points = listOf(
            OfflinePoint(47.1119100, 51.8930460), OfflinePoint(47.1116710, 51.8930920),
            OfflinePoint(47.1114321, 51.8931379), OfflinePoint(47.1111931, 51.8931839),
            OfflinePoint(47.1109541, 51.8932298), OfflinePoint(47.1106969, 51.8932799),
            OfflinePoint(47.1104397, 51.8933300), OfflinePoint(47.1102384, 51.8933692),
            OfflinePoint(47.1100370, 51.8934084), OfflinePoint(47.1097487, 51.8934708),
            OfflinePoint(47.1094604, 51.8935331), OfflinePoint(47.1091721, 51.8935955),
            OfflinePoint(47.1088967, 51.8936528), OfflinePoint(47.1086213, 51.8937100),
            OfflinePoint(47.1083459, 51.8937673), OfflinePoint(47.1080705, 51.8938245),
            OfflinePoint(47.1077951, 51.8938818), OfflinePoint(47.1075565, 51.8939324),
            OfflinePoint(47.1073179, 51.8939830), OfflinePoint(47.1070839, 51.8940326),
            OfflinePoint(47.1068019, 51.8940916), OfflinePoint(47.1065199, 51.8941507),
            OfflinePoint(47.1062379, 51.8942097), OfflinePoint(47.1062656, 51.8945352),
            OfflinePoint(47.1062934, 51.8948606), OfflinePoint(47.1063211, 51.8951861),
            OfflinePoint(47.1063488, 51.8955116),
        )
        // Remove vertices at the first five crossings and shift the entire polyline by about 2 m.
        val sparse = points.filterIndexed { i, _ -> i !in listOf(4, 8, 11, 16, 19) }
            .map { it.copy(lon = it.lon + 0.000026) }
        val distances = listOf(107.2, 210.0, 307.2, 461.9, 541.8, 636.8)
        for (path in listOf(points, sparse)) {
            val forward = junctions.match(path)
            val reverse = junctions.match(path.reversed())
            assertEquals(736.2, forward.length, 0.5)
            assertEquals(forward.length, reverse.length, 0.01)
            assertEquals(listOf(3, 3, 7, 5, 5, 7), forward.crossings.map { it.mask })
            assertEquals(listOf(7, 3, 3, 7, 5, 5), reverse.crossings.map { it.mask })
            assertEquals(listOf(1, 1, 1, 1, 1, 2), forward.crossings.map { it.direction })
            assertEquals(listOf(4, 1, 1, 1, 1, 1), reverse.crossings.map { it.direction })
            assertEquals(307.2, forward.progress(points[11], 172f, 30)!!, 0.6)
            assertEquals(429.0, reverse.progress(points[11], 352f, 30)!!, 0.6)
            assertNull(forward.progress(points[11], 352f, 30))
            for ((i, d) in distances.withIndex()) {
                assertEquals(d, forward.crossings[i].along, 0.6)
                assertEquals(reverse.length - d, reverse.crossings[5 - i].along, 0.6)
            }
        }
    }
}
