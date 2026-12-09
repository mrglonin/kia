package kia.app.diagnostics

import android.app.Activity
import android.app.AlertDialog
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import java.io.IOException
import java.util.UUID
import java.util.concurrent.Executors

/** Creates and submits a report only after the user confirms. Unresolved submissions stay in RAM. */
internal class SupportReportDialog(private val activity: Activity) {
    private val topics = listOf("general" to "Общая диагностика", "media" to "Медиа",
        "nav" to "Навигация", "usb" to "USB и адаптер")
    private var current: AlertDialog? = null

    fun dismiss() { current?.dismiss() }

    fun show(initialTopic: String) {
        if (current?.isShowing == true) return
        pending?.let { showStatus(it); return }
        val content = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * resources.displayMetrics.density).toInt()
            setPadding(pad, pad / 2, pad, pad / 2)
        }
        content.addView(TextView(activity).apply {
            text = "Поддержка на glonin.kz получит UID и версию прошивки подключённого адаптера, версии Kia и Android, состояние USB, медиа и навигации и технические события по выбранной теме. Без адаптера UID не передаётся."
        })
        val choice = Spinner(activity).apply {
            contentDescription = "Тема отчёта"
            adapter = ArrayAdapter(activity, android.R.layout.simple_spinner_dropdown_item, topics.map { it.second })
            setSelection(topics.indexOfFirst { it.first == initialTopic }.coerceAtLeast(0))
        }
        content.addView(choice)
        val dialog = AlertDialog.Builder(activity).setTitle("Отчёт в поддержку").setView(content)
            .setNegativeButton("Отмена", null).setPositiveButton("Отправить", null).create()
        current = dialog
        dialog.setOnDismissListener { if (current === dialog) current = null }
        dialog.show()
        val send = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
        send.setOnClickListener {
            if (!send.isEnabled) return@setOnClickListener
            send.isEnabled = false
            val draft = pending ?: Draft(UUID.randomUUID().toString(), topics[choice.selectedItemPosition].first)
            val fresh = pending == null
            pending = draft
            dialog.dismiss()
            showStatus(draft)
            if (fresh) submit(draft)
        }
    }

    private fun showStatus(draft: Draft) {
        val dialog = AlertDialog.Builder(activity).setTitle("Отчёт в поддержку").setMessage("Подготовка…")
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
