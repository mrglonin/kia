package kia.app.navigation.capture

/** Tracks the route owner for the explicitly selected navigator. */
class NavigationSourceArbitrator {
    private var ownerSource: Int = NavigationSourcePolicy.SOURCE_NONE

    @kotlin.jvm.Synchronized
    fun accept(
        navigationEnabled: Boolean,
        selectedMode: Int,
        incomingSource: Int,
        event: Int,
    ): kia.app.navigation.capture.NavigationSourceArbitrator.Result {
        val previousOwner: Int = ownerSource
        val decision: Int =
            NavigationSourcePolicy.decide(
                navigationEnabled,
                selectedMode,
                incomingSource,
                event,
            )
        if (decision == NavigationSourcePolicy.DECISION_ALLOW_CLAIM) {
            ownerSource = incomingSource
        } else if (decision == NavigationSourcePolicy.DECISION_ALLOW_RELEASE) {
            ownerSource = NavigationSourcePolicy.SOURCE_NONE
        }
        val accepted: Boolean =
            decision == NavigationSourcePolicy.DECISION_ALLOW ||
                decision == NavigationSourcePolicy.DECISION_ALLOW_CLAIM ||
                decision == NavigationSourcePolicy.DECISION_ALLOW_RELEASE
        return kia.app.navigation.capture.NavigationSourceArbitrator.Result(
            accepted,
            decision,
            previousOwner,
            ownerSource,
            accepted &&
                previousOwner != NavigationSourcePolicy.SOURCE_NONE &&
                ownerSource != NavigationSourcePolicy.SOURCE_NONE &&
                previousOwner != ownerSource,
        )
    }

    @kotlin.jvm.Synchronized
    fun seed(source: Int) {
        if (!NavigationSourcePolicy.validSource(source)) {
            reset()
            return
        }
        ownerSource = source
    }

    @kotlin.jvm.Synchronized
    fun release(source: Int) {
        if (source == NavigationSourcePolicy.SOURCE_NONE || ownerSource != source) return
        reset()
    }

    @kotlin.jvm.Synchronized
    fun reset() {
        ownerSource = NavigationSourcePolicy.SOURCE_NONE
    }

    @kotlin.jvm.Synchronized
    fun ownerSource(): Int {
        return ownerSource
    }

    class Result
    internal constructor(
        accepted: Boolean,
        decision: Int,
        previousOwner: Int,
        owner: Int,
        switchedOwner: Boolean,
    ) {
        @JvmField val accepted: Boolean
        @JvmField val decision: Int
        @JvmField val previousOwner: Int
        @JvmField val owner: Int
        @JvmField val switchedOwner: Boolean

        init {
            this.accepted = accepted
            this.decision = decision
            this.previousOwner = previousOwner
            this.owner = owner
            this.switchedOwner = switchedOwner
        }

        fun claimedOwner(): Boolean {
            return decision == NavigationSourcePolicy.DECISION_ALLOW_CLAIM
        }
    }

}
