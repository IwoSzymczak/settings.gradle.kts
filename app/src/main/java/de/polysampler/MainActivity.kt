package de.polysampler

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : Activity() {
    val song = Song()
    lateinit var engine: AudioEngine
    var selected = 0

    private lateinit var circle: CircleView
    private lateinit var tracksBox: LinearLayout
    private lateinit var playBtn: TextView
    private lateinit var bpmText: TextView
    private lateinit var beatsText: TextView
    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { Storage.save(this, song) }
    private val taps = ArrayList<Long>()
    private var pendingTrack = -1

    companion object {
        const val BG = 0xFF101016.toInt()
        const val CARD = 0xFF1B1B24.toInt()
        const val CARD_SEL = 0xFF262633.toInt()
        const val BTN = 0xFF2E2E3C.toInt()
        const val GREEN = 0xFF2F8F4E.toInt()
        const val RED = 0xFFB33A3A.toInt()
        const val GOLD = 0xFFB8921E.toInt()
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val REQ_IMPORT = 11
        const val REQ_MIC = 12
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SoundBank.initBuiltins()
        Storage.load(this, song)
        if (song.tracks.isEmpty()) Presets.default(song)
        engine = AudioEngine()
        pushToEngine()
        engine.start()
        setContentView(buildUi())
    }

    override fun onPause() {
        super.onPause()
        Storage.save(this, song)
    }

    override fun onDestroy() {
        engine.shutdown()
        super.onDestroy()
    }

    // ---------- kleine UI-Helfer ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun btn(text: String, color: Int = BTN, onClick: () -> Unit): TextView = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        textSize = 15f
        gravity = Gravity.CENTER
        setPadding(dp(8), dp(7), dp(8), dp(7))
        minWidth = dp(36)
        maxLines = 1
        background = RippleDrawable(
            ColorStateList.valueOf(0x55FFFFFF),
            GradientDrawable().apply { cornerRadius = dp(10).toFloat(); setColor(color) },
            null
        )
        setOnClickListener { onClick() }
    }

    private fun label(text: String, size: Float = 12f, color: Int = 0xFFA0A0B0.toInt()) = TextView(this).apply {
        this.text = text
        textSize = size
        setTextColor(color)
        setPadding(dp(4), 0, dp(4), 0)
        maxLines = 1
    }

    private fun value(text: String, minW: Int = 28) = label(text, 15f, Color.WHITE).apply {
        minWidth = dp(minW); gravity = Gravity.CENTER
    }

    private fun hrow() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun lp(w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, ml: Int = 0, mt: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { leftMargin = dp(ml); topMargin = dp(mt) }

    private fun spacer() = View(this)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)

    // ---------- Aufbau ----------

    private fun buildUi(): View {
        val scroll = ScrollView(this).apply { setBackgroundColor(BG); clipToPadding = false }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(32))
        }
        scroll.addView(col)

        val head = hrow()
        head.addView(TextView(this).apply {
            text = "PolySampler"; textSize = 21f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        })
        head.addView(spacer(), lp(0, 1, 1f))
        playBtn = btn("▶  Play", GREEN) { togglePlay() }.apply { textSize = 17f; setPadding(dp(16), dp(8), dp(16), dp(8)) }
        head.addView(playBtn)
        col.addView(head, lp(MATCH))

        val tempo = hrow()
        tempo.addView(label("Tempo"), lp(w = dp(64)))
        tempo.addView(btn("−") { setBpm(song.bpm - 1) }.apply { setOnLongClickListener { setBpm(song.bpm - 10); true } })
        bpmText = value("", 84)
        tempo.addView(bpmText)
        tempo.addView(btn("+") { setBpm(song.bpm + 1) }.apply { setOnLongClickListener { setBpm(song.bpm + 10); true } })
        tempo.addView(btn("Tap") { tap() }, lp(ml = 8))
        col.addView(tempo, lp(MATCH, mt = 10))

        val cyc = hrow()
        cyc.addView(label("Kreis ="), lp(w = dp(64)))
        cyc.addView(btn("−") { setBeats(song.beats - 1) })
        beatsText = value("", 84)
        cyc.addView(beatsText)
        cyc.addView(btn("+") { setBeats(song.beats + 1) })
        col.addView(cyc, lp(MATCH, mt = 6))

        circle = CircleView(this)
        col.addView(circle, lp(MATCH, mt = 6))

        tracksBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(tracksBox, lp(MATCH))

        col.addView(btn("+  Spur hinzufügen") { addTrack() }.apply { setPadding(dp(8), dp(12), dp(8), dp(12)) }, lp(MATCH, mt = 12))
        col.addView(btn("Beispiel-Pattern laden") { loadPreset() }, lp(MATCH, mt = 8))
        col.addView(label(
            "Kreis antippen: Schritt an/aus · lang drücken: Betonung → Ghost → normal.\n" +
            "Jede Spur ist ein Ring mit eigener Schrittzahl – alle Ringe laufen in derselben Zeit herum, " +
            "so entstehen Polyrhythmen (z. B. 4 gegen 3 gegen 5).\n" +
            "Spurname lang drücken = umbenennen. Eigene Samples: ♪-Knopf → Datei oder Aufnahme.",
            12f
        ).apply { maxLines = 12; setLineSpacing(0f, 1.25f) }, lp(MATCH, mt = 14))

        updateHeader()
        rebuildTracks()

        scroll.setOnApplyWindowInsetsListener { v, ins -> applyInsets(v, ins); ins }
        return scroll
    }

    @Suppress("DEPRECATION")
    private fun applyInsets(v: View, ins: WindowInsets) {
        if (Build.VERSION.SDK_INT >= 30) {
            val s = ins.getInsets(WindowInsets.Type.systemBars())
            v.setPadding(s.left, s.top, s.right, s.bottom)
        } else {
            v.setPadding(ins.systemWindowInsetLeft, ins.systemWindowInsetTop,
                ins.systemWindowInsetRight, ins.systemWindowInsetBottom)
        }
    }

    private fun rebuildTracks() {
        tracksBox.removeAllViews()
        song.tracks.forEachIndexed { i, t -> tracksBox.addView(trackCard(i, t), lp(MATCH, mt = 10)) }
    }

    private fun trackCard(i: Int, t: Track): View {
        val color = TRACK_COLORS[t.colorIdx % TRACK_COLORS.size]
        val sel = i == selected
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (sel) CARD_SEL else CARD)
                if (sel) setStroke(dp(2), color)
            }
            setOnClickListener { select(i) }
        }

        // Zeile 1: Name, Sound, Mute/Solo, Löschen
        val a = hrow()
        a.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        }, lp(dp(14), dp(14)))
        a.addView(TextView(this).apply {
            text = t.name; setTextColor(Color.WHITE); textSize = 16f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(6), dp(4), dp(6)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { select(i) }
            setOnLongClickListener { rename(i); true }
        }, lp(0, WRAP, 1f))
        a.addView(btn("♪ " + SoundBank.name(t.soundId)) { pickSound(i) }.apply {
            ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(124); textSize = 13f
        })
        a.addView(btn("M", if (t.muted) RED else BTN) { t.muted = !t.muted; changed() }, lp(ml = 4))
        a.addView(btn("S", if (t.solo) GOLD else BTN) { t.solo = !t.solo; changed() }, lp(ml = 4))
        a.addView(btn("✕") { removeTrack(i) }, lp(ml = 4))
        card.addView(a, lp(MATCH))

        // Zeile 2: Schritte & Treffer (euklidisch)
        val b = hrow()
        b.addView(label("Schritte"))
        b.addView(btn("−") { t.setSteps(t.steps - 1); select(i, false); changed() })
        b.addView(value("${t.steps}"))
        b.addView(btn("+") { t.setSteps(t.steps + 1); select(i, false); changed() })
        b.addView(spacer(), lp(0, 1, 1f))
        b.addView(label("Treffer"))
        b.addView(btn("−") { t.euclid(t.pulses() - 1); select(i, false); changed() })
        b.addView(value("${t.pulses()}"))
        b.addView(btn("+") { t.euclid(t.pulses() + 1); select(i, false); changed() })
        card.addView(b, lp(MATCH, mt = 6))

        // Zeile 3: Drehen, Zufall, Leeren
        val c = hrow()
        c.addView(btn("◀") { t.rotate(-1); select(i, false); changed() })
        c.addView(label("Drehen"))
        c.addView(btn("▶") { t.rotate(1); select(i, false); changed() })
        c.addView(spacer(), lp(0, 1, 1f))
        c.addView(btn("Zufall") { t.randomize(); select(i, false); changed() })
        c.addView(btn("Leeren") { t.clear(); select(i, false); changed() }, lp(ml = 6))
        card.addView(c, lp(MATCH, mt = 6))

        // Zeile 4: Lautstärke
        val d = hrow()
        d.addView(label("Lautst."), lp(w = dp(76)))
        d.addView(seek(color, 100, (t.volume * 100).roundToInt(), { p ->
            t.volume = p / 100f; pushToEngine(); scheduleSave()
        }, { if (!engine.playing) previewTrack(t) }), lp(0, WRAP, 1f))
        card.addView(d, lp(MATCH, mt = 4))

        // Zeile 5: Tonhöhe
        val e = hrow()
        val pitchLabel = label(pitchText(t.pitch))
        e.addView(pitchLabel, lp(w = dp(76)))
        e.addView(seek(color, 48, t.pitch + 24, { p ->
            t.pitch = p - 24; pitchLabel.text = pitchText(t.pitch); pushToEngine(); scheduleSave()
        }, { if (!engine.playing) previewTrack(t) }), lp(0, WRAP, 1f))
        card.addView(e, lp(MATCH))

        return card
    }

    private fun pitchText(p: Int) = "Ton " + (if (p > 0) "+$p" else "$p")

    private fun seek(color: Int, max: Int, progress: Int, onChange: (Int) -> Unit, onStop: () -> Unit) =
        SeekBar(this).apply {
            this.max = max
            this.progress = progress
            progressTintList = ColorStateList.valueOf(color)
            thumbTintList = ColorStateList.valueOf(color)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { if (fromUser) onChange(p) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { onStop() }
            })
        }

    // ---------- Zustand ----------

    private fun pushToEngine() {
        val anySolo = song.tracks.any { it.solo }
        engine.layers = song.tracks.map { t ->
            val audible = !t.muted && (!anySolo || t.solo)
            AudioEngine.Layer(t.steps, t.pattern.copyOf(), if (audible) t.volume else 0f,
                2f.pow(t.pitch / 12f), t.soundId)
        }.toTypedArray()
        engine.bpm = song.bpm
        engine.beats = song.beats
    }

    private fun changed() {
        pushToEngine()
        rebuildTracks()
        circle.invalidate()
        scheduleSave()
    }

    private fun scheduleSave() {
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 800)
    }

    private fun select(i: Int, rebuild: Boolean = true) {
        if (selected == i) return
        selected = i
        if (rebuild) { rebuildTracks(); circle.invalidate() }
    }

    private fun updateHeader() {
        bpmText.text = "${song.bpm.roundToInt()} BPM"
        beatsText.text = "${song.beats} Schläge"
    }

    private fun previewTrack(t: Track) = engine.preview(t.soundId, t.volume * 0.8f, 2f.pow(t.pitch / 12f))

    fun onStepTap(ti: Int, j: Int, long: Boolean) {
        val t = song.tracks.getOrNull(ti) ?: return
        t.pattern[j] = if (long) {
            when (t.pattern[j]) { STEP_ACCENT -> STEP_GHOST; STEP_GHOST -> STEP_ON; else -> STEP_ACCENT }
        } else {
            if (t.pattern[j] == STEP_OFF) STEP_ON else STEP_OFF
        }
        if (!engine.playing && t.pattern[j] != STEP_OFF) previewTrack(t)
        selected = ti
        changed()
    }

    private fun togglePlay() {
        if (engine.playing) {
            engine.stop()
            playBtn.text = "▶  Play"
            (playBtn.background as? RippleDrawable)?.let { (it.getDrawable(0) as? GradientDrawable)?.setColor(GREEN) }
        } else {
            pushToEngine()
            engine.play()
            playBtn.text = "■  Stop"
            (playBtn.background as? RippleDrawable)?.let { (it.getDrawable(0) as? GradientDrawable)?.setColor(RED) }
        }
        circle.invalidate()
    }

    private fun setBpm(v: Float) {
        song.bpm = v.roundToInt().toFloat().coerceIn(20f, 300f)
        updateHeader(); pushToEngine(); circle.invalidate(); scheduleSave()
    }

    private fun setBeats(v: Int) {
        song.beats = v.coerceIn(1, 16)
        updateHeader(); pushToEngine(); circle.invalidate(); scheduleSave()
    }

    private fun tap() {
        val now = SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        if (taps.size > 6) taps.removeAt(0)
        if (taps.size >= 2) {
            val avg = (taps.last() - taps.first()).toFloat() / (taps.size - 1)
            if (avg > 0) setBpm(60000f / avg)
        }
    }

    private fun addTrack() {
        if (song.tracks.size >= MAX_TRACKS) { toast("Maximal $MAX_TRACKS Spuren"); return }
        val used = song.tracks.map { it.colorIdx % TRACK_COLORS.size }.toSet()
        val ci = (0 until TRACK_COLORS.size).firstOrNull { it !in used } ?: 0
        val snd = SoundBank.builtIns[(song.tracks.size * 3) % SoundBank.builtIns.size].first
        val t = Track(SoundBank.name(snd), snd, 6, ci).apply { pattern[0] = STEP_ON }
        song.tracks.add(t)
        selected = song.tracks.size - 1
        changed()
    }

    private fun removeTrack(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        dialog().setTitle("Spur „${t.name}“ löschen?")
            .setPositiveButton("Löschen") { _, _ ->
                song.tracks.removeAt(i)
                selected = selected.coerceAtMost(song.tracks.size - 1).coerceAtLeast(0)
                changed()
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun loadPreset() {
        dialog().setTitle("Beispiel laden?")
            .setMessage("Die aktuellen Spuren werden ersetzt.")
            .setPositiveButton("Laden") { _, _ -> Presets.default(song); selected = 0; updateHeader(); changed() }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun rename(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        val input = EditText(this).apply {
            setText(t.name); setSelection(t.name.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS
            setTextColor(Color.WHITE)
        }
        val wrap = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, lp(MATCH)) }
        dialog().setTitle("Spur umbenennen").setView(wrap)
            .setPositiveButton("OK") { _, _ ->
                val n = input.text.toString().trim()
                if (n.isNotEmpty()) { t.name = n.take(24); changed() }
            }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    // ---------- Sampler: Sounds wählen, importieren, aufnehmen ----------

    private fun pickSound(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        select(i)
        val ids = SoundBank.allIds()
        val labels = ids.map { id ->
            (if (id.startsWith("file:")) "★ " else "") + SoundBank.name(id) + (if (id == t.soundId) "  ✓" else "")
        } + listOf("📁  Datei importieren …", "🎙  Mikrofon-Aufnahme …", "🗑  Eigenes Sample löschen …")
        dialog().setTitle("Sound für „${t.name}“")
            .setItems(labels.toTypedArray()) { _, w ->
                when {
                    w < ids.size -> assignSound(i, ids[w])
                    w == ids.size -> importFile(i)
                    w == ids.size + 1 -> record(i)
                    else -> deleteSampleDialog()
                }
            }
            .show()
    }

    private fun assignSound(i: Int, id: String) {
        val t = song.tracks.getOrNull(i) ?: return
        // Name automatisch mitziehen, wenn die Spur noch wie ihr Sound heißt
        if (t.name == SoundBank.name(t.soundId)) t.name = SoundBank.name(id)
        t.soundId = id
        previewTrack(t)
        changed()
    }

    private fun deleteSampleDialog() {
        val ids = SoundBank.userIds.toList()
        if (ids.isEmpty()) { toast("Keine eigenen Samples vorhanden"); return }
        dialog().setTitle("Sample löschen")
            .setItems(ids.map { SoundBank.name(it) }.toTypedArray()) { _, w ->
                val id = ids[w]
                song.tracks.filter { it.soundId == id }.forEach { it.soundId = "kick" }
                SoundBank.deleteUser(this, id)
                changed()
            }
            .show()
    }

    @Suppress("DEPRECATION")
    private fun importFile(i: Int) {
        pendingTrack = i
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "audio/*"
        }
        try {
            startActivityForResult(intent, REQ_IMPORT)
        } catch (e: Exception) {
            toast("Kein Dateimanager gefunden")
        }
    }

    @Deprecated("Activity-API")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQ_IMPORT || resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        val ti = pendingTrack
        toast("Sample wird geladen …")
        Thread {
            try {
                val pcm = SampleLoader.decode(this, uri)
                val name = SampleLoader.displayName(this, uri)
                val id = SoundBank.addUser(this, name, pcm)
                runOnUiThread { assignSound(ti, id); Storage.save(this, song) }
            } catch (e: Exception) {
                runOnUiThread { toast("Konnte Datei nicht laden: ${e.message}") }
            }
        }.start()
    }

    private fun record(i: Int) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingTrack = i
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
            return
        }
        startRecording(i)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) startRecording(pendingTrack)
            else toast("Ohne Mikrofon-Erlaubnis keine Aufnahme")
        }
    }

    private fun startRecording(i: Int) {
        val rec = Recorder()
        try { rec.start() } catch (e: Exception) { toast(e.message ?: "Aufnahme fehlgeschlagen"); return }

        val status = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 18f; setPadding(dp(24), dp(16), dp(24), dp(8))
        }
        val meter = View(this).apply { setBackgroundColor(0xFFFF5C5C.toInt()) }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(status)
            addView(meter, LinearLayout.LayoutParams(dp(4), dp(10)).apply { leftMargin = dp(24); bottomMargin = dp(12) })
        }
        val maxW = resources.displayMetrics.widthPixels - dp(120)
        var done = false
        val tick = object : Runnable {
            override fun run() {
                if (done) return
                status.text = "● Aufnahme  %.1f s".format(rec.frames / SR.toFloat())
                meter.layoutParams = (meter.layoutParams as LinearLayout.LayoutParams).apply {
                    width = dp(4) + (maxW * rec.level.coerceIn(0f, 1f)).toInt()
                }
                handler.postDelayed(this, 50)
            }
        }
        dialog().setTitle("Mikrofon-Aufnahme")
            .setView(box)
            .setCancelable(false)
            .setPositiveButton("Stopp & übernehmen") { _, _ ->
                done = true
                val pcm = rec.stop()
                if (pcm.size < SR / 50) toast("Aufnahme zu leise oder zu kurz")
                else {
                    val n = SoundBank.userIds.count { SoundBank.name(it).startsWith("Aufnahme") } + 1
                    val id = SoundBank.addUser(this, "Aufnahme $n", pcm)
                    assignSound(i, id)
                    Storage.save(this, song)
                }
            }
            .setNegativeButton("Verwerfen") { _, _ -> done = true; rec.stop() }
            .show()
        handler.post(tick)
    }
}
