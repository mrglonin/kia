package kia.app.protocol.adapter

import kia.app.diagnostics.SupportEvents
import android.content.Context
import android.os.SystemClock
import java.util.Locale
import kia.app.core.AppLog
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.transport.usb.UsbReceiveState
import kia.app.transport.usb.UsbTransport

class AdapterGateway private constructor(context: Context) {
    private val app: Context?
    private val transport: UsbTransport
    private val router: FrameRouter
    private val infoDiscovery: AdapterInfoDiscoveryPolicy = AdapterInfoDiscoveryPolicy()
    private val directReconnect = DirectReconnectHandoff()
    private var directSession: DirectRouteSession? = null
    @kotlin.concurrent.Volatile private var exclusiveUpdateMode: Boolean = false

    init {
        this.app = context.getApplicationContext()
        this.router = FrameRouter(app)
        this.transport =
            UsbTransport(
                app,
                kia.app.transport.usb.UsbTransport.Listener {
                    frame: ByteArray?,
                    epoch: Long,
                    receivedElapsed: Long ->
                    infoDiscovery.observeReply(frame, epoch)
                    router.onFrame(frame, epoch, receivedElapsed)
                },
            )
    }

    fun start() {
        transport.connect()
    }

    fun stop() {
        transport.close()
    }

    // Snapshot port readiness and the session that supplied the replies at a single point in time.
    private fun sessionInfo(): AdapterSessionInfo = synchronized(transport) {
        val epoch = transport.readyEpoch()
        val identity = if (exclusiveUpdateMode) AdapterSessionInfo(epoch > 0L) else infoDiscovery.snapshot(epoch)
        identity.copy(lastRxElapsed = if (epoch > 0L) transport.lastRxAtElapsedRealtime() else 0L)
    }

    fun usbReady(): Boolean {
        return transport.ready()
    }

    internal fun firmwareConnectionEpoch(): Long = transport.readyEpoch()

    internal fun sendFirmwareForConnection(command: AdapterCommand, epoch: Long): AdapterTxOutcome? {
        val frame = command.frame ?: return AdapterTxOutcome.BLOCKED
        if (!exclusiveUpdateMode || !command.firmwareUpdate) return AdapterTxOutcome.BLOCKED
        return transport.writeQuietIfConnected(frame, epoch)
    }

    fun connectionEpoch(): Long {
        return transport.connectionEpoch()
    }

    internal fun readyConnectionEpoch(): Long = transport.readyEpoch()

    internal fun receiveState(): UsbReceiveState? = transport.receiveState()

    fun reconnect(reason: String?) {
        transport.reconnect(reason)
    }

    @Synchronized
    internal fun reconnectIfReceiveStateUnchanged(reason: String?, observed: UsbReceiveState): Boolean {
        if (exclusiveUpdateMode) return false
        val precedingOrigin = transport.watchdogOriginEpoch
        val uid = infoDiscovery.snapshot(observed.epoch).uid
        if (!transport.reconnectIfReceiveStateUnchanged(reason, observed)) return false
        directReconnect.watchdogReopened(directSession, observed.epoch, precedingOrigin, uid, SystemClock.elapsedRealtime())
        return true
    }

    fun send(command: AdapterCommand?): AdapterTxOutcome? = send(command, null)

    internal fun sendMediaForConnection(command: AdapterCommand, epoch: Long): AdapterTxOutcome? =
        send(command, epoch)

    private fun send(command: AdapterCommand?, epoch: Long?): AdapterTxOutcome? {
        if (command == null || command.frame == null) return AdapterTxOutcome.BLOCKED
        val importantMedia: Boolean = AdapterGateway.isImportantMediaCommand(command.label)
        if (exclusiveUpdateMode && !command.firmwareUpdate) {
            if (!command.quiet || importantMedia) {
                AppLog.line(app, "Adapter: blocked during firmware update " + command.label)
            }
            supportTx(command, AdapterTxOutcome.BLOCKED)
            return AdapterTxOutcome.BLOCKED
        }
        val outcome = if (epoch == null) transport.write(command.frame, command.quiet)
            else transport.writeQuietIfConnected(command.frame, epoch)
        supportTx(command, outcome)
        if (
            command.label.startsWith("call ") ||
                importantMedia ||
                AdapterGateway.isNavigationCommand(command.label)
        ) {
            val line: String =
                ("Adapter TX " +
                    outcome +
                    ": " +
                    command.label +
                    " " +
                    AdapterProtocol.hex(command.frame))
            if (AdapterGateway.isNavigationCommand(command.label)) AppLog.navigation(app, line)
            else AppLog.line(app, line)
        }
        return outcome
    }

    private fun supportTx(command: AdapterCommand, outcome: AdapterTxOutcome?) {
        val id = command.frame?.getOrNull(4)?.toInt()?.and(0xff) ?: return
        SupportEvents.tx(command.label, id, outcome)
    }

    fun send(frame: ByteArray?, quiet: Boolean): AdapterTxOutcome? {
        if (
            exclusiveUpdateMode &&
                (frame == null ||
                    frame.size < 5 ||
                    (frame.get(4).toInt() and 0xff) != AdapterProtocol.CMD_FIRMWARE)
        ) {
            if (!quiet) AppLog.line(app, "Adapter: blocked raw frame during firmware update")
            return AdapterTxOutcome.BLOCKED
        }
        return transport.write(frame, quiet)
    }

    fun beginExclusiveUpdate() {
        synchronized(this) {
            exclusiveUpdateMode = true
            resetDirectRouteSession()
        }
        StateStore.updateUpdates(app) { current -> requireNotNull(current).withExclusiveUsbMode(true) }
        AppLog.line(app, "Adapter: exclusive firmware update mode on")
    }

    fun endExclusiveUpdate() {
        // An MCU restart need not detach the USB serial bridge or advance its connection epoch.
        if (exclusiveUpdateMode) infoDiscovery.invalidate()
        exclusiveUpdateMode = false
        StateStore.updateUpdates(app) { current -> requireNotNull(current).withExclusiveUsbMode(false) }
        AppLog.line(app, "Adapter: exclusive firmware update mode off")
    }

    fun exclusiveUpdateMode(): Boolean {
        return exclusiveUpdateMode
    }

    fun requestAdapterInfo() {
        requestAdapterInfo(false)
    }

    fun requestAdapterInfoQuiet() {
        requestAdapterInfo(true)
    }

    /** The current direct navigation session. Works with or without an adapter; a new USB connection starts a new route. */
    @Synchronized
    fun directRouteSession(): DirectRouteSession? {
        if (exclusiveUpdateMode || !directSelected()) return null
        val epoch = transport.readyEpoch().coerceAtLeast(0L)
        val ynk = AppSettings.ynkProfile(app!!)
        directSession?.let {
            if (it.matches(epoch, ynk)) return it
            if (it.ynkProfile != ynk) directReconnect.clear()
        }
        return DirectRouteSession(epoch, ynk).also { directSession = it }
    }

    @Synchronized
    internal fun directReconnectStatus(previous: DirectRouteSession, candidate: DirectRouteSession? = directRouteSession()): DirectReconnectStatus {
        if (exclusiveUpdateMode || !directSelected()) {
            directReconnect.clear()
            return DirectReconnectStatus.NONE
        }
        return synchronized(transport) {
            val ready = transport.readyEpoch()
            directReconnect.status(previous, transport.watchdogOriginEpoch, ready,
                infoDiscovery.snapshot(ready).uid, candidate === directSession && candidate?.usbEpoch == ready,
                SystemClock.elapsedRealtime())
        }
    }

    /** Writes only to the USB connection the route started on and never queues for a later one. */
    internal fun sendDirectNavigation(command: AdapterCommand, session: DirectRouteSession): AdapterTxOutcome? {
        val frame = command.frame ?: return AdapterTxOutcome.BLOCKED
        return (if (session !== directRouteSession() || session.usbEpoch <= 0L) AdapterTxOutcome.BLOCKED
            else transport.writeQuietIfConnected(frame, session.usbEpoch)).also { supportTx(command, it) }
    }

    internal fun clearDirectNavigation(session: DirectRouteSession) {
        val outcome = if (!exclusiveUpdateMode && session.usbEpoch > 0L)
            transport.writeQuietIfConnected(AdapterProtocol.navOn(false)!!, session.usbEpoch)
        else AdapterTxOutcome.BLOCKED
        SupportEvents.tx("nav active off", AdapterProtocol.CMD_NAV_ON, outcome)
    }

    @Synchronized
    fun resetDirectRouteSession() {
        directReconnect.clear()
        directSession = null
    }

    private fun directSelected(): Boolean =
        AppSettings.navSourceMode(app!!) == AppSettings.NAV_SOURCE_DIRECT && AppSettings.navigationEnabled(app)

    /** Read-only probe for an unusually quiet adapter. Never queues or opens another port. */
    @Synchronized
    internal fun probeVersionForConnection(epoch: Long): AdapterTxOutcome? {
        if (exclusiveUpdateMode || epoch <= 0L) return AdapterTxOutcome.BLOCKED
        return transport.writeQuietIfConnected(requireNotNull(AdapterProtocol.requestAdapterVersion()), epoch)
    }

    /** Periodic health requests. A scheduled quiet-RX version probe already queried that command. */
    fun requestHealthQuiet(skipVersion: Boolean = false) {
        val missing: Int = infoDiscovery.missingRequests(transport.connectionEpoch())
        if ((missing and AdapterInfoDiscoveryPolicy.REQUEST_UID) != 0) {
            send(AdapterCommand.quiet("uid", AdapterProtocol.requestAdapterUid()))
        }
        if (!skipVersion && (missing and AdapterInfoDiscoveryPolicy.REQUEST_VERSION) != 0) {
            send(AdapterCommand.quiet("version", AdapterProtocol.requestAdapterVersion()))
        }
        send(AdapterCommand.quiet("health", AdapterProtocol.requestHealth()))
    }

    private fun requestAdapterInfo(quiet: Boolean) {
        if (!quiet) AppLog.line(app, "Adapter: request info")
        send(AdapterGateway.command("uid", AdapterProtocol.requestAdapterUid(), quiet))
        send(AdapterGateway.command("version", AdapterProtocol.requestAdapterVersion(), quiet))
        send(AdapterGateway.command("health", AdapterProtocol.requestHealth(), quiet))
        send(AdapterCommand.quiet("snapshot", AdapterProtocol.requestVehicleSnapshot()))
    }

    fun setRawStream(enabled: Boolean) {
        send(AdapterCommand.loud("raw stream " + enabled, AdapterProtocol.rawStream(enabled)))
    }

    fun pollRawCan() {
        send(AdapterCommand.quiet("raw poll", AdapterProtocol.rawCanPoll()))
    }

    fun pollVehicleSnapshot() {
        send(AdapterCommand.quiet("snapshot", AdapterProtocol.requestVehicleSnapshot()))
    }

    fun pollTpms() {
        send(AdapterCommand.quiet("TPMS poll", AdapterProtocol.requestTpms()))
    }

    companion object {
        private var instance: AdapterGateway? = null

        @JvmStatic
        @kotlin.jvm.Synchronized
        fun get(context: Context): AdapterGateway {
            if (AdapterGateway.instance == null) AdapterGateway.instance = AdapterGateway(context)
            return AdapterGateway.instance!!
        }

        @Synchronized
        internal fun currentSessionInfo(): AdapterSessionInfo =
            instance?.sessionInfo() ?: AdapterSessionInfo(false)

        private fun command(label: String?, frame: ByteArray?, quiet: Boolean): AdapterCommand {
            return if (quiet) AdapterCommand.quiet(label, frame)
            else AdapterCommand.loud(label, frame)
        }

        private fun isImportantMediaCommand(label: String?): Boolean {
            if (label == null) return false
            val lower = label.lowercase(Locale.ROOT)
            return lower.contains("media off") ||
                lower.contains("media text") ||
                lower.contains("source") ||
                lower.contains("radio search")
        }

        private fun isNavigationCommand(label: String?): Boolean {
            if (label == null) return false
            val lower = label.lowercase(Locale.ROOT)
            return lower.startsWith("nav ")
        }
    }
}
