package de.polysampler

import org.json.JSONArray
import org.json.JSONObject
import kotlin.random.Random

const val MAX_STEPS = 32
const val MAX_TRACKS = 8

/** Schritt-Werte im Pattern */
const val STEP_OFF = 0
const val STEP_ON = 1
const val STEP_ACCENT = 2
const val STEP_GHOST = 3

val TRACK_COLORS = intArrayOf(
    0xFFFF5C5C.toInt(), 0xFFFFB443.toInt(), 0xFFF5E663.toInt(), 0xFF6BE38C.toInt(),
    0xFF4FD6E8.toInt(), 0xFF5C8DFF.toInt(), 0xFFB26BFF.toInt(), 0xFFFF6BD0.toInt()
)

/** Eine Spur = ein Ring (eine Ebene) im Kreis-Sequencer. */
class Track(var name: String, var soundId: String, steps: Int, var colorIdx: Int) {
    var steps: Int = steps.coerceIn(1, MAX_STEPS)
        private set
    val pattern = IntArray(MAX_STEPS)
    var volume = 0.8f
    var pitch = 0          // Halbtöne, -24..+24
    var muted = false
    var solo = false

    fun setSteps(n: Int) {
        steps = n.coerceIn(1, MAX_STEPS)
        for (j in steps until MAX_STEPS) pattern[j] = STEP_OFF
    }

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
        put("pattern", JSONArray().apply { for (j in 0 until steps) put(pattern[j]) })
    }

    companion object {
        fun fromJson(o: JSONObject): Track {
            val t = Track(o.optString("name", "Spur"), o.optString("sound", "kick"),
                o.optInt("steps", 8), o.optInt("color", 0))
            t.volume = o.optDouble("vol", 0.8).toFloat()
            t.pitch = o.optInt("pitch", 0)
            t.muted = o.optBoolean("mute", false)
            t.solo = o.optBoolean("solo", false)
            val p = o.optJSONArray("pattern")
            if (p != null) for (j in 0 until minOf(p.length(), t.steps)) t.pattern[j] = p.optInt(j, 0)
            return t
        }
    }
}

class Song {
    var bpm = 96f
    /** Ein Kreisumlauf dauert so viele Schläge (bei bpm). Alle Ringe teilen diesen Zyklus. */
    var beats = 4
    val tracks = ArrayList<Track>()

    fun toJson(): JSONObject = JSONObject().apply {
        put("bpm", bpm.toDouble()); put("beats", beats)
        put("tracks", JSONArray().apply { tracks.forEach { put(it.toJson()) } })
    }

    fun fromJson(o: JSONObject) {
        bpm = o.optDouble("bpm", 96.0).toFloat().coerceIn(20f, 300f)
        beats = o.optInt("beats", 4).coerceIn(1, 16)
        tracks.clear()
        val arr = o.optJSONArray("tracks") ?: return
        for (i in 0 until minOf(arr.length(), MAX_TRACKS)) tracks.add(Track.fromJson(arr.getJSONObject(i)))
    }
}

object Presets {
    fun default(s: Song) {
        s.bpm = 96f; s.beats = 4; s.tracks.clear()
        s.tracks.add(Track("Kick", "kick", 4, 0).apply {
            pattern[0] = STEP_ACCENT; pattern[1] = STEP_ON; pattern[2] = STEP_ON; pattern[3] = STEP_ON
        })
        s.tracks.add(Track("Clap", "clap", 8, 1).apply { pattern[2] = STEP_ON; pattern[6] = STEP_ON })
        s.tracks.add(Track("HiHat", "hat", 12, 4).apply {
            for (j in 0 until 12) pattern[j] = if (j % 3 == 0) STEP_ON else STEP_GHOST
            volume = 0.6f
        })
        s.tracks.add(Track("Cowbell", "cowbell", 5, 6).apply { euclid(3); volume = 0.45f })
    }
}
