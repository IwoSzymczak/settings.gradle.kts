# PolySampler – Android-Sampler mit polyrhythmischem Kreis-Sequencer

Jede Spur ist eine **Ebene**: ein eigener Ring im Kreis mit eigener Schrittzahl (1–32).
Alle Ringe laufen in derselben Zeit einmal herum (Kreis = N Schläge bei X BPM). Dadurch
entstehen Polyrhythmen wie 4 gegen 3 gegen 5 ganz von selbst.

## Funktionen
- Bis zu 8 Spuren/Ebenen (Ringe), jede mit eigener Schrittzahl (1–32) und **Länge** (1–256 Zyklen)
- Kreis antippen: Schritt an/aus · lang drücken: Betonung → Ghost-Note → normal
- Euklidische Rhythmen, Drehen, Zufall, Leeren · Spurkarten zusammenklappbar
- **Resample / Bandschleife:** nimmt den kompletten hörbaren Loop auf eine neue Spur auf.
  Abspielgeschwindigkeit 1, ½, ⅓, ¼, ⅙, ⅛ (langsamer + tiefer, Loop wird entsprechend länger).
  Quellspuren stummschalten oder löschen, optional Band-Alterung (Leiern, Sättigung, Rauschen).
  Beliebig oft wiederholbar – so wächst Schicht um Schicht ein ganzes Stück.
- **Lofi-Piano-Spur:** Felt-Piano oder E-Piano, Akkordfolgen aus einzelnen Akkorden (Tonart-Schnellwahl mit 9/13-Akkorden,
  freie Wahl aus 18 Akkordtypen, Halten/Pause, Vorlagen). Automatisch versetzt angeschlagen (Versatz + Humanize),
  automatische Stimmführung mit Bass
- **Mixer:** pro Spur Filter (Tief-/Hochpass), Pan, Drive, Bitcrush, Chorus, Flanger, Wobble, Delay- und Hall-Send, Fader mit Pegel.
  Master: Filter, Drive, Kompressor, tempo-synchrones Ping-Pong-Delay, Hall, Fader
- **Projekte:** Neu, Speichern, Speichern unter, Öffnen, Löschen
- **Export:** Master-Mix des kompletten Loops als WAV (nahtlos loopbar, BPM im Dateinamen) oder Stems: jede Spur einzeln + Master als ZIP
- 13 eingebaute Sounds, eigene Samples importieren (wav, mp3, ogg, m4a, flac …) oder per Mikrofon aufnehmen
- Sample-genaue Stereo-Audio-Engine

## APK bauen

### Variante A: Android Studio
1. Ordner `PolySampler` in Android Studio öffnen (File → Open)
2. Gradle-Sync abwarten (lädt SDK/Plugins automatisch)
3. Handy per USB anschließen (USB-Debugging an) → ▶ Run
   oder: Build → Build App Bundle(s)/APK(s) → Build APK(s)

### Variante B: GitHub (ohne Android Studio)
1. Den Ordner in ein neues GitHub-Repository hochladen
2. Unter **Actions** läuft „APK bauen“ automatisch
3. Nach ca. 3–5 Minuten die APK unter „Artifacts“ herunterladen und aufs Handy kopieren
   (Installation aus unbekannten Quellen erlauben)

### Variante C: Kommandozeile
Mit installiertem Android-SDK (`ANDROID_HOME` gesetzt): `./gradlew assembleDebug`
→ `app/build/outputs/apk/debug/app-debug.apk`

Mindestens Android 8.0 (API 26). Keine externen Bibliotheken.

## Projektstruktur
- `Renderer.kt` – Sequencer, Mixer, Offline-Rendering, WAV
- `Dsp.kt` – Filter, Hall, Delay, Kompressor, Band-Alterung
- `AudioEngine.kt` – Echtzeit-Ausgabe
- `MixerViews.kt` – Drehregler & Fader
- `Projects.kt` – Projekte speichern/laden
- `Piano.kt` – Lofi-Piano-Synthese, Akkorde, Stimmführung
- `CircleView.kt` – Kreis-Ansicht mit konzentrischen Ringen
- `MainActivity.kt` – Oberfläche, Spur-Karten, Sampler-Dialoge
- `Model.kt` – Spuren, Patterns, Euklid, Speichern als JSON
- `SoundBank.kt` – eingebaute Sounds & Sample-Verwaltung
- `SampleIO.kt` – Datei-Dekodierung, Mikrofon-Aufnahme, Speicher
