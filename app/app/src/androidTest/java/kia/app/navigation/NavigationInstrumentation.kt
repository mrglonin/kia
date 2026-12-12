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

/** Disposable emulator only. Run the real receiver, navigation state, encoder and USB writer. */
class NavigationInstrumentation : Instrumentation() {
    private val frames = CopyOnWriteArrayList<List<Int>>()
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
                attachPort(91)
            }
            if (liveSeconds > 0) {
                // No injected events in this mode. Only Android broadcasts from the running Navigator.
                val names = listOf("Heartbeat", "RouteState", "Maneuver", "Eta.DistanceLeft", "Eta.TimeLeft", "Eta.ArrivalTime")
                SystemClock.sleep(liveSeconds * 1000L)
                result.putString("received", names.associateWith { YnkHookState.count(it) }.toString())
                for (name in names) expect(name, YnkHookState.count(name) > 0)
                for (cmd in listOf(0x45, 0x47, 0x48, 0x49)) {
                    expect("USB " + cmd.toString(16), frames.any { it[4] == cmd })
                }
                val packets = frames.toList()
                result.putString("time", packets.filter { it[4] == 0x49 }.map { it.subList(5, 7) }.distinct().toString())
                result.putString("compass", packets.count { it[4] == 0x45 && it[5] == 8 }.toString())
                val segments = mutableListOf<MutableSet<Int>>(mutableSetOf())
                for (frame in packets) {
                    if (frame[4] == 0x48 && frame[5] == 0) segments.add(mutableSetOf())
                    else if (frame[4] != 0x45 || frame[5] != 8) segments.last().add(frame[4])
                }
                result.putString("routesWithTurnDistanceTime", segments.count {
                    it.containsAll(listOf(0x45, 0x47, 0x49))
                }.toString())
            } else {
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
            expect("second route", frames.drop(stop).any { it[4] == 0x45 })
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
            expect("fresh turn after USB reconnect", frames.drop(retry).any { it[4] == 0x45 } && lastTurnMeters() == 240)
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

    private fun lastTurnMeters(): Int? =
        frames.lastOrNull { it[4] == 0x45 }?.let { (it[9] shl 8) + it[10] }

    private fun verifyWire() {
        // CompassMonitor sends 0x45/0x08 outside guidance. It is independent of navigation ON.
        val packets = frames.toList()
        val turns = packets.indices.filter { packets[it][4] == 0x45 && packets[it][5] != 8 }
        expect("ON precedes each turn", turns.isNotEmpty() && turns.all {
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
