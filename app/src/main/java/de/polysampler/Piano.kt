package de.polysampler

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Akkord-Theorie: Akkordtypen, Tonarten, Vorlagen und automatische Stimmführung. */
object Chords {
    const val REST = -1
    const val HOLD = -2

    val NOTE_NAMES = arrayOf("C", "D♭", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")

    class Quality(val label: String, val iv: IntArray)

    val QUALITIES = arrayOf(
        Quality("", intArrayOf(0, 4, 7)),            // 0 Dur
        Quality("m", intArrayOf(0, 3, 7)),           // 1
        Quality("7", intArrayOf(0, 4, 7, 10)),       // 2
        Quality("maj7", intArrayOf(0, 4, 7, 11)),    // 3
        Quality("m7", intArrayOf(0, 3, 7, 10)),      // 4
        Quality("9", intArrayOf(0, 4, 7, 10, 14)),   // 5
        Quality("maj9", intArrayOf(0, 4, 7, 11, 14)),// 6
        Quality("m9", intArrayOf(0, 3, 7, 10, 14)),  // 7
        Quality("13", intArrayOf(0, 4, 10, 14, 21)), // 8
        Quality("m11", intArrayOf(0, 3, 10, 14, 17)),// 9
        Quality("6/9", intArrayOf(0, 4, 9, 14)),     // 10
        Quality("add9", intArrayOf(0, 4, 7, 14)),    // 11
        Quality("sus2", intArrayOf(0, 2, 7)),        // 12
        Quality("sus4", intArrayOf(0, 5, 7)),        // 13
        Quality("7sus4", intArrayOf(0, 5, 7, 10)),   // 14
        Quality("m7♭5", intArrayOf(0, 3, 6, 10)),    // 15
        Quality("dim", intArrayOf(0, 3, 6)),         // 16
        Quality("aug", intArrayOf(0, 4, 8))          // 17
    )

    fun code(root: Int, q: Int) = ((root % 12 + 12) % 12) * 32 + q
    fun root(c: Int) = c / 32
    fun qual(c: Int) = (c % 32).coerceIn(0, QUALITIES.size - 1)

    fun name(c: Int): String = when (c) {
        REST -> "·"
        HOLD -> "—"
        else -> NOTE_NAMES[root(c)] + QUALITIES[qual(c)].label
    }

    private val MAJOR_DEG = intArrayOf(0, 2, 4, 5, 7, 9, 11)
    private val MAJOR_Q7 = intArrayOf(3, 4, 4, 3, 2, 4, 15)
    private val MAJOR_Q9 = intArrayOf(6, 7, 4, 6, 8, 7, 15)
    val MAJOR_ROMAN = arrayOf("I", "ii", "iii", "IV", "V", "vi", "vii°")
    private val MINOR_DEG = intArrayOf(0, 2, 3, 5, 7, 8, 10)
    private val MINOR_Q7 = intArrayOf(4, 15, 3, 4, 4, 3, 2)
    private val MINOR_Q9 = intArrayOf(7, 15, 6, 9, 4, 6, 5)
    val MINOR_ROMAN = arrayOf("i", "ii°", "III", "iv", "v", "VI", "VII")

    fun keyName(root: Int, minor: Boolean) = NOTE_NAMES[root] + if (minor) "-Moll" else "-Dur"

    /** Die sieben Akkorde der Tonart, lofi-typisch mit Erweiterungen (rich=true) oder als Septakkorde. */
    fun diatonic(keyRoot: Int, minor: Boolean, rich: Boolean = true): IntArray {
        val deg = if (minor) MINOR_DEG else MAJOR_DEG
        val q = if (minor) (if (rich) MINOR_Q9 else MINOR_Q7) else (if (rich) MAJOR_Q9 else MAJOR_Q7)
        return IntArray(7) { code(keyRoot + deg[it], q[it]) }
    }

    class Prog(val name: String, val degrees: IntArray)

    val MAJOR_PROGS = listOf(
        Prog("ii – V – I – vi  (Jazz-Lofi)", intArrayOf(1, 4, 0, 5)),
        Prog("I – vi – IV – V", intArrayOf(0, 5, 3, 4)),
        Prog("IV – iii – ii – I  (Abstieg)", intArrayOf(3, 2, 1, 0)),
        Prog("vi – IV – I – V", intArrayOf(5, 3, 0, 4)),
        Prog("I – iii – vi – IV", intArrayOf(0, 2, 5, 3)),
        Prog("I – IV  (ruhig)", intArrayOf(0, 3))
    )
    val MINOR_PROGS = listOf(
        Prog("i – iv – VII – III", intArrayOf(0, 3, 6, 2)),
        Prog("i – VI – III – VII", intArrayOf(0, 5, 2, 6)),
        Prog("iv – v – i – i", intArrayOf(3, 4, 0, 0)),
        Prog("VI – VII – i – i", intArrayOf(5, 6, 0, 0)),
        Prog("i – v  (ruhig)", intArrayOf(0, 4))
    )

    /**
     * Berechnet für jede Position die Töne (MIDI). Mit Bass ist der erste Ton der Basston.
     * Umkehrungen werden so gewählt, dass die Stimmen möglichst wenig springen –
     * auch über das Loop-Ende hinweg (zwei Durchgänge).
     */
    fun voice(codes: List<Int>, octave: Int, bass: Boolean): Array<IntArray?> {
        val res = arrayOfNulls<IntArray>(codes.size)
        val center = 62 + octave * 12
        var prev: IntArray? = null
        repeat(2) {
            for ((j, c) in codes.withIndex()) {
                if (c < 0) { res[j] = null; continue }
                val iv = QUALITIES[qual(c)].iv
                val r = root(c)
                val useIv = if (bass && iv.size >= 4) iv.drop(1) else iv.toList()
                val pcs = useIv.map { (r + it) % 12 }.distinct().sorted()
                var best: IntArray? = null
                var bestCost = Double.MAX_VALUE
                for (rot in pcs.indices) {
                    val order = pcs.drop(rot) + pcs.take(rot)
                    for (low in center - 14..center - 3) {
                        if (((low % 12) + 12) % 12 != order[0]) continue
                        val notes = IntArray(order.size)
                        notes[0] = low
                        for (k in 1 until order.size) {
                            var n = notes[k - 1] + 1
                            while (((n % 12) + 12) % 12 != order[k]) n++
                            notes[k] = n
                        }
                        val mean = notes.average()
                        var cost = 0.25 * abs(mean - center)
                        val p = prev
                        if (p != null) for (n in notes) cost += p.minOf { abs(it - n) }.toDouble()
                        if (notes.last() - notes.first() > 16) cost += 6.0
                        if (notes[0] < 52 && notes.size > 1 && notes[1] - notes[0] < 4) cost += 3.0
                        if (cost < bestCost) { bestCost = cost; best = notes }
                    }
                }
                val upper = best ?: continue
                prev = upper
                res[j] = if (bass) intArrayOf(36 + r + octave * 12) + upper else upper
            }
        }
        return res
    }
}

/** Lofi-Piano-Klänge, synthetisiert als Multisamples (alle 3 Halbtöne). */
object PianoBank {
    const val FELT = 0
    const val EPIANO = 1
    val NAMES = arrayOf("Felt-Piano", "E-Piano")
    private const val LOW = 30
    private const val HIGH = 99
    private const val STEP = 3
    private val count = (HIGH - LOW) / STEP + 1
    private val banks = arrayOf(arrayOfNulls<FloatArray>(count), arrayOfNulls<FloatArray>(count))
    @Volatile private var ready0 = false
    @Volatile private var ready1 = false

    fun isReady(instr: Int) = if (instr == EPIANO) ready1 else ready0

    @Synchronized
    fun ensure(instr: Int) {
        if (isReady(instr)) return
        val b = banks[instr]
        for (i in 0 until count) {
            val m = LOW + i * STEP
            b[i] = if (instr == EPIANO) epiano(m) else felt(m)
        }
        if (instr == EPIANO) ready1 = true else ready0 = true
    }

    fun warmUp() { Thread({ ensure(FELT); ensure(EPIANO) }, "PianoSynth").start() }

    /** Sample + Abspielrate für einen MIDI-Ton, oder null, solange noch nicht berechnet. */
    fun get(instr: Int, note: Int): Pair<FloatArray, Float>? {
        val i = if (instr == EPIANO) 1 else 0
        if (!isReady(i)) return null
        val idx = ((note - LOW + STEP / 2) / STEP).coerceIn(0, count - 1)
        val root = LOW + idx * STEP
        val d = banks[i][idx] ?: return null
        return d to 2f.pow((note - root) / 12f)
    }

    private fun hz(m: Int) = 440.0 * 2.0.pow((m - 69) / 12.0)

    /** Gedämpftes Klavier: inharmonische Teiltöne, zwei leicht verstimmte Saiten, weicher Anschlag. */
    private fun felt(m: Int): FloatArray {
        val f0 = hz(m)
        val dur = (4.8 - (m - 30) / 69.0 * 3.4).coerceIn(1.3, 4.8)
        val n = (dur * SR).toInt()
        val out = FloatArray(n)
        val acc = DoubleArray(n)
        val b = 0.00018 * 2.0.pow((m - 60) / 18.0)
        val rnd = java.util.Random(m.toLong())
        var k = 1
        while (k <= 16) {
            val fk = k * f0 * sqrt(1 + b * k * k)
            if (fk > 9000) break
            val amp = 1.0 / k.toDouble().pow(1.55) * exp(-k * 0.16)
            val tau = dur * 0.5 / (1 + 0.45 * (k - 1))
            for (s in 0..1) {
                val f = fk * (if (s == 0) 1.0007 else 0.9994)
                val w = 2 * PI * f / SR
                val cw = cos(w); val sw = sin(w)
                var c = cos(rnd.nextDouble() * 2 * PI); var sn = sin(rnd.nextDouble() * 2 * PI)
                var e1 = 0.55 * amp; var e2 = 0.45 * amp
                val d1 = exp(-1.0 / (tau * 0.3 * SR)); val d2 = exp(-1.0 / (tau * SR))
                for (i in 0 until n) {
                    acc[i] += sn * (e1 + e2)
                    val nc = c * cw - sn * sw
                    sn = sn * cw + c * sw
                    c = nc
                    e1 *= d1; e2 *= d2
                }
            }
            k++
        }
        // Anschlag: weicher Einschwinger + gedämpftes Hammergeräusch
        var lp = 0.0
        val att = (0.004 * SR).toInt()
        val thump = (0.02 * SR).toInt()
        for (i in 0 until n) {
            var x = acc[i]
            if (i < att) x *= i / att.toDouble()
            if (i < thump) {
                lp += 0.08 * ((rnd.nextDouble() * 2 - 1) - lp)
                x += lp * 0.35 * (1 - i / thump.toDouble())
            }
            out[i] = x.toFloat()
        }
        return finish(out, m, 0.18f)
    }

    /** E-Piano im Rhodes-Stil: FM mit abklingendem Index + kurzer Glocken-Anteil. */
    private fun epiano(m: Int): FloatArray {
        val f0 = hz(m)
        val dur = (4.0 - (m - 30) / 69.0 * 2.6).coerceIn(1.3, 4.0)
        val n = (dur * SR).toInt()
        val out = FloatArray(n)
        val w = 2 * PI * f0 / SR
        val wb = 2 * PI * f0 * 7.1 / SR
        val tauA = dur * 0.42
        for (i in 0 until n) {
            val t = i / SR.toDouble()
            val index = 1.6 * exp(-t / 0.22) + 0.25
            val car = sin(w * i + index * sin(w * i))
            val bell = 0.12 * sin(wb * i) * exp(-t / 0.045)
            val env = exp(-t / tauA) * min(1.0, i / (0.002 * SR))
            out[i] = ((car + bell) * env).toFloat()
        }
        return finish(out, m, 0.35f)
    }

    /** Leichter Tiefpass, Normalisierung, hohe Töne etwas leiser, Ausblenden. */
    private fun finish(d: FloatArray, m: Int, lpCoef: Float): FloatArray {
        var lp = 0f
        val a = (lpCoef + (m - 30) / 69f * 0.4f).coerceIn(0.05f, 0.95f)
        var peak = 0f
        for (i in d.indices) { lp += a * (d[i] - lp); d[i] = lp; peak = max(peak, abs(lp)) }
        val g = if (peak > 0) 0.8f / peak * (1f - (m - 60).coerceAtLeast(0) / 100f) else 1f
        val fade = min(2000, d.size)
        for (i in d.indices) d[i] *= g
        for (i in 0 until fade) d[d.size - 1 - i] *= i / fade.toFloat()
        return d
    }
}
