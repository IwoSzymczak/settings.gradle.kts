package de.polysampler

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Konzentrische Ringe: jede Spur ist eine Ebene (ein Ring) mit eigener Schrittzahl.
 * Der Zeiger läuft einmal pro Zyklus herum. Ringe mit Länge > 1 Zyklus zeigen
 * ihren Fortschritt zusätzlich als Bogen.
 */
class CircleView(private val act: MainActivity) : View(act) {
    private val d = resources.displayMetrics.density
    private val pFill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val pText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD
    }
    private val pSub = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF9A9AAA.toInt(); textAlign = Paint.Align.CENTER }
    private val arcRect = RectF()
    private val pLabel = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Typeface.DEFAULT_BOLD }

    private val gestures = GestureDetector(act, object : GestureDetector.SimpleOnGestureListener() {
        override fun onDown(e: MotionEvent): Boolean = true
        override fun onSingleTapUp(e: MotionEvent): Boolean {
            hit(e.x, e.y)?.let { act.onStepTap(it.first, it.second, false) }
            return true
        }
        override fun onLongPress(e: MotionEvent) {
            hit(e.x, e.y)?.let {
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
                act.onStepTap(it.first, it.second, true)
            }
        }
    })

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val s = MeasureSpec.getSize(widthMeasureSpec)
        setMeasuredDimension(s, s)
    }

    private fun outerR() = width / 2f - 20 * d
    private fun innerR() = outerR() * 0.3f

    private fun ringR(i: Int, n: Int): Float {
        val r = outerR()
        if (n <= 1) return r * 0.8f
        return r - i * (r - innerR()) / (n - 1)
    }

    private fun spacing(n: Int): Float = if (n <= 1) outerR() * 0.4f else (outerR() - innerR()) / (n - 1)

    private fun dotR(r: Float, steps: Int, n: Int): Float =
        minOf(spacing(n) * 0.34f, (2f * PI.toFloat() * r / steps) * 0.36f, 13 * d)

    private fun angle(j: Int, steps: Int): Double = -PI / 2 + 2 * PI * j / steps

    private fun hit(x: Float, y: Float): Pair<Int, Int>? {
        val cx = width / 2f; val cy = height / 2f
        val tracks = act.song.tracks; val n = tracks.size
        var best: Pair<Int, Int>? = null
        var bestD = Float.MAX_VALUE
        for ((i, t) in tracks.withIndex()) {
            val r = ringR(i, n)
            val dr = dotR(r, t.steps, n)
            val tol = max(dr * 1.6f, 16 * d)
            for (j in 0 until t.steps) {
                val a = angle(j, t.steps)
                val dist = hypot(cx + r * cos(a).toFloat() - x, cy + r * sin(a).toFloat() - y)
                if (dist < tol && dist < bestD) { bestD = dist; best = i to j }
            }
        }
        return best
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            if (hit(event.x, event.y) == null) return false
            parent?.requestDisallowInterceptTouchEvent(true)
        }
        gestures.onTouchEvent(event)
        return true
    }

    private fun alpha(c: Int, a: Float): Int = (c and 0x00FFFFFF) or (a.roundToInt().coerceIn(0, 255) shl 24)

    override fun onDraw(canvas: Canvas) {
        val cx = width / 2f; val cy = height / 2f
        val engine = act.engine
        val playing = engine.playing
        val pos = if (playing) engine.position(act.song.cycleSeconds()) else 0.0
        val ph = pos - floor(pos)
        val now = System.nanoTime()
        val tracks = act.song.tracks
        val n = tracks.size
        val outer = outerR()

        // Schlag-Markierungen außen
        pStroke.color = 0x66FFFFFF; pStroke.strokeWidth = 2 * d
        for (b in 0 until act.song.beats) {
            val a = angle(b, act.song.beats)
            val c = cos(a).toFloat(); val s = sin(a).toFloat()
            canvas.drawLine(cx + (outer + 8 * d) * c, cy + (outer + 8 * d) * s,
                cx + (outer + 16 * d) * c, cy + (outer + 16 * d) * s, pStroke)
        }

        // Zeiger
        if (playing) {
            val a = -PI / 2 + 2 * PI * ph
            pStroke.color = 0x99FFFFFF.toInt(); pStroke.strokeWidth = 2 * d
            canvas.drawLine(cx, cy, cx + (outer + 16 * d) * cos(a).toFloat(), cy + (outer + 16 * d) * sin(a).toFloat(), pStroke)
        }

        for ((i, t) in tracks.withIndex()) {
            val col = TRACK_COLORS[t.colorIdx % TRACK_COLORS.size]
            val am = if (act.song.audible(t)) 1f else 0.3f
            val r = ringR(i, n)
            val sel = i == act.selected
            pStroke.color = alpha(col, (if (sel) 150f else 55f) * am)
            pStroke.strokeWidth = (if (sel) 2.5f else 1.5f) * d
            canvas.drawCircle(cx, cy, r, pStroke)

            val span = max(1, t.span)
            val tp = if (playing) ((pos % span) / span) else 0.0
            // Fortschritt langer Ringe (mehrere Zyklen) als Bogen
            if (span > 1) {
                pStroke.color = alpha(col, 200f * am)
                pStroke.strokeWidth = 3.5f * d
                arcRect.set(cx - r, cy - r, cx + r, cy + r)
                canvas.drawArc(arcRect, -90f, (tp * 360).toFloat(), false, pStroke)
                pSub.textSize = 10 * d
                pSub.color = alpha(col, 230f * am)
                canvas.drawText("×$span", cx + r * 0.22f + 10 * d, cy - r + 12 * d, pSub)
                pSub.color = 0xFF9A9AAA.toInt()
            }

            val dr = dotR(r, t.steps, n)
            val cur = if (playing) (tp * t.steps).toInt().coerceIn(0, t.steps - 1) else -1
            val flash = playing && i < MAX_TRACKS && now - engine.r.lastHit[i] < 140_000_000L
            for (j in 0 until t.steps) {
                val a = angle(j, t.steps)
                val x = cx + r * cos(a).toFloat()
                val y = cy + r * sin(a).toFloat()
                val v = t.pattern[j]
                if (t.isPiano) {
                    val code = t.chords.getOrElse(j) { Chords.REST }
                    when {
                        code >= 0 -> {
                            var rr = dr * 0.9f
                            if (j == cur && flash) rr *= 1.3f
                            pFill.color = alpha(col, 255f * am)
                            canvas.drawCircle(x, y, rr, pFill)
                        }
                        code == Chords.HOLD -> {
                            pFill.color = alpha(col, 150f * am)
                            canvas.drawCircle(x, y, dr * 0.35f, pFill)
                        }
                        else -> {
                            pStroke.color = alpha(col, 120f * am); pStroke.strokeWidth = 1.5f * d
                            canvas.drawCircle(x, y, dr * 0.5f, pStroke)
                        }
                    }
                    if (sel && code >= 0) {
                        val lr = r + dr + 10 * d
                        pLabel.textSize = 11 * d
                        pLabel.color = alpha(col, 255f * am)
                        canvas.drawText(Chords.name(code), cx + lr * cos(a).toFloat(), cy + lr * sin(a).toFloat() + 4 * d, pLabel)
                    }
                } else if (v == STEP_OFF) {
                    pStroke.color = alpha(col, 120f * am); pStroke.strokeWidth = 1.5f * d
                    canvas.drawCircle(x, y, dr * 0.5f, pStroke)
                } else {
                    var rr = dr * when (v) { STEP_ACCENT -> 1f; STEP_GHOST -> 0.55f; else -> 0.8f }
                    if (j == cur && flash) rr *= 1.35f
                    pFill.color = alpha(col, (if (v == STEP_GHOST) 160f else 255f) * am)
                    canvas.drawCircle(x, y, rr, pFill)
                    if (v == STEP_ACCENT) {
                        pStroke.color = alpha(Color.WHITE, 220f * am); pStroke.strokeWidth = 2 * d
                        canvas.drawCircle(x, y, rr + 3 * d, pStroke)
                    }
                }
                if (j == cur) {
                    pStroke.color = 0xCCFFFFFF.toInt(); pStroke.strokeWidth = 1.5f * d
                    canvas.drawCircle(x, y, dr + 4 * d, pStroke)
                }
            }
        }

        // Mitte: Tempo + Position im Gesamt-Loop
        val inner = if (n <= 1) outer * 0.5f else innerR()
        pText.textSize = minOf(26 * d, inner * 0.45f)
        canvas.drawText("${act.song.bpm.roundToInt()}", cx, cy + pText.textSize * 0.2f, pText)
        pSub.textSize = minOf(11 * d, inner * 0.2f)
        val loop = act.song.loopCycles()
        val sub = if (loop > 1) {
            val c = if (playing) (floor(pos).toLong() % loop) + 1 else 1
            "BPM · Zyklus $c/$loop"
        } else "BPM · ${act.song.beats} Schl."
        canvas.drawText(sub, cx, cy + pText.textSize * 0.2f + pSub.textSize * 1.5f, pSub)

        if (playing) postInvalidateOnAnimation()
    }
}
