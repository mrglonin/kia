package kia.app.navigation

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import com.hoho.android.usbserial.driver.UsbSerialPort
import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.navigation.capture.YnkHookReceiver
import kia.app.navigation.capture.YnkHookState
import kia.app.navigation.domain.NavigationFeature
import kia.app.navigation.domain.NavigationOutputMode
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.AdapterProtocol

/** Disposable emulator only. Run the real receiver, navigation state, encoder and USB writer. */
class NavigationInstrumentation : Instrumentation() {
    private val frames = CopyOnWriteArrayList<List<Int>>()
    private val loadingFrame = requireNotNull(AdapterProtocol.navText("Загрузка маршрута")).map { it.toInt() and 255 }
    private val loadingTimes = CopyOnWriteArrayList<Long>()
    private val errors = mutableListOf<String>()
    private var checks = 0
    private var liveSeconds = 0
    private var arrival = false
    @Volatile private var refuseTurn = false
    private val receiver = YnkHookReceiver()
    private lateinit var transport: Any
    private val nav get() = NavigationFeature.get(targetContext)

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        liveSeconds = arguments?.getString("liveSeconds")?.toIntOrNull()?.coerceIn(0, 180) ?: 0
        arrival = liveSeconds > 0 && arguments?.getString("arrival") == "true"
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            check(Build.MODEL.contains("sdk_gphone") || Build.HARDWARE in setOf("ranchu", "goldfish"))
            onMain {
                val app = targetContext
                AppSettings.applyDefaults(app)
                AppSettings.setCrashReportsEnabled(app, false)
                AppSettings.setNavigationEnabled(app, true)
                AppSettings.setNavSourceMode(app, AppSettings.NAV_SOURCE_DIRECT, true)
                AppSettings.setNavOutputMode(app, NavigationOutputMode.NORMAL)
                AppSettings.setNavStraightUntilMain(app, false)
                AppSettings.setNavEtaTimeMode(app, if (arrival) AppSettings.NAV_ETA_TIME_ARRIVAL
                    else AppSettings.NAV_ETA_TIME_REMAINING)
                AppSettings.setNavMicroManeuvers(app, true)
                AppSettings.setNavMicroMaxDistanceMeters(app, 150)
                attachPort(if (liveSeconds > 0) 91L else 90L)
            }
            if (liveSeconds > 0) {
                // No injected events in this mode. Only Android broadcasts from the running Navigator.
                val names = listOf("Heartbeat", "RouteState", "Maneuver", "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime")
                SystemClock.sleep(liveSeconds * 1000L)
                result.putString("received", names.associateWith { YnkHookState.count(it) }.toString())
                for (name in names) expect(name, YnkHookState.count(name) > 0)
                for (cmd in listOf(0x47, 0x48, 0x49)) {
                    expect("USB " + cmd.toString(16), frames.any { it[4] == cmd })
                }
                val packets = frames.toList()
                expect("USB 45 real maneuver", packets.any { isTurn(it) })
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
                result.putString("time", packets.filter { it[4] == 0x49 }.map { it.subList(5, 7) }.distinct().toString())
                result.putString("compass", packets.count { it[4] == 0x45 && it[5] == 8 }.toString())
                val segments = mutableListOf<MutableSet<Int>>(mutableSetOf())
                for (frame in packets) {
                    if (frame[4] == 0x48 && frame[5] == 0) segments.add(mutableSetOf())
                    else if (frame[4] != 0x45 || isTurn(frame)) segments.last().add(frame[4])
                }
                result.putString("routesWithTurnDistanceTime", segments.count {
                    it.containsAll(listOf(0x45, 0x47, 0x49))
                }.toString())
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
            expect("8.7 km to finish", frames.drop(reconnect).lastOrNull { it[4] == 0x47 }
                ?.subList(6, 10) == listOf(0, 8, 7, 1))
        }
        SystemClock.sleep(1800)
        onMain {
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
            expect("first turn at 320 m", frames.any { it[4] == 0x45 && it[9] == 1 && it[10] == 64 })
            expect("1.2 km to finish", frames.any { it[4] == 0x47 && it.subList(6, 10) == listOf(0, 1, 2, 1) })
            expect("under an hour", hasTime(0, 17))
        }
        SystemClock.sleep(1000)
        onMain {
            expect("independent ETA repeat", frames.count { it[4] == 0x49 && it[5] == 0 && it[6] == 17 } >= 2)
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
            event("Lanes", """"items":[{"dist":90,"distToManeuver":230,"recommended":["straight"],"allowed":["straight","left"]}]""")
            expect("intermediate lane", lastTurnMeters() == 90)
            event("Lanes", """"items":[]""")
            expect("restore turn after lane", lastTurnMeters() == 320)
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
            expect("second ETA", frames.drop(stop).any { it[4] == 0x49 && it[5] == 18 && it[6] == 30 })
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

    // Compass (08) and finish direction (02) are not turn instructions.
    private fun isVisual(frame: List<Int>) = frame[4] == 0x45 && frame[5] != 8
    private fun isCalculation(frame: List<Int>) = frame.size == 14 && frame[4] == 0x45 &&
        frame[5] == 9 && (6..12).all { frame[it] == 0 }
    private fun isTurn(frame: List<Int>) = isVisual(frame) && frame[5] != 2 && !isCalculation(frame)
    private fun turnMeters(frame: List<Int>) = (frame[9] shl 8) + frame[10]
    private fun lastTurnMeters() = frames.lastOrNull { isTurn(it) }?.let { turnMeters(it) }

    private fun verifyWire() {
        // CompassMonitor sends 0x45/0x08 outside guidance. It is independent of navigation ON.
        val packets = frames.toList()
        val visuals = packets.indices.filter { isVisual(packets[it]) }
        expect("ON precedes each navigation visual", visuals.isNotEmpty() && visuals.all {
            it > 0 && packets[it - 1][4] == 0x48 && packets[it - 1][5] == 1
        })
        expect("headers, lengths and checksums", frames.isNotEmpty() && frames.all {
            it.take(3) == listOf(187, 65, 161) && it[3] == it.size && (it.dropLast(1).sum() and 255) == it.last()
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
                    if (frame[4] in 0x44..0x4a) frames.add(frame)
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
