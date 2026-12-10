package kia.app.protocol.adapter

/** One mVite route per USB connection; usbEpoch 0 means no adapter. A new connection starts a new route. */
class MviteRouteSession internal constructor(internal val usbEpoch: Long)
