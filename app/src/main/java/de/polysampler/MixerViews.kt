package de.polysampler

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Drehregler: vertikal ziehen ändert den Wert, Doppeltipp setzt zurück. */
class KnobView(
    ctx: Context,
    private val label: String,
    private val min: Float,
    private val max: Float,
    initial: Float,
    private val def: Float,
    private val color: Int,
    private val steps: Int = 0,
    private val fmt: (Float) -> String,
    private val onChange: (Float) -> Unit
) : View(ctx) {
    private val d = resources.displayMetrics.density
    var value = initial
        private set
    private var raw = initial
    private var lastY = 0f
    private var lastDown = 0L
    private val rect = RectF()
    private val pArc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textAlign = Paint.Align.CENTER }
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9AAA.toInt(); textAlign = Paint.Align.CENTER }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((52 * d).toInt(), (72 * d).toInt())
    }

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f
        val r = 19 * d
        val cy = 4 * d + r
        rect.set(cx - r, cy - r, cx + r, cy + r)
        pArc.strokeWidth = 4 * d
        pArc.color = 0x33FFFFFF
        canvas.drawArc(rect, 135f, 270f, false, pArc)
        val frac = ((value - min) / (max - min)).coerceIn(0f, 1f)
        pArc.color = color
        if (min < 0f) canvas.drawArc(rect, 270f, (frac - 0.5f) * 270f, false, pArc)
        else canvas.drawArc(rect, 135f, frac * 270f, false, pArc)
        val a = Math.toRadians((135f + frac * 270f).toDouble())
        pArc.color = Color.WHITE
        pArc.strokeWidth = 2.5f * d
        canvas.drawLine(cx + (r * 0.35f) * cos(a).toFloat(), cy + (r * 0.35f) * sin(a).toFloat(),
            cx + (r * 0.8f) * cos(a).toFloat(), cy + (r * 0.8f) * sin(a).toFloat(), pArc)
        pText.textSize = 10.5f * d
        canvas.drawText(fmt(value), cx, cy + r + 13 * d, pText)
        pLabel.textSize = 10.5f * d
        canvas.drawText(label, cx, cy + r + 26 * d, pLabel)
    }

    private fun snap(v: Float): Float {
        if (steps <= 1) return v
        val f = ((v - min) / (max - min) * (steps - 1)).roundToInt()
        return min + f.toFloat() / (steps - 1) * (max - min)
    }

    private fun set(v: Float) {
        val nv = snap(v.coerceIn(min, max))
        if (nv != value) { value = nv; onChange(nv); invalidate() }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastY = event.y
                val now = SystemClock.uptimeMillis()
                if (now - lastDown < 300) { raw = def; set(def) }
                lastDown = now
                raw = value
            }
            MotionEvent.ACTION_MOVE -> {
                val dy = lastY - event.y
                lastY = event.y
                raw = (raw + dy / (170 * d) * (max - min)).coerceIn(min, max)
                set(raw)
            }
            else -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }
}

/** Lautstärke-Fader mit Pegelanzeige. Wert = Verstärkung 0..maxV (quadratische Kurve). */
class FaderView(
    ctx: Context,
    initial: Float,
    private val color: Int,
    private val def: Float = 0.8f,
    private val maxV: Float = 1.25f,
    private val onChange: (Float) -> Unit
) : View(ctx) {
    private val d = resources.displayMetrics.density
    var value = initial
        private set
    private var level = 0f
    private var lastY = 0f
    private var lastDown = 0L
    private val rect = RectF()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize((60 * d).toInt(), widthMeasureSpec), resolveSize((180 * d).toInt(), heightMeasureSpec))
    }

    fun pushLevel(peak: Float) {
        val nl = max(peak, level * 0.86f)
        if (kotlin.math.abs(nl - level) > 0.001f) { level = nl; invalidate() }
    }

    private fun frac() = sqrt(value / maxV)
    private val pad get() = 12 * d

    override fun onDraw(canvas: Canvas) {
        val h = height - 2 * pad
        val cx = width / 2f + 8 * d
        // Meter links
        val mx = 6 * d
        val db = if (level > 1e-5f) 20f * log10(level) else -60f
        val lf = ((db + 48f) / 51f).coerceIn(0f, 1f)
        p.style = Paint.Style.FILL
        p.color = 0x22FFFFFF
        rect.set(mx, pad, mx + 7 * d, pad + h); canvas.drawRoundRect(rect, 3 * d, 3 * d, p)
        p.color = when { lf > 0.94f -> 0xFFFF5C5C.toInt(); lf > 0.78f -> 0xFFF5E663.toInt(); else -> 0xFF6BE38C.toInt() }
        rect.set(mx, pad + h * (1 - lf), mx + 7 * d, pad + h); canvas.drawRoundRect(rect, 3 * d, 3 * d, p)
        // Schiene
        p.color = 0x44FFFFFF
        rect.set(cx - 2 * d, pad, cx + 2 * d, pad + h); canvas.drawRoundRect(rect, 2 * d, 2 * d, p)
        // 0-dB-Markierung
        val uy = pad + h * (1 - sqrt(1f / maxV))
        p.color = 0x88FFFFFF.toInt()
        canvas.drawRect(cx - 12 * d, uy - 0.75f * d, cx - 6 * d, uy + 0.75f * d, p)
        // Griff
        val y = pad + h * (1 - frac())
        p.color = color
        rect.set(cx - 15 * d, y - 8 * d, cx + 15 * d, y + 8 * d); canvas.drawRoundRect(rect, 4 * d, 4 * d, p)
        p.color = 0xAA000000.toInt()
        canvas.drawRect(cx - 10 * d, y - 0.75f * d, cx + 10 * d, y + 0.75f * d, p)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                lastY = event.y
                val now = SystemClock.uptimeMillis()
                if (now - lastDown < 300) { value = def; onChange(value); invalidate() }
                lastDown = now
            }
            MotionEvent.ACTION_MOVE -> {
                val h = height - 2 * pad
                val f = (frac() - (event.y - lastY) / h).coerceIn(0f, 1f)
                lastY = event.y
                value = maxV * f * f
                onChange(value)
                invalidate()
            }
            else -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return true
    }

    companion object {
        fun dbText(v: Float): String =
            if (v < 0.0005f) "−∞ dB" else "%+.1f dB".format(20f * log10(v))
    }
}

object Fmt {
    fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    fun pan(v: Float): String = when {
        kotlin.math.abs(v) < 0.02f -> "Mitte"
        v < 0 -> "L ${(-v * 100).roundToInt()}"
        else -> "R ${(v * 100).roundToInt()}"
    }
    fun filter(v: Float): String = when {
        kotlin.math.abs(v) < 0.02f -> "aus"
        v < 0 -> "TP " + hz(20000f * Math.pow(80.0 / 20000.0, -v.toDouble()).toFloat())
        else -> "HP " + hz(20f * Math.pow(8000.0 / 20.0, v.toDouble()).toFloat())
    }
    private fun hz(f: Float) = if (f >= 1000) "%.1fk".format(f / 1000) else "${f.roundToInt()}"
}
