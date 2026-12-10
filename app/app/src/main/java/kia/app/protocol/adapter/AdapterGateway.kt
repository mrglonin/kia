package kia.app.protocol.adapter

import kia.app.diagnostics.SupportEvents
import android.content.Context
import android.os.SystemClock
import java.util.Locale
import kia.app.core.AppLog
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.transport.usb.UsbTransport

class AdapterGateway private constructor(context: Context) {
    private val app: Context?
    private val transport: UsbTransport
    private val router: FrameRouter
    private val infoDiscovery: AdapterInfoDiscoveryPolicy = AdapterInfoDiscoveryPolicy()
    private val mviteLicenses = context.applicationContext.getSharedPreferences("mvite-adapter-licenses", Context.MODE_PRIVATE)
    private val mviteSubscription = MviteSubscriptionProbe(
        hasRememberedLicense = { uid -> mviteLicenses.getBoolean(uid, false) },
        rememberLicense = { uid, licensed ->
            val edit = mviteLicenses.edit()
            if (licensed) edit.putBoolean(uid, true) else edit.remove(uid)
            edit.apply()
        },
    )
    /** Route access while no adapter is connected. Never authorizes a write to the adapter. */
    private val offlineMviteGrant = MviteSubscriptionGrant(0L)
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
                    if (frame != null && frame.size > 4 && frame[4].toInt() == AdapterProtocol.CMD_MVITE_SUBSCRIPTION) {
                        if (!exclusiveUpdateMode) {
                            mviteSubscription.observe(frame, epoch, receivedElapsed)
                        }
                    }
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

    fun connectedAtElapsedRealtime(): Long {
        return transport.connectedAtElapsedRealtime()
    }

    fun lastRxAtElapsedRealtime(): Long {
        return transport.lastRxAtElapsedRealtime()
    }

    fun reconnect(reason: String?) {
        transport.reconnect(reason)
    }

    fun send(command: AdapterCommand?): AdapterTxOutcome? {
        if (command == null || command.frame == null) return AdapterTxOutcome.BLOCKED
        val importantMedia: Boolean = AdapterGateway.isImportantMediaCommand(command.label)
        if (exclusiveUpdateMode && !command.firmwareUpdate) {
            if (!command.quiet || importantMedia) {
                AppLog.line(app, "Adapter: blocked during firmware update " + command.label)
            }
            supportTx(command, AdapterTxOutcome.BLOCKED)
            return AdapterTxOutcome.BLOCKED
        }
        val outcome: AdapterTxOutcome? = transport.write(command.frame, command.quiet)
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
        exclusiveUpdateMode = true
        mviteSubscription.clear()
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

    fun mviteSubscriptionStatus(): Boolean? =
        if (mviteSelected() && !exclusiveUpdateMode) mviteSubscription.status(transport.readyEpoch()) else null

    fun mviteSubscriptionStatusText(): String {
        return when (mviteSubscriptionStatus()) {
            true -> "активна"
            false -> "неактивна"
            null -> "неизвестно"
        }
    }

    /** The adapter's stored approval can open a new grant after its UID is read from this port. */
    fun mviteSubscriptionGrant(): MviteSubscriptionGrant? {
        if (exclusiveUpdateMode || !mviteSelected()) return null
        val epoch = transport.readyEpoch()
        return if (epoch > 0L) mviteSubscription.grant(epoch) else offlineMviteGrant
    }

    internal fun mviteTabletGrant(): MviteSubscriptionGrant? =
        offlineMviteGrant.takeIf { !exclusiveUpdateMode && mviteSelected() && transport.readyEpoch() == 0L }

    internal fun sendMviteNavigation(command: AdapterCommand, grant: MviteSubscriptionGrant): AdapterTxOutcome? {
        val frame = command.frame ?: return AdapterTxOutcome.BLOCKED
        return mviteSubscription.withGrant(grant) {
            if (exclusiveUpdateMode || !mviteSelected()) AdapterTxOutcome.BLOCKED
            else transport.writeQuietIfConnected(frame, grant.usbEpoch)
        }.also { supportTx(command, it) }
    }

    internal fun clearMviteNavigation(grant: MviteSubscriptionGrant) {
        if (!exclusiveUpdateMode && grant !== offlineMviteGrant) transport.writeQuietIfConnected(AdapterProtocol.navOn(false)!!, grant.usbEpoch)
    }

    fun invalidateMviteSubscription() = mviteSubscription.clear()

    /** Read the current hardware state through Kia's existing USB owner, without acquiring another port. */
    internal fun readMviteAdapter(attached: Boolean?): MviteAdapterReading {
        val epoch = transport.readyEpoch()
        if (epoch <= 0) return MviteAdapterReading(when (attached) {
            true -> "waiting_usb"
            false -> "disconnected"
            null -> "usb_unknown"
        })
        if (exclusiveUpdateMode) return MviteAdapterReading("firmware_update")
        pollMviteSubscription(forStatusScreen = true)
        val identity = infoDiscovery.snapshot(epoch)
        val status = mviteSubscription.status(epoch)
        val state = when (status) {
            true -> "licensed"
            false -> "unlicensed"
            null -> if (mviteSubscription.readTimedOut(epoch, SystemClock.elapsedRealtime())) "no_reply" else "checking"
        }
        if (exclusiveUpdateMode || transport.readyEpoch() != epoch) return MviteAdapterReading("changing")
        return MviteAdapterReading(state, identity.uid)
    }

    fun pollMviteSubscription() = pollMviteSubscription(forStatusScreen = false)

    @Synchronized
    private fun pollMviteSubscription(forStatusScreen: Boolean) {
        val epoch = transport.readyEpoch()
        val now = SystemClock.elapsedRealtime()
        if (exclusiveUpdateMode) return
        val selected = mviteSelected()
        val uid = infoDiscovery.snapshot(epoch).uid
        // Only wait for identity when a saved approval might avoid another hardware query.
        if ((selected || forStatusScreen) && uid == null &&
            now - transport.connectedAtElapsedRealtime() < 2_500L && mviteLicenses.all.isNotEmpty()) return
        val send = if (forStatusScreen && !selected) mviteSubscription.inspect(epoch, now, uid)
            else mviteSubscription.begin(epoch, selected, now, uid)
        if (!send) return
        val query = AdapterProtocol.frame(AdapterProtocol.CMD_MVITE_SUBSCRIPTION, 0)!!
        if (exclusiveUpdateMode || transport.writeQuietIfConnected(query, epoch) != AdapterTxOutcome.WRITTEN) {
            mviteSubscription.writeFailed(epoch, now)
        }
    }

    private fun mviteSelected(): Boolean =
        AppSettings.navSourceMode(app!!) == AppSettings.NAV_SOURCE_MVITE && AppSettings.navigationEnabled(app)

    /** Periodic liveness probe; identity is retried only until received on this USB session. */
    fun requestHealthQuiet() {
        val missing: Int = infoDiscovery.missingRequests(transport.connectionEpoch())
        if ((missing and AdapterInfoDiscoveryPolicy.REQUEST_UID) != 0) {
            send(AdapterCommand.quiet("uid", AdapterProtocol.requestAdapterUid()))
        }
        if ((missing and AdapterInfoDiscoveryPolicy.REQUEST_VERSION) != 0) {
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

internal data class MviteAdapterReading(val state: String, val uid: String? = null)
