package de.polysampler

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

const val MAX_STEPS = 32
const val MAX_TRACKS = 8
const val MAX_SPAN = 256
const val MAX_RATE_DIV = 8

/** Schritt-Werte im Pattern */
const val STEP_OFF = 0
const val STEP_ON = 1
const val STEP_ACCENT = 2
const val STEP_GHOST = 3

const val KIND_SAMPLER = 0
const val KIND_PIANO = 1

val TRACK_COLORS = intArrayOf(
    0xFFFF5C5C.toInt(), 0xFFFFB443.toInt(), 0xFFF5E663.toInt(), 0xFF6BE38C.toInt(),
    0xFF4FD6E8.toInt(), 0xFF5C8DFF.toInt(), 0xFFB26BFF.toInt(), 0xFFFF6BD0.toInt()
)

/** Delay-Zeiten in Schlägen */
val DELAY_BEATS = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.5f, 2f)
val DELAY_LABELS = arrayOf("1/16", "1/8", "1/8.", "1/4", "1/4.", "1/2")

/** Eine Spur = ein Ring (eine Ebene) im Kreis-Sequencer. */
class Track(var name: String, var soundId: String, steps: Int, var colorIdx: Int) {
    var steps: Int = steps.coerceIn(1, MAX_STEPS)
        private set
    val pattern = IntArray(MAX_STEPS)
    var volume = 0.8f        // 0..1.25
    var pitch = 0            // Halbtöne, -24..+24
    var muted = false
    var solo = false

    /** Wie viele Zyklen ein Umlauf dieses Rings dauert */
    var span = 1
        private set
    /** Abspielgeschwindigkeit des Samples = 1/rateDiv */
    var rateDiv = 1
        private set
    /** Neuer Treffer beendet den vorherigen Klang dieser Spur */
    var choke = false

    // Effekte
    var pan = 0f             // -1..1
    var filter = 0f          // -1 Tiefpass .. 0 aus .. +1 Hochpass
    var drive = 0f           // 0..1
    var crush = 0f           // 0..1
    var delaySend = 0f       // 0..1
    var reverbSend = 0f      // 0..1
    var chorus = 0f          // 0..1
    var flanger = 0f         // 0..1
    var wobble = 0f          // 0..1 Band-Leiern

    // Lofi-Piano (kind = KIND_PIANO)
    var kind = KIND_SAMPLER
    var instrument = PianoBank.FELT
    var strumMs = 35f        // Versatz zwischen den Tönen
    var humanize = 0.4f      // 0..1 Timing/Anschlag-Variation
    var octave = 0           // -1..+1
    var bass = true
    /** Akkord-Codes je Position (Chords.code / Chords.REST / Chords.HOLD) */
    val chords = ArrayList<Int>()

    val isPiano get() = kind == KIND_PIANO

    /** Akkordliste setzen: Schrittzahl und Pattern folgen automatisch. */
    fun setChords(list: List<Int>) {
        chords.clear(); chords.addAll(list.take(MAX_STEPS))
        if (chords.isEmpty()) chords.add(Chords.REST)
        syncChords()
    }

    fun syncChords() {
        setSteps(chords.size)
        for (j in 0 until steps) pattern[j] = if (chords[j] >= 0) STEP_ON else STEP_OFF
    }

    var expanded = false

    fun setSteps(n: Int) {
        steps = n.coerceIn(1, MAX_STEPS)
        for (j in steps until MAX_STEPS) pattern[j] = STEP_OFF
    }
    fun setSpan(n: Int) { span = n.coerceIn(1, MAX_SPAN) }
    fun setRateDiv(n: Int) { rateDiv = n.coerceIn(1, MAX_RATE_DIV) }

    fun pulses(): Int = (0 until steps).count { pattern[it] != STEP_OFF }

    /** Verteilt k Treffer möglichst gleichmäßig auf die Schritte (Euklidischer Rhythmus). */
    fun euclid(k0: Int) {
        val k = k0.coerceIn(0, steps)
        for (j in 0 until steps) pattern[j] = if (k > 0 && (j * k) % steps < k) STEP_ON else STEP_OFF
    }

    fun rotate(dir: Int) {
        val tmp = IntArray(steps) { pattern[((it - dir) % steps + steps) % steps] }
        for (j in 0 until steps) pattern[j] = tmp[j]
    }

    fun randomize() {
        for (j in 0 until steps) {
            val r = Random.nextFloat()
            pattern[j] = when {
                r < 0.08f -> STEP_ACCENT
                r < 0.35f -> STEP_ON
                r < 0.45f -> STEP_GHOST
                else -> STEP_OFF
            }
        }
    }

    fun clear() { for (j in 0 until MAX_STEPS) pattern[j] = STEP_OFF }

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name); put("sound", soundId); put("steps", steps); put("color", colorIdx)
        put("vol", volume.toDouble()); put("pitch", pitch); put("mute", muted); put("solo", solo)
        put("span", span); put("rateDiv", rateDiv); put("choke", choke)
        put("pan", pan.toDouble()); put("filter", filter.toDouble()); put("drive", drive.toDouble())
        put("crush", crush.toDouble()); put("dsend", delaySend.toDouble()); put("rsend", reverbSend.toDouble())
        put("expanded", expanded)
        put("chorus", chorus.toDouble()); put("flanger", flanger.toDouble()); put("wobble", wobble.toDouble())
        put("kind", kind); put("instr", instrument); put("strum", strumMs.toDouble()); put("human", humanize.toDouble())
        put("octave", octave); put("bass", bass)
        put("chords", JSONArray().apply { chords.forEach { put(it) } })
        put("pattern", JSONArray().apply { for (j in 0 until steps) put(pattern[j]) })
    }

    companion object {
        fun fromJson(o: JSONObject): Track {
            val t = Track(o.optString("name", "Spur"), o.optString("sound", "kick"),
                o.optInt("steps", 8), o.optInt("color", 0))
            t.volume = o.optDouble("vol", 0.8).toFloat().coerceIn(0f, 1.25f)
            t.pitch = o.optInt("pitch", 0)
            t.muted = o.optBoolean("mute", false)
            t.solo = o.optBoolean("solo", false)
            t.setSpan(o.optInt("span", 1))
            t.setRateDiv(o.optInt("rateDiv", 1))
            t.choke = o.optBoolean("choke", false)
            t.pan = o.optDouble("pan", 0.0).toFloat()
            t.filter = o.optDouble("filter", 0.0).toFloat()
            t.drive = o.optDouble("drive", 0.0).toFloat()
            t.crush = o.optDouble("crush", 0.0).toFloat()
            t.delaySend = o.optDouble("dsend", 0.0).toFloat()
            t.reverbSend = o.optDouble("rsend", 0.0).toFloat()
            t.expanded = o.optBoolean("expanded", false)
            t.chorus = o.optDouble("chorus", 0.0).toFloat()
            t.flanger = o.optDouble("flanger", 0.0).toFloat()
            t.wobble = o.optDouble("wobble", 0.0).toFloat()
            t.kind = o.optInt("kind", KIND_SAMPLER)
            t.instrument = o.optInt("instr", PianoBank.FELT)
            t.strumMs = o.optDouble("strum", 35.0).toFloat()
            t.humanize = o.optDouble("human", 0.4).toFloat()
            t.octave = o.optInt("octave", 0)
            t.bass = o.optBoolean("bass", true)
            val ch = o.optJSONArray("chords")
            if (ch != null) for (k in 0 until ch.length()) t.chords.add(ch.optInt(k, Chords.REST))
            val p = o.optJSONArray("pattern")
            if (p != null) for (j in 0 until minOf(p.length(), t.steps)) t.pattern[j] = p.optInt(j, 0)
            if (t.isPiano) t.syncChords()
            return t
        }
    }
}

class MasterFx {
    var volume = 0.9f        // 0..1.25
    var filter = 0f
    var drive = 0f
    var comp = 0f
    var delayIdx = 1
    var feedback = 0.35f
    var reverbSize = 0.6f

    fun toJson(): JSONObject = JSONObject().apply {
        put("vol", volume.toDouble()); put("filter", filter.toDouble()); put("drive", drive.toDouble())
        put("comp", comp.toDouble()); put("delayIdx", delayIdx); put("fb", feedback.toDouble())
        put("rsize", reverbSize.toDouble())
    }

    fun fromJson(o: JSONObject?) {
        if (o == null) return
        volume = o.optDouble("vol", 0.9).toFloat()
        filter = o.optDouble("filter", 0.0).toFloat()
        drive = o.optDouble("drive", 0.0).toFloat()
        comp = o.optDouble("comp", 0.0).toFloat()
        delayIdx = o.optInt("delayIdx", 1).coerceIn(0, DELAY_BEATS.size - 1)
        feedback = o.optDouble("fb", 0.35).toFloat()
        reverbSize = o.optDouble("rsize", 0.6).toFloat()
    }
}

class Song {
    var bpm = 96f
    /** Ein Kreisumlauf (Zyklus) dauert so viele Schläge (bei bpm). */
    var beats = 4
    val tracks = ArrayList<Track>()
    var master = MasterFx()
    var keyRoot = 0
    var minor = false

    fun cycleSeconds(): Double = beats * 60.0 / bpm

    fun audible(t: Track): Boolean {
        val anySolo = tracks.any { it.solo }
        return !t.muted && (!anySolo || t.solo)
    }

    /** Länge (in Zyklen), nach der sich alle hörbaren Spuren wiederholen. */
    fun loopCycles(): Int {
        var l = 1
        for (t in tracks) {
            if (!audible(t)) continue
            l = lcm(l, t.span)
            if (l > MAX_SPAN) return tracks.filter { audible(it) }.maxOf { it.span }
        }
        return l
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("bpm", bpm.toDouble()); put("beats", beats)
        put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
        put("master", master.toJson())
        put("keyRoot", keyRoot); put("minor", minor)
    }

    fun fromJson(o: JSONObject) {
        bpm = o.optDouble("bpm", 96.0).toFloat().coerceIn(20f, 300f)
        beats = o.optInt("beats", 4).coerceIn(1, 16)
        tracks.clear()
        master = MasterFx()
        master.fromJson(o.optJSONObject("master"))
        keyRoot = o.optInt("keyRoot", 0).coerceIn(0, 11)
        minor = o.optBoolean("minor", false)
        val arr = o.optJSONArray("tracks") ?: return
        for (i in 0 until minOf(arr.length(), MAX_TRACKS)) tracks.add(Track.fromJson(arr.getJSONObject(i)))
    }

    companion object {
        private fun gcd(a: Int, b: Int): Int = if (b == 0) a else gcd(b, a % b)
        fun lcm(a: Int, b: Int): Int = a / gcd(a, b) * b
    }
}

object Presets {
    /** Neue Lofi-Piano-Spur mit einer Akkordfolge in der Tonart des Songs. */
    fun piano(s: Song, colorIdx: Int, prog: Int = 0): Track {
        val dia = Chords.diatonic(s.keyRoot, s.minor)
        val progs = if (s.minor) Chords.MINOR_PROGS else Chords.MAJOR_PROGS
        val p = progs[prog.coerceIn(0, progs.size - 1)]
        return Track("Lofi Piano", "piano", 4, colorIdx).apply {
            kind = KIND_PIANO
            setChords(p.degrees.map { dia[it] })
            setSpan(chords.size)
            volume = 0.8f; filter = -0.35f; chorus = 0.25f; wobble = 0.45f; reverbSend = 0.3f
            expanded = true
        }
    }

    fun default(s: Song) {
        s.bpm = 96f; s.beats = 4; s.tracks.clear(); s.master = MasterFx()
        s.tracks.add(Track("Kick", "kick", 4, 0).apply {
            pattern[0] = STEP_ACCENT; pattern[1] = STEP_ON; pattern[2] = STEP_ON; pattern[3] = STEP_ON
        })
        s.tracks.add(Track("Clap", "clap", 8, 1).apply {
            pattern[2] = STEP_ON; pattern[6] = STEP_ON; reverbSend = 0.25f
        })
        s.tracks.add(Track("HiHat", "hat", 12, 4).apply {
            for (j in 0 until 12) pattern[j] = if (j % 3 == 0) STEP_ON else STEP_GHOST
            volume = 0.6f; pan = 0.3f
        })
        s.tracks.add(Track("Cowbell", "cowbell", 5, 6).apply {
            euclid(3); volume = 0.45f; pan = -0.35f; delaySend = 0.3f
        })
        s.tracks.add(piano(s, 2).apply { expanded = false })
    }
}
