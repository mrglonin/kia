package kia.app.navigation.cluster

import android.content.Context
import android.os.SystemClock
import kia.app.core.AppLog
import kia.app.navigation.domain.DirectSupportTrace
import kia.app.navigation.domain.DirectStartupTrace
import kia.app.core.StateStore
import kia.app.navigation.domain.DirectReconnectRoute
import kia.app.navigation.domain.NavigationModeSettings
import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterGateway
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.DirectRouteSession

class NavigationClusterSender(context: Context) {
    private val app: Context?
    private val normalOutput: NormalNavigationOutput = NormalNavigationOutput()
    internal val tbtOutput: TbtNavigationOutput = TbtNavigationOutput()
    private val finishDirectionOutput: FinishDirectionNavigationOutput =
        FinishDirectionNavigationOutput()
    private val visuals = NavigationVisualWriter(::sendRoute) { SystemClock.elapsedRealtime() }
    internal val directReconnect = DirectReconnectRoute()
    internal var directSession: DirectRouteSession? = null
        set(value) {
            if (value !== field) {
                visuals.reset()
                tbtOutput.select(null, null)
            }
            field = value
        }

    init {
        this.app = context.getApplicationContext()
    }

    fun sendActive(active: Boolean): AdapterTxOutcome = visuals.sendActive(active)

    private fun sendRoute(command: AdapterCommand): AdapterTxOutcome? {
        val gateway = AdapterGateway.get(app!!)
        val session = directSession
        return if (session == null) gateway.send(command) else gateway.sendDirectNavigation(command, session)
    }

    fun sendManeuver(imageId: String?, distance: Float, km: Boolean): AdapterTxOutcome =
        sendManeuver(imageId, distance, km, -1)

    fun sendManeuver(imageId: String?, distance: Float, km: Boolean, progressBucket: Int): AdapterTxOutcome {
        if (directReconnect.holdsVisual(directSession)) return AdapterTxOutcome.BLOCKED
        val logicalProgress: Int = NavigationClusterSender.normalizeProgress(progressBucket)
        val txProgress: Int = AdapterProtocol.txProgressBucket(logicalProgress)
        val tbt: Boolean = NavigationModeSettings.isTbt(app)
        val frame =
            if (tbt) tbtOutput.maneuver(imageId, distance, km, logicalProgress)
            else normalOutput.maneuver(imageId, distance, km, logicalProgress)
        val outcome = visuals.sendManeuver(AdapterCommand.loud("nav maneuver", frame))
        val summary: String =
            ("maneuver " +
                imageId +
                " dist=" +
                distance +
                (if (km) "km" else "m") +
                " progress=" +
                logicalProgress +
                " txProgress=" +
                txProgress +
                " mode=" +
                NavigationModeSettings.label(app) +
                " bytes=" +
                AdapterProtocol.hex(frame))
        recordTx(summary, outcome)
        return outcome
    }

    fun sendManeuverWithGrayRoad(
        imageId: String?,
        grayRoadId: String?,
        distance: Float,
        km: Boolean,
        progressBucket: Int,
    ): AdapterTxOutcome {
        if (directReconnect.holdsVisual(directSession)) return AdapterTxOutcome.BLOCKED
        val logicalProgress: Int = NavigationClusterSender.normalizeProgress(progressBucket)
        val txProgress: Int = AdapterProtocol.txProgressBucket(logicalProgress)
        val tbt: Boolean = NavigationModeSettings.isTbt(app)
        val frame =
            if (tbt)
                tbtOutput.maneuver(imageId, distance, km, logicalProgress)
            else
                normalOutput.maneuverWithGrayRoad(
                    imageId,
                    grayRoadId,
                    distance,
                    km,
                    logicalProgress,
                )
        val outcome = visuals.sendManeuver(AdapterCommand.loud("nav maneuver gray", frame))
        if (outcome == AdapterTxOutcome.WRITTEN)
            directSession?.let { DirectSupportTrace.road(it, DirectStartupTrace.RoadUpdate.WRITTEN) }
        val summary: String =
            ("maneuver+gray " +
                imageId +
                " gray=" +
                grayRoadId +
                " dist=" +
                distance +
                (if (km) "km" else "m") +
                " progress=" +
                logicalProgress +
                " txProgress=" +
                txProgress +
                " mode=" +
                NavigationModeSettings.label(app) +
                " bytes=" +
                AdapterProtocol.hex(frame))
        recordTx(summary, outcome)
        return outcome
    }

    fun sendEta(distance: Float, km: Boolean): AdapterTxOutcome? {
        val frame = AdapterProtocol.etaDistance(distance, km)
        val outcome: AdapterTxOutcome? =
            sendRoute(AdapterCommand.loud("nav eta", frame))
        recordTx(
            ("eta distance=" +
                distance +
                (if (km) "km" else "m") +
                " bytes=" +
                AdapterProtocol.hex(frame)),
            outcome,
        )
        return outcome
    }

    fun sendEtaTime(hour: Int, minute: Int): AdapterTxOutcome? {
        val frame = AdapterProtocol.etaTime(hour, minute)
        val outcome: AdapterTxOutcome? =
            sendRoute(AdapterCommand.loud("nav eta time", frame))
        recordTx(
            ("eta time=" +
                hour +
                ":" +
                (if (minute < 10) "0" else "") +
                minute +
                " bytes=" +
                AdapterProtocol.hex(frame)),
            outcome,
        )
        return outcome
    }

    fun sendText(text: String?): AdapterTxOutcome? {
        val frame = AdapterProtocol.navText(text)
        val outcome: AdapterTxOutcome? =
            sendRoute(AdapterCommand.loud("nav text", frame))
        recordTx(
            "text=" + NavigationClusterSender.clean(text) + " bytes=" + AdapterProtocol.hex(frame),
            outcome,
        )
        return outcome
    }

    fun sendSpeedLimit(kmh: Int): AdapterTxOutcome? {
        val frame = AdapterProtocol.speedLimit(kmh)
        val outcome: AdapterTxOutcome? =
            sendRoute(AdapterCommand.loud("nav speed", frame))
        recordTx("speedLimit=" + kmh + " bytes=" + AdapterProtocol.hex(frame), outcome)
        return outcome
    }

    /** Use the same ON → visual ordering as turns, without caching a synthetic maneuver. */
    internal fun sendRouteCalculation(session: DirectRouteSession): AdapterTxOutcome {
        // A fresh preview can draw on a rebound port. Keep cached turns and arrows locked.
        if (!session.ynkProfile || session !== directSession) return AdapterTxOutcome.BLOCKED
        val frame = AdapterProtocol.routeCalculation()
        val outcome = visuals.sendManeuver(AdapterCommand.loud("nav route calculation", frame))
        recordTx("route calculation bytes=" + AdapterProtocol.hex(frame), outcome)
        return outcome
    }

    fun sendCompassStep(uiStep: Int): AdapterTxOutcome? {
        val frame = AdapterProtocol.compassStep(uiStep)
        val outcome: AdapterTxOutcome? =
            AdapterGateway.get(app!!).send(AdapterCommand.quiet("nav compass", frame))
        recordTx(
            "compass step=" + uiStep + " format=kia-navi bytes=" + AdapterProtocol.hex(frame),
            outcome,
        )
        return outcome
    }

    fun sendDirectionToFinish(
        uiStep: Int,
        distance: Float,
        km: Boolean,
        force: Boolean = false,
    ): AdapterTxOutcome? {
        if (directReconnect.holdsVisual(directSession)) return AdapterTxOutcome.BLOCKED
        val frame = finishDirectionOutput.directionToFinish(uiStep, distance, km)
        val outcome = visuals.sendFinish(frame, force) ?: return null
        recordTx(
            "finish direction step=$uiStep dist=$distance${if (km) "km" else "m"} bytes=${AdapterProtocol.hex(frame)}",
            outcome,
        )
        return outcome
    }

    fun resetNavigationRoute() = visuals.reset()

    private fun recordTx(line: String?, outcome: AdapterTxOutcome?) {
        val recorded: String = NavigationClusterSender.clean(line) + " outcome=" + outcome
        AppLog.navigation(
            app,
            "Navigation TX " + outcome + ": " + NavigationClusterSender.clean(line),
        )
        StateStore.appendNavigationTx(app, recorded)
    }

    companion object {
        @JvmStatic
        fun finishDirectionVisualKey(frame: ByteArray?): String? {
            if (frame == null || frame.size < 13) return AdapterProtocol.hex(frame)
            return ((frame.get(5).toInt() and 0xff).toString() +
                "|" +
                (frame.get(6).toInt() and 0xff) +
                "|" +
                (frame.get(7).toInt() and 0xff) +
                "|" +
                (frame.get(8).toInt() and 0xff) +
                "|" +
                (frame.get(9).toInt() and 0xff) +
                "|" +
                (frame.get(10).toInt() and 0xff) +
                "|" +
                (frame.get(11).toInt() and 0xff) +
                "|" +
                (frame.get(12).toInt() and 0xff))
        }

        private fun normalizeProgress(progressBucket: Int): Int {
            if (progressBucket < 0) return 0
            return Math.max(0, Math.min(9, progressBucket))
        }

        private fun clean(value: String?): String {
            return if (value == null) "" else value.trim()
        }
    }
}
