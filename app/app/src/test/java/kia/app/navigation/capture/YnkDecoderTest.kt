package kia.app.navigation.capture

import kia.app.navigation.domain.OfflinePoint
import org.junit.Assert.*
import org.junit.Test

class YnkDecoderTest {
    @Test fun everyRouteStateIsRecognisedAndUnknownOnesAreIgnored() {
        mapOf("off" to YnkRouteState.OFF, "loading" to YnkRouteState.LOADING, "ready" to YnkRouteState.READY,
            "active" to YnkRouteState.ACTIVE, "rerouting" to YnkRouteState.REROUTING,
            "finished" to YnkRouteState.FINISHED, "error" to YnkRouteState.ERROR).forEach { (value, expected) ->
            val update = YnkDecoder.read("""{"event":"RouteState","value":"$value","text":"т"}""")!!
            assertEquals(expected, update.ynk?.routeState)
            assertNull(update.base)
        }
        assertNull(YnkDecoder.read("""{"event":"RouteState","value":"future"}"""))
        assertNull(YnkDecoder.read("not json"))
    }

    @Test fun modHookPointsKeepOrderAndDoNotEnterTheDiagnosticSummary() {
        val raw = """{"count":2,"points":[{"lat":51.123456,"lon":71.987654},
            {"lat":-35.123456,"lon":-178}],"event":"Route.Points"}"""
        val packet = requireNotNull(YnkDecoder.packet(raw))
        val update = requireNotNull(YnkDecoder.read(packet))
        assertEquals(listOf(OfflinePoint(51.123456, 71.987654), OfflinePoint(-35.123456, -178.0)),
            update.ynk?.routePoints)
        assertEquals("точек 2", update.diagnosticDescription)
        assertEquals("точек 2", YnkDiagnostics.brief(packet.json))
        assertFalse(requireNotNull(update.ynk).hasLaneItems)
        assertNull(YnkDecoder.read("""{"event":"RouteState","value":"active"}""")!!.ynk!!.routePoints)
        assertNull(DirectNavDecoder.read(packet))
    }

    @Test fun invalidGeometryClearsTheWholePreviousRoute() {
        val point = """{"lat":51.12,"lon":71.43}"""
        fun checkEmpty(fields: String) {
            val update = YnkDecoder.read("""{"event":"Route.Points",$fields}""")
            assertEquals(fields, emptyList<OfflinePoint>(), update?.ynk?.routePoints)
        }
        for (bad in listOf("null", "false", "[]", "{}", """{"lat":5}""", """{"lon":5}""",
            """{"lat":null,"lon":5}""", """{"lat":"51","lon":5}""", """{"lat":0,"lon":true}""",
            """{"lat":90.01,"lon":0}""", """{"lat":-91,"lon":0}""", """{"lat":0,"lon":181}""",
            """{"lat":0,"lon":-180.1}""")) {
            checkEmpty(""""count":3,"points":[$point,$bad,$point]""")
        }
        checkEmpty(""""count":0,"points":[]""")
        checkEmpty(""""count":1,"points":[$point]""")
        checkEmpty(""""count":2""")
        checkEmpty(""""count":2,"points":{}""")
        checkEmpty(""""points":[$point,$point]""")
        for (count in listOf("null", "3", "2.5", "\"2\"")) {
            checkEmpty(""""count":$count,"points":[$point,$point]""")
        }
    }

    @Test fun onlyAnExplicitEmptyLaneListReportsNoSigns() {
        fun lanes(fields: String) = YnkDecoder.read("""{"event":"Lanes",$fields}""")!!.ynk!!
        val empty = lanes(""""items":[]""")
        assertTrue(empty.replaceLaneSign)
        assertFalse(empty.hasLaneItems)
        assertFalse(empty.onlyEarlierLanes)
        assertNull(empty.routePoints)
        for (items in listOf("null", "{}", "false", "[null]", "[{}]",
            """[{"dist":50,"allowed":["left","straight"],"recommended":["left","straight"]}]""")) {
            val update = lanes(""""items":$items""")
            assertTrue(items, update.hasLaneItems)
            assertFalse(items, update.onlyEarlierLanes)
            assertTrue(items, update.replaceLaneSign)
            assertNull(items, update.laneSign)
        }
        assertTrue(YnkDecoder.read("""{"event":"Lanes"}""")!!.ynk!!.hasLaneItems)
    }

    @Test fun lanesBecomeAllDirectionsOfTheNearestManeuver() {
        val road = YnkDecoder.read("""{"event":"Lanes","items":[
            {"dist":90,"distToManeuver":null,"allowed":["left"]},
            {"dist":120,"distToManeuver":30,"allowed":["straight","right_slight"]}]}""")!!
        assertTrue(road.replaceRoad)
        assertTrue(road.ynk!!.hasLaneItems)
        assertEquals(DirectRoadHint(straight = true, left = false, right = true, meters = 150), road.road)
    }

    @Test fun turnUsesItsOwnSignEvenWithAnotherCrossing139MetersEarlier() {
        val earlier = """{"dist":502,"distToManeuver":139,"forManeuver":"turn_left",
            "allowed":["uturn_left","left","straight","right"],"recommended":["straight"]}"""
        val atTurn = """{"dist":641,"distToManeuver":0,"forManeuver":"turn_left",
            "allowed":["uturn_left","left","straight"],"recommended":["left"]}"""
        for (items in listOf("$earlier,$atTurn", "$atTurn,$earlier")) {
            val update = YnkDecoder.read("""{"event":"Lanes","items":[$items]}""")!!
            assertEquals(DirectRoadHint(true, true, false, 641), update.road)
            assertEquals("context_ra_forward", update.ynk?.laneSign?.maneuver)
            assertEquals(502, update.ynk?.laneSign?.meters)
            assertFalse(update.ynk!!.onlyEarlierLanes)
        }
        val alone = YnkDecoder.read("""{"event":"Lanes","items":[$earlier]}""")!!
        assertNull(alone.road)
        assertTrue(alone.ynk!!.onlyEarlierLanes)
    }

    @Test fun allLaneItemsMustUnambiguouslyPrecedeTheTurn() {
        val earlier = """{"dist":120,"distToManeuver":310,"forManeuver":"turn_right",
            "allowed":["straight","left"],"recommended":["straight"]}"""
        fun decode(items: String) = YnkDecoder.read("""{"event":"Lanes","items":[$items]}""")!!.ynk!!
        val valid = decode("$earlier," + earlier.replace("120", "180").replace("310", "250"))
        assertTrue(valid.hasLaneItems)
        assertTrue(valid.onlyEarlierLanes)
        assertEquals(120, valid.laneSign?.meters)
        for (other in listOf("null", "{}", earlier.replace("120", "-1"), earlier.replace("310", "0"),
            earlier.replace("310", "25"), earlier.replace("310", "null"), earlier.replace("310", "310.5"),
            earlier.replace("310", "\"310\""), earlier.replace("left", "unknown"),
            earlier.replace("""["straight"]""", """["straight","left"]"""),
            earlier.replace("""["straight"]""", """["left"]"""))) {
            assertFalse(other, decode("$earlier,$other").onlyEarlierLanes)
            assertFalse(other, decode("$other,$earlier").onlyEarlierLanes)
        }
    }

    @Test fun closestSignWinsEvenWithAnOffsetAndNeverFallsBackToUnrelatedLanes() {
        val earlier = """{"dist":370,"distToManeuver":130,"allowed":["left","straight","right"]}"""
        val turn = """{"dist":475,"distToManeuver":25,"allowed":["straight","right"],
            "forManeuver":"turn_right","recommended":["right"]}"""
        fun decode(sign: String) = YnkDecoder.read("""{"event":"Lanes","items":[$earlier,$sign]}""")!!.road
        assertEquals(DirectRoadHint(true, false, true, 500), decode(turn))
        assertNull(decode(turn.replace("""["right"]""", """["straight"]""")))
        assertNull(decode("""{"dist":500,"distToManeuver":0,"allowed":["uturn_left"]}"""))
    }

    @Test fun lanesOfAnotherJunctionOrAnEmptyListClearTheRoad() {
        for (items in listOf("[]", """[{"dist":50,"distToManeuver":900,"allowed":["left"]}]""",
            """[{"dist":50,"distToManeuver":10,"allowed":["uturn_left"]}]""")) {
            val update = YnkDecoder.read("""{"event":"Lanes","items":$items}""")!!
            assertNull(update.road)
            assertTrue(update.replaceRoad)
        }
    }

    @Test fun finishAndPositionNeedRealCoordinates() {
        val finish = YnkDecoder.read("""{"event":"Destination","title":"Дом","address":null,"lat":51.1,"lon":71.4}""")!!.ynk!!
        assertTrue(finish.hasFinish); assertEquals("Дом", finish.finishName)
        val position = YnkDecoder.read("""{"event":"Position","lat":51.0,"lon":71.0,"heading":null,"speed":40}""")!!.ynk!!
        assertTrue(position.hasPosition); assertTrue(position.heading.isNaN()); assertEquals(40, position.speedKmh)
        assertNull(YnkDecoder.read("""{"event":"Destination","lat":null,"lon":null}"""))
        assertNull(YnkDecoder.read("""{"event":"Position"}"""))
    }

    @Test fun commonEventsUseTheDirectDecoder() {
        val raw = """{"event":"Eta.DistanceLeft","value":1200,"metric":"m"}"""
        val parsed = requireNotNull(DirectNavDecoder.read(raw))
        assertEquals(DirectNavigationMessage.Kind.ROUTE_DISTANCE, parsed.base?.kind)
        assertEquals(1200.0, requireNotNull(parsed.base).distanceMeters, 0.0)
        assertEquals(parsed, YnkDecoder.read(raw))
    }

    private fun sign(items: String) = YnkDecoder.read("""{"event":"Lanes","items":$items}""")!!.ynk!!.also {
        assertTrue(it.replaceLaneSign) }.laneSign

    @Test fun nearestSignGivesTheRecommendedDirection() {
        assertEquals(YnkLaneSign("context_ra_forward", "context_ra_gray_straight_left_right", 97, false), sign(
            """[{"dist":400,"distToManeuver":200,"allowed":["right"],"recommended":["right"]},
                {"dist":97,"distToManeuver":596,"allowed":["uturn_left","left","straight","right"],"recommended":["straight"]}]"""))
        assertTrue(sign("""[{"dist":90,"distToManeuver":30,"allowed":["right"],"recommended":["right"]}]""")!!.atManeuver)
        assertFalse(sign("""[{"dist":90,"distToManeuver":null,"allowed":["right"],"recommended":["right"]}]""")!!.atManeuver)
        assertEquals("", sign("""[{"dist":90,"allowed":["uturn_left"],"recommended":["uturn_left"]}]""")!!.grayRoad)
    }

    @Test fun unclearSignsGiveNoHint() {
        for (items in listOf("[]", """[{"dist":50,"allowed":["left","straight"],"recommended":["left","straight"]}]""",
            """[{"dist":50,"allowed":["straight"],"recommended":[]}]""",
            """[{"dist":0,"allowed":["straight"],"recommended":["straight"]}]""",
            """[{"dist":50,"allowed":["x"],"recommended":["x"]}]"""))
            assertNull(items, sign(items))
    }

    @Test fun nearestLightGivesColourAndSecondsOnlyWhenKnown() {
        fun light(items: String) = YnkDecoder.read("""{"event":"TrafficLights","items":$items}""")!!.ynk!!.also {
            assertTrue(it.replaceLight) }.light
        assertEquals(YnkLight(90, "красный", 22), light("""[{"signal":"GREEN","time":null,"dist":400,"section":"MAIN"},
            {"signal":"GREEN","time":5,"dist":90,"section":"ADDITIONAL"},{"signal":"RED","time":22,"dist":90,"section":"MAIN"}]"""))
        assertEquals(YnkLight(0, "", null), light("""[{"signal":"UNKNOWN","time":null,"dist":0,"section":"ROUTE"}]"""))
        assertNull(light("[]"))
    }

    @Test fun roadEventsAndJams() {
        assertEquals(listOf(YnkRoadEvent("ДПС", 70), YnkRoadEvent("Камера", 300)),
            YnkDecoder.read("""{"event":"Alert","items":[{"dist":300,"tags":["POLICE","SPEED_CONTROL"]},
                {"dist":20,"tags":["CHAT"]},{"dist":70,"tags":["POLICE"]}]}""")!!.ynk!!.events)
        assertEquals(8, YnkDecoder.read("""{"event":"TrafficLevel","value":8,"color":"RED"}""")!!.ynk!!.jam)
        val unknown = YnkDecoder.read("""{"event":"TrafficLevel","value":null,"color":null}""")!!.ynk!!
        assertTrue(unknown.replaceJam); assertNull(unknown.jam)
    }
}
