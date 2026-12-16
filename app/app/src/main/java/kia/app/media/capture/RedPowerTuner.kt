package kia.app.media.capture

import kia.app.media.domain.RadioStationStore
import kia.app.protocol.adapter.MediaSourceKind

/** A system tuner may post an ongoing notification without exposing a MediaSession.
 * Only keep the current tuning, never the notification text or an inferred station name. */
internal class RedPowerTuner {
    private var key: String? = null
    private var tuning: RadioStationStore.Tuning? = null

    @Synchronized
    fun posted(id: String, ongoing: Boolean, fields: List<CharSequence?>) {
        val next = if (!ongoing) null else fields.firstNotNullOfOrNull { field ->
            if (field == null || field.length !in 2..48) null
            else RadioStationStore.universalTuning(MediaSourceKind.FM_RADIO, null, field.toString())
        }
        if (next != null) {
            key = id
            tuning = next
        } else if (key == id) clear()
    }

    @Synchronized
    fun clear(id: String? = null) {
        if (id == null || id == key) {
            key = null
            tuning = null
        }
    }

    @Synchronized
    fun current(otherPlayer: Boolean, tunerPaused: Boolean, blocked: Boolean): RadioStationStore.Tuning? {
        // A lingering notification must not reclaim FM on a later pause in Yandex Music.
        if (otherPlayer || tunerPaused || blocked) clear()
        return tuning
    }

    companion object {
        const val PACKAGE = "com.nw.radio"
    }
}
