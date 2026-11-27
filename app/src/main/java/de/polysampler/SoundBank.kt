package de.polysampler

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sin

const val SR = 44100

/** Hält alle Samples als Mono-Float-PCM bei 44,1 kHz. */
object SoundBank {
    private val data = ConcurrentHashMap<String, FloatArray>()
    private val names = ConcurrentHashMap<String, String>()
    val userIds = CopyOnWriteArrayList<String>()

    val builtIns = listOf(
        "kick" to "Kick", "snare" to "Snare", "clap" to "Clap", "hat" to "HiHat zu",
        "openhat" to "HiHat offen", "shaker" to "Shaker", "rim" to "Rimshot", "tom" to "Tom",
        "cowbell" to "Cowbell", "clickhi" to "Klick hoch", "clicklo" to "Klick tief",
        "bass" to "Bass", "pluck" to "Pluck"
    )

    fun initBuiltins() {
        if (data.containsKey("kick")) return
        val gen: Map<String, () -> FloatArray> = mapOf(
            "kick" to Synth::kick, "snare" to Synth::snare, "clap" to Synth::clap, "hat" to Synth::hat,
            "openhat" to Synth::openHat, "shaker" to Synth::shaker, "rim" to Synth::rim, "tom" to Synth::tom,
            "cowbell" to Synth::cowbell, "clickhi" to { Synth.click(1650.0) }, "clicklo" to { Synth.click(1050.0) },
            "bass" to Synth::bass, "pluck" to Synth::pluck
        )
        for ((id, label) in builtIns) {
            data[id] = Synth.normalize(gen.getValue(id)())
            names[id] = label
        }
    }

    fun get(id: String): FloatArray? = data[id]
    fun name(id: String): String = names[id] ?: "?"
    fun allIds(): List<String> = builtIns.map { it.first } + userIds

    fun rename(id: String, n: String) { names[id] = n }

    fun addUser(ctx: Context, name: String, pcm: FloatArray): String {
        var stamp = System.currentTimeMillis()
        while (File(ctx.filesDir, "u$stamp.pcm").exists()) stamp++
        val file = "u$stamp.pcm"
        writePcm(File(ctx.filesDir, file), pcm)
        val id = "file:$file"
        data[id] = pcm; names[id] = name; userIds.add(id)
        return id
    }

    fun loadUser(ctx: Context, id: String, name: String) {
        if (!id.startsWith("file:") || userIds.contains(id)) return
        val f = File(ctx.filesDir, id.removePrefix("file:"))
        if (!f.exists()) return
        try {
            data[id] = readPcm(f); names[id] = name; userIds.add(id)
        } catch (_: Exception) { }
    }

    fun deleteUser(ctx: Context, id: String) {
        userIds.remove(id); data.remove(id); names.remove(id)
        File(ctx.filesDir, id.removePrefix("file:")).delete()
    }

    private fun writePcm(f: File, d: FloatArray) {
        val bb = ByteBuffer.allocate(d.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        bb.asFloatBuffer().put(d)
        f.writeBytes(bb.array())
    }

    private fun readPcm(f: File): FloatArray {
        val fb = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val a = FloatArray(fb.remaining()); fb.get(a); return a
    }
}

/** Eingebaute, synthetisch erzeugte Drum-Sounds. */
object Synth {
    private val rnd = java.util.Random(7)
    private fun buf(sec: Double) = FloatArray((sec * SR).toInt())
    private fun noise() = rnd.nextDouble() * 2 - 1

    fun normalize(b: FloatArray, peak: Float = 0.9f): FloatArray {
        var m = 0f
        for (x in b) m = max(m, abs(x))
        if (m > 0f) { val g = peak / m; for (i in b.indices) b[i] *= g }
        // kurzes Ausblenden gegen Knackser
        val fade = minOf(256, b.size)
        for (i in 0 until fade) b[b.size - 1 - i] *= i / fade.toFloat()
        return b
    }

    fun kick(): FloatArray {
        val b = buf(0.5); var ph = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val f = 45 + 115 * exp(-t * 30)
            ph += 2 * PI * f / SR
            b[i] = (sin(ph) * exp(-t * 7) + (if (i < 80) noise() * 0.25 else 0.0)).toFloat()
        }
        return b
    }

    fun snare(): FloatArray {
        val b = buf(0.3); var prev = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val n = noise(); val hp = n - prev; prev = n
            b[i] = (sin(2 * PI * 185 * t) * exp(-t * 30) * 0.5 + hp * exp(-t * 17) * 0.6).toFloat()
        }
        return b
    }

    fun clap(): FloatArray {
        val b = buf(0.35); var prev = 0.0
        val hits = doubleArrayOf(0.0, 0.011, 0.022)
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val n = noise(); val hp = n - prev * 0.6; prev = n
            var env = 0.0
            for (h in hits) if (t >= h) env = max(env, exp(-(t - h) * 200))
            if (t >= 0.033) env = max(env, 0.8 * exp(-(t - 0.033) * 15))
            b[i] = (hp * env).toFloat()
        }
        return b
    }

    private fun metallicNoise(sec: Double, decay: Double): FloatArray {
        val b = buf(sec); var p1 = 0.0; var p2 = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val n = noise(); val h1 = n - p1; p1 = n; val h2 = h1 - p2; p2 = h1
            b[i] = (h2 * exp(-t * decay)).toFloat()
        }
        return b
    }

    fun hat() = metallicNoise(0.08, 60.0)
    fun openHat() = metallicNoise(0.45, 7.0)

    fun shaker(): FloatArray {
        val b = buf(0.14); var p = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val n = noise(); val h = n - p; p = n
            val env = if (t < 0.025) t / 0.025 else exp(-(t - 0.025) * 35)
            b[i] = (h * env).toFloat()
        }
        return b
    }

    fun rim(): FloatArray {
        val b = buf(0.07)
        for (i in b.indices) {
            val t = i / SR.toDouble()
            b[i] = ((sin(2 * PI * 1700 * t) * 0.6 + sin(2 * PI * 820 * t)) * exp(-t * 85) +
                    (if (i < 40) noise() * 0.5 else 0.0)).toFloat()
        }
        return b
    }

    fun tom(): FloatArray {
        val b = buf(0.45); var ph = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            ph += 2 * PI * (90 + 80 * exp(-t * 14)) / SR
            b[i] = (sin(ph) * exp(-t * 8)).toFloat()
        }
        return b
    }

    fun cowbell(): FloatArray {
        val b = buf(0.35); var y = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            val sq = (if (sin(2 * PI * 545 * t) > 0) 1.0 else -1.0) + (if (sin(2 * PI * 815 * t) > 0) 1.0 else -1.0)
            y += 0.25 * (sq - y)
            val env = 0.6 * exp(-t * 60) + 0.4 * exp(-t * 9)
            b[i] = (y * env).toFloat()
        }
        return b
    }

    fun click(freq: Double): FloatArray {
        val b = buf(0.035)
        for (i in b.indices) {
            val t = i / SR.toDouble()
            b[i] = (sin(2 * PI * freq * t) * exp(-t * 140)).toFloat()
        }
        return b
    }

    fun bass(): FloatArray {
        val b = buf(0.6); var y = 0.0; var ph = 0.0
        for (i in b.indices) {
            val t = i / SR.toDouble()
            ph += 55.0 / SR; if (ph >= 1) ph -= 1
            val saw = ph * 2 - 1
            val cutoff = 0.02 + 0.25 * exp(-t * 12)
            y += cutoff * (saw - y)
            b[i] = (y * exp(-t * 4) + sin(2 * PI * 55 * t) * 0.4 * exp(-t * 5)).toFloat()
        }
        return b
    }

    /** Karplus-Strong gezupfte Saite (A3) */
    fun pluck(): FloatArray {
        val b = buf(1.2)
        val period = (SR / 220.0).toInt()
        val ring = DoubleArray(period) { noise() }
        var idx = 0
        for (i in b.indices) {
            val next = (idx + 1) % period
            val v = ring[idx]
            ring[idx] = 0.996 * 0.5 * (v + ring[next])
            b[i] = v.toFloat()
            idx = next
        }
        return b
    }
}
