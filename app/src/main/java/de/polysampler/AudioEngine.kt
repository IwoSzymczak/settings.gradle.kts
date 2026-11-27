package de.polysampler

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.max
import kotlin.math.tanh

/**
 * Sample-genaue Wiedergabe: Alle Ebenen teilen einen Zyklus (beats Schläge bei bpm).
 * Jede Ebene teilt diesen Zyklus in ihre eigene Anzahl Schritte -> Polyrhythmen.
 */
class AudioEngine {
    class Layer(val steps: Int, val pattern: IntArray, val gain: Float, val rate: Float, val sound: String)

    private class Voice(val data: FloatArray, var pos: Double, val rate: Double, val gain: Float, var delay: Int)

    @Volatile var layers: Array<Layer> = emptyArray()
    @Volatile var bpm = 96f
    @Volatile var beats = 4
    @Volatile var playing = false
        private set
    /** Position im Zyklus 0..1 (für die Anzeige) */
    @Volatile var phase = 0.0
        private set
    /** Zeitpunkt (System.nanoTime) des letzten Treffers je Ebene */
    val lastHit = LongArray(MAX_TRACKS)
    /** ungefähre Ausgabelatenz in Sekunden, um die Anzeige zu synchronisieren */
    @Volatile var latencySec = 0.0
        private set

    private val previews = ConcurrentLinkedQueue<Voice>()
    private val lastKey = LongArray(MAX_TRACKS) { -1L }
    private var cycle = 0L
    @Volatile private var resetRequested = false
    @Volatile private var running = false
    private var thread: Thread? = null

    fun start() {
        if (running) return
        running = true
        thread = Thread({ loop() }, "PolySamplerAudio").apply { start() }
    }

    fun shutdown() {
        running = false
        thread?.join(500)
        thread = null
    }

    fun play() { resetRequested = true; playing = true }
    fun stop() { playing = false }

    fun preview(sound: String, gain: Float, rate: Float) {
        val d = SoundBank.get(sound) ?: return
        previews.add(Voice(d, 0.0, rate.toDouble(), gain, 0))
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val frames = 256
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val bufBytes = max(minBuf, frames * 4 * 4)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(SR)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        latencySec = (bufBytes / 4).toDouble() / SR
        track.play()

        val buf = FloatArray(frames)
        val voices = ArrayList<Voice>()

        while (running) {
            java.util.Arrays.fill(buf, 0f)
            while (true) { val v = previews.poll() ?: break; voices.add(v) }

            if (resetRequested) {
                resetRequested = false
                phase = 0.0; cycle = 0; lastKey.fill(-1L)
            }

            if (playing) {
                val ls = layers
                val cycleLen = beats * 60.0 / bpm * SR
                val inc = 1.0 / cycleLen
                var ph = phase
                for (f in 0 until frames) {
                    for (li in ls.indices) {
                        if (li >= MAX_TRACKS) break
                        val l = ls[li]
                        if (l.steps <= 0) continue
                        val idx = (ph * l.steps).toInt().coerceIn(0, l.steps - 1)
                        val key = cycle * 64 + idx
                        if (key != lastKey[li]) {
                            lastKey[li] = key
                            val v = l.pattern[idx]
                            if (v != STEP_OFF && l.gain > 0f) {
                                val d = SoundBank.get(l.sound)
                                if (d != null) {
                                    val vel = when (v) { STEP_ACCENT -> 1f; STEP_GHOST -> 0.3f; else -> 0.7f }
                                    voices.add(Voice(d, 0.0, l.rate.toDouble(), l.gain * vel, f))
                                    lastHit[li] = System.nanoTime()
                                }
                            }
                        }
                    }
                    ph += inc
                    if (ph >= 1.0) { ph -= 1.0; cycle++ }
                }
                phase = ph
            }

            // Mischen
            val it = voices.iterator()
            while (it.hasNext()) {
                val v = it.next()
                val d = v.data
                val last = d.size - 1
                var f = v.delay
                v.delay = 0
                while (f < frames) {
                    val p = v.pos
                    val i = p.toInt()
                    if (i >= last) break
                    val fr = (p - i).toFloat()
                    buf[f] += (d[i] + (d[i + 1] - d[i]) * fr) * v.gain
                    v.pos = p + v.rate
                    f++
                }
                if (v.pos.toInt() >= last) it.remove()
            }
            while (voices.size > 64) voices.removeAt(0)

            for (f in 0 until frames) buf[f] = tanh(buf[f] * 0.9f)
            track.write(buf, 0, frames, AudioTrack.WRITE_BLOCKING)
        }
        track.stop()
        track.release()
    }
}
