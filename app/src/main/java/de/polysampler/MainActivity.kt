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
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.roundToInt

class MainActivity : Activity() {
    val song = Song()
    lateinit var engine: AudioEngine
    var selected = 0

    private var projectName: String? = null
    private var dirty = false
    private var showingMixer = false

    private lateinit var titleText: TextView
    private lateinit var playBtn: TextView
    private lateinit var tabSeq: TextView
    private lateinit var tabMix: TextView
    private lateinit var seqScroll: ScrollView
    private lateinit var mixScroll: ScrollView
    private lateinit var mixerRow: LinearLayout
    private lateinit var circle: CircleView
    private lateinit var tracksBox: LinearLayout
    private lateinit var bpmText: TextView
    private lateinit var beatsText: TextView
    private val faders = ArrayList<Pair<Int, FaderView>>()

    private val handler = Handler(Looper.getMainLooper())
    private val saveRunnable = Runnable { Storage.save(this, song) }
    private val taps = ArrayList<Long>()
    private var pendingTrack = -1
    private var pendingExportSeamless = true

    private val meterTick = object : Runnable {
        override fun run() {
            if (!showingMixer) return
            val pk = engine.r.peaks
            for ((idx, f) in faders) { f.pushLevel(pk[idx]); pk[idx] = 0f }
            handler.postDelayed(this, 33)
        }
    }

    companion object {
        const val BG = 0xFF101016.toInt()
        const val CARD = 0xFF1B1B24.toInt()
        const val CARD_SEL = 0xFF262633.toInt()
        const val BTN = 0xFF2E2E3C.toInt()
        const val GREEN = 0xFF2F8F4E.toInt()
        const val RED = 0xFFB33A3A.toInt()
        const val GOLD = 0xFFB8921E.toInt()
        const val ACCENT = 0xFF1F7F8C.toInt()
        const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
        const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT
        const val REQ_IMPORT = 11
        const val REQ_MIC = 12
        const val REQ_EXPORT = 13
        val SPEEDS = intArrayOf(1, 2, 3, 4, 6, 8)
        val SPEED_LABELS = arrayOf("1", "½", "⅓", "¼", "⅙", "⅛")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SoundBank.initBuiltins()
        Storage.load(this, song)
        projectName = Storage.projectName(this)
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

    // ---------- UI-Helfer ----------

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

    private fun setBtnColor(v: TextView, color: Int) {
        ((v.background as? RippleDrawable)?.getDrawable(0) as? GradientDrawable)?.setColor(color)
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

    private fun vcol() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

    private fun lp(w: Int = WRAP, h: Int = WRAP, weight: Float = 0f, ml: Int = 0, mt: Int = 0) =
        LinearLayout.LayoutParams(w, h, weight).apply { leftMargin = dp(ml); topMargin = dp(mt) }

    private fun spacer() = View(this)

    private fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private fun dialog() = AlertDialog.Builder(this, android.R.style.Theme_Material_Dialog_Alert)

    private fun colorOf(t: Track) = TRACK_COLORS[t.colorIdx % TRACK_COLORS.size]

    private fun askText(title: String, initial: String, onOk: (String) -> Unit) {
        val input = EditText(this).apply {
            setText(initial); setSelection(initial.length)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setTextColor(Color.WHITE)
        }
        val wrap = LinearLayout(this).apply { setPadding(dp(20), dp(8), dp(20), 0); addView(input, lp(MATCH)) }
        dialog().setTitle(title).setView(wrap)
            .setPositiveButton("OK") { _, _ -> val n = input.text.toString().trim(); if (n.isNotEmpty()) onOk(n) }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun confirm(title: String, msg: String?, yes: String, onYes: () -> Unit) {
        val b = dialog().setTitle(title).setPositiveButton(yes) { _, _ -> onYes() }.setNegativeButton("Abbrechen", null)
        if (msg != null) b.setMessage(msg)
        b.show()
    }

    /** Auswahl-Knöpfe nebeneinander; gibt die Knöpfe zurück. */
    private fun chips(labels: Array<String>, sel: Int, onSel: (Int) -> Unit): LinearLayout {
        val row = hrow()
        val views = ArrayList<TextView>()
        labels.forEachIndexed { i, s ->
            val b = btn(s, if (i == sel) ACCENT else BTN) {
                views.forEachIndexed { k, v -> setBtnColor(v, if (k == i) ACCENT else BTN) }
                onSel(i)
            }
            views.add(b)
            row.addView(b, lp(0, WRAP, 1f, ml = if (i == 0) 0 else 4))
        }
        return row
    }

    // ---------- Aufbau ----------

    private fun buildUi(): View {
        val root = vcol().apply { setBackgroundColor(BG) }

        val head = hrow().apply { setPadding(dp(12), dp(8), dp(12), 0) }
        titleText = TextView(this).apply {
            textSize = 19f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { menu() }
        }
        head.addView(titleText, lp(0, WRAP, 1f))
        head.addView(btn("☰") { menu() }, lp(ml = 6))
        playBtn = btn("▶  Play", GREEN) { togglePlay() }.apply { textSize = 16f; setPadding(dp(14), dp(8), dp(14), dp(8)) }
        head.addView(playBtn, lp(ml = 6))
        root.addView(head, lp(MATCH))

        val tabs = hrow().apply { setPadding(dp(12), dp(8), dp(12), dp(4)) }
        tabSeq = btn("Sequencer", ACCENT) { showMixer(false) }
        tabMix = btn("Mixer") { showMixer(true) }
        tabs.addView(tabSeq, lp(0, WRAP, 1f))
        tabs.addView(tabMix, lp(0, WRAP, 1f, ml = 6))
        tabs.addView(btn("⟲ Resample", 0xFF7A3FC0.toInt()) { resampleDialog() }, lp(0, WRAP, 1.2f, ml = 6))
        root.addView(tabs, lp(MATCH))

        val content = FrameLayout(this)
        seqScroll = ScrollView(this).apply { addView(buildSequencer()) }
        mixScroll = ScrollView(this).apply { visibility = View.GONE; addView(buildMixerShell()) }
        content.addView(seqScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        content.addView(mixScroll, FrameLayout.LayoutParams(MATCH, MATCH))
        root.addView(content, lp(MATCH, 0, 1f))

        updateTitle()
        updateHeader()
        rebuildTracks()

        root.setOnApplyWindowInsetsListener { v, ins -> applyInsets(v, ins); ins }
        return root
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

    private fun buildSequencer(): View {
        val col = vcol().apply { setPadding(dp(12), dp(4), dp(12), dp(32)) }

        val tempo = hrow()
        tempo.addView(label("Tempo"), lp(w = dp(64)))
        tempo.addView(btn("−") { setBpm(song.bpm - 1) }.apply { setOnLongClickListener { setBpm(song.bpm - 10); true } })
        bpmText = value("", 84)
        tempo.addView(bpmText)
        tempo.addView(btn("+") { setBpm(song.bpm + 1) }.apply { setOnLongClickListener { setBpm(song.bpm + 10); true } })
        tempo.addView(btn("Tap") { tap() }, lp(ml = 8))
        col.addView(tempo, lp(MATCH, mt = 6))

        val cyc = hrow()
        cyc.addView(label("Zyklus ="), lp(w = dp(64)))
        cyc.addView(btn("−") { setBeats(song.beats - 1) })
        beatsText = value("", 84)
        cyc.addView(beatsText)
        cyc.addView(btn("+") { setBeats(song.beats + 1) })
        col.addView(cyc, lp(MATCH, mt = 6))

        circle = CircleView(this)
        col.addView(circle, lp(MATCH, mt = 6))

        val th = hrow()
        th.addView(label("Spuren", 14f, Color.WHITE), lp(0, WRAP, 1f))
        th.addView(btn("Alle zuklappen") {
            val anyOpen = song.tracks.any { it.expanded }
            song.tracks.forEach { it.expanded = !anyOpen }
            rebuildTracks()
        }.apply { textSize = 13f })
        col.addView(th, lp(MATCH, mt = 8))

        tracksBox = vcol()
        col.addView(tracksBox, lp(MATCH))

        col.addView(btn("+  Spur hinzufügen") { addTrack() }.apply { setPadding(dp(8), dp(12), dp(8), dp(12)) }, lp(MATCH, mt = 12))
        col.addView(label(
            "Kreis antippen: Schritt an/aus · lang drücken: Betonung → Ghost → normal.\n" +
            "Jeder Ring ist eine Ebene. „Länge“ = über wie viele Zyklen der Ring läuft.\n" +
            "⟲ Resample nimmt den ganzen hörbaren Loop auf eine neue Spur auf – mit ½, ⅓ … Speed " +
            "wird er langsamer und tiefer, wie eine Bandschleife. Immer wieder resamplen und Neues darüberlegen.",
            12f
        ).apply { maxLines = 14; setLineSpacing(0f, 1.25f) }, lp(MATCH, mt = 14))
        return col
    }

    private fun buildMixerShell(): View {
        val col = vcol().apply { setPadding(dp(8), dp(4), dp(8), dp(24)) }
        val hs = HorizontalScrollView(this)
        mixerRow = hrow().apply { gravity = Gravity.TOP }
        hs.addView(mixerRow)
        col.addView(hs, lp(MATCH))
        col.addView(label(
            "Regler: hoch/runter ziehen · Doppeltipp = Standardwert.\n" +
            "Delay und Hall sind Sends in den Master-Effekt. Master-Delay läuft tempo-synchron (Ping-Pong).",
            12f
        ).apply { maxLines = 6; setLineSpacing(0f, 1.25f) }, lp(MATCH, mt = 10))
        return col
    }

    // ---------- Sequencer: Spurkarten ----------

    private fun rebuildTracks() {
        tracksBox.removeAllViews()
        song.tracks.forEachIndexed { i, t -> tracksBox.addView(trackCard(i, t), lp(MATCH, mt = 8)) }
    }

    private fun trackCard(i: Int, t: Track): View {
        val color = colorOf(t)
        val sel = i == selected
        val card = vcol().apply {
            setPadding(dp(8), dp(6), dp(8), dp(6))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(if (sel) CARD_SEL else CARD)
                if (sel) setStroke(dp(2), color)
            }
        }

        // Kopfzeile (immer sichtbar)
        val a = hrow()
        val toggle = { t.expanded = !t.expanded; selected = i; rebuildTracks(); circle.invalidate() }
        a.addView(label(if (t.expanded) "▾" else "▸", 18f, Color.WHITE).apply { setOnClickListener { toggle() } }, lp(w = dp(24)))
        a.addView(View(this).apply {
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }
        }, lp(dp(12), dp(12)))
        a.addView(TextView(this).apply {
            text = t.name + (if (t.span > 1 || t.rateDiv > 1) "  ×${t.span}" else "")
            setTextColor(Color.WHITE); textSize = 15f; typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(8), dp(8), dp(4), dp(8)); maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            setOnClickListener { toggle() }
            setOnLongClickListener { rename(i); true }
        }, lp(0, WRAP, 1f))
        a.addView(btn("♪ " + SoundBank.name(t.soundId)) { pickSound(i) }.apply {
            ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(112); textSize = 13f
        })
        a.addView(btn("M", if (t.muted) RED else BTN) { t.muted = !t.muted; changed() }, lp(ml = 4))
        a.addView(btn("S", if (t.solo) GOLD else BTN) { t.solo = !t.solo; changed() }, lp(ml = 4))
        card.addView(a, lp(MATCH))
        if (!t.expanded) return card

        // Schritte & Treffer
        val b = hrow()
        b.addView(label("Schritte"))
        b.addView(btn("−") { t.setSteps(t.steps - 1); selected = i; changed() })
        b.addView(value("${t.steps}"))
        b.addView(btn("+") { t.setSteps(t.steps + 1); selected = i; changed() })
        b.addView(spacer(), lp(0, 1, 1f))
        b.addView(label("Treffer"))
        b.addView(btn("−") { t.euclid(t.pulses() - 1); selected = i; changed() })
        b.addView(value("${t.pulses()}"))
        b.addView(btn("+") { t.euclid(t.pulses() + 1); selected = i; changed() })
        card.addView(b, lp(MATCH, mt = 6))

        // Drehen, Zufall, Leeren
        val c = hrow()
        c.addView(btn("◀") { t.rotate(-1); selected = i; changed() })
        c.addView(label("Drehen"))
        c.addView(btn("▶") { t.rotate(1); selected = i; changed() })
        c.addView(spacer(), lp(0, 1, 1f))
        c.addView(btn("Zufall") { t.randomize(); selected = i; changed() })
        c.addView(btn("Leeren") { t.clear(); selected = i; changed() }, lp(ml = 6))
        card.addView(c, lp(MATCH, mt = 6))

        // Länge (Zyklen) & Speed
        val s = hrow()
        s.addView(label("Länge"))
        s.addView(btn("−") { t.setSpan(t.span - 1); selected = i; changed() })
        s.addView(value("${t.span}×", 34))
        s.addView(btn("+") { t.setSpan(t.span + 1); selected = i; changed() })
        s.addView(spacer(), lp(0, 1, 1f))
        s.addView(label("Speed"))
        s.addView(btn("−") { t.setRateDiv(t.rateDiv + 1); selected = i; changed() })
        s.addView(value("1/${t.rateDiv}", 34))
        s.addView(btn("+") { t.setRateDiv(t.rateDiv - 1); selected = i; changed() })
        card.addView(s, lp(MATCH, mt = 6))

        // Lautstärke & Tonhöhe
        val d = hrow()
        val volLabel = label("Lautst. " + FaderView.dbText(t.volume))
        d.addView(volLabel, lp(w = dp(96)))
        d.addView(seek(color, 125, (t.volume * 100).roundToInt(), { p ->
            t.volume = p / 100f; volLabel.text = "Lautst. " + FaderView.dbText(t.volume); pushToEngine(); markDirty()
        }, { if (!engine.playing) previewTrack(t) }), lp(0, WRAP, 1f))
        card.addView(d, lp(MATCH, mt = 4))

        val e = hrow()
        val pitchLabel = label(pitchText(t.pitch))
        e.addView(pitchLabel, lp(w = dp(96)))
        e.addView(seek(color, 48, t.pitch + 24, { p ->
            t.pitch = p - 24; pitchLabel.text = pitchText(t.pitch); pushToEngine(); markDirty()
        }, { if (!engine.playing) previewTrack(t) }), lp(0, WRAP, 1f))
        card.addView(e, lp(MATCH))

        val f = hrow()
        f.addView(btn(if (t.choke) "Choke an" else "Choke aus", if (t.choke) ACCENT else BTN) { t.choke = !t.choke; changed() })
        f.addView(spacer(), lp(0, 1, 1f))
        f.addView(btn("Umbenennen") { rename(i) })
        f.addView(btn("Löschen", RED) { removeTrack(i) }, lp(ml = 6))
        card.addView(f, lp(MATCH, mt = 6))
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

    // ---------- Mixer ----------

    private fun showMixer(on: Boolean) {
        showingMixer = on
        setBtnColor(tabSeq, if (on) BTN else ACCENT)
        setBtnColor(tabMix, if (on) ACCENT else BTN)
        if (on) {
            rebuildMixer()
            seqScroll.visibility = View.GONE; mixScroll.visibility = View.VISIBLE
            handler.removeCallbacks(meterTick); handler.post(meterTick)
        } else {
            rebuildTracks(); circle.invalidate()
            mixScroll.visibility = View.GONE; seqScroll.visibility = View.VISIBLE
        }
    }

    private fun rebuildMixer() {
        mixerRow.removeAllViews()
        faders.clear()
        song.tracks.forEachIndexed { i, t -> mixerRow.addView(trackStrip(i, t), lp(dp(120), WRAP, ml = if (i == 0) 0 else 6)) }
        mixerRow.addView(masterStrip(), lp(dp(120), WRAP, ml = 10))
    }

    private fun stripBox(color: Int) = vcol().apply {
        setPadding(dp(6), dp(8), dp(6), dp(8))
        gravity = Gravity.CENTER_HORIZONTAL
        background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(CARD); setStroke(dp(1), (color and 0x00FFFFFF) or 0x66000000) }
    }

    private fun knobRow(vararg k: View) = hrow().apply { gravity = Gravity.CENTER; k.forEach { addView(it) } }

    private fun knob(label: String, min: Float, max: Float, v: Float, def: Float, color: Int, fmt: (Float) -> String,
                     steps: Int = 0, on: (Float) -> Unit) =
        KnobView(this, label, min, max, v, def, color, steps, fmt) { x -> on(x); pushToEngine(); markDirty() }

    private fun trackStrip(i: Int, t: Track): View {
        val color = colorOf(t)
        val box = stripBox(color)
        box.addView(TextView(this).apply {
            text = t.name; setTextColor(color); textSize = 13f; typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END; gravity = Gravity.CENTER
        }, lp(MATCH))
        val ms = hrow().apply { gravity = Gravity.CENTER }
        ms.addView(btn("M", if (t.muted) RED else BTN) { t.muted = !t.muted; pushToEngine(); markDirty(); rebuildMixer() }, lp(0, WRAP, 1f))
        ms.addView(btn("S", if (t.solo) GOLD else BTN) { t.solo = !t.solo; pushToEngine(); markDirty(); rebuildMixer() }, lp(0, WRAP, 1f, ml = 4))
        box.addView(ms, lp(MATCH, mt = 4))
        box.addView(knobRow(
            knob("Filter", -1f, 1f, t.filter, 0f, color, Fmt::filter) { t.filter = it },
            knob("Pan", -1f, 1f, t.pan, 0f, color, Fmt::pan) { t.pan = it }
        ), lp(MATCH, mt = 6))
        box.addView(knobRow(
            knob("Drive", 0f, 1f, t.drive, 0f, color, Fmt::pct) { t.drive = it },
            knob("Crush", 0f, 1f, t.crush, 0f, color, Fmt::pct) { t.crush = it }
        ), lp(MATCH))
        box.addView(knobRow(
            knob("Delay", 0f, 1f, t.delaySend, 0f, color, Fmt::pct) { t.delaySend = it },
            knob("Hall", 0f, 1f, t.reverbSend, 0f, color, Fmt::pct) { t.reverbSend = it }
        ), lp(MATCH))
        val db = label(FaderView.dbText(t.volume), 12f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val fader = FaderView(this, t.volume, color, 0.8f) { v ->
            t.volume = v; db.text = FaderView.dbText(v); pushToEngine(); markDirty()
        }
        faders.add(i to fader)
        box.addView(fader, lp(MATCH, dp(180), mt = 4))
        box.addView(db, lp(MATCH))
        return box
    }

    private fun masterStrip(): View {
        val m = song.master
        val color = Color.WHITE
        val box = stripBox(color)
        box.addView(TextView(this).apply {
            text = "MASTER"; setTextColor(color); textSize = 13f; typeface = Typeface.DEFAULT_BOLD; gravity = Gravity.CENTER
        }, lp(MATCH))
        box.addView(label("Effekte", 11f).apply { gravity = Gravity.CENTER; setPadding(0, dp(10), 0, dp(9)) }, lp(MATCH, mt = 4))
        box.addView(knobRow(
            knob("Filter", -1f, 1f, m.filter, 0f, color, Fmt::filter) { m.filter = it },
            knob("Drive", 0f, 1f, m.drive, 0f, color, Fmt::pct) { m.drive = it }
        ), lp(MATCH, mt = 6))
        box.addView(knobRow(
            knob("Delay", 0f, (DELAY_BEATS.size - 1).toFloat(), m.delayIdx.toFloat(), 1f, color,
                { DELAY_LABELS[it.roundToInt().coerceIn(0, DELAY_LABELS.size - 1)] }, steps = DELAY_BEATS.size) { m.delayIdx = it.roundToInt() },
            knob("Feedb.", 0f, 0.9f, m.feedback, 0.35f, color, Fmt::pct) { m.feedback = it }
        ), lp(MATCH))
        box.addView(knobRow(
            knob("Hall", 0f, 1f, m.reverbSize, 0.6f, color, Fmt::pct) { m.reverbSize = it },
            knob("Comp", 0f, 1f, m.comp, 0f, color, Fmt::pct) { m.comp = it }
        ), lp(MATCH))
        val db = label(FaderView.dbText(m.volume), 12f, Color.WHITE).apply { gravity = Gravity.CENTER }
        val fader = FaderView(this, m.volume, 0xFFDDDDEE.toInt(), 0.9f) { v ->
            m.volume = v; db.text = FaderView.dbText(v); pushToEngine(); markDirty()
        }
        faders.add(MAX_TRACKS to fader)
        box.addView(fader, lp(MATCH, dp(180), mt = 4))
        box.addView(db, lp(MATCH))
        return box
    }

    // ---------- Zustand ----------

    private fun pushToEngine() { engine.r.snap = song.snapshot() }

    private fun changed() {
        pushToEngine()
        if (showingMixer) rebuildMixer() else rebuildTracks()
        circle.invalidate()
        markDirty()
    }

    private fun markDirty() {
        if (!dirty) { dirty = true; updateTitle() }
        handler.removeCallbacks(saveRunnable)
        handler.postDelayed(saveRunnable, 800)
    }

    private fun updateTitle() {
        titleText.text = (projectName ?: "Unbenannt") + (if (dirty) " •" else "")
    }

    private fun updateHeader() {
        bpmText.text = "${song.bpm.roundToInt()} BPM"
        beatsText.text = "${song.beats} Schläge"
    }

    private fun previewTrack(t: Track) = engine.preview(t.soundId, t.volume * 0.8f, 2f.pow(t.pitch / 12f) / t.rateDiv)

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
            playBtn.text = "▶  Play"; setBtnColor(playBtn, GREEN)
        } else {
            pushToEngine()
            engine.play()
            playBtn.text = "■  Stop"; setBtnColor(playBtn, RED)
        }
        circle.invalidate()
    }

    private fun setBpm(v: Float) {
        song.bpm = v.roundToInt().toFloat().coerceIn(20f, 300f)
        updateHeader(); pushToEngine(); circle.invalidate(); markDirty()
    }

    private fun setBeats(v: Int) {
        song.beats = v.coerceIn(1, 16)
        updateHeader(); pushToEngine(); circle.invalidate(); markDirty()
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

    private fun freeColor(): Int {
        val used = song.tracks.map { it.colorIdx % TRACK_COLORS.size }.toSet()
        return (0 until TRACK_COLORS.size).firstOrNull { it !in used } ?: 0
    }

    private fun addTrack() {
        if (song.tracks.size >= MAX_TRACKS) { toast("Maximal $MAX_TRACKS Spuren – resample und lösche Quellspuren"); return }
        val snd = SoundBank.builtIns[(song.tracks.size * 3) % SoundBank.builtIns.size].first
        val t = Track(SoundBank.name(snd), snd, 6, freeColor()).apply { pattern[0] = STEP_ON; expanded = true }
        song.tracks.add(t)
        selected = song.tracks.size - 1
        changed()
    }

    private fun removeTrack(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        confirm("Spur „${t.name}“ löschen?", null, "Löschen") {
            song.tracks.removeAt(i)
            selected = selected.coerceAtMost(song.tracks.size - 1).coerceAtLeast(0)
            changed()
        }
    }

    private fun rename(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        askText("Spur umbenennen", t.name) { t.name = it.take(24); changed() }
    }

    // ---------- Resampling (Bandschleife) ----------

    private fun resampleDialog() {
        if (song.tracks.none { song.audible(it) }) { toast("Keine hörbare Spur zum Resamplen"); return }
        val loop = song.loopCycles()
        val loopSec = loop * song.cycleSeconds()
        var speedIdx = 1
        var srcMode = 0
        var tapeIdx = 1
        val tapeAmounts = floatArrayOf(0f, 0.3f, 0.75f)

        val info = label("", 13f, Color.WHITE).apply { maxLines = 6; setLineSpacing(0f, 1.25f) }
        fun update() {
            val n = SPEEDS[speedIdx]
            val semis = -12.0 * log2(n.toDouble())
            info.text = "Loop: $loop Zyklen (%.1f s)\nNeue Spur: ${loop * n} Zyklen (%.1f s), %s".format(
                loopSec, loopSec * n, if (n == 1) "Originaltempo" else "%.1f Halbtöne tiefer".format(-semis))
        }
        val box = vcol().apply { setPadding(dp(20), dp(8), dp(20), 0) }
        box.addView(info, lp(MATCH))
        box.addView(label("Bandgeschwindigkeit", 12f), lp(MATCH, mt = 12))
        box.addView(chips(SPEED_LABELS, speedIdx) { speedIdx = it; update() }, lp(MATCH, mt = 4))
        box.addView(label("Bisherige Spuren", 12f), lp(MATCH, mt = 12))
        box.addView(chips(arrayOf("stumm", "löschen", "behalten"), srcMode) { srcMode = it }, lp(MATCH, mt = 4))
        box.addView(label("Band-Alterung (Leiern, Sättigung, Rauschen)", 12f), lp(MATCH, mt = 12))
        box.addView(chips(arrayOf("sauber", "leicht", "stark"), tapeIdx) { tapeIdx = it }, lp(MATCH, mt = 4))
        update()
        dialog().setTitle("Loop resamplen").setView(box)
            .setPositiveButton("Aufnehmen") { _, _ -> doResample(SPEEDS[speedIdx], srcMode, tapeAmounts[tapeIdx]) }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun doResample(n: Int, srcMode: Int, tape: Float) {
        val loop = song.loopCycles()
        val newSpan = loop * n
        val sec = loop * song.cycleSeconds()
        if (newSpan > MAX_SPAN) { toast("Zu lang: maximal $MAX_SPAN Zyklen pro Spur"); return }
        if (sec * n > 600) { toast("Zu lang: die neue Spur wäre über 10 Minuten"); return }
        if (sec > 300) { toast("Loop zu lang zum Aufnehmen (max. 5 Minuten)"); return }
        val sources = song.tracks.filter { song.audible(it) }
        if (srcMode != 1 && song.tracks.size >= MAX_TRACKS) {
            toast("Alle $MAX_TRACKS Spuren belegt – wähle „löschen“"); return
        }
        val snap = song.snapshot()
        val status = label("Nehme auf … 0 %", 15f, Color.WHITE).apply { setPadding(dp(24), dp(16), dp(24), dp(16)) }
        val dlg = dialog().setTitle("Resample").setView(status).setCancelable(false).show()
        Thread {
            try {
                val (l, r) = Renderer.renderOffline(snap, loop, 8f, true) { p ->
                    runOnUiThread { status.text = "Nehme auf … ${(p * 100).roundToInt()} %" }
                }
                var mono = FloatArray(l.size) { (l[it] + r[it]) * 0.5f }
                if (tape > 0f) mono = Tape.age(mono, tape)
                val num = SoundBank.userIds.count { SoundBank.name(it).startsWith("Resample") } + 1
                val id = SoundBank.addUser(this, "Resample $num", mono)
                runOnUiThread {
                    dlg.dismiss()
                    when (srcMode) {
                        0 -> sources.forEach { it.muted = true }
                        1 -> song.tracks.removeAll(sources.toSet())
                    }
                    song.tracks.forEach { it.solo = false }
                    val t = Track("Resample $num", id, 1, freeColor()).apply {
                        pattern[0] = STEP_ACCENT
                        setSpan(newSpan); setRateDiv(n); choke = true; volume = 1f
                    }
                    song.tracks.add(t)
                    selected = song.tracks.size - 1
                    changed()
                    Storage.save(this, song)
                    toast("Neue Bandschleife: $newSpan Zyklen")
                }
            } catch (e: Throwable) {
                runOnUiThread { dlg.dismiss(); toast("Resample fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}") }
            }
        }.start()
    }

    // ---------- Projekte & Export ----------

    private fun menu() {
        val items = arrayOf(
            "Neues Projekt", "Speichern", "Speichern unter …", "Öffnen …",
            "Projekt löschen …", "Loop als WAV exportieren …"
        )
        dialog().setTitle(projectName ?: "Unbenanntes Projekt").setItems(items) { _, w ->
            when (w) {
                0 -> newProject()
                1 -> save()
                2 -> saveAs()
                3 -> openProject()
                4 -> deleteProject()
                5 -> exportDialog()
            }
        }.show()
    }

    private fun guardDirty(action: () -> Unit) {
        if (!dirty) { action(); return }
        dialog().setTitle("Ungespeicherte Änderungen")
            .setMessage("Vorher speichern?")
            .setPositiveButton("Speichern") { _, _ -> save { action() } }
            .setNeutralButton("Verwerfen") { _, _ -> action() }
            .setNegativeButton("Abbrechen", null)
            .show()
    }

    private fun afterLoad() {
        selected = 0
        dirty = false
        pushToEngine()
        updateTitle(); updateHeader()
        if (showingMixer) rebuildMixer() else rebuildTracks()
        circle.invalidate()
        Storage.setProjectName(this, projectName)
        Storage.save(this, song)
    }

    private fun newProject() = guardDirty {
        dialog().setTitle("Neues Projekt").setItems(arrayOf("Leer (eine Spur)", "Mit Beispiel-Pattern")) { _, w ->
            if (w == 0) {
                song.tracks.clear(); song.master = MasterFx(); song.bpm = 96f; song.beats = 4
                song.tracks.add(Track("Kick", "kick", 4, 0).apply { pattern[0] = STEP_ON; expanded = true })
            } else Presets.default(song)
            projectName = null
            afterLoad()
        }.show()
    }

    private fun save(after: (() -> Unit)? = null) {
        val n = projectName
        if (n == null) { saveAs(after); return }
        Projects.save(this, n, song)
        dirty = false; updateTitle(); Storage.setProjectName(this, n)
        toast("Gespeichert: $n")
        after?.invoke()
    }

    private fun saveAs(after: (() -> Unit)? = null) {
        askText("Projekt speichern als", projectName ?: "Mein Loop") { raw ->
            val n = Projects.safeName(raw)
            val doIt = {
                projectName = n
                Projects.save(this, n, song)
                dirty = false; updateTitle(); Storage.setProjectName(this, n)
                toast("Gespeichert: $n")
                after?.invoke()
            }
            if (n != projectName && Projects.exists(this, n)) confirm("„$n“ überschreiben?", null, "Überschreiben") { doIt() }
            else doIt()
        }
    }

    private fun openProject() {
        val names = Projects.list(this)
        if (names.isEmpty()) { toast("Noch keine gespeicherten Projekte"); return }
        dialog().setTitle("Projekt öffnen").setItems(names.toTypedArray()) { _, w ->
            guardDirty {
                if (Projects.load(this, names[w], song)) { projectName = names[w]; afterLoad() }
                else toast("Konnte Projekt nicht laden")
            }
        }.show()
    }

    private fun deleteProject() {
        val names = Projects.list(this)
        if (names.isEmpty()) { toast("Keine gespeicherten Projekte"); return }
        dialog().setTitle("Projekt löschen").setItems(names.toTypedArray()) { _, w ->
            confirm("„${names[w]}“ endgültig löschen?", null, "Löschen") {
                Projects.delete(this, names[w])
                if (names[w] == projectName) { projectName = null; dirty = true; updateTitle(); Storage.setProjectName(this, null) }
                toast("Gelöscht")
            }
        }.show()
    }

    private fun exportDialog() {
        if (song.tracks.none { song.audible(it) }) { toast("Keine hörbare Spur"); return }
        val loop = song.loopCycles()
        val sec = loop * song.cycleSeconds()
        val items = arrayOf(
            "Nahtloser Loop (%.1f s) – für die DAW".format(sec),
            "Loop + Ausklang (%.1f s)".format(sec + 6)
        )
        dialog().setTitle("Master als WAV exportieren").setItems(items) { _, w ->
            pendingExportSeamless = w == 0
            val base = Projects.safeName(projectName ?: "PolySampler").replace(' ', '_')
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "audio/wav"
                putExtra(Intent.EXTRA_TITLE, "${base}_${song.bpm.roundToInt()}bpm.wav")
            }, REQ_EXPORT)
        }.show()
    }

    private fun runExport(uri: android.net.Uri) {
        val loop = song.loopCycles()
        val snap = song.snapshot()
        val seamless = pendingExportSeamless
        val status = label("Exportiere … 0 %", 15f, Color.WHITE).apply { setPadding(dp(24), dp(16), dp(24), dp(16)) }
        val dlg = dialog().setTitle("WAV-Export").setView(status).setCancelable(false).show()
        Thread {
            try {
                val (l, r) = Renderer.renderOffline(snap, loop, if (seamless) 8f else 6f, seamless) { p ->
                    runOnUiThread { status.text = "Exportiere … ${(p * 100).roundToInt()} %" }
                }
                contentResolver.openOutputStream(uri)?.use { Wav.write(it, l, r) }
                    ?: throw IllegalStateException("Datei nicht beschreibbar")
                runOnUiThread { dlg.dismiss(); toast("WAV exportiert (%.1f s)".format(l.size / SR.toFloat())) }
            } catch (e: Throwable) {
                runOnUiThread { dlg.dismiss(); toast("Export fehlgeschlagen: ${e.message ?: e.javaClass.simpleName}") }
            }
        }.start()
    }

    // ---------- Sampler: Sounds wählen, importieren, aufnehmen ----------

    private fun pickSound(i: Int) {
        val t = song.tracks.getOrNull(i) ?: return
        selected = i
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
        if (t.name == SoundBank.name(t.soundId)) t.name = SoundBank.name(id)
        t.soundId = id
        previewTrack(t)
        changed()
    }

    private fun deleteSampleDialog() {
        val ids = SoundBank.userIds.toList()
        if (ids.isEmpty()) { toast("Keine eigenen Samples vorhanden"); return }
        dialog().setTitle("Sample löschen (auch aus gespeicherten Projekten)")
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
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_EXPORT -> runExport(uri)
            REQ_IMPORT -> {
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
        }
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
        val box = vcol().apply {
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
