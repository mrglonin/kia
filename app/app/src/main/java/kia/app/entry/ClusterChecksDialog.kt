package kia.app.entry

import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import kia.app.R
import kia.app.navigation.cluster.CheckGroup
import kia.app.navigation.cluster.CheckResult
import kia.app.navigation.cluster.ClusterCheck
import kia.app.navigation.cluster.ClusterChecks
import kia.app.ui.KiaDialog
import kia.app.ui.PopupPurpose

/** Nothing reaches the display until a separate, confirmed press on a single example. */
internal class ClusterChecksDialog(private val host: Activity, private val report: () -> Unit) {
    private val checks = ClusterChecks(host)
    private val handler = Handler(Looper.getMainLooper())
    private var dialog: KiaDialog? = null
    private var parked = false

    fun dismiss() {
        parked = false
        handler.removeCallbacksAndMessages(null)
        checks.stop()
        dialog?.dismiss()
        dialog = null
    }

    private fun screen(title: String): KiaDialog {
        handler.removeCallbacksAndMessages(null)
        checks.stop()
        dialog?.dismiss()
        val next = KiaDialog(host, title, PopupPurpose.PRIVATE)
        next.setOnDismissListener { if (dialog === next) dismiss() }
        dialog = next
        return next
    }

    private fun KiaDialog.option(title: String, selected: Boolean = false, go: () -> Unit): TextView =
        label(title, 15f, true, if (selected) accent else ink).apply {
            isSelected = selected
            isFocusable = true
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(6), dp(8), dp(6), dp(8))
            val base = GradientDrawable().apply {
                cornerRadius = dp(12).toFloat()
                setColor(host.getColor(if (selected) R.color.kia_popup_tint else R.color.kia_popup_soft))
                setStroke(dp(1), if (selected) accent else host.getColor(R.color.kia_popup_line))
            }
            background = RippleDrawable(ColorStateList.valueOf(host.getColor(R.color.kia_popup_ripple)), base, null)
            setOnClickListener { go() }
        }

    private fun KiaDialog.options(vararg items: TextView) {
        val columns = if (host.resources.configuration.let { it.screenWidthDp < 400 || it.fontScale > 1.35f }) 1 else items.size
        items.toList().chunked(columns).forEach { group ->
            val band = LinearLayout(host)
            group.forEachIndexed { index, item ->
                band.addView(item, LayoutParams(0, -1, 1f).apply { if (index > 0) marginStart = dp(6) })
            }
            body.addView(band, LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
    }

    fun show() {
        if (dialog?.isShowing == true || host.isFinishing || host.isDestroyed) return
        parked = false
        groups()
    }

    private fun groups() = with(screen("Проверка приборки")) {
        val results = ClusterCheck.entries.filter { ClusterChecks.result(host, it) != null }
        note("Только на стоянке. Выберите YNK в Kia и закройте маршрут. Одна проба длится 5 секунд.", 0)
        fun section(title: String, groups: List<CheckGroup>) {
            body.addView(label(title, 16f, true, ink).apply { setPadding(0, dp(12), 0, 0) })
            for (pair in groups.chunked(2)) {
                options(*pair.map { group ->
                    val tests = ClusterCheck.entries.filter { it.group == group }
                    val count = tests.count { it in results }
                    option(group.title + "\n" + count + " из " + tests.size, count == tests.size) {
                        detail(tests.firstOrNull { it !in results } ?: tests.first())
                    }
                }.toTypedArray())
            }
        }
        val (added, previous) = CheckGroup.entries.partition { it.addedIn424 }
        section("Новое в 424", added)
        section("Примеры из 423", previous)
        note("Значки показываются в формате TBT. Полосы, следующий манёвр, светофор и камера — текст над стрелкой. Выбранный режим навигации сохранится.")
        if (results.isNotEmpty()) action("Отчёт о навигации · " + results.size) {
            dismiss()
            report()
        }
        show()
    }

    private fun detail(test: ClusterCheck) {
        val group = ClusterCheck.entries.filter { it.group == test.group }
        val index = group.indexOf(test)
        val d = screen(test.group.title)
        with(d) {
            val old = ClusterChecks.result(host, test)
            val heading = card("Пример " + (index + 1) + " из " + group.size)
            heading.text = test.title
            note(test.description, 0)
            val status = note("", 8).apply {
                setTextColor(accent)
                accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            }
            val confirm = CheckBox(host).apply {
                text = "Автомобиль припаркован"
                textSize = 15f
                setTextColor(ink)
                buttonTintList = ColorStateList.valueOf(accent)
                minHeight = dp(48)
                isChecked = parked
            }
            body.addView(confirm)
            val resultTitle = note("Что показала приборка?", 0)
            val choices = CheckResult.entries.map { result ->
                option(result.title, old == result) {
                    ClusterChecks.save(host, test, if (old == result) null else result)
                    detail(test)
                }
            }
            options(*choices.toTypedArray())
            val prev = option("Назад") { detail(group[index - 1]) }
            val next = option("Дальше") { detail(group[index + 1]) }
            prev.isEnabled = index > 0
            next.isEnabled = index < group.lastIndex
            options(prev, option("Разделы") { groups() }, next)
            val startTitle = "Показать на приборке · 5 с"
            var written = false
            var info: String? = null
            val button = action(startTitle) {}
            fun finish(message: String?) {
                info = if (checks.stop()) message else "Не удалось подтвердить очистку экрана. Проверьте USB."
            }
            fun refresh() {
                val problem = checks.unavailable()
                if (checks.running && (checks.remaining == 0L || problem != null || !parked)) {
                    finish(if (problem == null) "Показ завершён. Отметьте результат." else null)
                    if (problem != null) parked = false
                }
                if (problem != null) parked = false
                val active = checks.running
                val rate = written || old != null
                resultTitle.text = when {
                    old != null -> "Результат сохранён. Нажмите ещё раз, чтобы снять отметку."
                    written -> "Что показала приборка?"
                    else -> "Оценка доступна после отправки примера."
                }
                choices.forEach { it.isEnabled = rate }
                confirm.isChecked = parked
                confirm.isEnabled = !active && problem == null
                val hint = when {
                    active -> "Передано по USB. Сверьте изображение с примером."
                    problem != null -> problem
                    info != null -> info!!
                    else -> "Откройте экран навигации на приборке."
                }
                if (status.text != hint) status.text = hint
                val label = if (active) "Остановить · " + ((checks.remaining + 999) / 1000) + " с" else startTitle
                if (button.text != label) button.text = label
                button.isEnabled = active || (parked && problem == null)
                for (item in listOf(prev, next, button, confirm) + choices) item.alpha = if (item.isEnabled) 1f else .46f
            }
            val tick = object : Runnable {
                override fun run() {
                    if (dialog !== d || !isShowing) return
                    refresh()
                    handler.postDelayed(this, if (checks.running) minOf(200L, checks.remaining.coerceAtLeast(1L)) else 1000L)
                }
            }
            confirm.setOnCheckedChangeListener { _, checked -> parked = checked; refresh() }
            button.setOnClickListener {
                if (checks.running) finish("Показ остановлен. Отметьте результат.")
                else if (checks.start(test, parked)) written = true
                else info = "Запись не подтверждена. Проверьте подключение."
                handler.removeCallbacks(tick)
                tick.run()
            }
            show()
            tick.run()
        }
    }
}
