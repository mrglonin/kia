package kia.app.entry

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.graphics.drawable.ShapeDrawable
import android.graphics.drawable.shapes.PathShape
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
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

/** YNK may focus a public catalog entry. Only a local tap can download or remove a map. */
class JunctionMapsActivity : Activity() {
    private val maps by lazy { JunctionDownloads.get(application) }
    private val nearby by lazy { MapRegion.all.find { it.id == intent.getStringExtra("region") } }
    private val night by lazy {
        intent.getBooleanExtra("night",
            resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES)
    }
    private val surface get() = if (night) 0xff26282d.toInt() else Color.WHITE
    private val ink get() = if (night) Color.WHITE else 0xff151515.toInt()
    private val gray get() = if (night) 0xffb2b5bf.toInt() else 0xff737378.toInt()
    private val faint get() = if (night) 0xff696d75.toInt() else 0xffc8c8cb.toInt()
    private val fill get() = if (night) 0xff383b42.toInt() else 0xfff3f3f4.toInt()
    private val blue get() = if (night) 0xff79afff.toInt() else 0xff1867f5.toInt()
    private val date = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private lateinit var search: EditText
    private lateinit var body: LinearLayout
    private lateinit var scroll: ScrollView
    private lateinit var notice: LinearLayout
    private lateinit var status: TextView
    private lateinit var stop: TextView
    private lateinit var meter: ProgressBar
    private val listener = { render() }

    private fun dp(n: Int) = (n * resources.displayMetrics.density + 0.5f).toInt()
    private fun wide() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
    private fun grow() = LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
    private fun box(horizontal: Boolean = false) = LinearLayout(this).apply {
        orientation = if (horizontal) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun label(value: String, size: Int = 14, color: Int = ink, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER_VERTICAL
    }
    private fun round(color: Int, radius: Int = 10) = GradientDrawable().apply {
        cornerRadius = dp(radius).toFloat()
        setColor(color)
    }
    private fun View.tap(color: Int = Color.TRANSPARENT, action: () -> Unit) {
        background = RippleDrawable(ColorStateList.valueOf(0x30868b96), round(color), round(Color.WHITE))
        setOnClickListener { action() }
    }
    private fun button(title: String, primary: Boolean = false, action: () -> Unit) =
        label(title, 16, if (primary) Color.WHITE else blue, true).apply {
            gravity = Gravity.CENTER
            minHeight = dp(48)
            setPadding(dp(8), dp(5), dp(8), dp(5))
            tap(if (primary) 0xff1867f5.toInt() else Color.TRANSPARENT, action)
        }
    private fun icon(id: Int, tint: Int, size: Int = 24) = ImageView(this).apply {
        setImageResource(id)
        imageTintList = ColorStateList.valueOf(tint)
        scaleType = ImageView.ScaleType.FIT_CENTER
        val inset = dp((48 - size) / 2)
        setPadding(inset, inset, inset, inset)
    }
    private fun close(title: String, action: () -> Unit) = ImageView(this).apply {
        contentDescription = title
        val cross = requireNotNull(context.getDrawable(R.drawable.ic_kia_close)).mutate().apply { setTint(surface) }
        setImageDrawable(LayerDrawable(arrayOf(round(faint, 12), cross)))
        scaleType = ImageView.ScaleType.FIT_XY
        setPadding(dp(12), dp(12), dp(12), dp(12))
        tap(action = action)
    }
    private fun LinearLayout.append(child: View, inset: Int = 0, gap: Int = 0) {
        addView(child, wide().apply { setMargins(dp(inset), dp(gap), dp(inset), 0) })
    }
    private fun bytes(n: Long) = if (n < 1_000_000) "${(n + 999) / 1000} КБ"
        else String.format(Locale.forLanguageTag("ru"), "%.1f МБ", n / 1_000_000.0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = FrameLayout(this).apply { setOnClickListener { finish() } }
        val sheet = box().apply {
            isClickable = true
            isFocusableInTouchMode = true
            background = round(surface).apply {
                cornerRadii = FloatArray(8) { if (it < 4) dp(20).toFloat() else 0f }
            }
            elevation = dp(6).toFloat()
            addView(View(context).apply { background = round(faint, 2) },
                LayoutParams(dp(24), dp(4)).apply { gravity = Gravity.CENTER_HORIZONTAL; topMargin = dp(6) })
        }
        val header = box(true).apply {
            setPadding(dp(4), 0, dp(4), 0)
            addView(icon(R.drawable.ic_tpms_settings, gray, 22).apply {
                contentDescription = "Настройки карт"
                tap { settings() }
            }, dp(48), dp(48))
            addView(label("Карты перекрёстков", 20, ink, true).apply {
                gravity = Gravity.CENTER
                isAccessibilityHeading = true
            }, grow())
            addView(close("Закрыть") { finish() }, dp(48), dp(48))
        }
        sheet.append(header)
        sheet.append(searchBar(), 16, 6)
        notice = box(true)
        status = label("", 14, gray)
        stop = button("Отменить") { maps.cancel() }
        notice.addView(status, grow())
        notice.addView(stop)
        sheet.append(notice, 16, 8)
        meter = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = ColorStateList.valueOf(blue)
            indeterminateTintList = ColorStateList.valueOf(blue)
            max = 100
        }
        sheet.append(meter, 16)
        body = box().apply { setPadding(0, 0, 0, dp(16)) }
        scroll = ScrollView(this).apply { addView(body, wide()) }
        sheet.addView(scroll, LayoutParams(-1, 0, 1f))
        root.addView(sheet, FrameLayout.LayoutParams(dp(380), -1, Gravity.START))
        root.setPadding(dp(8), dp(6), dp(8), 0)
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false)
            root.setOnApplyWindowInsetsListener { view, insets ->
                val areas = WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()
                val safe = insets.getInsets(areas or WindowInsets.Type.ime())
                view.setPadding(safe.left + dp(8), safe.top + dp(6), safe.right + dp(8), safe.bottom)
                insets
            }
        }
        root.addOnLayoutChangeListener { v, _, _, _, _, _, _, _, _ ->
            val width = minOf(dp(380), (v.width - v.paddingLeft - v.paddingRight).coerceAtLeast(0))
            if (sheet.layoutParams.width != width) sheet.layoutParams = sheet.layoutParams.apply { this.width = width }
        }
        setContentView(root)
        sheet.requestFocus()
        if (savedInstanceState == null && !maps.busy) maps.request(emptyList())
    }

    override fun onStart() { super.onStart(); maps.observe(listener); render() }
    override fun onStop() { maps.removeObserver(listener); super.onStop() }

    private fun searchBar() = box(true).apply {
        background = round(fill, 9)
        addView(icon(R.drawable.ic_kia_search, gray, 20), dp(48), dp(48))
        val clear = close("Очистить поиск") { search.text.clear() }.apply { visibility = View.GONE }
        search = EditText(context).apply {
            hint = "Поиск города или региона"
            setHintTextColor(gray)
            setTextColor(ink)
            textSize = 15f
            background = null
            setPadding(0, 0, 0, 0)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(64))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    clear.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    scroll.scrollTo(0, 0)
                    render()
                }
            })
        }
        addView(search, grow().apply { height = dp(48) })
        addView(clear, dp(48), dp(48))
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(search.windowToken, 0)
        search.clearFocus()
    }

    private fun dialog() = AlertDialog.Builder(this, if (night) android.R.style.Theme_Material_Dialog_Alert
        else android.R.style.Theme_Material_Light_Dialog_Alert)

    private fun AlertDialog.Builder.present(destructive: Boolean = false) {
        val popup = create()
        popup.setOnShowListener {
            popup.window?.setBackgroundDrawable(round(surface, 20))
            popup.window?.setDimAmount(0.26f)
            for (which in listOf(AlertDialog.BUTTON_POSITIVE, AlertDialog.BUTTON_NEGATIVE)) {
                val button = popup.getButton(which) ?: continue
                button.isAllCaps = false
                button.setTextColor(if (destructive && which == AlertDialog.BUTTON_POSITIVE) {
                    if (night) 0xffff7777.toInt() else 0xffcd3038.toInt()
                } else blue)
            }
        }
        popup.show()
    }

    private fun settings() {
        hideKeyboard()
        val wifi = Switch(this).apply {
            setText(R.string.maps_wifi_updates)
            textSize = 16f
            setTextColor(ink)
            switchPadding = dp(12)
            minHeight = dp(56)
            val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
            trackTintList = ColorStateList(states, intArrayOf(blue, faint))
            thumbTintList = ColorStateList.valueOf(Color.WHITE)
            isChecked = maps.autoEnabled
            setOnClickListener {
                if (!runCatching { maps.setWifi(isChecked) }.getOrDefault(false)) {
                    isChecked = maps.autoEnabled
                    Toast.makeText(context, "Не удалось изменить автообновление", Toast.LENGTH_SHORT).show()
                }
            }
        }
        val content = box().apply {
            setPadding(dp(24), dp(12), dp(24), 0)
            append(wifi)
            append(label("Проверять раз в неделю только скачанные карты. Схемы Атырау уже встроены в Kia.", 14, gray), gap = 6)
            append(label("Схемы дополняют подсказки по полосам в режиме «Обычный». На сложных перекрёстках и при слабом сигнале GPS схема может отсутствовать.", 14, gray), gap = 12)
        }
        dialog().setTitle("Настройки карт").setView(ScrollView(this).apply { addView(content) })
            .setPositiveButton("Готово", null).present()
    }

    private fun pending() = maps.catalog.values.filter { item ->
        val old = maps.installed[item.region]
        old == null || (old.date <= item.date && old.sha != item.sha)
    }
    private fun confirmAll() {
        val plan = pending()
        if (plan.isEmpty()) return
        dialog().setTitle("Скачать все карты?")
            .setMessage("Пакетов к загрузке · ${plan.size}\nРазмер · ${bytes(plan.sumOf { it.bytes })}")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Скачать") { _, _ -> maps.request(plan.map { it.region }) }.present()
    }

    private fun confirmRemove(region: MapRegion) {
        hideKeyboard()
        dialog().setTitle("Удалить карту «${region.name}»?")
            .setMessage("Её можно будет скачать снова. Встроенные схемы Атырау останутся в Kia.")
            .setNegativeButton("Отмена", null)
            .setPositiveButton("Удалить") { _, _ -> maps.remove(region) }.present(destructive = true)
    }

    private fun heading(title: String) {
        body.append(label(title, 15, gray, true).apply { isAccessibilityHeading = true }, 16, 16)
    }

    private var transferring: MapRegion? = null
    private var lastQuery = ""
    private fun render() {
        val query = search.text.toString().trim()
        val busy = maps.busy
        val active = maps.activeRegion
        val message = maps.status
        notice.visibility = if (busy || (message.isNotEmpty() && message != "Каталог обновлён")) View.VISIBLE else View.GONE
        stop.visibility = if (busy) View.VISIBLE else View.GONE
        status.text = if (maps.percent < 0) message else "$message · ${maps.percent}%"
        meter.visibility = if (busy) View.VISIBLE else View.GONE
        meter.isIndeterminate = maps.percent < 0
        if (maps.percent >= 0) meter.progress = maps.percent
        // Keep rows and keyboard focus stable between progress callbacks.
        if (active != null && active == transferring && query == lastQuery) return
        transferring = active
        lastQuery = query
        body.removeAllViews()
        val local = maps.installed
        val found = MapRegion.all.filter { it.matches(query) }
        val here = nearby?.takeIf { it in found }
        val saved = found.filter { it != here && it in local }
        val available = found.filter { it != here && it !in local }
        if (here != null) {
            heading("Ваш регион")
            row(here, intent.getBooleanExtra("offer", false))
        }
        if (saved.isNotEmpty()) {
            heading("Скачанные")
            saved.forEach { row(it) }
        }
        if (available.isNotEmpty()) {
            heading("Доступные")
            available.forEach { row(it) }
        }
        if (found.isEmpty()) {
            body.append(label("Ничего не найдено\nВведите название региона или крупного города", 16, gray).apply {
                gravity = Gravity.CENTER
            }, 24, 42)
        }
        if (query.isNotEmpty()) return
        body.append(label(getString(R.string.maps_usage, local.size, MapRegion.all.size,
            bytes(local.values.sumOf { it?.bytes ?: 0 })), 15, gray, true), 16, 16)
        if (!busy) {
            val plan = pending()
            if (plan.isNotEmpty()) {
                body.append(button("Скачать все · " + bytes(plan.sumOf { it.bytes }), true) { confirmAll() }, 16, 12)
            }
            body.append(button(if (local.isEmpty()) "Проверить карты" else "Обновить скачанные") {
                maps.request(local.keys)
            }, 16)
        }
        body.append(label("Схемы Атырау уже встроены в Kia. Ориентируйтесь на знаки и разметку.", 14, gray), 16, 12)
        body.append(label("© OpenStreetMap contributors · ODbL 1.0  ↗", 14, blue).apply {
            minHeight = dp(48)
            tap {
                val url = "https://www.openstreetmap.org/copyright"
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                    .onFailure { Toast.makeText(context, url, Toast.LENGTH_LONG).show() }
            }
        }, 16)
    }

    private fun row(region: MapRegion, offer: Boolean = false) {
        val old = maps.installed[region]
        val saved = region in maps.installed
        val next = maps.catalog[region]
        val item = old ?: next
        val canGet = next != null && (old == null || old.date <= next.date && old.sha != next.sha)
        val action = if (saved) "Обновить" else "Скачать"
        val getMap = { hideKeyboard(); maps.request(listOf(region)); Unit }
        val line = box(true).apply { setPadding(0, dp(10), 0, dp(10)) }
        val icon = ImageView(this).apply {
            val path = Path().apply {
                if (canGet || !saved) {
                    moveTo(12f, 2f); lineTo(12f, 16f)
                    moveTo(6f, 10f); lineTo(12f, 16f); lineTo(18f, 10f)
                    moveTo(2f, 21f); lineTo(22f, 21f)
                } else {
                    moveTo(4f, 12f); lineTo(10f, 18f); lineTo(20f, 6f)
                }
            }
            setImageDrawable(ShapeDrawable(PathShape(path, 24f, 24f)).apply {
                intrinsicWidth = dp(24)
                intrinsicHeight = dp(24)
                paint.color = if (maps.busy || !canGet && !saved) gray else blue
                paint.style = Paint.Style.STROKE
                paint.strokeWidth = 2.2f
            })
            setPadding(dp(12), 0, dp(12), 0)
            scaleType = ImageView.ScaleType.FIT_XY
        }
        line.addView(icon, LayoutParams(dp(48), dp(24)).apply { gravity = Gravity.TOP })
        val cities = region.cities(search.text.toString().trim())
        val info = box().apply {
            append(label(region.name, 17, ink, true))
            append(label(cities, 14, gray), gap = 3)
            val details = when {
                saved && old == null -> "Проверьте обновления"
                item == null -> if (maps.busy) "Проверяем…" else "Нет данных"
                else -> bytes(item.bytes) + "  ·  " + date.format(item.date)
            }
            append(label(details, 14, gray), gap = 7)
            if (item != null && (offer || saved)) {
                val count = String.format(Locale.forLanguageTag("ru"), "Перекрёстков · %,d", item.count)
                append(label(count, 14, gray), gap = 3)
            }
            if (region.id == "kz") append(label("Атырау уже в Kia", 14, gray), gap = 3)
            if (region == maps.activeRegion) append(label("Загрузка…", 14, blue), gap = 3)
            else if (saved && !canGet) append(label("Скачано", 14, blue), gap = 3)
        }
        line.addView(info, grow().apply { marginEnd = dp(8) })
        if (!maps.busy && canGet && !saved) {
            line.contentDescription = "$action · ${region.name} · $cities · ${bytes(next!!.bytes)}"
            line.tap(action = getMap)
        }
        if (saved && !maps.busy) {
            line.addView(button("Удалить") { confirmRemove(region) }.apply {
                contentDescription = "Удалить · ${region.name}"
            })
        }
        body.append(line, 8, 3)
        if (!maps.busy && canGet && (saved || offer)) {
            body.append(button("$action · " + bytes(next!!.bytes), true, getMap), 16)
        }
        body.addView(View(this).apply { setBackgroundColor(fill) },
            LayoutParams(-1, dp(1)).apply { marginStart = dp(56); marginEnd = dp(16); topMargin = dp(4) })
    }
}
