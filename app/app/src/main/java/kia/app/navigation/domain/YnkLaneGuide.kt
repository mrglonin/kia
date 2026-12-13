package kia.app.navigation.domain

import kia.app.navigation.capture.YnkLaneSign

/** Что показать вместо манёвра: направление по полосам и расстояние до этого перекрёстка. */
internal data class YnkLaneHint(val maneuver: String, val grayRoad: String, val meters: Int, val progress: Int)

/**
 * Подсказка по полосам на перекрёстке, который стоит раньше ближайшего манёвра («прямо, 100 м»).
 * Хранит последний ближайший знак от YNK; сам манёвр и его расстояние не меняет.
 */
internal class YnkLaneGuide {
    private var unknownSign = false
    private var sign: YnkLaneSign? = null
    private var at = 0L
    private var shownKey = ""

    fun update(next: YnkLaneSign?, now: Long, hasItems: Boolean = next != null) {
        unknownSign = next == null && hasItems
        sign = next
        at = now
        if (next == null) shownKey = ""
    }

    fun clear() = update(null, 0L)

    /** A sign at the main maneuver may not be eligible as an intermediate hint. Keep its priority. */
    fun blocksStraightAt(light: Int?, now: Long): Boolean {
        if (light == null || now - at !in 0L..FRESH_MS) return false
        val lane = sign ?: return unknownSign
        return lane.maneuver != "context_ra_forward" && kotlin.math.abs(lane.meters - light) <= 40
    }

    /** [mainMeters] ≤ 0 — расстояние до манёвра неизвестно: тогда главным остаётся он. */
    fun hint(mainMeters: Float, maxMeters: Int, now: Long): YnkLaneHint? {
        val value = sign ?: return null
        val key = value.maneuver + "|" + value.grayRoad
        // Запас не даёт подсказке мигать, когда расстояние дрожит на границе.
        val limit = if (key == shownKey) maxMeters + HYSTERESIS_METERS else maxMeters
        val show = now - at in 0L..FRESH_MS && value.meters in 1..limit && !value.atManeuver &&
            mainMeters.isFinite() && mainMeters > value.meters + MAIN_TOLERANCE_METERS
        shownKey = if (show) key else ""
        if (!show) return null
        return YnkLaneHint(value.maneuver, value.grayRoad, value.meters, progress(value.meters, maxMeters))
    }

    companion object {
        /** YNK повторяет полное состояние раз в 15 с: на светофоре расстояние может не меняться долго. */
        const val FRESH_MS = 40_000L
        private const val HYSTERESIS_METERS = 20
        private const val MAIN_TOLERANCE_METERS = 12
        private const val EMPTY_METERS = 10

        fun progress(meters: Int, maxMeters: Int): Int =
            if (meters <= EMPTY_METERS) 0 else Math.round(meters * 9f / maxMeters).coerceIn(0, 9)
    }
}
