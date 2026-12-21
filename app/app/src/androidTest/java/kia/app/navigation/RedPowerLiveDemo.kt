package kia.app.navigation

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import kia.app.core.StateStore
import kia.app.core.settings.AppSettings
import kia.app.media.capture.MediaCaptureManager
import kia.app.media.cluster.MediaClusterSender
import kia.app.media.domain.CallFeature
import kia.app.media.domain.MediaFeature
import kia.app.media.domain.RadioDirectory
import kia.app.protocol.adapter.AdapterProtocol
import kotlin.math.roundToInt

/** Emulator only. The large line comes exclusively from bytes written to the mock serial port. */
internal class RedPowerLiveDemo(private val app: Context) {
    private val main = Handler(Looper.getMainLooper())
    private val windowContext = app.createDisplayContext(
        requireNotNull(app.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY))
    ).let {
        if (Build.VERSION.SDK_INT >= 30) it.createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
        else it
    }
    private val wm = requireNotNull(windowContext.getSystemService(WindowManager::class.java))
    private val capture = MediaCaptureManager(app)
    private val startMs = SystemClock.elapsedRealtime()
    private val card = LinearLayout(windowContext).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(12), dp(18), dp(12))
        background = GradientDrawable().apply {
            cornerRadius = dp(18).toFloat()
            setColor(Color.rgb(15, 25, 35))
            setStroke(dp(1), Color.rgb(49, 74, 83))
        }
        elevation = dp(6).toFloat()
    }
    private val accent = Color.rgb(86, 227, 202)
    private val primary = Color.rgb(246, 249, 252)
    private val secondary = Color.rgb(178, 198, 211)
    private val heading = line(14, accent, 24)
    private val source = line(17, primary, 28)
    private val display = line(30, primary, 64).apply {
        maxLines = 2
        setAutoSizeTextTypeUniformWithConfiguration(17, 30, 1, TypedValue.COMPLEX_UNIT_DIP)
    }
    private val detail = line(14, secondary, 40).apply { maxLines = 2 }
    private var wireSource = ""
    private var wireText = ""
    private var running = false

    fun start() {
        with(AppSettings) {
            setMediaProfile(app, MEDIA_PROFILE_REDPOWER)
            setMediaTextMode(app, MEDIA_TEXT_ARTIST_THEN_TRACK)
            setOtherMediaSourceMode(app, OTHER_SOURCE_ANDROID)
            setCallEnabled(app, true)
            setCallSourceMode(app, CALL_SOURCE_BLUETOOTH)
        }
        MediaFeature.get(app).onProfileChanged()
        RadioDirectory.onYnkPosition(app, 47.1167, 51.8833, 10f)
        heading.text = "Kia ${app.packageManager.getPackageInfo(app.packageName, 0).longVersionCode}   •   Тест USB"
        wm.addView(card, WindowManager.LayoutParams(
            dp(370), dp(180), WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.END
            x = dp(16)
            y = dp(16)
        })
        running = true
        refresh.run()
        Log.i(TAG, "RedPower 850  source=${AppSettings.mediaSourceDelayMs(app)}ms  artist=${AppSettings.mediaArtistDelayMs(app)}ms")
        capture.start()
    }

    fun stop() {
        running = false
        try {
            capture.stop()
            CallFeature.get(app).stop()
            MediaClusterSender.get(app).stopSynchronizedPath()
        } finally {
            main.removeCallbacksAndMessages(null)
            if (card.parent != null) wm.removeViewImmediate(card)
        }
    }

    fun onWrite(frame: List<Int>) {
        val elapsed = SystemClock.elapsedRealtime() - startMs
        // Never query application state or touch a View while inside the USB write lock.
        main.post {
            if (!running) return@post
            val cmd = frame[4]
            if (cmd == AdapterProtocol.CMD_SOURCE_STATUS) {
                // BB 41 A1 len 7A FD len 09 source detail…
                if (frame.size < 11 || frame[5] != 0xfd || frame[7] != 0x09) return@post
                val next = when (val id = frame[8]) {
                    0x80, 0x81 -> ""
                    0x02 -> if (frame.size >= 14 && frame[10] > 0) "FM  ${frame[10]},${frame[11] / 10} МГц" else "FM"
                    0x09 -> if (frame.size >= 14) "AM  ${frame[10] * 256 + frame[11]} кГц" else "AM"
                    0x07, 0x0b -> "Bluetooth"
                    0x16 -> "USB"
                    0x23 -> "Android Auto"
                    0x24 -> "Моя музыка"
                    0x25 -> "CarPlay"
                    else -> "0x${id.toString(16)}"
                }
                if (next != wireSource || next.isBlank()) wireText = ""
                wireSource = next
            } else {
                // Android Auto, My Music and CarPlay activate with the text command itself.
                wireSource = when (cmd) {
                    AdapterProtocol.CMD_ANDROID_AUTO_TEXT -> "Android Auto"
                    AdapterProtocol.CMD_MY_MUSIC_TEXT -> "Моя музыка"
                    AdapterProtocol.CMD_CARPLAY_TEXT -> "CarPlay"
                    AdapterProtocol.CMD_MEDIA_TEXT -> "Bluetooth"
                    AdapterProtocol.CMD_USB_TEXT -> "USB"
                    else -> wireSource.ifEmpty { "Радио" }
                }
                wireText = ByteArray(frame.size - 6) { frame[5 + it].toByte() }
                    .toString(Charsets.UTF_16LE).trimEnd('\u0000')
            }
            Log.i(TAG, "+${elapsed}ms  cmd=0x${cmd.toString(16)}  source=${wireSource.ifEmpty { "OFF" }}" +
                if (cmd == AdapterProtocol.CMD_SOURCE_STATUS) "" else "  text=$wireText")
            render()
        }
    }

    private val refresh = object : Runnable {
        override fun run() {
            if (!running) return
            render()
            main.postDelayed(this, 300)
        }
    }

    private fun render() {
        val call = StateStore.call()
        val media = StateStore.media()
        source.show(wireSource.ifEmpty { "Источник выключен" })
        display.show(wireText.ifEmpty { if (wireSource.isEmpty()) "—" else "Ждём текст…" })
        val summary = when {
            call.active -> "Звонок   ·   ${call.displayName()}   ·   ${call.elapsedText(System.currentTimeMillis())}"
            media.source.isEmpty() -> "RedPower 850   ·   Ожидание сигнала"
            else -> listOf(media.source, media.artist, media.title).filter { it.isNotEmpty() }.joinToString("   ·   ")
        }
        detail.show(summary)
    }

    private fun TextView.show(value: String) {
        if (!TextUtils.equals(text, value)) text = value
    }

    private fun dp(value: Int) = (value * windowContext.resources.displayMetrics.density).roundToInt()

    private fun line(size: Int, color: Int, height: Int) = TextView(windowContext).apply {
        setTextColor(color)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, size.toFloat())
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
        includeFontPadding = false
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        card.addView(this, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(height)))
    }

    private companion object {
        const val TAG = "KiaDemo"
    }
}
