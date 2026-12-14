package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.AdapterTxOutcome.WRITTEN

internal enum class CheckGroup(val title: String, val addedIn424: Boolean = false) {
    HIGHWAY("Трасса и финиш", true), LANES("Выбор полосы", true),
    TURNS("Повороты и развороты", true), EXITS("Кольцо и съезды", true), END("Финиш и паром", true),
    CONTROL("Проверка связи"), JUNCTION("Развязки"), LEVEL("Эстакады и тоннели"),
    CIRCLE("Кольцо"), FACILITY("Объекты на трассе"), TEXT("Подсказки текстом")
}

// A fixed set of TBT examples independent of live routing. Keep names stable for saved marks.
// Sources: existing Kia glyphs and Gen5W KR ClusterIcon.java for right-hand traffic.
// https://github.com/Chunwol/gen5w-kr/blob/main/app/src/kr/gen5w/hud/ClusterIcon.java
internal enum class ClusterCheck(
    val group: CheckGroup, val title: String, val icon: Int, val caption: String? = null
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
    CAMERA(CheckGroup.TEXT, "Камера по пути", 0x41, "Камера 100 м"),

    // FollowRoad, ChangeHighwayLeft/Right and ArriveAtDestinationLeft/Right.
    FOLLOW_ROAD(CheckGroup.HIGHWAY, "Продолжить по той же дороге", 0xAC),
    HIGHWAY_L(CheckGroup.HIGHWAY, "Смена магистрали влево", 0xAE),
    HIGHWAY_R(CheckGroup.HIGHWAY, "Смена магистрали вправо", 0xAD),
    FINISH_L(CheckGroup.HIGHWAY, "Финиш слева", 0x72),
    FINISH_R(CheckGroup.HIGHWAY, "Финиш справа", 0x71),

    LANE_R(CheckGroup.LANES, "Крайняя правая полоса", 0x43, "Правая из 3 полос"),
    LANE_C(CheckGroup.LANES, "Средняя полоса", 0x41, "Средняя из 3 полос"),
    LANES_23(CheckGroup.LANES, "Две средние полосы", 0x41, "Полосы 2,3 из 4 слева"),

    SLIGHT_L(CheckGroup.TURNS, "Плавно налево, 60°", 0x47),
    SLIGHT_R(CheckGroup.TURNS, "Плавно направо, 60°", 0x42),
    LEFT(CheckGroup.TURNS, "Поворот налево, 90°", 0x46),
    SHARP_L(CheckGroup.TURNS, "Круто налево, 120°", 0x45),
    SHARP_R(CheckGroup.TURNS, "Круто направо, 120°", 0x44),
    UTURN_L(CheckGroup.TURNS, "Разворот налево", 0x48),
    UTURN_R(CheckGroup.TURNS, "Разворот направо", 0x49),

    CIRCLE_IN(CheckGroup.EXITS, "Въезд на кольцо", 0x60),
    CIRCLE_OUT(CheckGroup.EXITS, "Выезд с кольца без номера", 0x61),
    EXIT_L(CheckGroup.EXITS, "Обычный съезд налево", 0x95),
    EXIT_R(CheckGroup.EXITS, "Обычный съезд направо", 0x93),

    FINISH(CheckGroup.END, "Финиш без указания стороны", 0x70),
    FERRY(CheckGroup.END, "Въезд на паром", 0xB0);

    val description: String get() = when (group) {
        CheckGroup.TEXT, CheckGroup.LANES -> "Одна стрелка " + when (this) {
            LANES -> "налево"
            NEXT, LANE_R -> "направо"
            else -> "прямо"
        } + " и строка «$caption». Проверьте, виден ли текст целиком."
        CheckGroup.CONTROL -> "Знакомая стрелка в режиме TBT. Начните с неё, чтобы убедиться, что приборка принимает подсказки."
        CheckGroup.HIGHWAY -> "Новый пример Gen5W. Проверьте форму значка и сторону. В обычном ведении эта проба не используется."
        CheckGroup.TURNS, CheckGroup.EXITS, CheckGroup.END ->
            "Стандартный значок TBT из Kia. Сверьте его с названием примера."
        else -> "Значок TBT из проверки 423. На разных приборках рисунок может отличаться."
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
