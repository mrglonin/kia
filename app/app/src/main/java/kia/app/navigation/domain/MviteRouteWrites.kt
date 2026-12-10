package kia.app.navigation.domain

import kia.app.protocol.adapter.AdapterTxOutcome

/** mVite writes are tied to a single port. A refused write may be retried with the same value. */
internal inline fun rememberRouteWrite(mvite: Boolean, remember: () -> Unit, write: () -> AdapterTxOutcome?) {
    if (mvite) {
        if (write() == AdapterTxOutcome.WRITTEN) remember()
    } else {
        // Preserve the existing ordering, including for profiles that queue commands.
        remember()
        write()
    }
}
