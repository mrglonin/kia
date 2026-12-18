package kia.app.media.capture

import android.content.Context
import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import android.provider.Settings
import java.util.concurrent.Executor
import kia.app.diagnostics.MediaSupportTrace
import kia.app.media.capture.RedPowerProtocol.Endpoint.BT
import kia.app.media.capture.RedPowerProtocol.Track
import kia.app.media.capture.RedPowerProtocol.query

/** Keep one BC03 connection across source changes so a call can interrupt any player.
 * Read-only state and event subscriptions. No transport, dialing or phonebook commands. */
internal class RedPowerBluetooth(
    private val app: Context,
    private val executor: Executor,
    private val refresh: () -> Unit,
) {
    data class State(val call: Int?, val name: String, val track: Track?)

    private val link = RedPowerLink(app, executor, refresh, ::detach)
    private var music: Callback? = null
    private var phone: Callback? = null
    private var track: Track? = null
    private var name = ""
    private var audioStarted = false

    private fun detach(service: IBinder) {
        music?.let { runCatching { service.query(BT, 69, it) {} } }
        phone?.let { runCatching { service.query(BT, 86, it) {} } }
        phone = null
        music = null
        audioStarted = false
        name = ""
        track = null
    }

    fun close() = link.close()

    private fun fallback(): Int? {
        fun read(key: String) = runCatching { Settings.System.getInt(app.contentResolver, key) }.getOrNull()
        return RedPowerProtocol.callStatus(read(RedPowerProtocol.CALL_STATUS), read("key_bt_state"))
    }

    fun sample(audio: Boolean, calls: Boolean): State {
        val service = link.service(if (audio || calls) BT else null)
        var state: Int? = null
        var playing = false
        if (service != null) {
            try {
                if (calls && phone == null) {
                    val listener = Callback(PHONE, 29)
                    service.query(BT, 85, listener) {}
                    phone = listener
                } else if (!calls && phone != null) {
                    service.query(BT, 86, phone) {}
                    phone = null
                }
                if (calls) state = service.query(BT, 53) { it.readInt().takeIf { code -> code in 0..3 } }
                if (audio && music == null) {
                    val listener = Callback(MUSIC, 8)
                    service.query(BT, 68, listener) {}
                    music = listener
                    service.query(BT, 62) {} // request current ID3 once on entering BT audio
                } else if (!audio && music != null) {
                    service.query(BT, 69, music) {}
                    music = null
                    track = null
                }
                if (audio) playing = service.query(BT, 25) { it.readInt() == 1 }
            } catch (_: Exception) { link.fail() }
        }
        if (!calls) state = 0 else if (state == null) state = fallback()
        if (state == 0) name = ""
        // Give ID3 one poll to arrive. A phone can play audio with no AVRCP metadata.
        val result = when {
            !audio -> null
            track != null -> track?.copy(playing = playing)
            playing && audioStarted -> Track("Bluetooth", "", true)
            else -> null
        }
        audioStarted = audio && playing
        MediaSupportTrace.nwdBt(link.status, state, track != null)
        return State(state, name, result)
    }

    // Never re-enter BC03 on its own synchronous callback thread. Posted events are
    // checked against the subscription, including when leaving and re-entering BT.
    private inner class Callback(val token: String, val max: Int) : Binder() {
        init { attachInterface(null, token) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in 1..max) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(token)
            if (token == MUSIC && code == 6) {
                val title = RedPowerProtocol.text(data.readString())
                val artist = RedPowerProtocol.text(data.readString())
                val next = if (title.isBlank() && artist.isBlank()) null else Track(title, artist, false)
                executor.execute {
                    if (music === this && track != next) {
                        track = next
                        refresh()
                    }
                }
            } else if (token == MUSIC && (code == 3 || code == 5)) {
                val value = data.readInt()
                executor.execute {
                    if (music === this) {
                        if (code == 3 && value == 0) track = null
                        refresh()
                    }
                }
            } else if (token == PHONE && code in 5..7) {
                val caller = if (code == 5) null else {
                    data.readString() // discard number, never persist or log it
                    RedPowerProtocol.callerName(data.readString())
                }
                executor.execute {
                    if (phone === this) {
                        if (caller != null) name = caller
                        refresh() // read current state from #53, even for a late callback
                    }
                }
            }
            reply?.writeNoException()
            return true
        }
    }

    private companion object {
        const val PHONE = "com.bt.BTCallback"
        const val MUSIC = "com.bt.BTMusicCallback"
    }
}
