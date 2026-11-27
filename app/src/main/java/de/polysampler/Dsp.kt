package de.polysampler

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.tan

/** Koeffizienten für den DJ-Filter: v < 0 Tiefpass, v > 0 Hochpass, um 0 aus. */
class SvfCoef {
    var mode = 0      // 0 aus, 1 Tiefpass, 2 Hochpass
    var a1 = 0f; var a2 = 0f; var a3 = 0f
    val k = 0.9f      // leichte Resonanz
    private var lastV = Float.NaN

    fun set(v: Float, sr: Int) {
        if (v == lastV) return
        lastV = v
        val fc: Float
        when {
            abs(v) < 0.02f -> { mode = 0; return }
            v < 0f -> { mode = 1; fc = 20000f * (80f / 20000f).pow(-v) }
            else -> { mode = 2; fc = 20f * (8000f / 20f).pow(v) }
        }
        val g = tan(PI * min(fc, sr * 0.45f) / sr).toFloat()
        a1 = 1f / (1f + g * (g + k)); a2 = g * a1; a3 = g * a2
    }
}

/** Zustandsvariablen-Filter (TPT-Struktur, stabil bei Modulation). */
class Svf {
    private var ic1 = 0f
    private var ic2 = 0f

    fun run(x: Float, c: SvfCoef): Float {
        if (c.mode == 0) return x
        val v3 = x - ic2
        val v1 = c.a1 * ic1 + c.a2 * v3
        val v2 = ic2 + c.a2 * ic1 + c.a3 * v3
        ic1 = 2f * v1 - ic1
        ic2 = 2f * v2 - ic2
        return if (c.mode == 1) v2 else x - c.k * v1 - v2
    }

    fun reset() { ic1 = 0f; ic2 = 0f }
}

private class Comb(n: Int) {
    private val buf = FloatArray(n)
    private var i = 0
    private var store = 0f
    fun process(x: Float, fb: Float, damp: Float): Float {
        val y = buf[i]
        store = y * (1f - damp) + store * damp
        buf[i] = x + store * fb
        if (++i >= buf.size) i = 0
        return y
    }
    fun clear() { buf.fill(0f); store = 0f }
}

private class Allpass(n: Int) {
    private val buf = FloatArray(n)
    private var i = 0
    fun process(x: Float): Float {
        val b = buf[i]
        val y = -x + b
        buf[i] = x + b * 0.5f
        if (++i >= buf.size) i = 0
        return y
    }
    fun clear() = buf.fill(0f)
}

/** Kompakter Freeverb-Hall (Stereo). */
class Reverb {
    private val tun = intArrayOf(1116, 1188, 1277, 1356, 1422, 1491)
    private val combL = Array(tun.size) { Comb(tun[it]) }
    private val combR = Array(tun.size) { Comb(tun[it] + 23) }
    private val apL = arrayOf(Allpass(556), Allpass(441), Allpass(341))
    private val apR = arrayOf(Allpass(579), Allpass(464), Allpass(364))
    private var fb = 0.84f
    private var damp = 0.3f
    var outL = 0f; private set
    var outR = 0f; private set

    fun setSize(s: Float) {
        fb = 0.70f + s.coerceIn(0f, 1f) * 0.27f
        damp = 0.45f - s.coerceIn(0f, 1f) * 0.25f
    }

    fun process(x: Float) {
        val inp = x * 0.06f
        var l = 0f; var r = 0f
        for (c in combL) l += c.process(inp, fb, damp)
        for (c in combR) r += c.process(inp, fb, damp)
        for (a in apL) l = a.process(l)
        for (a in apR) r = a.process(r)
        outL = l; outR = r
    }

    fun clear() { combL.forEach { it.clear() }; combR.forEach { it.clear() }; apL.forEach { it.clear() }; apR.forEach { it.clear() } }
}

/** Ping-Pong-Delay mit gedämpftem Feedback. */
class PingPong(maxSamples: Int) {
    private val bl = FloatArray(maxSamples)
    private val br = FloatArray(maxSamples)
    private var w = 0
    private var lpA = 0f
    private var lpB = 0f
    val size get() = bl.size
    var outL = 0f; private set
    var outR = 0f; private set

    fun process(inp: Float, delay: Int, fb: Float) {
        var ri = w - delay
        if (ri < 0) ri += bl.size
        val dl = bl[ri]; val dr = br[ri]
        lpA += 0.45f * (dr - lpA)
        lpB += 0.45f * (dl - lpB)
        bl[w] = inp + lpA * fb
        br[w] = lpB * fb
        if (++w >= bl.size) w = 0
        outL = dl; outR = dr
    }

    fun clear() { bl.fill(0f); br.fill(0f); lpA = 0f; lpB = 0f }
}

/**
 * Band-Alterung für Resamples: Leiern (Wow/Flutter), Sättigung, Höhenverlust, Rauschen.
 * Die Modulation hat ganzzahlig viele Perioden pro Loop, damit die Schleife nahtlos bleibt.
 */
object Tape {
    fun age(d: FloatArray, amount: Float, seed: Long = System.nanoTime()): FloatArray {
        val n = d.size
        if (amount <= 0f || n < 2) return d
        val rnd = java.util.Random(seed)
        val lenSec = n / SR.toDouble()
        fun fit(hz: Double): Double = maxOf(1.0, kotlin.math.round(hz * lenSec)) / lenSec
        val wowHz = fit(0.35 + rnd.nextDouble() * 0.3)
        val flutHz = fit(5.5 + rnd.nextDouble() * 3.0)
        val wowDepth = amount * SR * 0.0035
        val flutDepth = amount * SR * 0.00035
        val ph = rnd.nextDouble() * 2 * PI
        val drive = 1f + amount * 2.2f
        val norm = 1f / kotlin.math.tanh(drive)
        val lpA = 1f - amount * 0.72f          // einpoliger Tiefpass
        val hiss = amount * 0.006f
        val out = FloatArray(n)
        var lp = 0f
        for (i in 0 until n) {
            val t = i / SR.toDouble()
            val mod = wowDepth * kotlin.math.sin(2 * PI * wowHz * t + ph) +
                      flutDepth * kotlin.math.sin(2 * PI * flutHz * t)
            var p = (i + mod) % n
            if (p < 0) p += n
            val k = p.toInt()
            val k2 = if (k + 1 >= n) 0 else k + 1
            val fr = (p - k).toFloat()
            var x = d[k] + (d[k2] - d[k]) * fr
            x = kotlin.math.tanh(x * drive) * norm * 0.9f
            lp += lpA * (x - lp)
            out[i] = lp + (rnd.nextFloat() * 2f - 1f) * hiss
        }
        return out
    }
}

/** Modulierte Verzögerung mit linearer Interpolation (Basis für Chorus/Flanger). */
private class ModLine(size: Int) {
    private val buf = FloatArray(size)
    private var w = 0
    fun write(x: Float) { buf[w] = x; if (++w >= buf.size) w = 0 }
    /** Liest [delay] Samples zurück (gebrochen). */
    fun read(delay: Float): Float {
        var p = w - 1 - delay
        while (p < 0) p += buf.size
        val i = p.toInt()
        val j = if (i + 1 >= buf.size) 0 else i + 1
        val fr = p - i
        return buf[i] + (buf[j] - buf[i]) * fr
    }
    fun clear() = buf.fill(0f)
}

/** Chorus: zwei langsam modulierte Stimmen um ~18 ms. */
class Chorus {
    private val line = ModLine(4096)
    private var ph1 = 0.0
    private var ph2 = 0.37
    fun process(x: Float, amount: Float): Float {
        line.write(x)
        ph1 += 0.62 / SR; if (ph1 >= 1) ph1 -= 1
        ph2 += 0.97 / SR; if (ph2 >= 1) ph2 -= 1
        val base = 0.018f * SR
        val depth = 0.0045f * SR
        val a = line.read(base + depth * kotlin.math.sin(2 * PI * ph1).toFloat())
        val b = line.read(base * 1.3f + depth * kotlin.math.sin(2 * PI * ph2).toFloat())
        return x * (1f - 0.35f * amount) + (a + b) * 0.45f * amount
    }
}

/** Flanger: kurze, modulierte Verzögerung mit Rückkopplung. */
class Flanger {
    private val line = ModLine(1024)
    private var ph = 0.0
    private var fbSample = 0f
    fun process(x: Float, amount: Float): Float {
        ph += 0.18 / SR; if (ph >= 1) ph -= 1
        val d = (0.0006f + 0.0042f * (0.5f + 0.5f * kotlin.math.sin(2 * PI * ph).toFloat())) * SR
        val y = line.read(d)
        line.write(x + y * 0.7f * amount)
        fbSample = y
        return (x + y * amount) / (1f + 0.5f * amount)
    }
}

/** Einfacher Kompressor mit Auto-Makeup. */
class Compressor(sr: Int) {
    private var env = 0f
    private val att = 1f - kotlin.math.exp(-1.0 / (0.005 * sr)).toFloat()
    private val rel = 1f - kotlin.math.exp(-1.0 / (0.12 * sr)).toFloat()
    var gain = 1f; private set

    /** Liefert den Verstärkungsfaktor für dieses Sample. */
    fun process(peak: Float, amount: Float): Float {
        env += (peak - env) * (if (peak > env) att else rel)
        if (amount < 0.01f) { gain = 1f; return 1f }
        val thr = 10f.pow(-amount * 30f / 20f)
        val ratio = 1f + amount * 7f
        val makeup = 1f + amount * 1.2f
        gain = if (env > thr) (thr * (env / thr).pow(1f / ratio)) / env * makeup else makeup
        return gain
    }
}
