package kia.app.navigation.compass

/** Pure transition policy for reasserting the compass after cluster/USB ownership changes. */
internal object CompassTxPolicy {
    @JvmStatic
    fun shouldReassert(
        sendAllowed: Boolean,
        previouslySendAllowed: Boolean,
        usbReady: Boolean,
        connectionEpoch: Long,
        previousConnectionEpoch: Long,
    ): Boolean {
        return sendAllowed &&
            usbReady &&
            (!previouslySendAllowed || connectionEpoch != previousConnectionEpoch)
    }

    @JvmStatic
    fun shouldKeepAlive(
        sendAllowed: Boolean,
        usbReady: Boolean,
        nowElapsedMs: Long,
        lastSuccessfulTxElapsedMs: Long,
        keepAliveMs: Long,
    ): Boolean {
        return sendAllowed &&
            usbReady &&
            nowElapsedMs > 0L &&
            lastSuccessfulTxElapsedMs > 0L &&
            lastSuccessfulTxElapsedMs <= nowElapsedMs &&
            keepAliveMs >= 0L &&
            nowElapsedMs - lastSuccessfulTxElapsedMs >= keepAliveMs
    }

    @JvmStatic
    fun retryAllowed(
        step: Int,
        lastAttemptedStep: Int,
        nowElapsedMs: Long,
        lastAttemptElapsedMs: Long,
        retryIntervalMs: Long,
    ): Boolean {
        if (step != lastAttemptedStep || lastAttemptElapsedMs <= 0L) return true
        return retryIntervalMs >= 0L &&
            lastAttemptElapsedMs <= nowElapsedMs &&
            nowElapsedMs - lastAttemptElapsedMs >= retryIntervalMs
    }

    private const val FULL_CIRCLE = 48
    private const val SECTOR_STEP = 3

    @JvmStatic
    fun headingStep(heading: Float): Int {
        var normalized = heading % 360f
        if (normalized < 0f) normalized += 360f
        return (Math.round(normalized / 22.5f) * SECTOR_STEP) % FULL_CIRCLE
    }

    @JvmStatic
    fun nextStep(current: Int, target: Int): Int {
        val forward = (target - current + FULL_CIRCLE) % FULL_CIRCLE
        if (forward == 0) return target
        val increment = if (forward <= FULL_CIRCLE / 2) SECTOR_STEP else -SECTOR_STEP
        return (current + increment + FULL_CIRCLE) % FULL_CIRCLE
    }

    @JvmStatic
    fun storedStep(clusterTx: String?): Int {
        val line = clusterTx?.lines()?.lastOrNull {
            it.startsWith("compass step=") && it.endsWith(" outcome=WRITTEN")
        } ?: return -1
        // An older 12-sector frame has no format marker and cannot be replayed on this scale.
        if (!line.contains(" format=kia-navi ")) return -1
        val step = line.substringAfter("compass step=").substringBefore(' ').toIntOrNull() ?: return -1
        return if (step in 0 until FULL_CIRCLE && step % SECTOR_STEP == 0) step else -1
    }
}
