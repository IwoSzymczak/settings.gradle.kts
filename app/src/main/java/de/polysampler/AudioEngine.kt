package de.polysampler

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Process
import kotlin.math.max

/** Echtzeit-Ausgabe: lässt den Renderer laufen und schreibt Stereo in einen AudioTrack. */
class AudioEngine {
    val r = Renderer()

    val playing: Boolean get() = r.playing
    /** ungefähre Ausgabelatenz in Sekunden, um die Anzeige zu synchronisieren */
    @Volatile var latencySec = 0.0
        private set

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

    fun play() { r.requestReset(); r.playing = true }
    fun stop() { r.playing = false }
    fun preview(sound: String, gain: Float, rate: Float) = r.preview(sound, gain, rate)

    /** Abspielposition in Zyklen (seit Start), um die Latenz korrigiert. */
    fun position(cycleSec: Double): Double {
        val p = r.cycle + r.phase - latencySec / cycleSec
        return if (p < 0) 0.0 else p
    }

    private fun loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val minBuf = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val bufBytes = max(minBuf, BLOCK * 8 * 4)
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
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
        latencySec = (bufBytes / 8).toDouble() / SR
        track.play()

        val bl = FloatArray(BLOCK)
        val br = FloatArray(BLOCK)
        val inter = FloatArray(BLOCK * 2)
        while (running) {
            r.process(bl, br, BLOCK)
            for (i in 0 until BLOCK) { inter[2 * i] = bl[i]; inter[2 * i + 1] = br[i] }
            track.write(inter, 0, BLOCK * 2, AudioTrack.WRITE_BLOCKING)
        }
        track.stop()
        track.release()
    }
}
