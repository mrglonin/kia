package kia.app.navigation.domain

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JunctionPackagesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val right = bytes("00 40 38 08 f7 ff") // 0, 90, 180, absent
    private val left = bytes("00 80 70 8c fa ff") // 0, 180, 270, absent
    private val all = bytes("00 40 38 08 c7 a8") // 0, 90, 180, 270
    private val empty = OfflineJunctions.read("".reader())

    private fun bytes(hex: String) = hex.split(" ").map { it.toInt(16).toByte() }.toByteArray()
    private fun file(name: String, bytes: ByteArray) = tmp.newFile(name).apply { writeBytes(bytes) }
    private fun path(lat: Double = 0.0, lon: Double = 0.0) =
        listOf(OfflinePoint(lat - 0.0005, lon), OfflinePoint(lat + 0.0005, lon))
    private fun match(files: List<File>, points: List<OfflinePoint> = path()) =
        JunctionPackages.match(files, points) { empty }

    private fun data(vararg tiles: Pair<Int, Int>, arms: ByteArray = right): ByteArray {
        val out = ByteBuffer.allocate(16 + tiles.size * 22).order(ByteOrder.LITTLE_ENDIAN)
        out.put("KJX1".toByteArray()).putInt(50_000).putInt(tiles.size).putInt(tiles.size)
        for ((i, tile) in tiles.withIndex())
            out.putShort(tile.first.toShort()).putShort(tile.second.toShort()).putInt(i).putInt(1)
        for (tile in tiles) out.putInt(0).put(arms)
        return out.array()
    }

    @Test fun byteForBytePythonFixtureAndInstalledKzSupersedeEmbeddedMap() {
        // Independently packed with Python struct.pack("<4sIIIhhIIHH", ...) and six bearing bytes.
        val kz = file("kz.bin", bytes(
            "4b 4a 58 31 50 c3 00 00 01 00 00 00 01 00 00 00 ae 03 0d 04 00 00 00 00 01 00 00 00 f8 2a f8 a7 00 40 38 08 f7 ff"))
        assertEquals(1, JunctionPackages.validate(kz))
        val route = path(47.111, 51.893)
        for ((p, mask) in listOf(route to 5, route.reversed() to 3)) {
            val crossing = JunctionPackages.match(listOf(kz), p) { error("unnecessary TSV") }.crossings.single()
            assertEquals(mask, crossing.mask)
            assertEquals(55.59, crossing.along, 0.01)
        }
    }

    @Test fun adjacentTilesAndNegativeLongitudesAreIncludedEvenIfTheRouteNeverEntersTheirCell() {
        val map = file("ru-fareast.bin", data(0 to -1, 0 to 1))
        for (lon in listOf(-0.05, 0.05)) {
            assertEquals(5, match(listOf(map), path(lon = lon - 0.00005)).crossings.single().mask)
            assertTrue(match(listOf(map), path(lon = lon - 0.0001)).crossings.isEmpty())
        }
    }

    @Test fun crossesAntimeridianByShortArcInBothDirections() {
        val file = file("ru-fareast.bin", data(1300 to -3600, arms = all))
        val a = OfflinePoint(65.0, 179.999)
        val b = OfflinePoint(65.0, -179.999)
        for ((points, heading) in listOf(listOf(a, b) to 90f, listOf(b, a) to 270f)) {
            val route = match(listOf(file), points)
            assertEquals(94.1, route.length, 0.2)
            val turn = route.crossings.single()
            assertEquals(1, turn.direction)
            assertEquals(7, turn.mask)
            assertEquals(47.05, turn.along, 0.1)
            for (lon in listOf(180.0, -180.0)) {
                assertEquals(turn.along, route.progress(OfflinePoint(65.0, lon), heading, 40)!!, 0.01)
            }
        }
        val through = match(listOf(file), listOf(a, OfflinePoint(65.0, 180.0), OfflinePoint(65.0005, 180.0)))
        assertEquals(2, through.crossings.single().direction)
        assertTrue(match(listOf(file), listOf(a, b.copy(lon = -179.98))).crossings.isEmpty())
    }

    @Test fun overlappingPackagesMergeOnlyOnAgreementAndNeverRetainOldData() {
        val one = file("ru-ural.bin", data(0 to 0))
        val two = file("ru-volga.bin", data(0 to 0))
        assertEquals(5, match(listOf(one, two)).crossings.single().mask)
        val staging = file("next.tmp", data(0 to 0, arms = left))
        Files.move(staging.toPath(), two.toPath(), StandardCopyOption.REPLACE_EXISTING)
        assertTrue(match(listOf(one, two)).crossings.isEmpty())
        assertTrue(match(listOf(two, one)).crossings.isEmpty())
        assertTrue(one.delete())
        assertEquals(3, match(listOf(one, two)).crossings.single().mask)
    }

    @Test fun missingAndDamagedKzRetainAtyrauAndAnIndependentRussianPackage() {
        val kz = file("kz.bin", data(0 to 0).copyOf(20))
        val other = file("ru-south.bin", data(1 to 1, arms = all))
        val base = OfflineJunctions.read("0\t0\t0\t180\t270".reader())
        fun checkFallback() {
            assertEquals(3, JunctionPackages.match(listOf(kz, other), path()) { base }.crossings.single().mask)
            assertEquals(7, JunctionPackages.match(listOf(kz, other), path(0.05, 0.05)) { base }.crossings.single().mask)
        }
        checkFallback()
        assertTrue(kz.delete())
        checkFallback()
    }

    @Test fun checkSignedOrderAndRecordOffsetsAcrossSeveralPages() {
        val map = file("ru-central.bin", data(*(-1100..1100).map { 1000 to it }.toTypedArray()))
        assertEquals(2201, JunctionPackages.validate(map))
        for (x in listOf(-1100, -77, -76, 0, 947, 948, 1100)) {
            assertEquals(5, match(listOf(map), path(50.0, x * 0.05)).crossings.single().mask)
        }
        assertTrue(match(listOf(map), path(50.0, 60.0)).crossings.isEmpty())
    }

    @Test fun fullValidationRejectsCorruptHeaderIndexCellOffsetsOrderAndBearings() {
        val file = tmp.newFile("bad.bin")
        val valid = data(0 to 0, 0 to 1)
        val twoInOne = valid.copyOf(28) + valid.copyOfRange(40, 60)
        ByteBuffer.wrap(twoInOne).order(ByteOrder.LITTLE_ENDIAN).putInt(8, 1).putInt(24, 2)
        for (invalid in listOf(
            byteArrayOf(), valid.copyOf(59), valid + 0, data(), data(0 to 0, 0 to 0),
            data(0 to 1, 0 to 0), data(0 to 3600), data(-1701 to 0), twoInOne,
            valid.copyOf().apply { this[0] = 0 }, valid.copyOf().apply { this[4] = 1 },
            valid.copyOf().apply { this[20] = 1 }, valid.copyOf().apply { this[24] = 0 },
            valid.copyOf().apply { this[32] = 0 }, valid.copyOf().apply { this[39] = -1 },
            valid.copyOf().apply { this[41] = -1 }, valid.copyOf().apply { this[43] = -1 },
            valid.copyOf().apply { this[59] = -30 }, data(0 to 0, arms = ByteArray(6)),
            data(0 to 0, arms = bytes("ff 0f 00 00 00 00")),
        )) {
            file.writeBytes(invalid)
            assertThrows(IOException::class.java) { JunctionPackages.validate(file) }
        }
        twoInOne[38] = 1
        file.writeBytes(twoInOne)
        assertEquals(2, JunctionPackages.validate(file))
    }

    @Test fun invalidLaterRecordRejectsEntireSelectedPackage() {
        val corrupt = data(0 to 0, 0 to 1).apply { this[59] = -30 }
        val map = file("kz.bin", corrupt)
        assertTrue(match(listOf(map), path() + path(lon = 0.05)).crossings.isEmpty())
    }
}
