package kia.app.navigation.cluster

import kia.app.protocol.adapter.AdapterCommand
import kia.app.protocol.adapter.AdapterProtocol
import kia.app.protocol.adapter.AdapterTxOutcome
import kia.app.protocol.adapter.AdapterTxOutcome.WRITTEN

internal enum class CheckGroup(val title: String, val release: Int = 423) {
    ROWS("Полосы символами", 425), PAIR("Два манёвра", 425),
    ROADS("Серые дороги", 425), RINGS("Кольца", 425),
    SCALE("Шкала и метры", 425), INFO("События и время", 425),
    HIGHWAY("Трасса и финиш", 424), LANES("Выбор полосы", 424),
    TURNS("Повороты и развороты", 424), EXITS("Кольцо и съезды", 424), END("Финиш и паром", 424),
    CONTROL("Проверка связи"), JUNCTION("Развязки"), LEVEL("Эстакады и тоннели"),
    CIRCLE("Кольцо"), FACILITY("Объекты на трассе"), TEXT("Подсказки текстом")
}

/** Only named navigation displays, never arbitrary data or an emulated live route. */
private class Sample(
    val expected: String,
    private val maneuver: String,
    private val gray: String? = null,
    private val meters: Float = 200f,
    private val progress: Int = 5,
    val clock: Pair<Int, Int>? = null,
) {
    fun frame(): ByteArray? {
        val km = meters >= 1000f
        val distance = if (km) meters / 1000f else meters
        val id = "context_ra_$maneuver"
        return when {
            maneuver == "calculation" -> AdapterProtocol.routeCalculation()
            maneuver == "flag" -> AdapterProtocol.directionToFinish(6, distance, km)
            gray != null -> AdapterProtocol.maneuverWithGrayRoad(id, "context_ra_gray_$gray", distance, km, false, progress)
            else -> AdapterProtocol.maneuver(id, distance, km, false, progress)
        }
    }
}

// Keep names stable for saved marks. Old TBT examples remain byte-for-byte identical.
// Sources: existing Kia glyphs and Gen5W KR ClusterIcon.java for right-hand traffic.
// https://github.com/Chunwol/gen5w-kr/blob/main/app/src/kr/gen5w/hud/ClusterIcon.java
internal enum class ClusterCheck(
    val group: CheckGroup, val title: String, val icon: Int?, val caption: String? = null,
    private val sample: Sample? = null,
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
    FERRY(CheckGroup.END, "Въезд на паром", 0xB0),

    // NORMAL profiles reuse the same visuals as guidance. Brackets and arrows are UTF-16 text.
    ROW_LEFT(CheckGroup.ROWS, "Левый ряд из трёх", "[←] ↑ ↑",
        Sample("Основной поворот налево. Проверьте три стрелки в строке и скобки вокруг левой.", "turn_left", "straight_left")),
    ROW_MIDDLE(CheckGroup.ROWS, "Средний ряд", "↑ [↑] →",
        Sample("Прямо, справа ответвление. Скобки выделяют среднюю стрелку.", "forward", "straight_right")),
    ROW_PAIR(CheckGroup.ROWS, "Два ряда из четырёх", "← [↑] [↑] →",
        Sample("На перекрёстке прямо. В строке четыре стрелки, выделены две средние.", "forward", "straight_left_right")),
    ROW_NUM(CheckGroup.ROWS, "Цифры вместо стрелок", "1 [2] [3] 4",
        Sample("Сравните с прошлым примером. Должны читаться четыре номера, скобки у второго и третьего.", "forward", "straight_left_right")),
    ROW_FORK(CheckGroup.ROWS, "Правый ряд на развилке", "↑ [↗]",
        Sample("Съезд направо. Проверьте, отображается ли наклонная стрелка в скобках.", "exit_right", "exit_right")),

    PAIR_LEFT(CheckGroup.PAIR, "Направо, затем налево", "Затем ← 80 м",
        Sample("Основная стрелка направо через 120 м. В верхней строке стрелка налево и 80 м.", "turn_right", "straight_right", 120f)),
    PAIR_TWO(CheckGroup.PAIR, "Две стрелки в строке", "→ 120 м | ← 80 м",
        Sample("В строке обе стрелки и обе дистанции. Крупная стрелка направо.", "turn_right", "straight_right", 120f)),
    PAIR_BACK(CheckGroup.PAIR, "Прямо, затем разворот", "Затем ↶ 120 м",
        Sample("Крупная стрелка прямо. Проверьте изогнутую стрелку в верхней строке.", "forward", "straight_left", 100f)),
    PAIR_WORDS(CheckGroup.PAIR, "Следующий поворот словами", "Затем направо 80 м",
        Sample("Поворот налево через 120 м. Проверьте, видна ли подпись до конца.", "turn_left", "straight_left", 120f)),

    ROAD_L(CheckGroup.ROADS, "Налево, без дороги справа", null,
        Sample("Серые ветви прямо и влево. Стрелка налево. Справа дороги быть не должно.", "turn_left", "straight_left")),
    ROAD_R(CheckGroup.ROADS, "Направо, без дороги слева", null,
        Sample("Серые ветви прямо и вправо. Стрелка направо. Слева дороги быть не должно.", "turn_right", "straight_right")),
    ROAD_T(CheckGroup.ROADS, "Т-образный перекрёсток", null,
        Sample("Поворот налево. Ожидаются две боковые ветви без продолжения прямо.", "turn_left", "left_right")),
    ROAD_X(CheckGroup.ROADS, "Четыре дороги", null,
        Sample("Тот же поворот налево. В сравнении с Т-образным перекрёстком должна добавиться ветвь прямо.", "turn_left", "straight_left_right")),
    ROAD_MR(CheckGroup.ROADS, "Дополнительная ветвь справа", null,
        Sample("Особая серая схема прямо и вправо. Проверьте число ответвлений справа. Если форма другая, сделайте фото.", "gray_straight_right_multi")),
    ROAD_ML(CheckGroup.ROADS, "Дополнительная ветвь слева", null,
        Sample("Особая серая схема прямо и влево. Проверьте число ответвлений слева. Если форма другая, сделайте фото.", "gray_straight_left_multi")),
    RAMP_L(CheckGroup.ROADS, "Левый съезд", null,
        Sample("Проверьте выделение левого съезда при продолжении дороги прямо.", "exit_left", "straight_exit_left")),
    RAMP_R(CheckGroup.ROADS, "Правый съезд", null,
        Sample("Проверьте выделение правого съезда при продолжении дороги прямо.", "exit_right", "exit_right")),

    RING_NONE(CheckGroup.RINGS, "Кольцо без выбранного съезда", null,
        Sample("Серая схема кольца без выделенной ветви. Сравните со следующими четырьмя примерами.", "roundabout_gray_4_exits")),
    RING_1(CheckGroup.RINGS, "Кольцо · первый съезд", null,
        Sample("На сером кольце выделен первый съезд направо.", "roundabout_exit_1")),
    RING_2(CheckGroup.RINGS, "Кольцо · второй съезд", null,
        Sample("На сером кольце выделен второй съезд прямо.", "roundabout_exit_2")),
    RING_3(CheckGroup.RINGS, "Кольцо · третий съезд", null,
        Sample("На сером кольце выделен третий съезд налево.", "roundabout_exit_3")),
    RING_4(CheckGroup.RINGS, "Кольцо · четвёртый съезд", null,
        Sample("На сером кольце выделено возвращение в исходную сторону.", "roundabout_exit_4")),

    SCALE_0(CheckGroup.SCALE, "250 м · уровень 0", null,
        Sample("Поворот направо. Минимальное переданное значение шкалы. Запомните заполнение для сравнения.", "turn_right", meters = 250f, progress = 0)),
    SCALE_5(CheckGroup.SCALE, "250 м · уровень 5", null,
        Sample("Тот же поворот и расстояние. Проверьте, изменилось ли заполнение шкалы на среднем уровне.", "turn_right", meters = 250f, progress = 5)),
    SCALE_9(CheckGroup.SCALE, "250 м · уровень 9", null,
        Sample("Максимальное переданное значение шкалы. Сравните все три уровня при одинаковых 250 м.", "turn_right", meters = 250f, progress = 9)),
    SCALE_KM(CheckGroup.SCALE, "Дробное расстояние · 1,9 км", null,
        Sample("Направо через 1,9 км. Проверьте, видны ли девять десятых и единица измерения.", "turn_right", meters = 1900f)),

    SIGNAL(CheckGroup.INFO, "Светофор · символ и секунды", "● Красный 15 с",
        Sample("Прямо через 90 м. Проверьте кружок, цвет словами и секунды. Значение статичное.", "forward", "straight", 90f)),
    CAUTION(CheckGroup.INFO, "Камера · знак и расстояние", "⚠ Камера 300 м",
        Sample("Основная стрелка прямо через 500 м. Проверьте знак внимания в строке.", "forward", "straight", 500f)),
    RECALC(CheckGroup.INFO, "Перестроение маршрута", "Перестроение маршрута",
        Sample("Экран расчёта без стрелки. Сравните штатный заголовок и переданную подпись.", "calculation")),
    CLOCK_PM(CheckGroup.INFO, "Прибытие · 18:45", null,
        Sample("Направо через 250 м, до цели 8,7 км. Проверьте, видно ли 18:45 или 6:45 PM.", "turn_right", meters = 250f, clock = 18 to 45)),
    CLOCK_00(CheckGroup.INFO, "Время · 00:25", null,
        Sample("Те же 250 м и 8,7 км. Проверьте, как показаны 00:25 и сохранилось ли время.", "turn_right", meters = 250f, clock = 0 to 25)),
    TO_FLAG(CheckGroup.INFO, "Направление к финишу", null,
        Sample("Стрелка к финишу и 300 м. Сравните с обычным поворотом. GPS не задаёт направление этой пробы.", "flag", meters = 300f));

    private constructor(group: CheckGroup, title: String, caption: String?, sample: Sample) :
        this(group, title, null, caption, sample)

    val normal get() = sample != null
    val durationMs get() = 5_000L
    val clock get() = sample?.clock

    val description: String get() = sample?.expected ?: when (group) {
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
        if (sample != null) sample.frame()
        else AdapterProtocol.maneuverExact(requireNotNull(icon), 0, 0, 0, if (this == LIGHT) 90f else 200f, false, 5))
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
        // Same trip fields and route-off semantics as production. Never inject a live speed limit.
        check.clock?.let { (hour, minute) ->
            if (!allowed() || write(AdapterCommand.loud("nav eta", AdapterProtocol.etaDistance(8.7f, true))) != WRITTEN ||
                !allowed() || write(AdapterCommand.loud("nav eta time", AdapterProtocol.etaTime(hour, minute))) != WRITTEN) {
                stop()
                return false
            }
        }
        if (check.caption != null) {
            text = allowed() && write(AdapterCommand.loud("nav check text", AdapterProtocol.navText(check.caption))) == WRITTEN
            if (!text) {
                stop()
                return false
            }
        }
        until = now() + check.durationMs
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
