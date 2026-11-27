package de.polysampler

import java.io.BufferedOutputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tanh

const val BLOCK = 256

class LayerSnap(
    val steps: Int, val pattern: IntArray, val span: Int, val gain: Float, val pan: Float,
    val rate: Float, val sound: String, val choke: Boolean,
    val filter: Float, val drive: Float, val crush: Float, val dSend: Float, val rSend: Float
)

class MasterSnap(
    val vol: Float, val filter: Float, val drive: Float, val comp: Float,
    val delayBeats: Float, val feedback: Float, val reverbSize: Float
)

class Snapshot(val layers: Array<LayerSnap>, val master: MasterSnap, val bpm: Float, val beats: Int)

fun Song.snapshot(): Snapshot {
    val layers = tracks.map { t ->
        LayerSnap(
            t.steps, t.pattern.copyOf(), t.span, if (audible(t)) t.volume else 0f, t.pan,
            2f.pow(t.pitch / 12f) / t.rateDiv, t.soundId, t.choke,
            t.filter, t.drive, t.crush, t.delaySend, t.reverbSend
        )
    }.toTypedArray()
    val m = master
    return Snapshot(layers,
        MasterSnap(m.volume, m.filter, m.drive, m.comp, DELAY_BEATS[m.delayIdx], m.feedback, m.reverbSize),
        bpm, beats)
}

/**
 * Sequencer + Mixer + Effekte. Wird sowohl in Echtzeit (AudioEngine) als auch
 * offline (WAV-Export, Resampling) benutzt.
 */
class Renderer {
    @Volatile var snap: Snapshot = Snapshot(emptyArray(),
        MasterSnap(0.9f, 0f, 0f, 0f, 0.5f, 0.35f, 0.6f), 96f, 4)
    @Volatile var playing = false
    @Volatile var phase = 0.0
        private set
    @Volatile var cycle = 0L
        private set
    @Volatile private var resetReq = false

    val lastHit = LongArray(MAX_TRACKS)
    /** Spitzenpegel je Spur, Index MAX_TRACKS = Master. Die UI liest und setzt auf 0. */
    val peaks = FloatArray(MAX_TRACKS + 1)

    private class Voice(val data: FloatArray, var pos: Double, val rate: Double, val gain: Float, var delay: Int, val track: Int) {
        var fadeAt = -1
        var fadeLeft = 96
    }

    private val voices = ArrayList<Voice>()
    private val previews = ConcurrentLinkedQueue<Voice>()
    private val lastKey = LongArray(MAX_TRACKS) { -1L }

    private val tb = Array(MAX_TRACKS) { FloatArray(BLOCK) }
    private val pb = FloatArray(BLOCK)
    private val sendD = FloatArray(BLOCK)
    private val sendR = FloatArray(BLOCK)
    private val mL = FloatArray(BLOCK)
    private val mR = FloatArray(BLOCK)
    private val svf = Array(MAX_TRACKS) { Svf() }
    private val svfC = Array(MAX_TRACKS) { SvfCoef() }
    private val crushHold = FloatArray(MAX_TRACKS)
    private val crushCnt = IntArray(MAX_TRACKS)
    private val mSvfL = Svf()
    private val mSvfR = Svf()
    private val mC = SvfCoef()
    private val delay = PingPong(SR * 4)
    private val reverb = Reverb()
    private val comp = Compressor(SR)

    fun requestReset() { resetReq = true }

    fun preview(sound: String, gain: Float, rate: Float) {
        val d = SoundBank.get(sound) ?: return
        previews.add(Voice(d, 0.0, rate.toDouble(), gain, 0, -1))
    }

    fun process(outL: FloatArray, outR: FloatArray, frames: Int) {
        if (resetReq) {
            resetReq = false
            phase = 0.0; cycle = 0; lastKey.fill(-1L)
        }
        while (true) { val v = previews.poll() ?: break; voices.add(v) }

        val s = snap
        val ls = s.layers
        val n = min(ls.size, MAX_TRACKS)
        for (i in 0 until n) java.util.Arrays.fill(tb[i], 0, frames, 0f)
        java.util.Arrays.fill(pb, 0, frames, 0f)
        java.util.Arrays.fill(sendD, 0, frames, 0f)
        java.util.Arrays.fill(sendR, 0, frames, 0f)
        java.util.Arrays.fill(mL, 0, frames, 0f)
        java.util.Arrays.fill(mR, 0, frames, 0f)

        // ---- Sequencer ----
        if (playing) {
            val cycleLen = s.beats * 60.0 / s.bpm * SR
            val inc = 1.0 / cycleLen
            var ph = phase
            var cy = cycle
            for (f in 0 until frames) {
                for (li in 0 until n) {
                    val l = ls[li]
                    if (l.steps <= 0) continue
                    val span = max(1, l.span)
                    val tp = ((cy % span) + ph) / span
                    val idx = (tp * l.steps).toInt().coerceIn(0, l.steps - 1)
                    val key = (cy / span) * 64 + idx
                    if (key != lastKey[li]) {
                        lastKey[li] = key
                        val v = l.pattern[idx]
                        if (v != STEP_OFF && l.gain > 0f) {
                            val d = SoundBank.get(l.sound)
                            if (d != null) {
                                if (l.choke) for (o in voices) if (o.track == li && o.fadeAt < 0) o.fadeAt = f
                                val vel = when (v) { STEP_ACCENT -> 1f; STEP_GHOST -> 0.3f; else -> 0.7f }
                                voices.add(Voice(d, 0.0, l.rate.toDouble(), vel, f, li))
                                lastHit[li] = System.nanoTime()
                            }
                        }
                    }
                }
                ph += inc
                if (ph >= 1.0) { ph -= 1.0; cy++ }
            }
            phase = ph
            cycle = cy
        }

        // ---- Stimmen in Spur-Busse mischen ----
        val it = voices.iterator()
        while (it.hasNext()) {
            val v = it.next()
            val target = when {
                v.track < 0 -> pb
                v.track < n -> tb[v.track]
                else -> { it.remove(); continue }
            }
            val d = v.data
            val last = d.size - 1
            var f = v.delay
            v.delay = 0
            var dead = false
            while (f < frames) {
                val p = v.pos
                val i = p.toInt()
                if (i >= last) { dead = true; break }
                var g = v.gain
                if (v.fadeAt in 0..f) {
                    g *= v.fadeLeft / 96f
                    if (--v.fadeLeft <= 0) { dead = true; break }
                }
                val fr = (p - i).toFloat()
                target[f] += (d[i] + (d[i + 1] - d[i]) * fr) * g
                v.pos = p + v.rate
                f++
            }
            if (v.fadeAt >= 0) v.fadeAt = 0
            if (dead || v.pos.toInt() >= last) it.remove()
        }
        while (voices.size > 96) voices.removeAt(0)

        // ---- Spur-Effekte ----
        for (li in 0 until n) {
            val l = ls[li]
            val buf = tb[li]
            val c = svfC[li]
            c.set(l.filter, SR)
            val fl = svf[li]
            val drv = l.drive > 0.005f
            val dg = 1f + l.drive * l.drive * 24f
            val dn = 1f / (1f + l.drive * 1.4f)
            val cr = l.crush > 0.005f
            val holdN = 1 + (l.crush * l.crush * 24f).toInt()
            val q = 2f.pow(15f - l.crush * 12f)
            val a = (l.pan.coerceIn(-1f, 1f) + 1f) * (PI.toFloat() / 4f)
            val gl = cos(a) * 1.4142f
            val gr = sin(a) * 1.4142f
            var pk = 0f
            for (f in 0 until frames) {
                var x = fl.run(buf[f], c)
                if (drv) x = tanh(x * dg) * dn
                if (cr) {
                    if (crushCnt[li] <= 0) { crushHold[li] = (x * q).roundToInt() / q; crushCnt[li] = holdN }
                    crushCnt[li]--
                    x = crushHold[li]
                }
                x *= l.gain
                val ax = abs(x)
                if (ax > pk) pk = ax
                mL[f] += x * gl
                mR[f] += x * gr
                sendD[f] += x * l.dSend
                sendR[f] += x * l.rSend
            }
            if (pk > peaks[li]) peaks[li] = pk
        }

        // ---- Master ----
        val m = s.master
        val ds = (m.delayBeats * 60.0 / s.bpm * SR).toInt().coerceIn(1, delay.size - 1)
        val fb = m.feedback.coerceIn(0f, 0.92f)
        reverb.setSize(m.reverbSize)
        mC.set(m.filter, SR)
        val mdrv = m.drive > 0.005f
        val mdg = 1f + m.drive * m.drive * 16f
        val mdn = 1f / (1f + m.drive * 1.2f)
        var mpk = 0f
        for (f in 0 until frames) {
            delay.process(sendD[f], ds, fb)
            reverb.process(sendR[f])
            var l = mL[f] + pb[f] + delay.outL + reverb.outL
            var r = mR[f] + pb[f] + delay.outR + reverb.outR
            l = mSvfL.run(l, mC)
            r = mSvfR.run(r, mC)
            if (mdrv) { l = tanh(l * mdg) * mdn; r = tanh(r * mdg) * mdn }
            val g = comp.process(max(abs(l), abs(r)), m.comp) * m.vol
            l = tanh(l * g); r = tanh(r * g)
            outL[f] = l; outR[f] = r
            val p = max(abs(l), abs(r))
            if (p > mpk) mpk = p
        }
        if (mpk > peaks[MAX_TRACKS]) peaks[MAX_TRACKS] = mpk
    }

    companion object {
        /**
         * Rendert [cycles] Zyklen offline. Mit [wrapTail] wird der Ausklang (Hall, Delay,
         * lange Samples) auf den Anfang addiert, damit der Loop nahtlos wiederholt werden kann.
         */
        fun renderOffline(snap: Snapshot, cycles: Int, tailSec: Float, wrapTail: Boolean,
                          progress: ((Float) -> Unit)? = null): Pair<FloatArray, FloatArray> {
            val r = Renderer()
            r.snap = snap
            r.playing = true
            val loopLen = (cycles * snap.beats * 60.0 / snap.bpm * SR).roundToInt()
            val tail = (tailSec * SR).toInt()
            val total = loopLen + tail
            val outL = FloatArray(total)
            val outR = FloatArray(total)
            val bl = FloatArray(BLOCK)
            val br = FloatArray(BLOCK)
            var pos = 0
            var lastP = 0
            while (pos < total) {
                var len = min(BLOCK, total - pos)
                if (pos < loopLen && pos + len > loopLen) len = loopLen - pos
                r.playing = pos < loopLen
                r.process(bl, br, len)
                System.arraycopy(bl, 0, outL, pos, len)
                System.arraycopy(br, 0, outR, pos, len)
                pos += len
                val pc = pos * 100 / total
                if (progress != null && pc != lastP) { lastP = pc; progress(pc / 100f) }
            }
            if (!wrapTail || loopLen <= 0) return outL to outR
            val wl = outL.copyOf(loopLen)
            val wr = outR.copyOf(loopLen)
            for (i in 0 until tail) {
                wl[i % loopLen] += outL[loopLen + i]
                wr[i % loopLen] += outR[loopLen + i]
            }
            return wl to wr
        }
    }
}

object Wav {
    /** Schreibt 16-Bit-Stereo-WAV mit 44,1 kHz. */
    fun write(os: OutputStream, l: FloatArray, r: FloatArray) {
        val n = min(l.size, r.size)
        val dataLen = n * 4
        val out = BufferedOutputStream(os, 1 shl 16)
        fun i32(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff); out.write((v shr 16) and 0xff); out.write((v shr 24) and 0xff) }
        fun i16(v: Int) { out.write(v and 0xff); out.write((v shr 8) and 0xff) }
        out.write("RIFF".toByteArray()); i32(36 + dataLen); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); i32(16); i16(1); i16(2); i32(SR); i32(SR * 4); i16(4); i16(16)
        out.write("data".toByteArray()); i32(dataLen)
        for (i in 0 until n) {
            i16((l[i].coerceIn(-1f, 1f) * 32767f).roundToInt())
            i16((r[i].coerceIn(-1f, 1f) * 32767f).roundToInt())
        }
        out.flush()
    }
}
