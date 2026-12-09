package kia.app.sunroof

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.view.View
import kotlin.math.min

/** Plan of the aperture, two stationary guides and retracting glass. No position is drawn without vehicle data. */
internal class SunroofDiagramView(context: Context, private val surface: Int, private val accent: Int) : View(context) {
    private val d = resources.displayMetrics.density
    private val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val box = RectF()
    private var open: Boolean? = null

    init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    fun setPosition(new: Boolean?) {
        if (new != open) { open = new; invalidate() }
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val w = width.toFloat(); val h = height.toFloat()
        brush.style = Paint.Style.FILL; brush.color = surface
        c.drawRoundRect(0f, 0f, w, h, 8*d, 8*d, brush)
        val length = min(w*.75f,460*d)
        val left = (w-length)*.5f; val right = left + length
        val top = h*.22f; val bottom = h*.78f
        val inset = min(6*d, length*.03f)
        val center = (left+right)*.5f
        fun stroke(color: Int, size: Float) { brush.style = Paint.Style.STROKE; brush.color = color; brush.strokeWidth = size*d }
        val soft = Color.argb(52,255,255,255); val edge = Color.argb(120,255,255,255)
        // Fixed guides extend over the aperture and the space behind it.
        stroke(edge,2f)
        c.drawLine(left-inset,top-inset,right+inset,top-inset,brush)
        c.drawLine(left-inset,bottom+inset,right+inset,bottom+inset,brush)
        for (x in listOf(left-inset,right+inset)) {
            c.drawLine(x,top-inset-3*d,x,top-inset+3*d,brush)
            c.drawLine(x,bottom+inset-3*d,x,bottom+inset+3*d,brush)
        }
        stroke(edge,2f); c.drawRoundRect(left,top,center-inset*.5f,bottom,5*d,5*d,brush)
        stroke(soft,2f); c.drawRoundRect(center+inset*.5f,top,right,bottom,5*d,5*d,brush)
        val position = open
        if (position == null) {
            // Uniform reference marks leave both guides neutral rather than implying an open aperture.
            stroke(soft,2f)
            for (n in 1..7) {
                val x = left+n*length/8
                c.drawLine(x,(top+bottom)*.5f-3*d,x,(top+bottom)*.5f+3*d,brush)
            }
            return
        }
        box.set(if(position) center+inset else left+inset, top+inset,
            if(position) right-inset else center-inset, bottom-inset)
        brush.style=Paint.Style.FILL; brush.color=Color.argb(42,Color.red(accent),Color.green(accent),Color.blue(accent))
        c.drawRoundRect(box,4*d,4*d,brush)
        stroke(accent,4f);c.drawRoundRect(box,4*d,4*d,brush)
        stroke(edge,2f)
        val mid=(box.top+box.bottom)*.5f
        for(k in 0..1) {
            val x=box.centerX() + k*8*d
            c.drawLine(x-5*d,mid+5*d,x+4*d,mid-4*d,brush)
        }
    }
}
