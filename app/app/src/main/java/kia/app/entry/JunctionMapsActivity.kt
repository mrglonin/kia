package kia.app.entry

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.time.format.DateTimeFormatter
import java.util.Locale
import kia.app.R
import kia.app.maps.JunctionDownloads
import kia.app.maps.MapRegion

/** Public, read-only entry from YNK. Installation or removal always requires interaction here. */
class JunctionMapsActivity : Activity() {
    private val blue = Color.rgb(119, 193, 255)
    private val white = Color.rgb(243, 247, 252)
    private val muted = Color.rgb(177, 190, 204)
    private val panel = Color.rgb(28, 36, 45)
    private val maps by lazy { JunctionDownloads.get(application) }
    private val listener = { render() }
    private val date = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private val rows = mutableMapOf<MapRegion, Row>()
    private lateinit var status: TextView
    private lateinit var total: TextView
    private lateinit var download: Button
    private lateinit var refresh: Button
    private lateinit var cancel: Button
    private lateinit var progress: ProgressBar

    private data class Row(val details: TextView, val action: Button, val remove: Button)
    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun label(value: String, size: Int = 16, color: Int = white, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun box(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun wide() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    private fun grow() = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
    private fun action(title: String, primary: Boolean = false, onTap: () -> Unit) = Button(this).apply {
        isAllCaps = false
        textSize = 16f
        minHeight = dp(48)
        text = title
        setTextColor(if (primary) Color.rgb(12, 30, 46) else blue)
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (primary) blue else Color.rgb(35, 49, 64))
        }
        setPadding(dp(15), dp(8), dp(15), dp(8))
        setOnClickListener { onTap() }
    }
    private fun Button.enable(ok: Boolean) { isEnabled = ok; alpha = if (ok) 1f else .48f }
    private fun LinearLayout.append(v: View, gap: Int = 0) {
        addView(v, wide().apply { topMargin = dp(gap) })
    }
    private fun LinearLayout.beside(v: View) {
        addView(v, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10) })
    }
    private fun bytes(size: Long) = if (size < 1_000_000) "${(size + 999)/1000} КБ"
        else String.format(Locale.forLanguageTag("ru"), "%.1f МБ", size / 1_000_000.0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val compact = resources.configuration.screenWidthDp < 630
        val pad = dp(if (compact) 14 else 28)
        val root = box().apply {
            setBackgroundColor(Color.rgb(16, 22, 29))
            setPadding(pad, dp(12), pad, 0)
        }
        val bar = box(true)
        bar.addView(action("‹  Назад") { finish() })
        bar.addView(label("Офлайн-карты перекрёстков", if (compact) 19 else 24, bold = true),
            grow().apply { marginStart = dp(16) })
        root.append(bar)
        val body = box().apply { setPadding(0, dp(6), 0, dp(24)) }
        root.addView(ScrollView(this).apply { addView(body, wide()) }, LayoutParams(-1, 0, 1f))
        body.append(label("Атырау уже в Kia. Выберите дополнительные схемы дорог для режима «Обычный». " +
            "При наличии подсказок по полосам Kia использует их.", 16, muted), 5)
        total = label("", 18, white, true)
        body.append(total, 14)
        val tools = box(!compact)
        download = action("Скачать все", true) { confirmAll() }
        refresh = action("Обновить установленные") { maps.request(maps.installed.keys) }
        cancel = action("Остановить") { maps.cancel() }
        if (compact) {
            tools.append(download); tools.append(refresh, 6); tools.append(cancel, 6)
        } else {
            tools.addView(download); tools.beside(refresh); tools.beside(cancel)
        }
        body.append(tools, 10)
        status = label("", 15, muted)
        body.append(status, 8)
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        progress.max = 100
        body.append(progress, 3)
        val wifi = Switch(this).apply {
            setText(R.string.maps_wifi_updates)
            textSize = 16f
            setTextColor(white)
            minHeight = dp(54)
            switchPadding = dp(18)
            isChecked = maps.autoEnabled
            setOnClickListener {
                val saved = runCatching { maps.setWifi(isChecked) }.getOrDefault(false)
                if (!saved) {
                    isChecked = maps.autoEnabled
                    Toast.makeText(this@JunctionMapsActivity, "Не удалось изменить автообновление", Toast.LENGTH_SHORT).show()
                }
            }
        }
        body.append(wifi)
        for (r in MapRegion.all) {
            if (r.id == "ru-central") body.append(label("Россия", 20, white, true), 20)
            val row = box(!compact).apply {
                background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(panel) }
                setPadding(dp(16), dp(12), dp(14), dp(12))
            }
            val text = box()
            text.append(label(r.name, 18, white, true))
            val info = label("", 15, muted)
            text.append(info, 4)
            val get = action("Скачать") { maps.request(listOf(r)) }
            val remove = action("Удалить") {
                AlertDialog.Builder(this).setTitle("Удалить карту «${r.name}»?")
                    .setMessage("Встроенные схемы Атырау останутся доступны.")
                    .setNegativeButton("Отмена", null)
                    .setPositiveButton("Удалить") { _, _ -> maps.remove(r) }.show()
            }
            if (compact) {
                row.append(text)
                row.append(box(true).apply { addView(get); beside(remove) }, 10)
            } else {
                row.addView(text, grow()); row.beside(get); row.beside(remove)
            }
            body.append(row, 7)
            rows[r] = Row(info, get, remove)
        }
        body.append(label("Серая линия показывает форму перекрёстка. Учитывайте дорожные знаки и разметку. " +
            "При слабом сигнале GPS или сложной геометрии схема может отсутствовать.", 15, muted), 20)
        body.append(label("© OpenStreetMap contributors · ODbL 1.0  ↗", 16, blue).apply {
            minHeight = dp(50)
            setOnClickListener {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.openstreetmap.org/copyright"))) }
                    .onFailure { Toast.makeText(this@JunctionMapsActivity, "openstreetmap.org/copyright", Toast.LENGTH_LONG).show() }
            }
        })
        if (android.os.Build.VERSION.SDK_INT >= 35) {
            root.setOnApplyWindowInsetsListener { v, insets ->
                val b = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
                v.setPadding(pad + b.left, dp(12) + b.top, pad + b.right, b.bottom)
                insets
            }
        }
        setContentView(root)
        if (savedInstanceState == null && !maps.busy) maps.request(emptyList())
    }

    override fun onStart() { super.onStart(); maps.observe(listener); render() }
    override fun onStop() { maps.removeObserver(listener); super.onStop() }

    private fun pending() = maps.catalog.values.filter { item ->
        val old = maps.installed[item.region]
        old == null || (old.date <= item.date && old.sha != item.sha)
    }
    private fun confirmAll() {
        val plan = pending()
        if (plan.isEmpty()) return
        AlertDialog.Builder(this).setTitle("Скачать карты?")
            .setMessage("Пакетов · ${plan.size}\nДля загрузки потребуется ${bytes(plan.sumOf { it.bytes })}.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Скачать") { _, _ -> maps.request(plan.map { it.region }) }.show()
    }

    private fun render() {
        val local = maps.installed
        val plan = pending()
        val free = !maps.busy
        total.text = getString(R.string.maps_usage, local.size, MapRegion.all.size, bytes(local.values.sumOf { it?.bytes ?: 0 }))
        download.enable(free && plan.isNotEmpty())
        refresh.enable(free)
        refresh.text = if (local.isEmpty()) "Проверить карты" else "Обновить установленные"
        cancel.visibility = if (free) View.GONE else View.VISIBLE
        status.text = if (maps.percent < 0) maps.status else maps.status + "   ·   " + maps.percent + "%"
        progress.visibility = if (free) View.GONE else View.VISIBLE
        progress.isIndeterminate = maps.percent < 0
        if (maps.percent >= 0) progress.progress = maps.percent
        for ((region, row) in rows) {
            val old = local[region]
            val next = maps.catalog[region]
            val item = old ?: next
            val update = next != null && next in plan
            val detail = item?.let { date.format(it.date) + "  ·  " + bytes(it.bytes) + "  ·  " +
                String.format(Locale.forLanguageTag("ru"), "%,d", it.count) + " перекрёстков" }
            row.details.text = when {
                region in local && old == null -> "Файл карты · проверьте обновления"
                old != null -> "Установлено  ·  " + detail
                else -> detail ?: "Нет данных о пакете"
            }
            row.action.text = when {
                region == maps.activeRegion -> "${maps.percent}%"
                old == null -> "Скачать"
                update -> "Обновить · " + bytes(next.bytes)
                else -> "Установлено"
            }
            row.action.visibility = if (old != null && !update && region != maps.activeRegion) View.GONE else View.VISIBLE
            row.action.enable(free && next != null && update)
            row.remove.visibility = if (region in local) View.VISIBLE else View.GONE
            row.remove.enable(free)
        }
    }
}
