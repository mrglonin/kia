package kia.app.protocol.adapter

/** A direct route belongs to a single navigator and USB connection. Epoch 0 means no adapter. */
class DirectRouteSession internal constructor(internal val usbEpoch: Long, internal val ynkProfile: Boolean) {
    internal val traceTag: String get() = if (ynkProfile) "ynk" else "mvite"

    internal fun matches(epoch: Long, ynk: Boolean): Boolean = usbEpoch == epoch && ynkProfile == ynk
}
