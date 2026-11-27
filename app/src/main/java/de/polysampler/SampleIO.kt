package de.polysampler

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaRecorder
import android.net.Uri
import android.provider.OpenableColumns
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

class FloatBuf(cap: Int = 44100) {
    private var a = FloatArray(max(cap, 16))
    var size = 0
        private set

    fun add(v: Float) { ensure(size + 1); a[size++] = v }
    fun add(src: FloatArray, n: Int) { ensure(size + n); System.arraycopy(src, 0, a, size, n); size += n }
    private fun ensure(c: Int) {
        if (c > a.size) { var s = a.size; while (s < c) s *= 2; a = a.copyOf(s) }
    }
    fun toArray(): FloatArray = a.copyOf(size)
}

object SampleLoader {
    private const val MAX_SECONDS = 30

    /** Dekodiert eine beliebige Audiodatei (wav, mp3, ogg, m4a, flac …) zu Mono 44,1 kHz Float. */
    fun decode(ctx: Context, uri: Uri): FloatArray {
        val ex = MediaExtractor()
        ex.setDataSource(ctx, uri, null)
        var trackIdx = -1
        for (i in 0 until ex.trackCount) {
            val mime = ex.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) { trackIdx = i; break }
        }
        if (trackIdx < 0) { ex.release(); throw IllegalArgumentException("Keine Audiospur gefunden") }
        ex.selectTrack(trackIdx)
        val fmt = ex.getTrackFormat(trackIdx)
        val mime = fmt.getString(MediaFormat.KEY_MIME)!!
        var sr = fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var ch = fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var pcmFloat = false

        val codec = MediaCodec.createDecoderByType(mime)
        codec.configure(fmt, null, null, 0)
        codec.start()

        val out = FloatBuf()
        val info = MediaCodec.BufferInfo()
        var inEos = false
        var outEos = false
        var idle = 0
        try {
            while (!outEos && idle < 2000) {
                if (!inEos) {
                    val ii = codec.dequeueInputBuffer(10_000)
                    if (ii >= 0) {
                        val ib = codec.getInputBuffer(ii)!!
                        val n = ex.readSampleData(ib, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(ii, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            inEos = true
                        } else {
                            codec.queueInputBuffer(ii, 0, n, ex.sampleTime, 0)
                            ex.advance()
                        }
                    }
                }
                val oi = codec.dequeueOutputBuffer(info, 10_000)
                when {
                    oi >= 0 -> {
                        idle = 0
                        val ob = codec.getOutputBuffer(oi)!!
                        ob.position(info.offset)
                        ob.limit(info.offset + info.size)
                        ob.order(ByteOrder.nativeOrder())
                        val channels = max(1, ch)
                        if (pcmFloat) {
                            val fb = ob.asFloatBuffer()
                            val n = fb.remaining()
                            val tmp = FloatArray(n); fb.get(tmp)
                            var k = 0
                            while (k + channels <= n) {
                                var s = 0f
                                for (c in 0 until channels) s += tmp[k + c]
                                out.add(s / channels); k += channels
                            }
                        } else {
                            val sb = ob.asShortBuffer()
                            val n = sb.remaining()
                            val tmp = ShortArray(n); sb.get(tmp)
                            var k = 0
                            while (k + channels <= n) {
                                var s = 0f
                                for (c in 0 until channels) s += tmp[k + c] / 32768f
                                out.add(s / channels); k += channels
                            }
                        }
                        codec.releaseOutputBuffer(oi, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outEos = true
                        if (out.size > sr * MAX_SECONDS) outEos = true
                    }
                    oi == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        sr = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        ch = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        if (f.containsKey(MediaFormat.KEY_PCM_ENCODING))
                            pcmFloat = f.getInteger(MediaFormat.KEY_PCM_ENCODING) == AudioFormat.ENCODING_PCM_FLOAT
                    }
                    else -> idle++
                }
            }
        } finally {
            try { codec.stop() } catch (_: Exception) { }
            codec.release()
            ex.release()
        }
        val raw = out.toArray()
        if (raw.isEmpty()) throw IllegalStateException("Datei enthält keine Audiodaten")
        return resample(raw, sr)
    }

    fun resample(d: FloatArray, fromSr: Int): FloatArray {
        if (fromSr == SR || fromSr <= 0) return d
        val ratio = fromSr.toDouble() / SR
        val n = (d.size / ratio).toInt()
        return FloatArray(n) { i ->
            val p = i * ratio
            val k = p.toInt()
            if (k + 1 >= d.size) d[d.size - 1]
            else d[k] + (d[k + 1] - d[k]) * (p - k).toFloat()
        }
    }

    /** Stille am Anfang/Ende abschneiden, normalisieren und kurz ein-/ausblenden. */
    fun trimAndNormalize(d: FloatArray): FloatArray {
        if (d.isEmpty()) return d
        var peak = 0f
        for (x in d) peak = max(peak, abs(x))
        if (peak < 1e-4f) return FloatArray(0)
        val thrStart = peak * 0.08f
        val thrEnd = peak * 0.02f
        var s = d.indexOfFirst { abs(it) > thrStart }
        var e = d.indexOfLast { abs(it) > thrEnd }
        s = max(0, s - 220)
        e = minOf(d.size - 1, e + 2000)
        if (e <= s) return FloatArray(0)
        val out = d.copyOfRange(s, e + 1)
        val g = 0.95f / peak
        for (i in out.indices) out[i] *= g
        val fi = minOf(64, out.size)
        for (i in 0 until fi) out[i] *= i / fi.toFloat()
        val fo = minOf(512, out.size)
        for (i in 0 until fo) out[out.size - 1 - i] *= i / fo.toFloat()
        return out
    }

    fun displayName(ctx: Context, uri: Uri): String {
        var n: String? = null
        try {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
                if (it.moveToFirst()) n = it.getString(0)
            }
        } catch (_: Exception) { }
        val s = n ?: "Sample"
        val dot = s.lastIndexOf('.')
        return (if (dot > 0) s.substring(0, dot) else s).take(24)
    }
}

/** Nimmt vom Mikrofon auf (Mono, 44,1 kHz, max. 20 s). */
class Recorder {
    private var ar: AudioRecord? = null
    private var th: Thread? = null
    @Volatile private var running = false
    private val data = FloatBuf(SR * 2)
    @Volatile var level = 0f
        private set
    @Volatile var frames = 0
        private set

    @SuppressLint("MissingPermission")
    fun start() {
        val min = AudioRecord.getMinBufferSize(SR, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        val r = AudioRecord(MediaRecorder.AudioSource.MIC, SR, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_FLOAT, max(min, 8192))
        if (r.state != AudioRecord.STATE_INITIALIZED) {
            r.release(); throw IllegalStateException("Mikrofon nicht verfügbar")
        }
        ar = r
        r.startRecording()
        running = true
        th = Thread {
            val b = FloatArray(1024)
            while (running) {
                val n = r.read(b, 0, b.size, AudioRecord.READ_BLOCKING)
                if (n > 0) {
                    synchronized(data) { data.add(b, n) }
                    var m = 0f
                    for (k in 0 until n) m = max(m, abs(b[k]))
                    level = m
                    frames += n
                    if (frames > SR * 20) running = false
                }
            }
        }.also { it.start() }
    }

    fun stop(): FloatArray {
        running = false
        th?.join(1000)
        try { ar?.stop() } catch (_: Exception) { }
        ar?.release()
        ar = null
        val raw = synchronized(data) { data.toArray() }
        return SampleLoader.trimAndNormalize(raw)
    }
}

object Storage {
    private const val PREFS = "polysampler"

    fun projectName(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("project", null)

    fun setProjectName(ctx: Context, name: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("project", name).apply()
    }

    fun save(ctx: Context, song: Song) {
        val o = song.toJson()
        o.put("samples", JSONArray().apply {
            SoundBank.userIds.forEach { put(JSONObject().put("id", it).put("name", SoundBank.name(it))) }
        })
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("song", o.toString()).apply()
    }

    fun load(ctx: Context, song: Song) {
        val s = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("song", null) ?: return
        try {
            val o = JSONObject(s)
            val samples = o.optJSONArray("samples")
            if (samples != null) for (i in 0 until samples.length()) {
                val so = samples.getJSONObject(i)
                SoundBank.loadUser(ctx, so.getString("id"), so.optString("name", "Sample"))
            }
            song.fromJson(o)
        } catch (_: Exception) { }
    }
}
