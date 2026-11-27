package de.polysampler

import android.content.Context
import org.json.JSONObject
import java.io.File

/** Benannte Projekte im App-Speicher. */
object Projects {
    private fun dir(ctx: Context) = File(ctx.filesDir, "projects").apply { mkdirs() }

    fun safeName(name: String): String =
        name.trim().replace(Regex("[^A-Za-z0-9äöüÄÖÜß _.-]"), "_").take(40).ifEmpty { "Projekt" }

    fun list(ctx: Context): List<String> =
        dir(ctx).listFiles()?.filter { it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            ?.map { it.name.removeSuffix(".json") } ?: emptyList()

    fun exists(ctx: Context, name: String) = File(dir(ctx), safeName(name) + ".json").exists()

    fun save(ctx: Context, name: String, song: Song) {
        File(dir(ctx), safeName(name) + ".json").writeText(song.toJson().toString())
    }

    fun load(ctx: Context, name: String, song: Song): Boolean {
        val f = File(dir(ctx), safeName(name) + ".json")
        if (!f.exists()) return false
        return try { song.fromJson(JSONObject(f.readText())); true } catch (_: Exception) { false }
    }

    fun delete(ctx: Context, name: String) { File(dir(ctx), safeName(name) + ".json").delete() }
}
