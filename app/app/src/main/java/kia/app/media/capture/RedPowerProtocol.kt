package kia.app.media.capture

import android.os.Binder
import android.os.IBinder
import android.os.Parcel
import kia.app.diagnostics.MediaSupportTrace.Nwd
import kia.app.media.domain.RadioStationStore

/** The NWD DQ37 interfaces shared by the launcher APKs and S21D101 HIFI (Android 14).
 * Only query running services. The stored frequency is valid even when FM is not playing,
 * so callers must check the MCU's active source first. */
internal object RedPowerProtocol {
    const val KERNEL = "com.nwd.kernel"
    const val RADIO = "com.nwd.radio"
    const val PLAYER = "com.nwd.android.music.ui"
    const val PHONE = "com.nwd.android.phone"
    const val CALL_STATUS = "bt_phone_status"
    const val SOURCE = "mcu_current_true_source"
    const val FALLBACK_SOURCE = "mcu_current_source"

    enum class Endpoint(val pkg: String, val service: String, val descriptor: String, private val pinnedVersion: Long?) {
        TUNER(KERNEL, "$KERNEL.service.KernelService", "com.nwd.kernel.aidl.IKernelFeature", 111),
        BT("com.bt.bc03", "com.bt.bc03.BTService", "com.bt.BTFeature", 139),
        // Crystal RP 1210 and 1219 share MusicFeature. Validate the service and its
        // read replies before subscribing, independently of app updates.
        MUSIC(PLAYER, "$PLAYER.MediaPlaybackService", "com.nwd.music.aidl.MusicFeature", null);

        fun acceptsVersion(installed: Long): Boolean = pinnedVersion == null || installed == pinnedVersion

        fun matchesService(packageName: String, className: String, interfaceName: String?): Boolean =
            packageName == pkg && className == service && interfaceName == descriptor
    }

    fun source(value: Int?): Nwd = when (value) {
        4 -> Nwd.RADIO
        -128, 128 -> Nwd.MUSIC
        0, -18, 238 -> Nwd.ANDROID
        21, 234, -22 -> Nwd.BLUETOOTH
        null -> Nwd.UNKNOWN
        else -> Nwd.OTHER
    }

    fun text(value: String?): String = value.orEmpty().trim { it <= ' ' }.take(160)
        .takeUnless { s -> s.equals("<unknown>", true) || s.equals("unknown", true) ||
            s.equals("null", true) || s == "nwd_id3" || s.all { it == '?' } || s.any { it.isISOControl() || it == '\uFFFD' } }.orEmpty()

    // BC03 and the kernel's mirrored phone status use opposite ringing codes.
    fun callStatus(phone: Int?, key: Int?): Int? = when (phone) {
        0, 3 -> phone
        1 -> 2
        2 -> 1
        else -> when (key) {
            0, 1, 2 -> 0
            3 -> 2
            4 -> 1
            5 -> 3
            else -> null
        }
    }

    fun callerName(value: String?): String = text(value).takeIf { it.any(Char::isLetter) }.orEmpty()

    fun tuning(band: Int, raw: Int, ps: String?, custom: String?): RadioStationStore.Tuning? {
        val name = when {
            band in 0..2 && raw in 6500..10800 -> "FM"
            band in 3..5 && raw in 100..9999 -> "AM"
            else -> return null
        }
        val frequency = RadioStationStore.normalizeFrequencyInput(name, raw.toString())
        if (frequency.isEmpty()) return null
        val station = sequenceOf(text(custom), text(ps)).firstOrNull {
            it.any(Char::isLetterOrDigit) && !it.matches(placeholder)
        }
        return RadioStationStore.Tuning(name, frequency, station)
    }

    private val placeholder = Regex("""(?i)(?:FM|AM)[1-3]?|RDS|NO RDS|(?:FM|AM)?\s*\d+(?:[.,]\d+)?\s*(?:MHz|kHz|МГц|кГц)?""")

    inline fun <T> IBinder.query(endpoint: Endpoint, code: Int, callback: IBinder? = null,
                                        read: (Parcel) -> T): T {
        val request = Parcel.obtain()
        val reply = Parcel.obtain()
        try {
            request.writeInterfaceToken(endpoint.descriptor)
            if (callback != null) request.writeStrongBinder(callback)
            check(transact(code, request, reply, 0))
            reply.readException()
            return read(reply)
        } finally {
            reply.recycle()
            request.recycle()
        }
    }

    fun frequency(service: IBinder): RadioStationStore.Tuning? = service.query(Endpoint.TUNER, 73) {
        if (it.readInt() != 1) return@query null
        it.readInt() // preset id
        val band = it.readByte().toInt()
        val ps = it.readString()
        val raw = it.readInt()
        tuning(band, raw, ps, it.readString())
    }

    data class Track(val title: String, val artist: String, val playing: Boolean, val fileLabel: Boolean = false)

    fun track(service: IBinder, metadata: Track?): Track? {
        val playing = service.query(Endpoint.MUSIC, 3) {
            check(it.dataAvail() == Int.SIZE_BYTES)
            val value = it.readInt()
            check(value == 0 || value == 1)
            value == 1
        }
        val title = service.query(Endpoint.MUSIC, 4) {
            // A nullable AIDL string has a UTF-16 length prefix (-1 for null).
            check(it.dataAvail() >= Int.SIZE_BYTES)
            val start = it.dataPosition()
            val length = it.readInt()
            it.setDataPosition(start)
            val value = it.readString()
            check(length == (value?.length ?: -1) && it.dataAvail() == 0)
            text(value)
        }
        if (title.isEmpty()) return metadata?.takeIf { it.fileLabel && it.playing == playing }
        // Never join a late artist callback to a new title.
        return Track(title, metadata?.takeIf { it.title == title }?.artist.orEmpty(), playing)
    }

    fun subscribe(service: IBinder, callback: IBinder) {
        service.query(Endpoint.MUSIC, 11, callback) {}
        service.query(Endpoint.MUSIC, 8) {} // requestCurrentMeta once per connection
    }

    fun unsubscribe(service: IBinder, callback: IBinder) = service.query(Endpoint.MUSIC, 12, callback) {}

    private const val CALLBACK = "com.nwd.music.aidl.MusicAidlCallback"

    /** MusicBean is optional. Discard paths, queue, album, lyrics and visualization data. */
    private fun metadata(p: Parcel): Track? {
        p.readInt()
        val playing = p.readInt() != 0
        p.readInt()
        var artist = ""
        var title = ""
        var display = ""
        if (p.readInt() != 0) {
            repeat(3) { p.readString() }
            artist = text(p.readString())
            p.readString()
            display = text(p.readString()?.substringAfterLast('/')?.substringAfterLast('\\'))
            title = text(p.readString())
            p.readString()
            p.readInt()
            repeat(2) { p.readString() }
        }
        p.readInt()
        p.readInt()
        title = text(p.readString()).ifEmpty { title }
        artist = text(p.readString()).ifEmpty { artist }
        repeat(2) { p.readString() }
        if (p.readInt() < 0 || (title.isEmpty() && display.isEmpty())) return null
        return Track(title.ifEmpty { display }, artist, playing, fileLabel = title.isEmpty())
    }

    class MusicCallback(private val receive: (Track?) -> Unit) : Binder() {
        init { attachInterface(null, CALLBACK) }
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code !in 1..5) return super.onTransact(code, data, reply, flags)
            data.enforceInterface(CALLBACK)
            if (code == 1) {
                val next = try { metadata(data) } catch (_: RuntimeException) { null }
                receive(next)
            }
            reply?.writeNoException()
            return true
        }
    }
}
