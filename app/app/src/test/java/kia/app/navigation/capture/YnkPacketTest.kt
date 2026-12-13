package kia.app.navigation.capture

import org.junit.Assert.*
import org.junit.Test

class YnkPacketTest {
    private fun decode(text: String): DirectNavigationMessage =
        requireNotNull(YnkDecoder.read(requireNotNull(YnkDecoder.packet(text)))?.base)

    @Test fun nullableDurationPartsAreZeroAndDaysAreIncluded() {
        for ((part, minutes, expected) in listOf(
            Triple("null,null,0", 0, "00:00"),
            Triple("null,null,17", 17, "00:17"),
            Triple("null,2,null", 120, "02:00"),
            Triple("1,null,null", 1440, "24:00"),
            Triple("1,2,7", 1567, "26:07"),
            Triple("null,null,60", 60, "01:00"),
            Triple("1,23,60", 2880, "48:00"),
        )) {
            val (day, hour, minute) = part.split(',')
            val msg = decode("""{"day":$day,"hour":$hour,"minute":$minute,"value":"в пути","event":"Eta.TimeLeft"}""")
            assertEquals(DirectNavigationMessage.Kind.REMAINING_TIME, msg.kind)
            assertEquals(minutes, msg.value)
            assertEquals(expected, msg.text)
        }
    }

    @Test fun timeLeftAndArrivalKeepDifferentUnitsAndRules() {
        val eta = listOf(
            """{"value":1.2,"metric":"км","event":"Eta.DistanceLeft"}""",
            """{"day":null,"hour":null,"minute":7,"event":"Eta.TimeLeft"}""",
            """{"hour":0,"minute":15,"event":"Eta.ArrivalTime"}""",
        ).map(::decode)
        assertEquals(1200.0, eta[0].distanceMeters, 0.0)
        assertEquals(7, eta[1].value)
        assertEquals(DirectNavigationMessage.Kind.ARRIVAL_TIME, eta[2].kind)
        assertEquals("00:15", eta[2].text)
        assertNull(YnkDecoder.read("""{"event":"Eta.ArrivalTime","hour":23,"minute":60}"""))
        assertNull(YnkDecoder.read("""{"event":"Eta.ArrivalTime","hour":null,"minute":1}"""))
        assertNull(DirectNavDecoder.read("""{"event":"Eta.TimeLeft","hour":null,"minute":1}"""))
        assertNull(DirectNavDecoder.read("""{"event":"Eta.TimeLeft","hour":1,"minute":60}"""))
    }

    @Test fun invalidDurationIsNotReportedAsZero() {
        for (parts in listOf(
            """"day":null,"hour":null,"minute":null""",
            """"hour":0,"minute":"1.2"""",
            """"day":2147483647,"hour":2""",
            """"minute":61""",
            """"hour":-1""",
            """"value":"Неизвестно"""",
        )) {
            assertNull(parts, YnkDecoder.read("""{"event":"Eta.TimeLeft",$parts}"""))
        }
    }

    @Test fun explicitNullClearsTheRoundaboutExitButMissingValueDoesNot() {
        assertEquals(3, decode("""{"value":3,"event":"Maneuver.ExitNumber"}""").value)
        val clear = decode("""{"value":null,"event":"Maneuver.ExitNumber"}""")
        assertEquals(DirectNavigationMessage.Kind.EXIT_NUMBER, clear.kind)
        assertEquals(0, clear.value)
        assertNull(YnkDecoder.read("""{"event":"Maneuver.ExitNumber"}"""))
        assertNull(DirectNavDecoder.read("""{"value":null,"event":"Maneuver.ExitNumber"}"""))
    }

    @Test fun currentRouteStatePreventsTheFollowingRouteActiveFromClearingTheFinishFlag() {
        assertTrue(YnkRouteState.takesPriority("finished", 1000L, 1001L))
        assertTrue(YnkRouteState.takesPriority("rerouting", 1000L, 46000L))
        assertFalse(YnkRouteState.takesPriority("active", 1000L, 46001L))
        assertFalse(YnkRouteState.takesPriority("future", 1000L, 1001L))
        assertFalse(YnkRouteState.takesPriority("active", -1L, 1001L))
        assertFalse(YnkRouteState.takesPriority(null, -1L, 0L))
    }

    @Test fun onlyFreshGuidanceAcceptsRouteGeometryIncludingAnEarlyReroute() {
        assertTrue("Route.Points" in YnkHookReceiver.FORWARD)
        fun accepts(state: String?, event: String = "Route.Points", now: Long = 1001L) =
            YnkHookReceiver.acceptsRouteData(event, state, 1000L, now)
        for (state in YnkRouteState.entries) {
            val name = state.name.lowercase()
            assertEquals(name, state == YnkRouteState.ACTIVE || state == YnkRouteState.REROUTING, accepts(name))
            assertFalse(name, accepts(name, "RouteActive"))
            for (event in listOf("Maneuver", "Eta.DistanceLeft", "Lanes", "Destination")) {
                assertEquals("$name $event", state == YnkRouteState.ACTIVE, accepts(name, event))
            }
        }
        assertFalse(accepts(null))
        assertFalse(accepts("unknown"))
        assertFalse(accepts("active", now = 46001L))
        assertTrue(accepts("active", "RouteActive", 46001L))
        assertTrue(accepts(null, "Maneuver"))
    }

    @Test fun movingGeometryNeedsAFreshRouteAndDoesNotLeakCoordinatesToDiagnostics() {
        val name = "Route.GeometryAhead"
        assertTrue(name in YnkHookReceiver.FORWARD)
        for (state in listOf("active", "rerouting")) {
            assertTrue(YnkHookReceiver.acceptsRouteData(name, state, 1000, 1001))
            assertFalse(YnkHookReceiver.acceptsRouteData(name, state, 1000, 50000))
        }
        for (state in listOf("finished", "off", "ready", "loading", null))
            assertFalse(YnkHookReceiver.acceptsRouteData(name, state, 1000, 1001))
        val json = """{"event":"$name","generation":999,"from":5,"to":120,"count":2,"points":[{"lat":51,"lon":71},{"lat":51.001,"lon":71}]}"""
        val update = requireNotNull(YnkDecoder.read(json)?.ynk)
        assertEquals(999L, update.geometryGeneration)
        assertEquals(2, update.routePoints?.size)
        assertEquals("точек 2", YnkDiagnostics.brief(org.json.JSONObject(json)))
        for (broken in listOf(json.replace("999", "0"), json.replace("120", "3"), json.replace("51.001", "105")))
            assertNull(YnkDecoder.read(broken))
    }

    @Test fun routePointsUseTheExtendedPacketLimitAndRejectOversizedLists() {
        fun geometry(size: Int): Int {
            val points = (1..size).joinToString(",") { """{"lat":51.123456,"lon":71.$it}""" }
            val raw = """{"count":$size,"points":[$points],"event":"Route.Points"}"""
            assertTrue(raw.length > 4096)
            val packet = requireNotNull(YnkDecoder.packet(raw))
            val update = requireNotNull(YnkDecoder.read(packet))
            assertEquals(update, YnkDecoder.read(raw))
            return requireNotNull(update.ynk?.routePoints).size
        }
        assertEquals(299, geometry(299))
        assertEquals(320, geometry(320))
        assertEquals(0, geometry(321))
    }

    @Test fun parsedPacketsKeepBothTheEnvelopeAndTheBaseLimits() {
        val padding = "x".repeat(5000)
        val extended = """{"event":"Lanes","items":[],"extra":"$padding"}"""
        assertTrue(requireNotNull(YnkDecoder.read(extended)).replaceRoad)
        assertNull(YnkDecoder.packet("""{"event":"Lanes","items":[],"extra":"${padding.repeat(7)}"}"""))
        assertNull(YnkDecoder.packet("""{"event":"SpeedLimit","value":60}{}"""))
        assertNull(YnkDecoder.packet("""{"event":"Position","extra":${"[".repeat(32)}0${"]".repeat(32)}}"""))
        for (extra in listOf("\"$padding\"", "[".repeat(8) + "0" + "]".repeat(8))) {
            val raw = """{"event":"SpeedLimit","value":60,"extra":$extra}"""
            val packet = requireNotNull(YnkDecoder.packet(raw))
            assertNull(YnkDecoder.read(packet))
            assertNull(DirectNavDecoder.read(packet))
        }
    }

    @Test fun packetAndStringPathsAgreeForEachProfile() {
        for (raw in listOf(
            """{"event":"SpeedLimit","value":60}""",
            """{"event":"Maneuver","sign":"turn_left","nextRoad":"Абая","distance":300,"metric":"м"}""",
            """{"event":"Eta.TimeLeft","hour":1,"minute":2}""",
            """{"event":"RouteActive","value":false}""",
        )) {
            val packet = requireNotNull(DirectNavPacket.parse(raw))
            for (profile in DirectNavProfile.entries) {
                val expected = requireNotNull(profile.decoder.read(raw))
                assertEquals(expected, profile.decoder.read(packet))
            }
        }
    }
}
