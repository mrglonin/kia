package kia.app.navigation.domain

import kia.app.protocol.adapter.AdapterTxOutcome

/** Direct navigation writes are tied to a single port. A refused write may be retried with the same value. */
internal inline fun rememberRouteWrite(direct: Boolean, remember: () -> Unit, write: () -> AdapterTxOutcome?) {
    if (direct) {
        if (write() == AdapterTxOutcome.WRITTEN) remember()
    } else {
        // Preserve the existing ordering, including for profiles that queue commands.
        remember()
        write()
    }
}
