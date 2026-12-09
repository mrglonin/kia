package kia.app.ui

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import kia.app.R
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import kotlin.math.min
import kotlin.math.roundToInt

/** Shared presentation for the navigator manager. Android package installation uses its own UI. */
internal class KiaDialog(private val activity: Activity, title: String, private val purpose: PopupPurpose = PopupPurpose.NAVIGATION) : Dialog(activity) {
    private val surface = activity.getColor(R.color.kia_popup_surface)
    private val line = activity.getColor(R.color.kia_popup_line)
    private val soft = activity.getColor(R.color.kia_popup_soft)
    val ink = activity.getColor(R.color.kia_popup_ink)
    val muted = activity.getColor(R.color.kia_popup_muted)
    val accent = activity.getColor(R.color.kia_popup_accent)
    private val accentInk = activity.getColor(R.color.kia_popup_accent_ink)
    private val tint = activity.getColor(R.color.kia_popup_tint)
    private val ripple = activity.getColor(R.color.kia_popup_ripple)
    private val large = activity.resources.configuration.fontScale > 1.25f
    fun dp(v: Int) = (v * activity.resources.displayMetrics.density).roundToInt()
    private fun rounded(fill: Int, radius: Int, border: Int? = null) = GradientDrawable().apply {
        setColor(fill); cornerRadius = dp(radius).toFloat()
        if (border != null) setStroke(dp(1), border)
    }
    private fun ripple(fill: Int, radius: Int, border: Int? = null) =
        RippleDrawable(ColorStateList.valueOf(ripple), rounded(fill, radius, border), null)

    val body = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
    private val footer = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL; visibility = View.GONE }
    private val pad = if (activity.resources.configuration.screenWidthDp < 415) 16 else 24
    private val header = LinearLayout(activity).apply { gravity = Gravity.CENTER_VERTICAL }
    private val scroll = ScrollView(activity).apply {
        isFillViewport = false; clipToPadding = false; isVerticalScrollBarEnabled = true
    }
    private val shell = object : LinearLayout(activity) {
        override fun onMeasure(w: Int, h: Int) {
            val hostHeight = activity.window.decorView.height.takeIf { it > 0 } ?: resources.displayMetrics.heightPixels
            val cap = min(MeasureSpec.getSize(h).takeIf { it > 0 } ?: hostHeight, (hostHeight - dp(28)).coerceAtLeast(dp(140)))
            super.onMeasure(w, MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST))
        }
    }.apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(surface, 22, line)
        clipToOutline = true
        if (android.os.Build.VERSION.SDK_INT >= 29) isForceDarkAllowed = false
    }

    init {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setTitle(title)
        header.setPadding(dp(pad), dp(14), dp(8), dp(8))
        val mark = Symbol(0).apply { background = rounded(tint, 12) }
        header.addView(mark, LinearLayout.LayoutParams(dp(38), dp(38)))
        val heading = label(title, if (large) 20f else 23f, true, ink).apply { accessibilityHeading() }
        header.addView(heading, LinearLayout.LayoutParams(0, -2, 1f).apply { leftMargin = dp(12) })
        val close = FrameLayout(activity).apply {
            contentDescription = "Закрыть"
            isFocusable = true; background = ripple(Color.TRANSPARENT, 24)
            setOnClickListener { cancel() }
            addView(Symbol(1), FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER))
        }
        header.addView(close, LinearLayout.LayoutParams(dp(48), dp(48)))
        shell.addView(header)
        body.setPadding(dp(pad), dp(8), dp(pad), dp(14))
        scroll.addView(body)
        // A weighted WRAP_CONTENT body shrinks first on small head units, keeping actions reachable.
        shell.addView(scroll, LinearLayout.LayoutParams(-1, -2, 1f))
        footer.setPadding(dp(pad), dp(2), dp(pad), dp(18))
        shell.addView(footer)
        setContentView(shell)
        window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            attributes = attributes.apply { dimAmount = .54f }
        }
    }

    override fun onStart() {
        super.onStart()
        KiaPopupPresenter.track(activity, this, purpose)
        val w = activity.window.decorView.width.takeIf { it > 0 } ?: activity.resources.displayMetrics.widthPixels
        window?.setLayout(min(dp(552), w - dp(28)).coerceAtLeast(dp(120)), ViewGroup.LayoutParams.WRAP_CONTENT)
    }

    private fun TextView.accessibilityHeading() { isAccessibilityHeading = true }

    fun label(value: String, size: Float = 15f, bold: Boolean = false, fg: Int = muted) = TextView(activity).apply {
        text = value; textSize = size; setTextColor(fg)
        setLineSpacing(dp(2).toFloat(), 1f)
        if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
    }

    fun note(text: String, margin: Int = 8) = label(text).also {
        body.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(margin) })
    }

    fun card(title: String): TextView {
        val card = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; background = rounded(soft, 14)
            setPadding(dp(15), dp(10), dp(15), dp(11))
        }
        card.addView(label(title, 13f, true, muted))
        val value = label("", 16f, true, ink)
        card.addView(value, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(2) })
        body.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        return value
    }

    fun action(text: String, primary: Boolean = true, click: () -> Unit): Button {
        footer.visibility = View.VISIBLE
        return Button(activity).apply {
            this.text = text; textSize = 16f; isAllCaps = false; letterSpacing = 0f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            setTextColor(if (primary) accentInk else ink)
            stateListAnimator = null; backgroundTintList = null
            background = if (primary) ripple(accent, 12) else ripple(soft, 12, line)
            minHeight = dp(49); minimumHeight = dp(49); setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { click() }
            footer.addView(this, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
    }

    fun version(name: String, info: String, action: String, enabled: Boolean, click: () -> Unit) {
        val item = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL; isEnabled = enabled; isFocusable = enabled
            setPadding(dp(15), dp(12), dp(15), dp(12))
            background = if (enabled) ripple(soft, 14, line) else rounded(soft, 14, line)
            if (enabled) setOnClickListener { click() }
        }
        item.addView(label(name, 17f, true, ink))
        item.addView(label(info, 14f), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        item.addView(label(action, 15f, true, if (enabled) accent else muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        body.addView(item, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
    }

    fun progressBar() = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).also {
        it.max = 100; it.isIndeterminate = true
        it.progressTintList = ColorStateList.valueOf(accent); it.indeterminateTintList = ColorStateList.valueOf(accent)
        it.progressBackgroundTintList = ColorStateList.valueOf(soft)
        body.addView(it, LinearLayout.LayoutParams(-1, dp(10)).apply { topMargin = dp(15); bottomMargin = dp(4) })
    }

    private inner class Symbol(private val close: Int) : View(activity) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val path = Path()
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            canvas.save()
            canvas.scale(width / 24f, height / 24f)
            if (close == 1) {
                paint.color = muted; paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.65f; paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(7f, 7f, 17f, 17f, paint); canvas.drawLine(17f, 7f, 7f, 17f, paint)
            } else if (purpose == PopupPurpose.PRIVATE) {
                paint.color = accent; paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f
                paint.strokeCap = Paint.Cap.ROUND; paint.strokeJoin = Paint.Join.ROUND
                path.reset(); path.moveTo(7f, 6.5f); path.lineTo(17f, 6.5f)
                path.quadTo(18f, 6.5f, 18f, 7.5f); path.lineTo(18f, 14f)
                path.quadTo(18f, 15f, 17f, 15f); path.lineTo(11f, 15f)
                path.lineTo(7f, 18f); path.lineTo(7f, 15f); path.quadTo(6f, 15f, 6f, 14f)
                path.lineTo(6f, 7.5f); path.quadTo(6f, 6.5f, 7f, 6.5f); path.close()
                canvas.drawPath(path, paint)
                canvas.drawLine(9f, 10.5f, 15f, 10.5f, paint)
            } else if (purpose == PopupPurpose.UPDATES) {
                paint.color = accent; paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.6f; paint.strokeCap = Paint.Cap.ROUND
                canvas.drawLine(12f, 5f, 12f, 14f, paint)
                canvas.drawLine(8.7f, 10.8f, 12f, 14f, paint); canvas.drawLine(15.3f, 10.8f, 12f, 14f, paint)
                canvas.drawLine(6.5f, 17.7f, 17.5f, 17.7f, paint)
            } else {
                paint.color = accent; paint.style = Paint.Style.FILL
                path.reset(); path.moveTo(17.2f, 5.6f); path.lineTo(13.1f, 18.4f)
                path.lineTo(10.5f, 13.5f); path.lineTo(5.6f, 11.1f); path.close()
                canvas.drawPath(path, paint)
            }
            canvas.restore()
        }
    }
}
