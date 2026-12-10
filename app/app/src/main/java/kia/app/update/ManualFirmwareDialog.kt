package kia.app.update

import android.app.Activity
import android.net.Uri
import android.os.CountDownTimer
import android.view.View
import kia.app.core.StateStore
import kia.app.protocol.adapter.AdapterGateway
import kia.app.ui.KiaDialog
import kia.app.ui.PopupPurpose

internal class ManualFirmwareDialog(
    activity: Activity,
    private val updater: FirmwareUpdateController,
    private val uri: Uri,
    private val name: String,
    private val canStart: () -> Boolean,
    private val onChange: () -> Unit,
    private val onSuccess: () -> Unit,
) {
    private enum class Stage { PREPARING, COUNTDOWN, FLASHING, RESULT }

    private val gateway = AdapterGateway.get(activity)
    private val dialog = KiaDialog(activity, "Прошивка адаптера", PopupPurpose.PRIVATE)
    private val fileText = dialog.card("Файл прошивки").apply { text = name }
    private val status = dialog.card("Состояние")
    private val detail = dialog.note("")
    private val progress = dialog.progressBar()
    private val action = dialog.action("Отмена", primary = false) { dialog.dismiss() }
    private var stage = Stage.PREPARING
    private var countdown: CountDownTimer? = null

    init {
        dialog.setOnDismissListener {
            countdown?.cancel()
            countdown = null
            onChange()
        }
    }

    fun isShowing(): Boolean = dialog.isShowing

    fun dismiss() = dialog.dismiss()

    fun show() {
        val epoch = gateway.firmwareConnectionEpoch()
        status.text = "Проверяем BIN и USB"
        dialog.show()
        if (epoch <= 0L || updater.busy() || gateway.exclusiveUpdateMode()) {
            showResult("Запись не началась", connectionMessage())
            return
        }
        updater.prepareFile(uri, name) { result ->
            if (!dialog.isShowing) return@prepareFile
            if (!canStart()) {
                dialog.dismiss()
                return@prepareFile
            }
            result.fold(
                onSuccess = { file ->
                    if (sameConnection(epoch)) startCountdown(file, epoch)
                    else showResult("Запись не началась", connectionMessage(epoch))
                },
                onFailure = { showResult("Файл не подходит", updater.manualErrorMessage(it)) },
            )
        }
    }

    private fun sameConnection(epoch: Long): Boolean =
        gateway.firmwareConnectionEpoch() == epoch && !gateway.exclusiveUpdateMode() && !updater.busy()

    private fun connectionMessage(expectedEpoch: Long = 0L): String = when {
        updater.busy() || gateway.exclusiveUpdateMode() -> "Дождитесь завершения текущей прошивки."
        StateStore.adapter().usbText.contains("разрешен", ignoreCase = true) ->
            "Разрешите Kia доступ к USB-адаптеру и повторите."
        expectedEpoch > 0L && gateway.firmwareConnectionEpoch() > 0L ->
            "USB-соединение с адаптером изменилось. Запустите проверку снова."
        else -> "Подключите USB-адаптер и повторите."
    }

    private fun startCountdown(file: FirmwareUpdateController.PreparedFirmwareFile, epoch: Long) {
        stage = Stage.COUNTDOWN
        fileText.text = "${file.name} · ${file.size} байт"
        status.text = "Запуск через 10 с"
        detail.text = "Оставьте питание и USB подключёнными до завершения записи."
        progress.isIndeterminate = false
        progress.progress = 0
        countdown = object : CountDownTimer(COUNTDOWN_MS, 200L) {
            override fun onTick(remaining: Long) {
                if (!dialog.isShowing || !canStart()) {
                    cancel()
                    dialog.dismiss()
                    return
                }
                if (!sameConnection(epoch)) {
                    cancel()
                    showResult("Запись не началась", connectionMessage(epoch))
                    return
                }
                status.text = "Запуск через ${(remaining + 999L) / 1000L} с"
                progress.progress = ((COUNTDOWN_MS - remaining) * 100L / COUNTDOWN_MS).toInt()
            }

            override fun onFinish() {
                countdown = null
                if (!dialog.isShowing || stage != Stage.COUNTDOWN) return
                if (canStart()) startFlashing(file, epoch) else dialog.dismiss()
            }
        }.start()
    }

    private fun startFlashing(file: FirmwareUpdateController.PreparedFirmwareFile, epoch: Long) {
        val started = updater.flashPreparedFile(file, epoch) { result ->
            result.fold(
                onSuccess = {
                    onSuccess()
                    if (dialog.isShowing) {
                        showResult("Прошивка передана", "Адаптер перезапускается.", success = true)
                    }
                },
                onFailure = { error ->
                    if (dialog.isShowing) showResult("Ошибка прошивки", updater.manualErrorMessage(error))
                },
            )
            onChange()
        }
        if (!started) {
            showResult("Запись не началась", connectionMessage(epoch))
            return
        }
        stage = Stage.FLASHING
        action.text = "Свернуть"
        refresh()
        onChange()
    }

    fun refresh() {
        if (!dialog.isShowing || stage != Stage.FLASHING) return
        val state = StateStore.updates()
        val total = state.firmwareTotalBytes
        val percent = if (total > 0L) (state.firmwareDownloadedBytes * 100L / total).toInt().coerceIn(0, 100) else 0
        status.text = if (state.firmwareFlashing) "Запись прошивки · $percent%" else "Подготовка к записи"
        detail.text = state.firmwareStatus.removePrefix("Firmware update: ")
        progress.isIndeterminate = !state.firmwareFlashing
        progress.progress = percent
    }

    private fun showResult(title: String, message: String, success: Boolean = false) {
        stage = Stage.RESULT
        status.text = title
        detail.text = message
        progress.isIndeterminate = false
        progress.progress = if (success) 100 else 0
        progress.visibility = if (success) View.VISIBLE else View.GONE
        action.text = "Закрыть"
    }

    private companion object {
        const val COUNTDOWN_MS = 10_000L
    }
}
