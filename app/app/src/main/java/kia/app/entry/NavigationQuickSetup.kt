package kia.app.entry

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.Window
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import kia.app.R
import kia.app.core.settings.AppSettings
import kia.app.navigation.domain.NavigationFeature
import kia.app.navigation.domain.NavigationOutputMode
import kia.app.ui.KiaPopupPresenter
import kia.app.ui.KiaTextRole
import kia.app.ui.KiaTypography
import kia.app.ui.PopupPurpose
import kotlin.math.roundToInt

internal enum class SetupSource(val title: String, val mode: Int) {
    YNK("YNK", AppSettings.NAV_SOURCE_DIRECT),
    DGIS("2ГИС", AppSettings.NAV_SOURCE_2GIS),
    MVITE("mVite", AppSettings.NAV_SOURCE_DIRECT)
}

internal enum class SetupPage(val title: String, val optional: Boolean = false) {
    SOURCE("Каким навигатором пользуетесь?"),
    SCREEN("Как показывать маршрут?"),
    ASSIST("Подсказки перед поворотом", true),
    STREET("Что писать над стрелкой?", true),
    TRIP("Время и скорость", true),
    REVIEW("Проверьте настройки")
}

/** Immutable while the dialog is on screen. Hidden options never leak from one profile to another. */
internal data class NavigationDraft(
    val source: SetupSource,
    val enabled: Boolean,
    val generalMode: Int,
    val mviteMode: Int,
    val compass: Boolean,
    val assist: Boolean,
    val distance: Int,
    val straight: Boolean,
    val street: Int,
    val lights: Boolean,
    val events: Boolean,
    val jams: Boolean,
    val remaining: Boolean,
    val routeOnly: Boolean,
    val repeat: Boolean,
    val overspeed: Boolean
) {
    val mvite get() = source == SetupSource.MVITE
    val mode get() = if (mvite) mviteMode else generalMode
    val normal get() = mode == NavigationOutputMode.NORMAL
    val flag get() = mode == NavigationOutputMode.FINISH_DIRECTION
    val ynkOptions get() = normal && source == SetupSource.YNK
    val pages get() = buildList {
        add(SetupPage.SOURCE)
        add(SetupPage.SCREEN)
        if (ynkOptions) add(SetupPage.ASSIST)
        if (normal) add(SetupPage.STREET)
        add(SetupPage.TRIP)
        add(SetupPage.REVIEW)
    }

    fun selectMode(value: Int) = when {
        mvite && value == NavigationOutputMode.FINISH_DIRECTION -> this
        mvite -> copy(mviteMode = value)
        else -> copy(generalMode = value)
    }

    /** Skipping after going back also undoes earlier choices on the skipped page. */
    fun skip(page: SetupPage, original: NavigationDraft) = when (page) {
        SetupPage.ASSIST -> copy(assist = original.assist, distance = original.distance, straight = original.straight)
        SetupPage.STREET -> copy(street = original.street, lights = original.lights, events = original.events, jams = original.jams)
        SetupPage.TRIP -> copy(remaining = original.remaining, routeOnly = original.routeOnly,
            repeat = original.repeat, overspeed = original.overspeed)
        else -> this
    }

    fun applicable(original: NavigationDraft): NavigationDraft {
        var d = if (mvite) copy(generalMode = original.generalMode) else copy(mviteMode = original.mviteMode)
        if (mvite || flag) d = d.copy(compass = original.compass)
        if (!normal) d = d.copy(street = original.street, overspeed = original.overspeed)
        if (!ynkOptions) d = d.skip(SetupPage.ASSIST, original)
            .copy(lights = original.lights, events = original.events, jams = original.jams)
        if (!d.assist) d = d.copy(distance = original.distance)
        if (flag) d = d.copy(remaining = original.remaining)
        return d
    }
}

internal class NavigationQuickSetup private constructor(private val host: Activity, private val saved: () -> Unit) {
    companion object {
        fun show(activity: Activity, onSaved: () -> Unit) {
            if (activity.isFinishing || activity.isDestroyed) return
            NavigationQuickSetup(activity, onSaved).open()
        }
    }

    private val original = NavigationDraft(
        source = when {
            AppSettings.ynkProfile(host) -> SetupSource.YNK
            AppSettings.mviteProfile(host) -> SetupSource.MVITE
            else -> SetupSource.DGIS
        },
        enabled = AppSettings.navigationEnabled(host),
        generalMode = AppSettings.navOutputModeFor(host, false),
        mviteMode = AppSettings.navOutputModeFor(host, true),
        compass = AppSettings.navFinishCompassAutoStored(host),
        assist = AppSettings.navMicroManeuvers(host),
        distance = AppSettings.navMicroMaxDistanceMeters(host),
        straight = AppSettings.navStraightUntilMain(host),
        street = AppSettings.navTextMode(host),
        lights = AppSettings.navYnkLightText(host),
        events = AppSettings.navYnkEventText(host),
        jams = AppSettings.navYnkJamText(host),
        remaining = AppSettings.navEtaTimeMode(host) == AppSettings.NAV_ETA_TIME_REMAINING,
        routeOnly = AppSettings.navSpeedLimitRouteOnly(host),
        repeat = AppSettings.navSpeedLimitRepeatEnabled(host),
        overspeed = AppSettings.navOverspeedTextEnabled(host)
    )
    private var draft = original
    private var page = SetupPage.SOURCE
    private val compassMeters = AppSettings.navFinishCompassMeters(host)
    private val revealMeters = AppSettings.navMainRevealDistanceMeters(host)
    private val lightMeters = AppSettings.navYnkLightMeters(host)
    private val dialog = Dialog(host)
    private val compact = host.resources.configuration.run { screenWidthDp < 720 || screenHeightDp < 550 }
    private val narrow = host.resources.configuration.run { screenWidthDp < 580 || fontScale > 1.25f }
    private val ink = host.getColor(R.color.kia_popup_ink)
    private val muted = host.getColor(R.color.kia_popup_muted)
    private val accent = host.getColor(R.color.kia_popup_accent)
    private val tint = host.getColor(R.color.kia_popup_tint)
    private val soft = host.getColor(R.color.kia_popup_soft)
    private val line = host.getColor(R.color.kia_popup_line)
    private val pad = dp(if (compact) 14 else 22)
    private val body = column()
    private val scroll = ScrollView(host).apply { addView(body); isVerticalScrollBarEnabled = true }
    private val footer = row()
    private val progress = row()
    private val counter = label("", KiaTextRole.CAPTION, accent)

    private fun dp(value: Int) = (value * host.resources.displayMetrics.density).roundToInt()
    private fun column() = LinearLayout(host).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(host).apply { gravity = Gravity.CENTER_VERTICAL }
    private fun grow(gap: Int = 0) = LayoutParams(0, -2, 1f).apply { marginStart = dp(gap) }
    private fun LinearLayout.append(view: View, gap: Int = 0) {
        addView(view, LayoutParams(-1, -2).apply { topMargin = dp(gap) })
    }
    private fun label(value: String, role: KiaTextRole, color: Int = ink) = TextView(host).apply {
        text = value
        setTextColor(color)
        KiaTypography.apply(this, role, compact)
        includeFontPadding = false
    }
    private fun shape(fill: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }
    private fun View.click(fill: Int, border: Int? = null, action: () -> Unit) {
        background = RippleDrawable(ColorStateList.valueOf(host.getColor(R.color.kia_popup_ripple)),
            shape(fill, 13, border), null)
        isFocusable = true
        minimumHeight = dp(50)
        setOnClickListener { action() }
    }

    private fun open() {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setTitle("Быстрая настройка навигации")
        dialog.setCanceledOnTouchOutside(false)
        val header = row().apply {
            addView(ImageView(host).apply {
                setImageResource(R.drawable.ic_kia_route)
                imageTintList = ColorStateList.valueOf(accent)
                background = shape(tint, 12)
                setPadding(dp(8), dp(8), dp(8), dp(8))
            }, dp(40), dp(40))
            addView(label("Навигация", KiaTextRole.SUBSECTION), grow(12))
            addView(counter)
            addView(ImageView(host).apply {
                setImageResource(R.drawable.ic_kia_close)
                imageTintList = ColorStateList.valueOf(muted)
                contentDescription = "Закрыть без сохранения"
                click(soft) { dialog.cancel() }
            }, LayoutParams(dp(48), dp(48)).apply { marginStart = dp(12) })
        }
        val shell = column().apply {
            background = shape(host.getColor(R.color.kia_popup_surface), 22, line)
            isForceDarkAllowed = false
            setPadding(pad, dp(14), pad, dp(16))
            append(header)
            append(progress, 10)
            addView(scroll, LayoutParams(-1, -2, 1f).apply { topMargin = dp(12) })
            append(footer, 12)
        }
        dialog.setContentView(shell)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setDimAmount(.54f)
        }
        val decor = host.window.decorView
        val teardown = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) { dialog.dismiss() }
        }
        decor.addOnAttachStateChangeListener(teardown)
        dialog.setOnDismissListener { decor.removeOnAttachStateChangeListener(teardown) }
        KiaPopupPresenter.track(host, dialog, PopupPurpose.INFO)
        render()
        dialog.show()
        val width = decor.width.takeIf { it > 0 } ?: host.resources.displayMetrics.widthPixels
        dialog.window?.setLayout(minOf(dp(810), width - dp(24)), LayoutParams.WRAP_CONTENT)
    }

    private fun render() {
        val pages = draft.pages
        val index = pages.indexOf(page)
        val position = "Шаг ${index + 1} из ${pages.size}"
        counter.text = position
        progress.removeAllViews()
        pages.indices.forEach { i ->
            progress.addView(View(host).apply { background = shape(if (i <= index) accent else line, 3) },
                LayoutParams(0, dp(5), 1f).apply { if (i > 0) marginStart = dp(5) })
        }
        val previousScroll = scroll.scrollY
        body.removeAllViews()
        body.append(label(page.title, KiaTextRole.SUBSECTION))
        when (page) {
            SetupPage.SOURCE -> sourcePage()
            SetupPage.SCREEN -> screenPage()
            SetupPage.ASSIST -> assistantPage()
            SetupPage.STREET -> streetPage()
            SetupPage.TRIP -> tripPage()
            SetupPage.REVIEW -> reviewPage()
        }
        footer.removeAllViews()
        fun action(title: String, primary: Boolean = false, run: () -> Unit) {
            val item = label(title, KiaTextRole.CARD, if (primary) host.getColor(R.color.kia_popup_accent_ink) else ink)
            item.gravity = Gravity.CENTER
            item.setPadding(dp(3), dp(8), dp(3), dp(8))
            item.click(if (primary) accent else soft, action = run)
            footer.addView(item, grow(if (footer.childCount == 0) 0 else 8))
        }
        action(if (index == 0) "Отмена" else "Назад") {
            if (index == 0) dialog.cancel() else move(pages[index - 1])
        }
        if (page.optional) action("Пропустить") {
            draft = draft.skip(page, original)
            move(pages[index + 1])
        }
        if (page == SetupPage.REVIEW) {
            action("Сохранить", true) { save() }
        } else {
            action(if (pages[index + 1] == SetupPage.REVIEW) "К итогу" else "Далее", true) { move(pages[index + 1]) }
        }
        scroll.scrollTo(0, previousScroll)
    }

    private fun move(target: SetupPage) {
        page = target
        scroll.scrollTo(0, 0)
        render()
    }

    private fun hint(value: String) = body.append(label(value, KiaTextRole.BODY, muted), 6)
    private fun example(value: String) {
        body.append(label(value, KiaTextRole.BODY, accent).apply {
            background = shape(tint, 12)
            setPadding(dp(14), dp(10), dp(14), dp(10))
        }, 12)
    }

    private fun choice(title: String, detail: String, selected: Boolean, toggle: Boolean = false,
                       choose: () -> NavigationDraft) {
        val text = column().apply {
            append(label(title, KiaTextRole.CARD))
            append(label(detail, KiaTextRole.BODY, muted), 3)
        }
        val card = row().apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            addView(text, grow())
            val state = if (toggle) (if (selected) "Вкл" else "Выкл") else (if (selected) "●" else "○")
            addView(label(state, KiaTextRole.CARD, if (selected) accent else muted),
                LayoutParams(-2, -2).apply { marginStart = dp(12) })
            isSelected = selected
            contentDescription = "$title. $detail. " + if (selected) "Выбрано" else "Не выбрано"
            click(if (selected) tint else soft, if (selected) accent else line) {
                draft = choose()
                render()
            }
        }
        body.append(card, 9)
    }

    private fun options(title: String, items: List<String>, current: Int, choose: (Int) -> NavigationDraft) {
        body.append(label(title, KiaTextRole.BODY, muted), 12)
        val strip = row()
        items.forEachIndexed { index, title ->
            val on = index == current
            val option = label(title, KiaTextRole.CARD, if (on) accent else ink).apply {
                gravity = Gravity.CENTER
                isSelected = on
                setPadding(dp(5), dp(6), dp(5), dp(6))
                click(if (on) tint else soft, if (on) accent else line) {
                    draft = choose(index)
                    render()
                }
            }
            if (narrow && items.size > 2) body.append(option, 6)
            else strip.addView(option, grow(if (index == 0) 0 else 8))
        }
        if (strip.childCount > 0) body.append(strip, 7)
    }

    private fun sourcePage() {
        hint("Выберите приложение, в котором строите маршрут. Установка приложений выполняется отдельно.")
        fun source(s: SetupSource, note: String) {
            choice(s.title, note, draft.source == s) { draft.copy(source = s) }
        }
        source(SetupSource.YNK, "Яндекс Навигатор для Kia. Подсказки по полосам, светофорам и перекрёсткам.")
        source(SetupSource.DGIS, "Маршрут и подсказки из приложения 2ГИС.")
        source(SetupSource.MVITE, "Для тех, у кого установлен совместимый Навигатор mVite.")
        if (!original.enabled) {
            choice("Включить навигацию Kia", "Без неё маршрут не поступит на приборку.", draft.enabled, true) {
                draft.copy(enabled = !draft.enabled)
            }
        }
        hint("Сейчас в Kia выбран ${original.source.title}. Изменения вступят в силу после сохранения.")
    }

    private fun screenPage() {
        fun mode(id: Int, name: String, detail: String) {
            choice(name, detail, draft.mode == id) { draft.selectMode(id) }
        }
        mode(NavigationOutputMode.NORMAL, "Обычный", if (draft.source == SetupSource.YNK)
            "Стрелка, метры до манёвра и улица. Если известна схема, появится серая дорога."
            else "Стрелка поворота, расстояние до него и текст над стрелкой.")
        mode(NavigationOutputMode.TBT, "Значки поворотов · TBT",
            "Отдельные значки манёвров для приборок с поддержкой TBT. Основная схема дороги остаётся прежней.")
        if (!draft.mvite) {
            mode(NavigationOutputMode.FINISH_DIRECTION, "К флагу",
                "Стрелка указывает прямо на точку финиша. Пошаговые повороты скрыты.")
            if (!draft.flag) choice("Компас к финишу",
                "За $compassMeters м до цели заменит повороты стрелкой на финиш. Выключите, если важен последний поворот.",
                draft.compass, true) { draft.copy(compass = !draft.compass) }
        }
        if (draft.normal) example("Пример. Перед поворотом направо вы увидите стрелку вправо и 250 м. Шкала убывает по мере приближения.")
    }

    private fun assistantPage() {
        choice("Ассистент подсказок", "Покажет проезд прямо до ближайшего перекрёстка или светофора, затем вернёт поворот.",
            draft.assist, true) { draft.copy(assist = !draft.assist) }
        if (draft.assist) {
            val distances = listOf(100, 150, 300, draft.distance).distinct().sorted()
            options("За сколько показывать подсказку", distances.map { "$it м" }, distances.indexOf(draft.distance)) {
                draft.copy(distance = distances[it])
            }
        }
        choice("Прямо до основного манёвра",
            "Скроет дальний поворот за стрелкой прямо. Поворот появится за $revealMeters м.",
            draft.straight, true) { draft.copy(straight = !draft.straight) }
        example(when {
            draft.assist -> "Пример. До светофора 90 м, до поворота 640 м. Сначала увидите «Прямо, 90 м»."
            draft.straight -> "Пример. До поворота 640 м. Увидите «Прямо», затем за $revealMeters м появится поворот."
            else -> "Пример. Если до поворота 640 м, приборка сразу покажет этот поворот."
        })
        hint("При наличии полос Kia учитывает их. Дополнительные карты можно скачать в разделе «Офлайн-карты перекрёстков».")
    }

    private fun streetNames() = listOf("Улица сейчас", "После поворота", if (draft.mvite) "Остаток пути" else "Адрес финиша")
    private fun streetPage() {
        options("Основная строка", streetNames(), draft.street) { draft.copy(street = it) }
        hint(when (draft.street) {
            0 -> "Название улицы, по которой едете."
            1 -> "Название улицы, на которую предстоит свернуть."
            else -> if (draft.mvite) "Расстояние и время до конца маршрута." else "Адрес или название места, если они известны."
        })
        if (!draft.ynkOptions) return
        choice("Светофор", "За $lightMeters м покажет расстояние. Если известны сигнал и секунды, добавит их.",
            draft.lights, true) { draft.copy(lights = !draft.lights) }
        choice("Дорожные события", "Камера, ДТП или ремонт в пределах километра.",
            draft.events, true) { draft.copy(events = !draft.events) }
        choice("Пробки", "Балл пробок в городе.", draft.jams, true) { draft.copy(jams = !draft.jams) }
        hint("Эти сообщения временно заменяют основную строку. Стрелка ассистента настраивается отдельно.")
    }

    private fun tripPage() {
        if (!draft.flag) options("Время на приборке", listOf("Прибытие · 18:35", "Осталось · 12 мин"),
            if (draft.remaining) 1 else 0) { draft.copy(remaining = it == 1) }
        options("Когда показывать известный лимит скорости", listOf("На маршруте", "Всегда"),
            if (draft.routeOnly) 0 else 1) { draft.copy(routeOnly = it == 0) }
        choice("Повторять лимит", "Повтор каждые 15 секунд поможет, если знак на приборке пропадает.",
            draft.repeat, true) { draft.copy(repeat = !draft.repeat) }
        if (draft.normal) choice("Предупреждать о превышении", "На время заменит улицу предупреждением, если навигатор сообщил о превышении.",
            draft.overspeed, true) { draft.copy(overspeed = !draft.overspeed) }
    }

    private fun reviewPage() {
        val d = draft.applicable(original)
        val mode = when {
            d.normal -> "Обычный"
            d.flag -> "К флагу"
            else -> "Значки поворотов · TBT"
        }
        fun summary(title: String, detail: String) {
            val item = if (narrow) column() else row()
            item.apply {
                setPadding(dp(14), dp(9), dp(14), dp(9))
                background = shape(soft, 12)
                val name = label(title, KiaTextRole.BODY, muted)
                val value = label(detail, KiaTextRole.CARD)
                if (narrow) {
                    append(name)
                    append(value, 4)
                } else {
                    addView(name, LayoutParams(dp(166), -2))
                    addView(value, grow())
                }
            }
            body.append(item, 7)
        }
        summary("Навигатор", d.source.title + if (d.enabled) " · $mode" else " · приём выключен")
        if (!d.flag && !d.mvite) summary("На финише", if (d.compass) "Компас за $compassMeters м" else "Повороты до конца пути")
        if (d.ynkOptions) summary("Подсказки", listOfNotNull(
            if (d.assist) "Ассистент за ${d.distance} м" else null,
            if (d.straight) "Поворот за $revealMeters м" else null
        ).joinToString(" · ").ifEmpty { "Основной манёвр" })
        if (d.normal) summary("Строка", listOfNotNull(
            streetNames()[d.street],
            if (d.ynkOptions && d.lights) "светофор" else null,
            if (d.ynkOptions && d.events) "события" else null,
            if (d.ynkOptions && d.jams) "пробки" else null,
            if (d.overspeed) "превышение" else null
        ).joinToString(" · "))
        if (!d.flag) summary("Время", if (d.remaining) "Сколько осталось ехать" else "Время прибытия")
        summary("Лимит", (if (d.routeOnly) "На маршруте" else "Когда известен") +
            if (d.repeat) " · повтор каждые 15 с" else "")
        if (d.source != original.source) hint("После смены источника Kia перестанет принимать подсказки из ${original.source.title}.")
        example(when {
            !d.enabled -> "Приём маршрута выключен. Чтобы включить, вернитесь на первый шаг."
            d.source == SetupSource.YNK -> "Проверьте «YNK настройки → События для Kia → Отправлять события». Подключите USB-адаптер и нажмите «Поехали» в YNK."
            else -> "Для проверки подключите USB-адаптер и начните ведение в ${d.source.title}."
        })
    }

    /** Preserve profile-specific settings. Use the same live updates as the manual controls. */
    private fun save() {
        if (!dialog.isShowing || host.isFinishing || host.isDestroyed) return
        val d = draft.applicable(original)
        dialog.dismiss()
        if (d != original) {
            val nav = NavigationFeature.get(host)
            if (d.source != original.source) nav.setSourceMode(d.source.mode, d.source == SetupSource.YNK)
            if (d.enabled != original.enabled) {
                AppSettings.setNavigationEnabled(host, d.enabled)
                nav.syncNavigationEnabled(d.enabled)
            }
            if (d.routeOnly != original.routeOnly) AppSettings.setNavSpeedLimitRouteOnly(host, d.routeOnly)
            if (d.repeat != original.repeat) AppSettings.setNavSpeedLimitRepeatEnabled(host, d.repeat)
            if (d.routeOnly != original.routeOnly || d.repeat != original.repeat) nav.onSpeedLimitSettingsChanged()

            if (d.assist != original.assist) AppSettings.setNavMicroManeuvers(host, d.assist)
            if (d.straight != original.straight) AppSettings.setNavStraightUntilMain(host, d.straight)
            if (d.distance != original.distance) AppSettings.setNavMicroMaxDistanceMeters(host, d.distance)
            if (d.lights != original.lights) AppSettings.setNavYnkLightText(host, d.lights)
            if (d.events != original.events) AppSettings.setNavYnkEventText(host, d.events)
            if (d.jams != original.jams) AppSettings.setNavYnkJamText(host, d.jams)
            if (d.overspeed != original.overspeed) AppSettings.setNavOverspeedTextEnabled(host, d.overspeed)
            if (d.remaining != original.remaining) AppSettings.setNavEtaTimeMode(host,
                if (d.remaining) AppSettings.NAV_ETA_TIME_REMAINING else AppSettings.NAV_ETA_TIME_ARRIVAL)
            if (d.compass != original.compass) nav.setFinishCompassAuto(d.compass)
            val modeChanged = d.generalMode != original.generalMode || d.mviteMode != original.mviteMode
            if (modeChanged) nav.setOutputMode(d.mode)
            else if (d.remaining != original.remaining) nav.resendKnownRouteData()
            if (d.street != original.street) nav.setTextMode(d.street)
            if (d.assist != original.assist || d.straight != original.straight || d.distance != original.distance) {
                nav.onManeuverDisplaySettingsChanged("quick_setup")
            }
            if (d.lights != original.lights || d.events != original.events || d.jams != original.jams) {
                nav.onYnkTextSettingsChanged()
            }
            if (d.source != original.source || d.enabled != original.enabled || modeChanged) AppService.start(host)
        }
        saved()
        Toast.makeText(host, "Настройки навигации сохранены", Toast.LENGTH_SHORT).show()
    }
}
