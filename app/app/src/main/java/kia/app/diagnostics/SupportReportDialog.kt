package kia.app.diagnostics

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import kia.app.ui.KiaDialog
import kia.app.ui.KiaAlertBuilder
import kia.app.ui.PopupPurpose
import kia.app.R
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.RadioButton
import android.widget.LinearLayout
import android.widget.TextView
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Creates and submits a report only after the user confirms. Unresolved submissions stay in RAM. */
internal class SupportReportDialog(private val activity: Activity) {
    private val topics = listOf("general" to "Общая диагностика", "media" to "Медиа",
        "nav" to "Навигация", "usb" to "USB и адаптер")
    private var current: Dialog? = null

    fun dismiss() { current?.dismiss() }

    fun show(initialTopic: String = "general") {
        if (current?.isShowing == true) return
        pending?.let { showStatus(it); return }
        val dialog = KiaDialog(activity, "Отчёт в поддержку", PopupPurpose.PRIVATE)
        val choices = mutableListOf<RadioButton>()
        var selectedTopic = topics.firstOrNull { it.first == initialTopic }?.first ?: topics.first().first
        dialog.body.addView(dialog.label("Тема обращения", 16f, true, dialog.ink).apply { isAccessibilityHeading = true })
        val cfg = activity.resources.configuration
        val columns = if (cfg.screenWidthDp >= 510 && cfg.fontScale < 1.55f) 2 else 1
        val tint = activity.getColor(R.color.kia_popup_tint)
        val soft = activity.getColor(R.color.kia_popup_soft)
        val line = activity.getColor(R.color.kia_popup_line)
        val ripple = activity.getColor(R.color.kia_popup_ripple)
        val radioTint = ColorStateList(arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
            intArrayOf(dialog.accent, dialog.muted))
        fun refresh() {
            choices.forEach { item ->
                val selected = item.tag == selectedTopic
                item.isChecked = selected
                item.setTextColor(if (selected) dialog.accent else dialog.ink)
                val frame = GradientDrawable().apply {
                    setColor(if (selected) tint else soft)
                    cornerRadius = dialog.dp(12).toFloat()
                    setStroke(dialog.dp(1), if (selected) dialog.accent else line)
                }
                item.background = RippleDrawable(ColorStateList.valueOf(ripple), frame, null)
            }
        }
        for (pair in topics.chunked(columns)) {
            val row = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { index, (token, title) ->
                val radio = RadioButton(activity).apply {
                    text = title
                    tag = token
                    textSize = 15f
                    typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                    minHeight = dialog.dp(50)
                    minWidth = 0
                    buttonTintList = radioTint
                    gravity = Gravity.CENTER_VERTICAL or Gravity.START
                    setPaddingRelative(dialog.dp(8), dialog.dp(6), dialog.dp(8), dialog.dp(6))
                    setOnClickListener { selectedTopic = token; refresh() }
                }
                choices.add(radio)
                row.addView(radio, LinearLayout.LayoutParams(0, -1, 1f).apply {
                    if (index > 0) marginStart = dialog.dp(8)
                })
            }
            dialog.body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dialog.dp(8) })
        }
        refresh()
        if (kia.app.navigation.cluster.ClusterChecks.results(activity).isNotEmpty())
            dialog.note("В отчёт о навигации и общую диагностику войдут ваши отметки проверки приборки.")
        dialog.note("На glonin.kz будут отправлены модель магнитолы, версия Android, версии Kia и связанных приложений, выбранные профили и технические события по теме отчёта. Для медиа указывается, доступно ли название трека. Названия треков и адреса маршрута не отправляются. ID и прошивка адаптера указываются только при подключении.", 14)
        var submitted = false
        dialog.action("Отправить") {
            if (!submitted) {
                submitted = true
                val draft = pending ?: Draft(UUID.randomUUID().toString(), selectedTopic)
                val fresh = pending == null
                pending = draft
                dialog.dismiss()
                showStatus(draft)
                if (fresh) submit(draft)
            }
        }
        current = dialog
        dialog.setOnDismissListener { if (current === dialog) current = null }
        dialog.show()
    }

    private fun showStatus(draft: Draft) {
        val dialog = KiaAlertBuilder(activity, PopupPurpose.PRIVATE).setTitle("Отчёт в поддержку").setMessage("Подготовка…")
            .setPositiveButton("Повторить", null).setNegativeButton("Закрыть", null)
            .setNeutralButton("Удалить черновик", null).create()
        current = dialog
        dialog.show()
        val retry = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        val discard = dialog.getButton(AlertDialog.BUTTON_NEUTRAL)
        fun render() {
            if (!dialog.isShowing) return
            dialog.setTitle(if (draft.state == State.SENT) "Отчёт принят" else "Отчёт в поддержку")
            dialog.setMessage(when (draft.state) {
                State.SENDING -> "Отправляем отчёт…"
                State.SENT -> "Сохраните номер обращения. По нему поддержка найдёт этот отчёт."
                State.RETRY -> draft.message + "\nПри повторе будут отправлены те же данные с тем же номером."
                State.FAILED -> draft.message
            } + "\n\nНомер: " + draft.id)
            dialog.findViewById<TextView>(android.R.id.message)?.setTextIsSelectable(true)
            retry.visibility = if (draft.state == State.RETRY) View.VISIBLE else View.GONE
            discard.visibility = if (draft.state == State.RETRY) View.VISIBLE else View.GONE
        }
        val refresh = { render() }
        observer = refresh
        dialog.setOnDismissListener {
            if (current === dialog) current = null
            if (observer === refresh) observer = null
        }
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener {
            if (pending === draft && (draft.state == State.SENT || draft.state == State.FAILED)) pending = null
            dialog.dismiss()
        }
        discard.setOnClickListener {
            if (pending === draft && draft.state == State.RETRY) pending = null
            dialog.dismiss()
        }
        retry.setOnClickListener {
            if (draft.state != State.RETRY || pending !== draft) return@setOnClickListener
            draft.state = State.SENDING
            render()
            submit(draft)
        }
        render()
    }

    private fun submit(draft: Draft) {
        val context = activity.applicationContext
        io.execute {
            val outcome: Pair<State, String> = try {
                draft.packet.submit(
                    { SupportReport.build(context, draft.topic, draft.id).toString().toByteArray(Charsets.UTF_8) },
                    { id, bytes -> SupportReportClient.send(id, bytes) },
                )
                State.SENT to ""
            } catch (error: ReportFailure) {
                (if (error.retryable) State.RETRY else State.FAILED) to (error.message ?: "Сервер отклонил отчёт.")
            } catch (_: IOException) {
                State.RETRY to "Нет подтверждения от сервера. Проверьте интернет-соединение."
            } catch (_: Exception) {
                State.FAILED to "Не удалось подготовить или передать отчёт."
            }
            main.post {
                draft.state = outcome.first
                draft.message = outcome.second
                if (draft.state != State.RETRY) draft.packet.clear()
                if (pending === draft) observer?.invoke()
            }
        }
    }

    private enum class State { SENDING, SENT, RETRY, FAILED }
    private class Draft(val id: String, val topic: String) {
        var state = State.SENDING
        var message = ""
        val packet = SupportReportPacket(id)
    }
    private companion object {
        // Single submission survives Activity recreation. No files, scheduled retries or background sends.
        val main = Handler(Looper.getMainLooper())
        val io = Executors.newSingleThreadExecutor { task -> Thread(task, "kia-support-report").apply { isDaemon = true } }
        var pending: Draft? = null
        var observer: (() -> Unit)? = null
    }
}
