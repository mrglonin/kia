package kia.app.navigation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Parcel
import android.os.SystemClock
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.diagnostics.MediaSupportTrace.Nwd
import kia.app.diagnostics.SupportReport
import kia.app.media.capture.RedPowerBluetooth
import kia.app.media.capture.RedPowerCalls
import kia.app.media.capture.RedPowerCapture
import kia.app.media.capture.RedPowerProtocol
import kia.app.entry.AppService
import kia.app.media.capture.AndroidMediaSessionClient
import kia.app.media.capture.UniversalMediaCapture
import kia.app.media.domain.MediaFeature
import kia.app.media.domain.RadioStationStore
import kia.app.navigation.capture.YnkHookReceiver
import kia.app.navigation.capture.YnkHookState
import kia.app.navigation.compass.CompassMonitor
import kia.app.navigation.domain.NavigationFeature
import kia.app.navigation.domain.NavigationOutputMode
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.FrameRouter

/** Disposable emulator only. Run the real receiver, navigation state, encoder and USB writer. */
class NavigationInstrumentation : Instrumentation() {
    private val frames = CopyOnWriteArrayList<List<Int>>()
    private val loadingFrame = requireNotNull(AdapterProtocol.navText("Загрузка маршрута")).map { it.toInt() and 255 }
    private val loadingTimes = CopyOnWriteArrayList<Long>()
    private val errors = mutableListOf<String>()
    private var checks = 0
    private var liveSeconds = 0
    private var arrival = false
    private var fix415 = false
    private var gray416 = false
    private var offline417 = false
    private var tbt424 = false
    private var compass432 = false
    private var media428 = false
    private var redPowerSeconds = 0
    @Volatile private var redPowerDemo: RedPowerLiveDemo? = null
    private data class Write(val ms: Long, val bytes: List<Int>) {
        val cmd get() = bytes[4]
    }
    private val writes = CopyOnWriteArrayList<Write>()
    @Volatile private var refuseTurn = false
    private val receiver = YnkHookReceiver()
    private lateinit var transport: Any
    private val nav get() = NavigationFeature.get(targetContext)

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        liveSeconds = arguments?.getString("liveSeconds")?.toIntOrNull()?.coerceIn(0, 180) ?: 0
        redPowerSeconds = arguments?.getString("redPowerSeconds")?.toIntOrNull()?.coerceIn(0, 180) ?: 0
        compass432 = arguments?.getString("compass432") == "true"
        media428 = redPowerSeconds > 0 || (liveSeconds == 0 && arguments?.getString("media428") == "true")
        offline417 = liveSeconds == 0 && arguments?.getString("offline417") == "true"
        tbt424 = liveSeconds == 0 && arguments?.getString("tbt424") == "true"
        gray416 = liveSeconds == 0 && arguments?.getString("gray416") == "true"
        fix415 = liveSeconds == 0 && !gray416 && arguments?.getString("fix415") == "true"
        arrival = gray416 || fix415 || liveSeconds > 0 && arguments?.getString("arrival") == "true"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(Build.MODEL.contains("sdk_gphone") || Build.HARDWARE in setOf("ranchu", "goldfish"))
            if (media428 || compass432) {
                // Android 15 replays boot broadcasts when an app leaves the stopped state.
                // Keep the real session poller from racing the scripted player input.
                waitForIdleSync()
                targetContext.stopService(Intent(targetContext, AppService::class.java))
                waitForIdleSync()
                check(!AppService.isRunning()) { "Unexpected live session poller" }
            }
            onMain {
                val app = targetContext
                AppSettings.applyDefaults(app)
                AppSettings.setCrashReportsEnabled(app, false)
                if (media428) {
                    attachPort(90L)
                    return@onMain
                }
                AppSettings.setNavigationEnabled(app, true)
                AppSettings.setNavSourceMode(app, AppSettings.NAV_SOURCE_DIRECT, true)
                AppSettings.setNavOutputMode(app, NavigationOutputMode.NORMAL)
                AppSettings.setNavStraightUntilMain(app, false)
                AppSettings.setNavEtaTimeMode(app, if (arrival) AppSettings.NAV_ETA_TIME_ARRIVAL
                    else AppSettings.NAV_ETA_TIME_REMAINING)
                AppSettings.setNavMicroManeuvers(app, !fix415)
                if (fix415 || gray416 || offline417) AppSettings.setNavFinishCompassAuto(app, false)
                AppSettings.setNavMicroMaxDistanceMeters(app, 150)
                attachPort(if (liveSeconds > 0) 91L else 90L)
            }
            if (redPowerSeconds > 0) {
                try {
                    onMain {
                        redPowerDemo = RedPowerLiveDemo(targetContext)
                        redPowerDemo!!.start()
                    }
                    SystemClock.sleep(redPowerSeconds * 1000L)
                } finally {
                    onMain {
                        val demo = redPowerDemo
                        redPowerDemo = null
                        try {
                            demo?.stop()
                        } finally {
                            AdapterGateway.get(targetContext).stop()
                        }
                    }
                }
            } else if (media428) {
                scriptedMedia()
            } else if (liveSeconds > 0) {
                // No injected events in this mode. Only Android broadcasts from the running Navigator.
                val names = listOf("Heartbeat", "RouteState", "Maneuver", "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime")
                SystemClock.sleep(liveSeconds * 1000L)
                result.putString("geometry", listOf("Route.Points", "Route.GeometryAhead", "Position", "Lanes").associateWith { YnkHookState.count(it) }.toString())
                result.putString("turnDistances", packetsForReport())
                result.putString("received", names.associateWith { YnkHookState.count(it) }.toString())
                for (name in names) expect(name, YnkHookState.count(name) > 0)
                for (cmd in listOf(0x47, 0x48, 0x49)) {
                    expect("USB " + cmd.toString(16), frames.any { it[4] == cmd })
                }
                val packets = frames.toList()
                expect("USB 45 real maneuver", packets.any { isTurn(it) })
                result.putString("turnIcons", packets.filter { isTurn(it) }.map { frame ->
                    frame.subList(5, 9).joinToString(" ") { it.toString(16).padStart(2, '0') }
                }.distinct().take(16).toString())
                val beforeTurn = packets.takeWhile { !isTurn(it) }
                var selecting = false
                var interruptions = 0
                for (packet in beforeTurn) {
                    if (isCalculation(packet)) selecting = true
                    if (packet[4] == 0x48 && packet[5] == 0) selecting = false
                    if (selecting && packet[4] == 0x45 && packet[5] == 8) interruptions++
                }
                result.putString("compassDuringPreview", interruptions.toString())
                result.putString("calculationBeforeFirstTurn", beforeTurn.count { isCalculation(it) }.toString())
                result.putString("loadingBeforeFirstTurn", beforeTurn.count { it == loadingFrame }.toString())
                result.putString("time", packets.filter { it[4] == 0x49 }.map { it.subList(5, 8) }.distinct().toString())
                result.putString("compass", packets.count { it[4] == 0x45 && it[5] == 8 }.toString())
                val segments = mutableListOf<MutableSet<Int>>(mutableSetOf())
                for (frame in packets) {
                    if (frame[4] == 0x48 && frame[5] == 0) segments.add(mutableSetOf())
                    else if (frame[4] != 0x45 || isTurn(frame)) segments.last().add(frame[4])
                }
                result.putString("routesWithTurnDistanceTime", segments.count {
                    it.containsAll(listOf(0x45, 0x47, 0x49))
                }.toString())
            } else if (compass432) {
                scriptedCompass(result)
            } else if (tbt424) {
                scriptedTbt()
            } else if (offline417) {
                scriptedOffline()
                result.putString("turnDistances", packetsForReport())
            } else if (gray416) {
                scriptedGrayRoad()
            } else if (fix415) {
                scriptedArrival(result)
                scriptedRerouting(result)
                scriptedSlowReroute()
            } else {
                scriptedSelection(result)
                scriptedRoute()
            }
            verifyWire()
        } catch (t: Throwable) {
            errors.add(t.stackTraceToString().take(1500))
        }
        result.putString("checks", checks.toString())
        result.putString("frames", frames.groupingBy { it[4].toString(16) }.eachCount().toString())
        result.putString("errors", errors.joinToString(" | ").ifEmpty { "none" })
        finish(if (errors.isEmpty()) Activity.RESULT_OK else Activity.RESULT_CANCELED, result)
    }

    // Independent wire expectations for NORMAL mode. Distances are in metres for turns,
    // and [high, low, tenth, km] for the remaining route in command 47.
    private val leftOnly = listOf(0x0d, 0x08, 0, 0x24)
    private val rightOnly = listOf(0x0d, 0, 0x10, 0x0c)
    private fun Write.matchesTurn(icon: List<Int>, meters: Int) = cmd == 0x45 &&
        bytes.subList(5, 9) == icon && bytes[11] == 0 && turnMeters(bytes) == meters

    private fun List<Int>.isEta(hour: Int, minute: Int) =
        size == 9 && this[3] == 9 && this[4] == 0x49 && subList(5, 8) == listOf(hour, minute, 0x09)

    private fun List<Write>.etaPairs(km: Int, tenth: Int, hour: Int, minute: Int) =
        zipWithNext().mapNotNull { (distance, time) ->
            if (distance.cmd == 0x47 && distance.bytes.subList(6, 10) == listOf(0, km, tenth, 1) &&
                time.bytes.isEta(hour, minute)) time.ms else null
        }

    private fun leftTurn(meters: Int = 640) = event("Maneuver",
        """"sign":"turn_left","distance":$meters,"metric":"м","nextRoad":"Абая"""")

    private fun packetsForReport() = frames.toList().filter { isTurn(it) }.map { frame ->
        frame.subList(5, 9).joinToString(" ") { it.toString(16).padStart(2, '0') } + "/" + turnMeters(frame)
    }.distinct().take(24).toString()

    private fun scriptedOffline() {
        // Public road geometry, Atyrau. © OpenStreetMap contributors, ODbL 1.0.
        val points = """[{"lat":47.11191,"lon":51.893046},
            {"lat":47.1109541,"lon":51.8932298},
            {"lat":47.110037,"lon":51.8934084},
            {"lat":47.1091721,"lon":51.8935955},
            {"lat":47.1080705,"lon":51.8938245},
            {"lat":47.1073179,"lon":51.893983},
            {"lat":47.1065199,"lon":51.8941507},
            {"lat":47.1062379,"lon":51.8942097},
            {"lat":47.1063488,"lon":51.8955116}]"""
        fun ahead(generation: Int, data: String = points) = event("Route.GeometryAhead",
            """"generation":$generation,"from":0,"to":736,"count":9,"points":$data""")
        fun geometry() = event("Route.Points", """"count":9,"points":$points""")
        fun position(lat: Double = 47.11191, lon: Double = 51.893046, accuracy: Int = 4) =
            event("Position", """"lat":$lat,"lon":$lon,"accuracy":$accuracy,"speed":0""")
        fun noLanes() = event("Lanes", """"items":[]""")
        fun left(m: Int) = event("Maneuver", """"sign":"turn_left","distance":$m,"metric":"м","nextRoad":"Кулманова"""")
        fun checkIcon(label: String, icon: List<Int>, meters: Int) {
            val last = frames.lastOrNull { isTurn(it) }
            expect("$label got ${last?.subList(5, 12)}", last != null && last.subList(5, 9) == icon &&
                turnMeters(last) == meters)
        }
        // USB distances are quantized to 10 m. 107 m becomes 110 and 637 becomes 640.
        val all = listOf(13, 8, 17, 0x24)
        val early = listOf(13, 8, 1, 0)
        onMain {
            route("off")
            route("active")
            event("Eta.DistanceLeft", """"value":736,"metric":"м"""")
            geometry()
            left(637)
            noLanes()
        }
        SystemClock.sleep(1500)
        onMain {
            checkIcon("no fix", leftOnly, 640)
            position()
            checkIcon("first straight left only", early, 110)
            position(accuracy = 60)
            checkIcon("poor GPS", leftOnly, 640)
            position(47.11191, 51.895)
            checkIcon("off track", leftOnly, 640)
            AppSettings.setNavMicroManeuvers(targetContext, false)
            position()
            checkIcon("only the official maneuver with assistant off", all, 640)
            event("Lanes", """"items":[{"dist":107,"distToManeuver":530,"forManeuver":"turn_left","recommended":["straight"],"allowed":["straight","left"]}]""")
            checkIcon("unrelated earlier sign keeps the map with assistant off", all, 640)
            // Require a fresh USB frame as well, so a stale icon cannot pass this check.
            left(630)
            checkIcon("map still available after the next maneuver update", all, 630)
            left(637)
            event("Lanes", """"items":[{"dist":637,"distToManeuver":0,"recommended":["left"],"allowed":["left","straight"]}]""")
            checkIcon("real lanes replace map", listOf(13, 8, 1, 0x24), 640)
            noLanes()
            checkIcon("restore map", all, 640)
            turn(637)
            checkIcon("opposite direction", rightOnly, 640)
            left(560)
            checkIcon("wrong distance", leftOnly, 560)
            left(637)
            event("Route.Points", """"count":0,"points":[]""")
            checkIcon("discard replaced geometry", leftOnly, 640)
            route("rerouting")
            geometry()
            position()
        }
        SystemClock.sleep(500)
        onMain {
            expect("no arrows during reroute", frames.lastOrNull { isVisual(it) }?.let { isCalculation(it) } == true)
            route("active")
            left(637)
            noLanes()
        }
        SystemClock.sleep(1000)
        onMain {
            checkIcon("geometry received only while rerouting", all, 640)
            geometry()
            route("off")
            route("active")
            left(637)
            position()
            noLanes()
        }
        SystemClock.sleep(1400)
        onMain {
            checkIcon("worker from stopped route", leftOnly, 640)
            geometry()
            left(637)
        }
        SystemClock.sleep(1600)
        onMain {
            checkIcon("no Lanes event", all, 640)
            route("off")
            // Late start: YNK still sends a detailed window after the full route event has gone.
            route("active")
            position()
            ahead(200)
            left(637)
            noLanes()
        }
        SystemClock.sleep(1500)
        onMain {
            checkIcon("late start only detailed window", all, 640)
            val before = frames.size
            ahead(200)
            expect("repeated window does not flash", frames.drop(before).none { isTurn(it) })
            ahead(200, points.replace("47.1", "48.1"))
        }
        SystemClock.sleep(350)
        onMain {
            checkIcon("moved window removes old geometry", leftOnly, 640)
            ahead(200)
        }
        SystemClock.sleep(350)
        onMain {
            checkIcon("same route preserves turn", all, 640)
            ahead(201)
        }
        SystemClock.sleep(350)
        onMain {
            checkIcon("new generation needs a new turn", leftOnly, 640)
            left(637)
            noLanes()
            checkIcon("new turn confirms the window", all, 640)
            route("off")
        }
    }

    private fun scriptedGrayRoad() = onMain {
        fun sign(meters: Int, recommended: String, vararg allowed: String): String {
            val directions = allowed.joinToString { "\"$it\"" }
            return """{"dist":$meters,"distToManeuver":${640 - meters},"recommended":["$recommended"],"allowed":[$directions]}"""
        }
        fun lanes(items: String) = event("Lanes", """"items":[$items]""")
        fun checkVisual(label: String, icon: List<Int>, meters: Int, send: () -> Unit) {
            val before = frames.size
            send()
            val actual = frames.drop(before).filter { isVisual(it) }.map { it.subList(5, 12) }
            val expected = icon + listOf(meters shr 8, meters and 255, 0)
            expect("$label got $actual", actual == listOf(expected))
        }
        fun checkSign(label: String, items: String, icon: List<Int>, meters: Int = 640, same: String = items) {
            checkVisual(label, icon, meters) { lanes(items) }
            val repeat = frames.size
            lanes(same)
            expect("$label repeated visual", frames.drop(repeat).none { isVisual(it) })
        }
        fun light(meters: Int?) {
            // TrafficLights from DrivingRoute when the signal state isn't available.
            val item = if (meters == null) "" else
                """{"idx":0,"signal":"UNKNOWN","direction":"null","time":null,"dist":$meters,"section":"ROUTE"}"""
            event("TrafficLights", """"items":[$item]""")
        }

        route("off")
        route("active")
        leftTurn()
        event("Eta.DistanceLeft", """"value":8.7,"metric":"км"""")
        event("Eta.ArrivalTime", """"hour":18,"minute":35""")
        val narrow = sign(640, "left", "left", "uturn_left", "straight")
        val full = sign(640, "left", "left", "straight", "right")
        val earlier = sign(501, "straight", "uturn_left", "left", "straight", "right")
        val left = listOf(0x0d, 8, 1, 0x24)
        val all = listOf(0x0d, 8, 0x11, 0x24)
        checkSign("two signs 139 m apart at route start", "$earlier,$narrow", left)
        lanes("")
        checkSign("left + U-turn + straight", narrow, left)
        checkSign("full crossing", full, all)
        checkSign("remove right at same distance", narrow, left)
        checkSign("restore right", full, all)
        checkSign("closest to maneuver in either order", "$earlier,$narrow", left, same = "$narrow,$earlier")
        val right = sign(640, "right", "straight", "right")
        checkSign("incompatible sign removes stale gray", right, leftOnly)
        lanes("")
        turn(640)
        checkSign("real right turn", right, listOf(0x0d, 0, 0x11, 0x0c))
        lanes("")

        // A slight turn needs its own glyph. A gray overlay would replace it with a straight arrow.
        checkSign("slight right", sign(90, "right_slight", "straight", "right_slight"), listOf(0x13, 0, 0, 0), 90)
        checkSign("slight left", sign(90, "left_slight", "straight", "left_slight"), listOf(0x14, 0, 0, 0), 90)
        checkSign("straight", sign(90, "straight", "straight", "left"), listOf(0x0d, 8, 1, 0), 90)
        checkSign("right", sign(90, "right", "straight", "right"), listOf(0x0d, 0, 0x11, 0x0c), 90)
        checkSign("restore main turn", "", rightOnly)
        checkVisual("main slight right retains its own glyph", listOf(0x13, 0, 0, 0), 640) {
            event("Maneuver", """"sign":"take_right","distance":640,"metric":"м","nextRoad":"Тест"""")
        }
        route("off")

        val signedStraight = listOf(0x0d, 8, 1, 0)
        val straightOnly = listOf(0x0d, 0, 1, 0)
        // The configured limit applies before USB rounding. 151 and 150 both encode as 150.
        val limit = AppSettings.navMicroMaxDistanceMeters(targetContext)
        expect("assistant limit is 150 m", limit == 150)
        route("active")
        checkVisual("zero cannot start an approach", rightOnly, 640) {
            turn(640)
            light(0)
        }
        val far = frames.size
        light(420)
        light(limit + 1)
        expect("far light and just outside the limit keep the turn", frames.drop(far).none { isVisual(it) })
        checkVisual("light exactly at assistant limit", straightOnly, limit) { light(limit) }
        checkVisual("light alone counts down inside the limit", straightOnly, 120) { light(120) }
        checkVisual("zero holds a previously shown light without lanes", straightOnly, 10) { light(0) }
        expect("no bar at the light without lanes", frames.lastOrNull { isVisual(it) }?.get(12) == 0)
        checkVisual("next distant light restores main turn", rightOnly, 640) { light(420) }
        light(null)
        checkVisual("turn 39 m beyond the light stays primary", leftOnly, 110) {
            leftTurn(114)
            light(75)
        }
        checkVisual("turn at the light stays primary", leftOnly, 80) {
            leftTurn(75)
            light(75)
        }
        route("off")

        AppSettings.setNavMicroMaxDistanceMeters(targetContext, 100)
        route("active")
        checkVisual("shorter limit excludes a light at 101 m", rightOnly, 640) {
            turn(640)
            light(101)
        }
        checkVisual("shorter limit includes a light at 100 m", straightOnly, 100) { light(100) }
        checkVisual("empty lights restore the turn without a lane sign", rightOnly, 640) { light(null) }
        route("off")
        AppSettings.setNavMicroMaxDistanceMeters(targetContext, limit)
        AppSettings.setNavMicroManeuvers(targetContext, false)
        route("active")
        checkVisual("assistant off ignores a nearby light", leftOnly, 640) {
            leftTurn()
            light(75)
            light(30)
        }
        route("off")
        AppSettings.setNavMicroManeuvers(targetContext, true)

        // The sign stands 25 m before the light. Losing it must not flash the distant left turn.
        route("active")
        checkVisual("distant left before any light", leftOnly, 640) { leftTurn() }
        checkVisual("light alone at 75 m shows only straight", straightOnly, 80) { light(75) }
        fun approach(meters: Int) =
            """{"dist":$meters,"distToManeuver":590,"forManeuver":"turn_left","recommended":["straight"],"allowed":["straight","left"]}"""
        // YNK emits Maneuver, Lanes and TrafficLights in that order. Until TrafficLights
        // arrives, the previous light distance is valid, but never a different direction.
        val signed80 = signedStraight + listOf(0, 80, 0)
        val signed30 = signedStraight + listOf(0, 30, 0)
        checkSign("50 m sign confirms straight to the light at 75 m", approach(50), signedStraight, 80)
        val approaching = frames.size
        leftTurn(595)
        lanes(approach(5))
        light(30)
        val updates = frames.drop(approaching).filter { isVisual(it) }.map { it.subList(5, 12) }
        expect("5 m to the sign, still 30 m to the light, got $updates", updates.lastOrNull() == signed30 &&
            updates.dropLast(1).all { it == signed80 })
        checkVisual("empty lanes keep only straight to the light", straightOnly, 30) {
            lanes("")
            light(30)
        }
        checkVisual("straight until the stop line", straightOnly, 10) {
            leftTurn(575)
            light(10)
        }
        val stopLine = frames.size
        leftTurn(565)
        light(0)
        val stopped = straightOnly + listOf(0, 10, 0, 0)
        expect("zero at the light holds 10 m with an empty bar", frames.lastOrNull { isVisual(it) }
            ?.subList(5, 13) == stopped && frames.drop(stopLine).filter { isVisual(it) }.all {
                it.subList(5, 13) == stopped
            })
        checkVisual("passing the light restores the current left turn", leftOnly, 570) { light(null) }
        route("off")
    }

    private fun switchEta(mode: Int, hour: Int, minute: Int) {
        val start = writes.size
        // Use the same refresh as the settings screen, with no further YNK input.
        AppSettings.setNavEtaTimeMode(targetContext, mode)
        nav.resendKnownRouteData()
        val times = writes.drop(start).filter { it.cmd == 0x49 }
        expect("ETA mode $mode selects $hour:$minute in hours and minutes", times.isNotEmpty() &&
            times.all { it.bytes.isEta(hour, minute) })
    }

    private fun scriptedArrival(result: Bundle) {
        var start = 0
        var changed = 0
        onMain {
            route("off")
            start = writes.size
            route("active")
            turn(320)
            event("Eta.DistanceLeft", """"value":8.7,"metric":"км"""")
            event("Eta.TimeLeft", """"day":null,"hour":null,"minute":11,"value":"11 мин"""")
            expect("arrival waits for clock after duration", writes.drop(start).none { it.cmd == 0x49 })
            expect("initial right turn", writes.drop(start).any { it.matchesTurn(rightOnly, 320) })
            event("Eta.ArrivalTime", """"hour":18,"minute":35""")
            expect("first arrival is 18:35", writes.drop(start).lastOrNull { it.cmd == 0x49 }
                ?.bytes?.isEta(18, 35) == true)
            changed = writes.size
            leftTurn()
            expect("immediate left turn", writes.drop(changed).any { it.matchesTurn(leftOnly, 640) })
        }
        // Do not inject another ArrivalTime. Both retries must come from Kia.
        SystemClock.sleep(5100)
        var moved = 0
        var stopped = 0
        onMain {
            val times = writes.drop(start).filter { it.cmd == 0x49 }
            expect("arrival never becomes 06:35 or duration", times.isNotEmpty() &&
                times.all { it.bytes.isEta(18, 35) })
            val first = times.firstOrNull()?.ms ?: 0L
            val repeats = writes.drop(changed).etaPairs(8, 7, 18, 35).map { it - first }
            result.putString("arrivalPairMs", repeats.toString())
            val retry = repeats.firstOrNull { it in 550L..1100L }
            expect("47 + 49 after turn at 700 ms", retry != null)
            expect("47 + 49 regularly within 4 seconds", retry != null && repeats.any { it - retry in 2000L..4000L })
            moved = writes.size
            event("Eta.DistanceLeft", """"value":8.6,"metric":"км"""")
            expect("distance waits for accompanying time", writes.drop(moved).none { it.cmd in listOf(0x47, 0x49) })
        }
        SystemClock.sleep(380)
        onMain {
            expect("distance refresh keeps current ETA", writes.drop(moved).etaPairs(8, 6, 18, 35).size == 1)
            val identical = writes.size
            event("Eta.DistanceLeft", """"value":8.6,"metric":"км"""")
            expect("duplicate distance does not flood USB", writes.drop(identical).none { it.cmd == 0x47 || it.cmd == 0x49 })
            switchEta(AppSettings.NAV_ETA_TIME_REMAINING, 0, 11)
            switchEta(AppSettings.NAV_ETA_TIME_ARRIVAL, 18, 35)
            fun changeMinute(distance: String, duration: Int, arrivalMinute: Int, h: Int, m: Int) {
                val from = writes.size
                event("Eta.DistanceLeft", """"value":8.$distance,"metric":"км"""")
                event("Eta.TimeLeft", """"minute":$duration""")
                event("Eta.ArrivalTime", """"hour":18,"minute":$arrivalMinute""")
                val trip = writes.drop(from).filter { it.cmd == 0x47 || it.cmd == 0x49 }
                expect("one fresh pair for $h:$m", trip.size == 2 &&
                    trip.etaPairs(8, distance.toInt(), h, m).size == 1)
            }
            changeMinute("5", 10, 36, 18, 36)
            switchEta(AppSettings.NAV_ETA_TIME_REMAINING, 0, 10)
            changeMinute("4", 9, 37, 0, 9)
            switchEta(AppSettings.NAV_ETA_TIME_ARRIVAL, 18, 37)
            // Same digits must still reissue the command when switching its meaning.
            event("Eta.ArrivalTime", """"hour":0,"minute":9""")
            switchEta(AppSettings.NAV_ETA_TIME_REMAINING, 0, 9)
            switchEta(AppSettings.NAV_ETA_TIME_ARRIVAL, 0, 9)
            for ((hour, minute) in listOf(17 to 38, 17 to 37, 17 to 39, 17 to 57, 17 to 58, 17 to 59, 18 to 0)) {
                val mark = writes.size
                event("Eta.ArrivalTime", """"hour":$hour,"minute":$minute""")
                expect("hours and minutes for arrival $hour:$minute", writes.drop(mark).etaPairs(8, 4, hour, minute).size == 1)
            }
            event("Eta.TimeLeft", """"minute":15""")
            event("Eta.ArrivalTime", """"hour":17,"minute":59""")
            switchEta(AppSettings.NAV_ETA_TIME_REMAINING, 0, 15)
            switchEta(AppSettings.NAV_ETA_TIME_ARRIVAL, 17, 59)
            event("Eta.DistanceLeft", """"value":8.3,"metric":"км"""")
            val stop = writes.size
            route("off")
            expect("arrival OFF", writes.drop(stop).any { it.cmd == 0x48 && it.bytes[5] == 0 })
            stopped = writes.size
        }
        SystemClock.sleep(3300)
        expect("OFF stops ETA retries", writes.drop(stopped).none { it.cmd == 0x47 || it.cmd == 0x49 })
    }

    private fun scriptedRerouting(result: Bundle) {
        val text = requireNotNull(AdapterProtocol.navText("Перестроение маршрута")).map { it.toInt() and 255 }
        var start = 0
        onMain {
            route("active")
            turn(320)
            event("Eta.DistanceLeft", """"value":8.7,"metric":"км"""")
            event("Eta.ArrivalTime", """"hour":18,"minute":35""")
            event("Destination", """"lat":51.137,"lon":71.433,"title":"Финиш теста"""")
            event("Position", """"lat":51.1263,"lon":71.4109,"heading":45,"speed":40,"accuracy":5""")
            expect("reroute starts from right turn", writes.lastOrNull { isVisual(it.bytes) }
                ?.matchesTurn(rightOnly, 320) == true)
            start = writes.size
            route("rerouting")
            expect("rerouting immediately shows calculation", writes.drop(start).any { it.bytes == text })
            route("active")
            event("Eta.DistanceLeft", """"value":6.4,"metric":"км"""")
            event("Eta.ArrivalTime", """"hour":19,"minute":4""")
            leftTurn()
        }
        SystemClock.sleep(1800)
        var stopped = 0
        onMain {
            val packets = writes.drop(start)
            val triples = packets.windowed(3).filter { (on, calc, status) ->
                on.cmd == 0x48 && on.bytes[5] == 1 && isCalculation(calc.bytes) && status.bytes == text
            }.map { it.last().ms }
            val first = triples.firstOrNull() ?: 0L
            val isolated = packets.filter { it.bytes == text && it.ms !in triples }
            val delay = isolated.firstOrNull()?.ms?.minus(first)
            result.putString("rerouteTextOnlyMs", delay.toString())
            expect("repeat text after screen settles without another calculation", delay != null &&
                delay in 120L..350L && isolated.first().bytes.drop(6).dropLast(1).map { it.toByte() }
                    .toByteArray().toString(Charsets.UTF_16LE) == "Перестроение маршрута")
            val repeat = triples.getOrNull(1)?.minus(first)
            result.putString("rerouteRepeatMs", repeat.toString())
            expect("reroute ON + calculation + text repeats at 400 ms", repeat != null && repeat in 300L..800L)
            expect("reroute holds screen for 1 second", first > 0L && packets.none {
                it.ms < first + 1000 && (it.cmd == 0x45 && !isCalculation(it.bytes) ||
                    it.cmd == 0x4a && it.bytes != text || it.cmd == 0x48 && it.bytes[5] == 0)
            })
            val visuals = packets.filter { isVisual(it.bytes) && !isCalculation(it.bytes) }
            val resumed = visuals.firstOrNull()?.ms?.minus(first)
            result.putString("rerouteTurnMs", resumed.toString())
            expect("no finish arrow or stale right turn", visuals.all { it.matchesTurn(leftOnly, 640) })
            expect("new left turn by 1700 ms", resumed != null && resumed in 1000L..1700L)
            val pairs = packets.etaPairs(6, 4, 19, 4).map { it - first }
            result.putString("reroutePairMs", pairs.toString())
            expect("new ETA pair on resumed guidance", pairs.any { it in 1000L..1700L })
            val cancel = writes.size
            route("rerouting")
            expect("second reroute opens", writes.drop(cancel).any { it.bytes == text })
            route("active")
            turn(320)
            val stop = writes.size
            route("off")
            expect("OFF preempts reroute", writes.drop(stop).any { it.cmd == 0x48 && it.bytes[5] == 0 })
            stopped = writes.size
        }
        SystemClock.sleep(1800)
        expect("OFF cancels pending reroute and turn", writes.drop(stopped).none {
            isVisual(it.bytes) || it.cmd == 0x48 && it.bytes[5] == 1 ||
                it.bytes == text || it.cmd == 0x47 || it.cmd == 0x49
        })
    }

    private fun scriptedSlowReroute() {
        val text = requireNotNull(AdapterProtocol.navText("Перестроение маршрута")).map { it.toInt() and 255 }
        var start = 0
        onMain {
            route("active")
            turn(320)
            event("Eta.DistanceLeft", """"value":8.7,"metric":"км"""")
            event("Eta.ArrivalTime", """"hour":18,"minute":35""")
            event("Destination", """"lat":51.137,"lon":71.433,"title":"Финиш теста"""")
            start = writes.size
            route("rerouting")
            // Old guidance is still visible to the navigator until ACTIVE.
            turn(310)
            event("Eta.DistanceLeft", """"value":8.6,"metric":"км"""")
            event("Eta.ArrivalTime", """"hour":18,"minute":36""")
            nav.setOutputMode(NavigationOutputMode.FINISH_DIRECTION)
            event("Position", """"lat":51.1263,"lon":71.4109,"heading":45,"speed":40,"accuracy":5""")
            nav.setOutputMode(NavigationOutputMode.NORMAL)
            route("rerouting")
        }
        SystemClock.sleep(2600)
        onMain {
            val held = writes.drop(start)
            expect("slow reroute repeats calculation", held.count { isCalculation(it.bytes) } >= 3)
            expect("still calculating after one second", held.none {
                it.cmd == 0x45 && !isCalculation(it.bytes) || it.cmd == 0x47 || it.cmd == 0x49
            })
            route("active")
        }
        SystemClock.sleep(300)
        onMain {
            expect("no stale guidance on late ACTIVE", writes.drop(start).none {
                it.cmd == 0x45 && !isCalculation(it.bytes) || it.cmd == 0x47 || it.cmd == 0x49
            })
            leftTurn()
            event("Eta.DistanceLeft", """"value":6.4,"metric":"км"""")
            event("Eta.ArrivalTime", """"hour":0,"minute":4""")
            expect("fresh turn on slow reroute", writes.lastOrNull { isVisual(it.bytes) }?.matchesTurn(leftOnly, 640) == true)
            expect("midnight after reroute", writes.drop(start).etaPairs(6, 4, 0, 4).isNotEmpty())
            val pending = writes.size
            AppSettings.setNavEtaTimeMode(targetContext, AppSettings.NAV_ETA_TIME_REMAINING)
            nav.resendKnownRouteData()
            expect("no substitute for missing duration", writes.drop(pending).none { it.cmd == 0x49 })
            switchEta(AppSettings.NAV_ETA_TIME_ARRIVAL, 0, 4)
            route("rerouting")
            route("active")
            turn(320)
            event("Eta.ArrivalTime", """"hour":0,"minute":7""")
            start = writes.size
            attachPort(93L)
        }
        SystemClock.sleep(1400)
        onMain {
            expect("no stale calculation, turn or ETA on replacement USB", writes.drop(start).none {
                isVisual(it.bytes) || it.cmd == 0x47 || it.cmd == 0x49 || it.bytes == text
            })
            route("active")
            leftTurn()
            expect("replacement USB accepts new guidance", writes.drop(start).any { it.matchesTurn(leftOnly, 640) })
            event("Eta.DistanceLeft", """"value":5.2,"metric":"км"""")
        }
        SystemClock.sleep(380)
        onMain {
            expect("replacement USB never revives 00:07", writes.drop(start).none { it.cmd == 0x49 })
            event("Eta.ArrivalTime", """"hour":0,"minute":8""")
            expect("fresh ETA on replacement USB", writes.drop(start).etaPairs(5, 2, 0, 8).size == 1)
            route("off")
        }
    }

    private fun scriptedSelection(result: Bundle) {
        val first = frames.size
        var repeatStart = 0
        onMain {
            route("ready")
            expect("READY first sends ON, calculation and loading", showsLoading(first))
            repeatStart = frames.size
        }
        // Leave the main looper free for the real 400 ms callback.
        SystemClock.sleep(800)
        var cancelled = 0
        onMain {
            expect("READY repeats ON, calculation and loading", showsLoading(repeatStart))
            val repeatMs = loadingTimes.getOrNull(1)?.let { it - loadingTimes.first() }
            result.putString("loadingRepeatMs", repeatMs.toString())
            expect("first loading repeat around 400 ms", repeatMs != null && repeatMs in 300L..800L)
            expect("no turn while selecting READY", frames.drop(first).filter { isVisual(it) }.all { isCalculation(it) })
            val off = frames.size
            route("off")
            expect("cancel selection sends OFF", frames.drop(off).any { it[4] == 0x48 && it[5] == 0 })
            cancelled = frames.size
        }
        SystemClock.sleep(1300)
        var guidance = 0
        onMain {
            expect("cancel stops loading", frames.drop(cancelled).none {
                it == loadingFrame || isVisual(it) || it[4] == 0x48 && it[5] == 1
            })
            route("loading")
            val error = frames.size
            route("error")
            expect("request error ends calculation", frames.drop(error).any { it[4] == 0x48 && it[5] == 0 })
            val loading = frames.size
            route("loading")
            expect("LOADING opens selection", showsLoading(loading))
            val built = frames.size
            route("ready")
            expect("READY refreshes calculation", showsLoading(built))
            val stale = frames.size
            turn(310)
            event("Eta.TimeLeft", """"minute":10""")
            event("Eta.DistanceLeft", """"value":2100,"metric":"м"""")
            route("ready")
            expect("no stale guide or duplicate on READY", frames.drop(stale).none {
                isVisual(it) || it[4] in setOf(0x47, 0x49) || it == loadingFrame
            })
            expect("READY keeps selection on", frames.drop(loading).lastOrNull { it[4] == 0x48 }?.get(5) == 1)
            // Simulate a sleeping head unit resuming after the 180 s limit.
            nav.javaClass.getDeclaredField("ynkPreviewUntil").apply { isAccessible = true }.setLong(nav, 0L)
            val expired = frames.size
            route("ready")
            route("ready")
            expect("expired READY closes once", frames.drop(expired).filter { it[4] == 0x48 }.map { it[5] } == listOf(0))
            route("off")
            route("loading")
            route("ready")
            val reconnect = frames.size
            attachPort(91)
            route("ready")
            expect("same READY restores ON, calculation and loading on new USB", showsLoading(reconnect))
            expect("no placeholder turn before ACTIVE", frames.drop(loading).filter { isVisual(it) }.all { isCalculation(it) })
            route("active")
            event("Eta.DistanceLeft", """"value":8.7,"metric":"км"""")
            guidance = frames.size
            // The adapter rounds meters to tens, independently of the progress nibble.
            val progress = listOf(250 to 250, 200 to 200, 125 to 130, 50 to 50).map { (meters, displayed) ->
                val start = frames.size
                turn(meters)
                val frame = frames.drop(start).lastOrNull { isTurn(it) }
                expect("turn at $meters m", frame != null && frame[11] == 0 && turnMeters(frame) == displayed)
                frame?.get(12)?.ushr(4)
            }
            result.putString("turnProgress", progress.toString())
            expect("turn bar counts down independently of ETA", progress == listOf(9, 7, 5, 0))
        }
        SystemClock.sleep(1800)
        onMain {
            expect("8.7 km to finish", frames.drop(guidance).lastOrNull { it[4] == 0x47 }
                ?.subList(6, 10) == listOf(0, 8, 7, 1))
            expect("loading stays off during guidance", frames.drop(guidance).none { it == loadingFrame || isCalculation(it) })
            route("off")
        }
    }

    private fun showsLoading(start: Int): Boolean {
        val packets = frames.drop(start)
        val text = packets.indexOf(loadingFrame)
        return text >= 2 && packets[text - 2][4] == 0x48 && packets[text - 2][5] == 1 &&
            isCalculation(packets[text - 1])
    }

    private fun scriptedRoute() {
        onMain {
            route("loading")
            route("ready")
            route("active")
            turn()
            event("Eta.ArrivalTime", """"hour":23,"minute":8""")
            expect("remaining mode never sends arrival while awaiting duration", frames.none { it[4] == 0x49 })
            event("Eta.DistanceLeft", """"value":1200,"metric":"м"""")
            event("Eta.TimeLeft", """"day":null,"hour":null,"minute":17,"value":"17 мин"""")
            expect("first turn at 320 m", frames.lastOrNull { isTurn(it) }?.subList(5, 12) ==
                rightOnly + listOf(1, 64, 0))
            expect("1.2 km to finish", frames.any { it[4] == 0x47 && it.subList(6, 10) == listOf(0, 1, 2, 1) })
            expect("under an hour", hasTime(0, 17))
        }
        SystemClock.sleep(1000)
        onMain {
            expect("independent ETA repeat", frames.count { it.isEta(0, 17) } >= 2)
            event("Eta.TimeLeft", """"day":null,"hour":1,"minute":null,"value":"1 ч."""")
            expect("exact hour", hasTime(1, 0))
            event("Eta.TimeLeft", """"day":null,"hour":1,"minute":60,"value":"1 ч. 60 мин"""")
            expect("legacy rounded hour", lastTime() == listOf(2, 0))
            event("Eta.TimeLeft", """"day":null,"hour":null,"minute":0,"value":"0 мин"""")
            expect("zero minutes", lastTime() == listOf(0, 0))
            event("Eta.TimeLeft", """"day":1,"hour":null,"minute":5,"value":"1 д. 5 мин"""")
            expect("duration saturates at the last displayable minute", lastTime() == listOf(23, 59))
            AppSettings.setNavEtaTimeMode(targetContext, AppSettings.NAV_ETA_TIME_ARRIVAL)
            event("Eta.ArrivalTime", """"hour":18,"minute":30""")
            expect("arrival", lastTime() == listOf(18, 30))
            event("SpeedLimit", """"value":60""")
            expect("limit", frames.any { it[4] == 0x44 && it[5] == 60 })
            AppSettings.setNavOverspeedTextEnabled(targetContext, true)
            event("SpeedLimit.Alarm", """"value":false""")
            for (kmh in listOf(61, 75)) {
                nav.updateGpsSpeed(kmh / 3.6f)
                event("SpeedLimit", """"value":60""")
                expect("YNK 60 +15 at $kmh, including repeated sign", !StateStore.navigation().speedExceeded &&
                    StateStore.navigation().speedLimit == "60")
            }
            nav.updateGpsSpeed(76 / 3.6f)
            event("SpeedLimit.Alarm", """"value":true""")
            event("SpeedLimit", """"value":60""")
            expect("YNK reports above tolerance", StateStore.navigation().speedExceeded)
            event("SpeedLimit", """"value":70""")
            expect("changed sign clears previous warning", !StateStore.navigation().speedExceeded)
            event("SpeedLimit", """"value":60""")
            event("SpeedLimit.Alarm", """"value":true""")
            fun camera(value: String, expected: String) {
                event("Camera", """"action":"show","dist":"$value"""")
                val bytes = frames.lastOrNull { it[4] == 0x4a }
                val line = bytes?.drop(6)?.dropLast(1)?.map { it.toByte() }?.toByteArray()?.toString(Charsets.UTF_16LE)
                expect("camera $value got $line", line == "Камера $expected")
            }
            camera("423 м", "420 м")
            camera("425 м", "430 м")
            camera("43 м", "40 м")
            camera("3 м", "10 м")
            camera("1.2 км", "1.2 км")
            event("Camera", """"action":"hide"""")
            event("SpeedLimit.Alarm", """"value":false""")
            AppSettings.setNavOverspeedTextEnabled(targetContext, false)
            event("Lanes", """"items":[{"dist":90,"distToManeuver":230,"recommended":["straight"],"allowed":["straight","left"]}]""")
            expect("intermediate lane", lastTurnMeters() == 90)
            event("Lanes", """"items":[]""")
            expect("restore turn after lane", frames.lastOrNull { isTurn(it) }?.subList(5, 12) ==
                rightOnly + listOf(1, 64, 0))
            val first = frames.lastOrNull { it[4] == 0x45 }
            val before = frames.size
            nav.setOutputMode(NavigationOutputMode.TBT)
            expect("TBT icon", frames.drop(before).any { it[4] == 0x45 && it != first })
            nav.setOutputMode(NavigationOutputMode.NORMAL)
            event("Destination", """"lat":51.137,"lon":71.433,"title":"Финиш теста"""")
            event("Position", """"lat":51.1263,"lon":71.4109,"heading":45,"speed":40,"accuracy":5""")
            nav.setOutputMode(NavigationOutputMode.FINISH_DIRECTION)
            expect("finish arrow", frames.lastOrNull { it[4] == 0x45 }?.get(5) == 2)
            nav.setOutputMode(NavigationOutputMode.NORMAL)
            expect("normal after arrow", lastTurnMeters() == 320)
            route("off")
            expect("OFF", frames.lastOrNull { it[4] == 0x48 }?.get(5) == 0)
            val stop = frames.size
            turn()
            expect("no resurrection after OFF", frames.drop(stop).none { it[4] == 0x45 || it[4] == 0x48 && it[5] == 1 })
            event("Eta.ArrivalTime", """"hour":19,"minute":57""")
            route("active")
            turn()
            expect("old ETA discarded", frames.drop(stop).none { it[4] == 0x49 && it[5] == 19 && it[6] == 57 })
            event("Eta.ArrivalTime", """"hour":18,"minute":30""")
            expect("second route", frames.drop(stop).any { isTurn(it) })
            expect("second ETA", frames.drop(stop).any { it.isEta(18, 30) })
            val lost = frames.size
            refuseTurn = true
            turn(240)
            expect("USB failure detached port", !AdapterGateway.get(targetContext).usbReady() && !refuseTurn)
            expect("failed turn not written", frames.drop(lost).none { it[4] == 0x45 })
            val retry = frames.size
            attachPort(92)
            route("active")
            turn(240)
            expect("fresh turn after USB reconnect", frames.drop(retry).any { isTurn(it) } && lastTurnMeters() == 240)
            expect("no ETA from old port", frames.drop(retry).none { it[4] == 0x49 })
            route("error")
            val failed = frames.size
            turn()
            expect("no resurrection after ERROR", frames.drop(failed).none { it[4] == 0x45 })
            nav.setSourceMode(AppSettings.NAV_SOURCE_DIRECT, false)
            val switched = frames.size
            route("active")
            turn()
            expect("YNK ignored in mVite mode", frames.size == switched)
        }
    }

    /** Same receiver and adapter writer as real guidance. Only the USB endpoint is simulated. */
    /** Exercise the real YNK receiver, monitor and USB writer on an emulator without a GPS course. */
    private fun scriptedCompass(result: Bundle) {
        val monitor = CompassMonitor(targetContext)
        fun compass(frame: List<Int>) = frame[4] == 0x45 && frame[5] == 8
        fun checkReturn(start: Int, name: String) {
            val packets = frames.drop(start)
            val off = packets.indexOfFirst { it[4] == 0x48 && it[5] == 0 }
            val next = packets.indexOfFirst(::compass)
            expect("$name OFF followed by compass", off >= 0 && next > off)
            expect("$name no stale visual or ON", packets.none { isVisual(it) || it[4] == 0x48 && it[5] == 1 })
        }
        try {
            onMain {
                route("active")
                turn()
                monitor.start()
                event("SpeedLimit", """"value":5""")
                val sign = frames.lastOrNull { it[4] == 0x44 }
                result.putString("limit5", sign?.joinToString(" ") { "%02X".format(it) })
                expect("single byte speed limit 5", sign == listOf(187, 65, 161, 7, 68, 5, 237))
            }
            SystemClock.sleep(3200) // Let the monitor finish its startup grace inside active guidance.
            var start = 0
            onMain {
                expect("active guidance suppresses compass", frames.none(::compass))
                event("Position", """"lat":51.1263,"lon":71.4109,"heading":90,"speed":5,"accuracy":5""")
                event("Position", """"lat":51.1263,"lon":71.4109,"heading":0,"speed":0,"accuracy":5""")
                start = frames.size
                route("off")
            }
            SystemClock.sleep(480)
            checkReturn(start, "cancel at standstill")
            val east = frames.drop(start).firstOrNull(::compass)
            result.putString("firstCompass", east?.joinToString(" ") { "%02X".format(it) })
            expect("stationary sample does not replace east with north", east?.get(8) == 36)
            onMain {
                route("ready")
                start = frames.size
                route("off")
            }
            SystemClock.sleep(420)
            checkReturn(start, "short preview")
            onMain {
                nav.setOutputMode(NavigationOutputMode.TBT)
                route("active")
                turn()
                route("off")
                route("active")
                turn()
                start = frames.size
            }
            SystemClock.sleep(500)
            onMain {
                expect("new TBT trip keeps display", nav.active() && frames.drop(start).none(::compass))
                route("rerouting")
                start = frames.size
                route("off")
            }
            SystemClock.sleep(650)
            checkReturn(start, "cancel TBT reroute")
        } finally {
            onMain { monitor.stop() }
        }
    }

    private fun scriptedTbt() = onMain {
        AppSettings.setNavFinishCompassAuto(targetContext, false)
        AppSettings.setYnkTbtGuide(targetContext, true)
        AppSettings.setNavYnkLightText(targetContext, false)
        AppSettings.setNavYnkEventText(targetContext, false)
        AppSettings.setNavYnkJamText(targetContext, false)
        nav.setOutputMode(NavigationOutputMode.TBT)
        route("active")
        fun icon() = frames.lastOrNull { it[4] == 0x45 }?.get(5)
        fun line() = frames.lastOrNull { it[4] == 0x4a }?.drop(6)?.dropLast(1)
            ?.map { it.toByte() }?.toByteArray()?.toString(Charsets.UTF_16LE)
        fun detail(sign: String, action: String, code: Int, extra: String = "") {
            event("Maneuver", """"sign":"$sign","distance":110,"metric":"м","nextRoad":"Тест","action":"$action"$extra""")
            expect("$action expected $code got " + icon(), icon() == code)
        }
        detail("take_left", "SLIGHT_LEFT", 0x47)
        detail("take_left", "FORK_LEFT", 0x91)
        detail("take_left", "SLIGHT_LEFT", 0x47)
        detail("take_right", "SLIGHT_RIGHT", 0xA1, ""","highwayEntry":true""")
        detail("exit_right", "EXIT_RIGHT", 0xA4)
        detail("forward", "STRAIGHT", 0x5B, ""","landmarks":["INTO_TUNNEL"]""")
        detail("in_circular_movement", "ENTER_ROUNDABOUT", 0x68, ""","roundaboutAngle":225""")
        event("Maneuver.ExitNumber", """"value":3""")
        expect("angle survives exit number", icon() == 0x68)
        event("Maneuver.ExitNumber", """"value":null""")
        detail("turn_left", "LEFT", 0x46)
        event("Ahead", """"items":[{"kind":"maneuver","sign":"turn_left","dist":110},{"kind":"maneuver","sign":"turn_right","dist":193}]""")
        expect("close second turn got " + line(), line() == "Затем направо 80 м")
        event("Lanes", """"items":[{"dist":90,"distToManeuver":20,"forManeuver":"turn_left","allowed":["straight","left"],"recommended":["left"],"lanes":[[{"type":"left90","isHighlighted":true}],[{"type":"straightahead"}],[{"type":"straightahead"}]]}]""")
        expect("lane overrides second turn got " + line(), line() == "Левая из 3 полос")
        expect("lane keeps arrow and distance", icon() == 0x46 && lastTurnMeters() == 110)
        event("Lanes", """"items":[]""")
        expect("restore next", line() == "Затем направо 80 м")
        AppSettings.setYnkTbtGuide(targetContext, false)
        nav.onYnkTextSettingsChanged()
        expect("disabled guide", line() != "Затем направо 80 м")
        AppSettings.setYnkTbtGuide(targetContext, true)
        event("Ahead", """"items":[]""")
        detail("take_right", "FORK_RIGHT", 0x90)
        nav.setOutputMode(NavigationOutputMode.NORMAL)
        expect("no special icon in normal", icon() != 0x90)
        nav.setOutputMode(NavigationOutputMode.TBT)
        expect("mode switch restores fork", icon() == 0x90)
        route("off")
        route("active")
        detail("take_right", "SLIGHT_RIGHT", 0x42)
        route("off")
    }

    // Compass (08) and finish direction (02) are not turn instructions.
    private fun isVisual(frame: List<Int>) = frame[4] == 0x45 && frame[5] != 8
    private fun isCalculation(frame: List<Int>) = frame.size == 14 && frame[4] == 0x45 &&
        frame[5] == 9 && (6..12).all { frame[it] == 0 }
    private fun isTurn(frame: List<Int>) = isVisual(frame) && frame[5] != 2 && !isCalculation(frame)
    private fun turnMeters(frame: List<Int>) = (frame[9] shl 8) + frame[10]
    private fun lastTurnMeters() = frames.lastOrNull { isTurn(it) }?.let { turnMeters(it) }

    /** Inject the selected Android session, keeping source arbitration, text encoding and USB live. */
    private fun checkRedPowerReader() {
        fun read(playing: Int, title: (Parcel) -> Unit): RedPowerProtocol.Track? {
            val service = object : Binder() {
                override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
                    data.enforceInterface(RedPowerProtocol.Endpoint.MUSIC.descriptor)
                    requireNotNull(reply).writeNoException()
                    when (code) {
                        3 -> reply.writeInt(playing)
                        4 -> title(reply)
                        else -> error("Unexpected player query $code")
                    }
                    return true
                }
            }
            return RedPowerProtocol.track(service, null)
        }
        expect("NWD reads UTF-16 track", read(1) { it.writeString("Трасса 🎵") } ==
            RedPowerProtocol.Track("Трасса 🎵", "", true))
        expect("NWD allows an empty playlist", read(0) { it.writeString(null) } == null)
        expect("NWD rejects a non-boolean playback state",
            runCatching { read(2) { it.writeString("Track") } }.isFailure)
        expect("NWD rejects a missing title field", runCatching { read(1) {} }.isFailure)
        expect("NWD rejects trailing fields", runCatching {
            read(1) { it.writeString("Track"); it.writeInt(42) }
        }.isFailure)
    }

    private fun scriptedMedia() {
        checkRedPowerReader()
        val app = targetContext
        val uart = AppSettings.MEDIA_PROFILE_UART_REAL
        val android = AppSettings.MEDIA_PROFILE_UNIVERSAL_ANDROID
        lateinit var capture: UniversalMediaCapture
        val router = FrameRouter(app)
        fun profile(value: Int) {
            AppSettings.setMediaProfile(app, value)
            AppSettings.setMediaSourceDelayMs(app, value, 0)
            MediaFeature.get(app).onProfileChanged()
        }
        fun fm(epoch: Long, receivedAt: Long = SystemClock.elapsedRealtime()) {
            val status = AdapterProtocol.packet(0x7a, byteArrayOf(2, 101, 40))
            router.onFrame(status, epoch, receivedAt)
        }
        fun track(playing: Boolean, updated: Long) = AndroidMediaSessionClient.Snapshot(
            "ru.yandex.music", "Исполнитель", "Поездка", 150_000L, playing, updated,
        )
        fun hasText(from: Int, command: Int, text: String) = frames.drop(from).any {
            it[4] == command && it.subList(5, it.lastIndex) ==
                text.toByteArray(Charsets.UTF_16LE).map { b -> b.toInt() and 255 }
        }
        val old = SystemClock.elapsedRealtime() - 60_000L
        onMain {
            profile(uart)
            AppSettings.setMediaTextMode(app, AppSettings.MEDIA_TEXT_TRACK_ONLY)
            AppSettings.setOtherMediaSourceMode(app, AppSettings.OTHER_SOURCE_ANDROID)
            AppSettings.setMediaSourceReassertEnabled(app, false)
            RadioStationStore.setStationName(app, "FM", "101.4", "Волна")
            capture = UniversalMediaCapture(app)
            fm(90L)
            expect("UART shows saved station", hasText(0, 0x20, "Волна"))
            capture.scanWithSession(track(false, old), false)
            expect("paused track cannot replace FM", frames.none { it[4] == 0x23 })
        }
        // Let the isolated startup FM status age while a paused session remains visible.
        SystemClock.sleep(2800)
        onMain {
            val playing = track(true, SystemClock.elapsedRealtime())
            capture.scanWithSession(playing, true)
            expect("UART recovers fresh playback without a profile switch", hasText(0, 0x23, "Поездка"))
            val repeated = frames.size
            capture.scanWithSession(playing, true)
            expect("poll does not flood USB", frames.size == repeated)

            // A real tuner change now outranks the old PLAYING snapshot.
            fm(90L)
            capture.scanWithSession(playing, true)
            expect("fresh FM regains priority", hasText(repeated, 0x20, "Волна") &&
                frames.drop(repeated).none { it[4] == 0x23 })
            val reconnect = frames.size
            attachPort(91L)
            fm(90L)
            capture.scanWithSession(playing, true)
            expect("new USB restores current track", hasText(reconnect, 0x23, "Поездка"))
            expect("old USB cannot restore FM", frames.drop(reconnect).none { it[4] == 0x20 })

            // RedPower can echo the same frequency both before and after Android starts.
            val now = SystemClock.elapsedRealtime()
            fm(91L, now - 3_000L)
            capture.scanWithSession(track(false, old), false)
            fm(91L, now - 1_500L)
            fm(91L, now)
            val recovery = frames.size
            val resumed = track(true, now - 1_000L)
            capture.scanWithSession(resumed, true)
            fm(91L)
            capture.scanWithSession(resumed, true)
            expect("continuous FM echoes cannot reclaim active playback",
                hasText(recovery, 0x23, "Поездка") && frames.drop(recovery).none { it[4] == 0x20 })
            capture.scanWithSession(track(false, now), false)
            val returnToRadio = frames.size
            fm(91L)
            expect("same FM station returns after pause", hasText(returnToRadio, 0x20, "Волна"))
            expect("UART writes text only", frames.none { it[4] == 0x7a })

            profile(android)
            val start = frames.size
            val powerAmp = AndroidMediaSessionClient.Snapshot(
                "com.maxmpz.audioplayer", "", "В дороге", 80_000L, true, SystemClock.elapsedRealtime(),
            )
            capture.scanWithSession(powerAmp, true)
            expect("Android sends the current title", hasText(start, 0x23, "В дороге"))
            val reconnected = frames.size
            attachPort(92L)
            capture.scanWithSession(powerAmp, true)
            expect("Android restores identical title after USB change", hasText(reconnected, 0x23, "В дороге"))
            val song = track(true, SystemClock.elapsedRealtime())
            capture.scanWithSession(song, true)
            for (pause in listOf(track(false, old), null)) {
                val beforePause = frames.size
                capture.scanWithSession(pause, false)
                expect("pause and empty session do not transmit", frames.size == beforePause)
                capture.scanWithSession(song, true)
                capture.scanWithSession(song, true)
                expect("Android restores mode then title once after pause or empty session",
                    frames.drop(beforePause).map { it[4] } == listOf(0x7a, 0x23) &&
                        hasText(beforePause, 0x23, "Поездка"))
            }
            val tuner = frames.size
            capture.scanWithSession(AndroidMediaSessionClient.Snapshot(
                "com.redpower.radio", "В дороге", "FM 101.4", -1L, true, SystemClock.elapsedRealtime(),
            ), true)
            expect("Android resolves FM from title without learning the old track",
                hasText(tuner, 0x20, "Волна") && !hasText(tuner, 0x20, "В дороге"))
            for (pkg in listOf("ru.yandex.music", "ru.yandex.radio")) {
                val from = frames.size
                capture.scanWithSession(AndroidMediaSessionClient.Snapshot(
                    pkg, "Исполнитель", "После FM", -1L, true, SystemClock.elapsedRealtime(),
                ), true)
                expect("$pkg recovers source and text from FM", frames.drop(from).any { it[4] == 0x7a } &&
                    hasText(from, 0x23, "После FM"))
                val station = frames.size
                capture.scanWithSession(AndroidMediaSessionClient.Snapshot(
                    "com.nw.radio", "После FM", "FM1 101,4 МГц", -1L, true, SystemClock.elapsedRealtime(),
                ), true)
                expect("RedPower returns to saved station", hasText(station, 0x20, "Волна") &&
                    StateStore.media().packageName == "com.nw.radio")
            }
        }
        // A late boot retry must not send an older song, even if Android keeps its metadata.
        var first = 0
        onMain {
            AppSettings.setMediaSourceReassertEnabled(app, true)
            attachPort(93L)
            first = frames.size
            capture.scanWithSession(track(true, SystemClock.elapsedRealtime()), true)
            capture.scanWithSession(track(false, SystemClock.elapsedRealtime()), false)
        }
        SystemClock.sleep(6100)
        onMain {
            expect("pause cancels both scheduled repeats", frames.drop(first).count { it[4] == 0x23 } == 1)
            attachPort(94L)
            first = frames.size
            capture.scanWithSession(track(true, SystemClock.elapsedRealtime()), true)
        }
        SystemClock.sleep(6200)
        onMain {
            expect("late boot replays text once after the regular retry",
                frames.drop(first).count { it[4] == 0x23 } == 3)
            expect("late boot retry does not clear the source again",
                frames.drop(first).count { it[4] == 0x7a } == 1)
            val events = SupportReport.build(app, "media", "12345678-1234-43ab-b678-123456789abc")
                .getJSONArray("events").toString()
            expect("manual media report retains startup and decisions",
                listOf("start ", "UART_RELEASE", "ANDROID_RETRY", "station=MANUAL").all { it in events })
            expect("no song, station or artist names in report",
                listOf("Поездка", "Исполнитель", "В дороге", "Волна").none { it in events })
        }

        lateinit var calls: RedPowerCalls
        val music = RedPowerCapture.Sample(Nwd.MUSIC, track = RedPowerProtocol.Track("Трасса", "Дуэт", true))
        val radio = RedPowerCapture.Sample(Nwd.RADIO, RedPowerProtocol.tuning(1, 10140, "RDS", null))
        val bt = RedPowerCapture.Sample(Nwd.BLUETOOTH, track = RedPowerProtocol.Track("Вечер", "Трио", true))
        val phone = RedPowerBluetooth.State(2, "Тестовый контакт", null)
        val redPower = AppSettings.MEDIA_PROFILE_REDPOWER
        onMain {
            AppSettings.setMediaArtistDelayMs(app, 10)
            AppSettings.setMediaSourceDelayMs(app, android, 770)
            profile(redPower)
            AppSettings.setMediaTextMode(app, AppSettings.MEDIA_TEXT_ARTIST_THEN_TRACK)
            AppSettings.setCallEnabled(app, true)
            AppSettings.setCallSourceMode(app, AppSettings.CALL_SOURCE_BLUETOOTH)
            calls = RedPowerCalls(app)
            expect("RedPower ignores Android timings", AppSettings.mediaSourceDelayMs(app) == 0 &&
                AppSettings.mediaArtistDelayMs(app) == 2500 && !AppSettings.mediaSourceReassertEnabled(app))
            first = frames.size
            radio.report(app, track(true, old), null)
            expect("NWD wins over stale Android playback", hasText(first, 0x20, "Волна") &&
                frames.drop(first).none { it[4] == 0x23 })
            music.report(app, null, null)
            expect("NWD immediately sends USB artist", hasText(first, 0x22, "Дуэт"))
            calls.update(phone)
            expect("incoming call replaces music", hasText(first, 0x21, "Входящий · Тестовый контакт"))
            calls.update(phone.copy(call = 3))
            expect("timer starts when answered", hasText(first, 0x21, "Тестовый контакт 0:00"))
            first = frames.size
            bt.report(app, null, null)
        }
        SystemClock.sleep(2700)
        onMain {
            expect("only the active call timer during the interrupted track",
                frames.size == first + 2 && hasText(first, 0x21, "Тестовый контакт 0:01") &&
                hasText(first, 0x21, "Тестовый контакт 0:02"))
            calls.update(phone.copy(call = 0))
            bt.report(app, null, null)
            expect("one reset then current BT source and artist", frames.drop(first).count { it[4] == 0x7a } == 2 &&
                frames.drop(first).any { it[4] == 0x7a && it[8] == 0x0b } && hasText(first, 0x21, "Трио"))
            first = frames.size
            bt.report(app, null, null)
            expect("a repeated sample does not restart artist timer", frames.size == first)
        }
        SystemClock.sleep(2700)
        onMain {
            expect("Bluetooth title after artist", hasText(first, 0x21, "Вечер") && frames.size == first + 1)
            first = frames.size
            val stream = AndroidMediaSessionClient.Snapshot("test.radio.internet", "", "Поток", -1L, true, old)
            RedPowerCapture.Sample(Nwd.ANDROID).report(app, stream, null)
            expect("Internet radio without artist is immediate Android text", hasText(first, 0x23, "Поток"))
            calls.update(phone.copy(call = 1))
            expect("outgoing call", hasText(first, 0x21, "Исходящий · Тестовый контакт"))
            calls.clear()
            expect("call ownership released", !StateStore.call().active)
            val report = SupportReport.build(app, "media", "12345678-1234-43ab-b678-123456789abc").toString()
            expect("NWD caller excluded from diagnostics", !report.contains("Тестовый контакт"))
            music.report(app, null, null)
            AppSettings.setMediaProfile(app, android)
            MediaFeature.get(app).onProfileChanged()
            expect("Android timings preserved", AppSettings.mediaSourceDelayMs(app) == 770 &&
                AppSettings.mediaArtistDelayMs(app) == 10 && AppSettings.mediaSourceReassertEnabled(app))
            first = frames.size
        }
        SystemClock.sleep(2700)
        expect("switching profiles discards NWD title", !hasText(first, 0x22, "Трасса"))
    }

    private fun verifyWire() {
        expect("headers, lengths and checksums", frames.isNotEmpty() && frames.all {
            it.take(3) == listOf(187, 65, 161) && it[3] == it.size && (it.dropLast(1).sum() and 255) == it.last()
        })
        if (media428) return
        // CompassMonitor sends 0x45/0x08 outside guidance. It is independent of navigation ON.
        val packets = frames.toList()
        val visuals = packets.indices.filter { isVisual(packets[it]) }
        expect("ON precedes each navigation visual", visuals.isNotEmpty() && visuals.all {
            it > 0 && packets[it - 1][4] == 0x48 && packets[it - 1][5] == 1
        })
        expect("each ETA has an explicit type before its checksum", packets.filter { it[4] == 0x49 }.all {
            it.size == 9 && it[7] == 0x09
        })
    }

    private fun onMain(block: () -> Unit) {
        var failure: Throwable? = null
        runOnMainSync { try { block() } catch (t: Throwable) { failure = t } }
        failure?.let { throw it }
    }

    private fun expect(name: String, ok: Boolean) {
        checks++
        if (!ok) errors.add(name)
    }

    private fun hasTime(h: Int, m: Int) = frames.any { it[4] == 0x49 && it[5] == h && it[6] == m }
    private fun lastTime() = frames.lastOrNull { it[4] == 0x49 }?.subList(5, 7)
    private fun route(value: String) = event("RouteState", """"value":"$value"""")
    private fun turn(meters: Int = 320) = event("Maneuver", """"sign":"turn_right","distance":$meters,"metric":"м","nextRoad":"Тест"""")
    private fun event(event: String, fields: String) {
        receiver.onReceive(targetContext, Intent(YnkHookReceiver.ACTION)
            .putExtra("payload", """{"event":"$event",$fields}"""))
    }

    private fun attachPort(epoch: Long) {
        val gateway = AdapterGateway.get(targetContext)
        transport = gateway.javaClass.getDeclaredField("transport").apply { isAccessible = true }.get(gateway)!!
        val type = UsbSerialPort::class.java
        val port = Proxy.newProxyInstance(type.classLoader, arrayOf(type)) { proxy, method, args ->
            when (method.name) {
                "write" -> {
                    val frame = (args[0] as ByteArray).map { it.toInt() and 255 }
                    if (refuseTurn && frame[4] == 0x45) {
                        refuseTurn = false
                        throw IOException("test USB disconnected")
                    }
                    if (frame == loadingFrame) loadingTimes.add(SystemClock.uptimeMillis())
                    if (media428) {
                        if (frame[4] in 0x20..0x25 || frame[4] == 0x7a) {
                            frames.add(frame)
                            redPowerDemo?.onWrite(frame)
                        }
                    } else if (frame[4] in 0x44..0x4a) {
                        if (fix415) writes.add(Write(SystemClock.uptimeMillis(), frame))
                        frames.add(frame)
                    }
                    null
                }
                "equals" -> proxy === args[0]
                "hashCode" -> System.identityHashCode(proxy)
                "toString" -> "test USB"
                "isOpen" -> true
                else -> null
            }
        }
        synchronized(transport) {
            set("port", port)
            set("readRunning", true)
            set("desiredConnection", true)
            set("connectionEpoch", epoch)
            set("connectedAtElapsed", SystemClock.elapsedRealtime())
            set("lastRxAtElapsed", SystemClock.elapsedRealtime())
        }
        StateStore.setAdapter(targetContext, StateStore.adapter().withUsb(true, "test USB"))
    }

    private fun set(name: String, value: Any) {
        transport.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(transport, value)
    }
}
