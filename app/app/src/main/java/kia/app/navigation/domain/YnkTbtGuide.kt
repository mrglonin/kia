package kia.app.navigation.domain

import kia.app.navigation.capture.YnkUpdate
import kotlin.math.abs

/** Привязка подсказки к одной конкретной первой стрелке, а не только к её направлению. */
internal data class YnkTbtCue(val sign: String, val meters: Int, val text: String, val gap: Int = 0)

internal class YnkTbtGuide {
    private var lane: YnkTbtCue? = null
    private var laneAt = 0L
    private var next: YnkTbtCue? = null
    private var nextAt = 0L

    fun clear() {
        lane = null
        next = null
    }

    fun update(update: YnkUpdate, now: Long) {
        if (update.replaceLaneSign) {
            lane = update.laneCue
            laneAt = now
        }
        if (update.replaceAhead) {
            next = update.aheadCue
            nextAt = now
        }
    }

    fun active(now: Long): Boolean = (lane != null && now - laneAt in 0L..YnkLaneGuide.FRESH_MS) ||
        (next != null && now - nextAt in 0L..YnkLaneGuide.FRESH_MS)

    fun text(maneuver: String?, meters: Float, limit: Int, now: Long): String? {
        if (maneuver.isNullOrBlank() || !meters.isFinite() || meters <= 0f || meters > limit) return null
        val sign = maneuver.removePrefix("context_ra_")
        fun valid(cue: YnkTbtCue?, at: Long) = cue?.takeIf {
            now - at in 0L..YnkLaneGuide.FRESH_MS && it.sign == sign &&
                abs(it.meters - meters) <= 35f && it.gap <= limit
        }?.text
        return valid(lane, laneAt) ?: valid(next, nextAt)
    }

    companion object {
        private val names = mapOf(
            "forward" to "прямо", "turn_left" to "налево", "turn_right" to "направо",
            "hard_turn_left" to "резко налево", "hard_turn_right" to "резко направо",
            "take_left" to "левее", "take_right" to "правее",
            "exit_left" to "съезд влево", "exit_right" to "съезд вправо",
            "turn_back_left" to "разворот влево", "turn_back_right" to "разворот вправо",
            "in_circular_movement" to "на кольцо", "out_circular_movement" to "с кольца",
            "finish" to "финиш",
        )

        fun following(sign: String, meters: Int, then: String, gap: Int): YnkTbtCue? {
            if (sign !in names || sign == "finish" || gap <= 0) return null
            val label = names[then] ?: return null
            val text = "Затем $label ${YnkTextGuide.roundMeters(gap)} м"
            if (text.length > 28) return null
            return YnkTbtCue(sign, meters, text, gap)
        }

        fun direction(layer: String): String? = when (layer) {
            "straightahead" -> "straight"
            "left180" -> "uturn_left"
            "right180" -> "uturn_right"
            "left135" -> "left_sharp"
            "right135" -> "right_sharp"
            "left90", "leftshift", "leftfromright" -> "left"
            "right90", "rightshift", "rightfromleft" -> "right"
            "left45" -> "left_slight"
            "right45" -> "right_slight"
            else -> null
        }

        fun matches(sign: String, direction: String): Boolean = when (sign) {
            "turn_left", "take_left", "hard_turn_left", "exit_left" -> direction.startsWith("left")
            "turn_right", "take_right", "hard_turn_right", "exit_right" -> direction.startsWith("right")
            "turn_back_left" -> direction == "uturn_left"
            "turn_back_right" -> direction == "uturn_right"
            "forward" -> direction == "straight"
            else -> false
        }

        fun lanes(sign: String, meters: Int, total: Int, selected: List<Int>): YnkTbtCue? {
            if (selected.isEmpty() || selected.size == total) return null
            val only = selected.singleOrNull()
            val text = when {
                only == 1 -> "Левая из $total полос"
                only == total -> "Правая из $total полос"
                only == 2 && total == 3 -> "Средняя из 3 полос"
                else -> {
                    val label = if (selected.size == 1) "Полоса" else "Полосы"
                    "$label ${selected.joinToString(",")} из $total слева"
                }
            }
            return if (text.length <= 28) YnkTbtCue(sign, meters, text) else null
        }
    }
}
