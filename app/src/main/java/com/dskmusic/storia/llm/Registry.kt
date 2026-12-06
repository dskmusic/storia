package com.dskmusic.storia.llm

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Registro interno de lo ya generado (nombres, títulos y premisas) para que la IA no se repita. Se puede borrar en Ajustes. */
object Registry {
    @Serializable private class Data(val names: List<String> = emptyList(), val titles: List<String> = emptyList(), val ideas: List<String> = emptyList())

    private val json = Json { ignoreUnknownKeys = true }
    private var d = Data(); private var loaded = false
    private fun file(ctx: Context) = File(ctx.filesDir, "registry.json")
    @Synchronized private fun load(ctx: Context) { if (!loaded) { d = runCatching { json.decodeFromString<Data>(file(ctx).readText()) }.getOrDefault(Data()); loaded = true } }
    private fun save(ctx: Context) = runCatching { file(ctx).writeText(json.encodeToString(d)) }

    @Synchronized fun addNames(ctx: Context, v: List<String>) { load(ctx); d = Data((d.names + v.filter { it.isNotBlank() }).distinct().takeLast(80), d.titles, d.ideas); save(ctx) }
    @Synchronized fun addTitle(ctx: Context, t: String) { load(ctx); if (t.isNotBlank()) { d = Data(d.names, (d.titles + t).takeLast(25), d.ideas); save(ctx) } }
    @Synchronized fun addIdea(ctx: Context, i: String) { load(ctx); if (i.isNotBlank()) { d = Data(d.names, d.titles, (d.ideas + i.trim().split(" ").take(14).joinToString(" ")).takeLast(12)); save(ctx) } }
    @Synchronized fun names(ctx: Context): List<String> { load(ctx); return d.names.takeLast(40) }
    @Synchronized fun titles(ctx: Context): List<String> { load(ctx); return d.titles.takeLast(15) }
    @Synchronized fun ideas(ctx: Context): List<String> { load(ctx); return d.ideas.takeLast(8) }
    @Synchronized fun clear(ctx: Context) { d = Data(); loaded = true; file(ctx).delete() }

    private val origins = listOf("Spanish", "Latin American", "Italian", "French", "Portuguese", "Nordic", "Slavic", "Greek", "Arabic", "Persian", "Turkish", "Indian", "Japanese", "Korean", "Chinese", "Vietnamese", "West African", "East African", "Celtic", "Germanic", "Polynesian", "Hebrew", "Native American", "English")
    private val seeds = listOf("lighthouse", "clockwork", "inheritance", "monsoon", "masquerade", "orchard", "submarine", "carnival", "glacier", "heist", "lullaby", "radio signal", "desert caravan", "abandoned theatre", "twin", "library fire", "tide", "ghost ship", "vineyard", "circus", "blizzard", "archive", "mirror", "mine", "lantern", "bridge", "rebellion", "eclipse", "museum", "swamp", "cartographer", "harvest", "telegram", "sandstorm", "greenhouse", "pilgrimage", "train", "volcano", "puppet", "treaty")

    /** Variedad de nombres: orígenes e iniciales al azar y los nombres ya usados (nunca apellidos). */
    fun nameHint(ctx: Context): String {
        val o = origins.shuffled().take(3).joinToString(", ")
        val l = ('A'..'Z').filter { it !in "QXÑ" }.shuffled().take(4).joinToString(", ")
        val used = names(ctx)
        return "Names: first names only, in any culture (this time consider ${o} origins, initials such as $l); do NOT limit them to the typical names of the story's language; avoid overused names" +
            (if (used.isNotEmpty()) " and never reuse these: ${used.joinToString(", ")}" else "") + "."
    }

    fun seedWords(): String = seeds.shuffled().take(2).joinToString(" + ")
}
