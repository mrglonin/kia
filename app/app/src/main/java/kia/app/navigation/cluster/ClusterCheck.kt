package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.AdapterTxOutcome.WRITTEN

internal enum class CheckGroup(val title: String) {
    CONTROL("Проверка связи"), JUNCTION("Развязки"), LEVEL("Эстакады и тоннели"),
    CIRCLE("Кольцо"), FACILITY("Объекты на трассе"), TEXT("Подсказки текстом")
}

// Gen5W ClusterIcon.java, right-hand traffic. Only the glyph of a fixed TBT example varies.
// These identifiers are hypotheses for QL. None are enabled in production route mapping.
internal enum class ClusterCheck(
    val group: CheckGroup, val title: String, private val icon: Int, val caption: String? = null
) {
    RIGHT(CheckGroup.CONTROL, "Поворот направо", 0x43),
    STRAIGHT(CheckGroup.CONTROL, "Движение прямо", 0x41),
    FORK_L(CheckGroup.JUNCTION, "Развилка влево под 45°", 0x91),
    FORK_R(CheckGroup.JUNCTION, "Развилка вправо под 45°", 0x90),
    IN_L(CheckGroup.JUNCTION, "Въезд слева", 0xA2),
    IN_C(CheckGroup.JUNCTION, "Въезд прямо", 0xA0),
    IN_R(CheckGroup.JUNCTION, "Въезд справа", 0xA1),
    OUT_L(CheckGroup.JUNCTION, "Съезд налево", 0xA5),
    OUT_C(CheckGroup.JUNCTION, "Съезд прямо", 0xA3),
    OUT_R(CheckGroup.JUNCTION, "Съезд направо", 0xA4),
    OVER_L(CheckGroup.LEVEL, "На эстакаду левее или прямо", 0x58),
    OVER_R(CheckGroup.LEVEL, "На эстакаду правее", 0x57),
    SIDE_OVER_L(CheckGroup.LEVEL, "Слева от эстакады", 0x52),
    SIDE_OVER_R(CheckGroup.LEVEL, "Справа от эстакады", 0x51),
    UNDER_L(CheckGroup.LEVEL, "В тоннель левее или прямо", 0x5B),
    UNDER_R(CheckGroup.LEVEL, "В тоннель правее", 0x5A),
    SIDE_UNDER_L(CheckGroup.LEVEL, "Слева от тоннеля", 0x55),
    SIDE_UNDER_R(CheckGroup.LEVEL, "Справа от тоннеля", 0x54),
    CIRCLE_R(CheckGroup.CIRCLE, "Выезд направо, 90°", 0x63),
    CIRCLE_FR(CheckGroup.CIRCLE, "Выезд правее, 135°", 0x64),
    CIRCLE_F(CheckGroup.CIRCLE, "Выезд прямо, 180°", 0x66),
    CIRCLE_FL(CheckGroup.CIRCLE, "Выезд левее, 225°", 0x68),
    CIRCLE_L(CheckGroup.CIRCLE, "Выезд налево, 270°", 0x69),
    TOLL(CheckGroup.FACILITY, "Пункт оплаты", 0xB2),
    REST(CheckGroup.FACILITY, "Зона отдыха", 0xB7),
    LANES(CheckGroup.TEXT, "Рекомендуемая полоса", 0x46, "Левая из 3 полос"),
    NEXT(CheckGroup.TEXT, "Два манёвра", 0x43, "Затем налево 80 м"),
    LIGHT(CheckGroup.TEXT, "Светофор с отсчётом", 0x41, "Светофор кр. 15 с"),
    CAMERA(CheckGroup.TEXT, "Камера по пути", 0x41, "Камера 100 м");

    val description: String get() = when (group) {
        CheckGroup.TEXT -> "Одна стрелка " + when (this) {
            LANES -> "налево"
            NEXT -> "направо"
            else -> "прямо"
        } + " и строка «$caption». Пример статичный, без отдельной пиктограммы."
        CheckGroup.CONTROL -> "Знакомая стрелка в режиме TBT. Начните с неё, чтобы убедиться, что приборка принимает подсказки."
        else -> "Предполагаемый значок Gen5W. На Sportage он может выглядеть иначе или отсутствовать."
    }

    fun visual(): AdapterCommand = AdapterCommand.loud("nav check $name",
        AdapterProtocol.maneuverExact(icon, 0, 0, 0, if (this == LIGHT) 90f else 200f, false, 5))
}

internal enum class CheckResult(val title: String) {
    MATCH("Совпало"), OTHER("Другое"), EMPTY("Пусто")
}

/** One display example. No queue, automatic advancement or injected route state. */
internal class CheckRun(
    private val write: (AdapterCommand) -> AdapterTxOutcome?,
    private val allowed: () -> Boolean,
    private val ownsDisplay: () -> Boolean,
    private val now: () -> Long,
) {
    private var activated = false
    private var text = false
    private var until = 0L
    val remaining get() = (until - now()).coerceAtLeast(0L)

    fun start(check: ClusterCheck): Boolean {
        if (activated || !allowed()) return false
        activated = write(AdapterCommand.loud("nav active on", AdapterProtocol.navOn(true))) == WRITTEN
        if (!activated) return false
        if (!allowed() || write(check.visual()) != WRITTEN) {
            stop()
            return false
        }
        if (check.caption != null) {
            text = allowed() && write(AdapterCommand.loud("nav check text", AdapterProtocol.navText(check.caption))) == WRITTEN
            if (!text) {
                stop()
                return false
            }
        }
        until = now() + 5000
        return true
    }

    fun stop(): Boolean {
        if (!activated) return true
        activated = false
        if (!ownsDisplay()) return true // Never clear a real route or a different USB connection.
        val cleared = !text || write(AdapterCommand.loud("nav check clear", AdapterProtocol.navText(""))) == WRITTEN
        text = false
        return write(AdapterCommand.loud("nav active off", AdapterProtocol.navOn(false))) == WRITTEN && cleared
    }
}
