package kia.app.navigation.domain

import kotlin.math.abs
import kotlin.math.roundToInt

/** Только на время ведения. Хранится отдельно от знаков YNK и от кэша серой дороги. */
internal class YnkOfflineGuide {
    private var route: OfflineRoute? = null
    private var point: OfflinePoint? = null
    private var heading = Float.NaN
    private var speed = 0
    private var fixAt = -1L
    private var firstTurnAt = -1L
    private var turnAt = -1L
    private var along: Double? = null
    private var lanesPresent: Boolean? = null
    private var earlierLanesOnly = false
    private var shown: OfflineCrossing? = null

    val matched get() = route != null

    fun clear(keepPosition: Boolean = false) {
        route = null
        firstTurnAt = -1L
        turnAt = -1L
        along = null
        lanesPresent = null
        earlierLanesOnly = false
        shown = null
        if (!keepPosition) {
            point = null
            fixAt = -1L
        }
    }

    fun install(matchedRoute: OfflineRoute?) {
        route = matchedRoute?.takeIf { it.crossings.isNotEmpty() }
        shown = null
        project()
    }

    fun position(fix: OfflinePoint, course: Float, speedKmh: Int, accuracy: Float, now: Long) {
        point = fix.takeIf { accuracy.isNaN() || accuracy in 0f..15f }
        heading = course
        speed = speedKmh
        fixAt = now
        project()
    }

    private fun project() {
        along = point?.let { route?.progress(it, heading, speed) }
        if (along == null) shown = null
    }

    fun lanes(present: Boolean, onlyEarlierLanes: Boolean = false) {
        lanesPresent = present
        earlierLanesOnly = present && onlyEarlierLanes
        if (present) shown = null
    }

    fun maneuver(now: Long): Boolean {
        val first = firstTurnAt < 0
        if (first) firstTurnAt = now
        turnAt = now
        return first && lanesPresent == null
    }

    /** Манёвр и координаты должны принадлежать текущему ведению. На месте YNK повторяет их раз в 15 с. */
    fun validUntil(): Long = minOf(fixAt, turnAt) + FRESH_MS

    data class Hint(val mask: Int, val straightMeters: Int? = null)

    fun hint(maneuver: String, mainMeters: Float, assistantLimit: Int, now: Long): Hint? {
        val at = along ?: return null
        val line = route ?: return null
        if (fixAt < 0 || turnAt < 0 || now >= validUntil() || now < maxOf(turnAt, fixAt) ||
            (lanesPresent == true && !earlierLanesOnly) || (lanesPresent == null && now - firstTurnAt < LANES_WAIT_MS) ||
            !mainMeters.isFinite() || mainMeters <= 0f) return null
        val direction = when (maneuver) {
            "context_ra_forward" -> 1
            "context_ra_turn_left" -> 2
            "context_ra_turn_right" -> 4
            else -> return null
        }
        // Для основного манёвра сохраняем точную стрелку и расстояние Навигатора.
        // При двух возможных узлах нельзя выбирать ближайший наугад.
        if (earlierLanesOnly && direction == 1) return null
        val tolerance = (mainMeters * 0.03).coerceIn(12.0, 24.0)
        val candidates = line.crossings.filter {
            it.along > at && abs(it.along - at - mainMeters) <= tolerance
        }
        if (candidates.size > 1) return null
        var node = candidates.firstOrNull()
        if (node != null && (node.direction != direction || node.mask and direction == 0)) return null
        // YNK округляет километры до десятых. Учитываем все узлы, даже с другим
        // направлением. Сомнение при таком уточнении касается только дальнего
        // поворота и не должно прерывать проезд прямо у ближайшего светофора.
        if (direction != 1 && mainMeters >= 1000f) {
            val rounded = (mainMeters / 100.0).roundToInt() * 100.0
            if (abs(mainMeters - rounded) < 0.01) {
                node = line.crossings.singleOrNull {
                    it.along > at && abs(it.along - at - rounded) <= 50.0
                }?.takeIf { it.direction == direction && it.mask and direction != 0 }
            }
        }
        // Если промежуточный знак уже дал YNK, карта уточняет только основной поворот.
        if (earlierLanesOnly) return node?.let { Hint(it.mask) }
        // Промежуточная подсказка возможна только для проезда прямо по линии YNK.
        // Никаких поворотов по карте. Оставляем запас до основного манёвра.
        val first = line.crossings.firstOrNull { it.along > at } ?: return null
        val meters = (first.along - at).roundToInt()
        val limit = assistantLimit + if (shown == first) 15 else 0
        val minMeters = if (shown == first) 1 else 12
        if (assistantLimit > 0 && first.direction == 1 && meters in minMeters..limit && mainMeters > meters + 40) {
            shown = first
            return Hint(first.mask, meters)
        }
        shown = null
        return node?.let { Hint(it.mask) }
    }

    companion object {
        const val FRESH_MS = 20_000L
        const val LANES_WAIT_MS = 1200L
    }
}
