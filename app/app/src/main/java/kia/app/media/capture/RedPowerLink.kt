package kia.app.media.capture

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.SystemClock
import java.util.concurrent.Executor
import kia.app.diagnostics.MediaSupportTrace.NwdService
import kia.app.media.capture.RedPowerProtocol.Endpoint

/** All operations, including connection changes, are serialized on the NWD worker. */
internal class RedPowerLink(
    private val app: Context,
    private val executor: Executor,
    private val refresh: () -> Unit,
    private val disconnect: (IBinder) -> Unit,
) {
    var status = NwdService.IDLE
        private set
    private var connection: Connection? = null
    private var retryAt = 0L

    fun service(endpoint: Endpoint?): IBinder? {
        if (endpoint == null || connection?.let { it.endpoint != endpoint } == true) close()
        if (endpoint == null) return null
        val now = SystemClock.elapsedRealtime()
        connection?.let {
            if (it.service == null && now >= retryAt) fail(NwdService.UNAVAILABLE)
            return it.service
        }
        if (now < retryAt) return null
        try {
            // These transaction numbers are version-specific. Never probe unrelated methods.
            if (app.packageManager.getPackageInfo(endpoint.pkg, 0).longVersionCode != endpoint.version) {
                fail(NwdService.INCOMPATIBLE)
                return null
            }
            val link = Connection(endpoint)
            val intent = Intent().setClassName(endpoint.pkg, endpoint.service)
            // No AUTO_CREATE: reading metadata must not start a player or switch audio.
            if (app.bindService(intent, 0, executor, link)) {
                connection = link
                status = NwdService.WAITING
                retryAt = now + 10000
            } else {
                runCatching { app.unbindService(link) }
                fail(NwdService.UNAVAILABLE)
            }
        } catch (_: Exception) { fail(NwdService.UNAVAILABLE) }
        return null
    }

    fun fail(value: NwdService = NwdService.FAILED) {
        close()
        status = value
        retryAt = SystemClock.elapsedRealtime() + 5000
    }

    fun close() {
        val old = connection
        connection = null
        status = NwdService.IDLE
        retryAt = 0L
        if (old != null) {
            old.service?.let(disconnect)
            runCatching { app.unbindService(old) }
        }
    }

    private inner class Connection(val endpoint: Endpoint) : ServiceConnection {
        var service: IBinder? = null
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            if (connection !== this) return
            try {
                if (binder.interfaceDescriptor != endpoint.descriptor) {
                    fail(NwdService.INCOMPATIBLE)
                } else {
                    service = binder
                    status = NwdService.CONNECTED
                }
            } catch (_: Exception) { fail() }
            refresh()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            if (connection === this) {
                fail(NwdService.UNAVAILABLE)
                refresh()
            }
        }
        override fun onBindingDied(name: ComponentName) = onServiceDisconnected(name)
        override fun onNullBinding(name: ComponentName) = onServiceDisconnected(name)
    }
}
