package kia.app.ui

import android.graphics.Typeface
import android.widget.TextView

/** Shared scale for activity text. Instrument readings retain their own size. */
internal enum class KiaTextRole(val compactSp: Int, val normalSp: Int, val weight: Int, val heading: Boolean = false) {
    SECTION(24, 28, 700, true),
    SUBSECTION(20, 23, 650, true),
    CARD(16, 18, 550),
    BODY(14, 16, 400),
    CAPTION(13, 14, 400),
    BADGE(12, 13, 600);

    fun sp(compact: Boolean): Int = if (compact) compactSp else normalSp
}

internal object KiaTypography {
    // Cache the weights shared by headings and controls.
    val medium: Typeface = Typeface.create(Typeface.DEFAULT, 550, false)
    private val subhead = Typeface.create(Typeface.DEFAULT, 650, false)
    private val semibold = Typeface.create(Typeface.DEFAULT, 600, false)

    fun apply(view: TextView, role: KiaTextRole, compact: Boolean) {
        view.textSize = role.sp(compact).toFloat()
        view.typeface = when (role.weight) {
            700 -> Typeface.DEFAULT_BOLD
            650 -> subhead
            600 -> semibold
            550 -> medium
            else -> Typeface.DEFAULT
        }
        view.isAccessibilityHeading = role.heading
        view.setLineSpacing(0f, if (role == KiaTextRole.BODY || role == KiaTextRole.CAPTION) 1.10f else 1.0f)
    }
}
