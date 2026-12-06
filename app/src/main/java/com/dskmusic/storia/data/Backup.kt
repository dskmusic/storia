package com.dskmusic.storia.data

import android.content.Context
import com.dskmusic.storia.BuildConfig
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Copia de seguridad `.storia`: un ZIP con `manifest.json`, `settings.json`, `storia/{characters,chats,stories}/<id>.json`, `storia/labels.json`
 * y `media/<id>/…` y `caras/…` (caras guardadas). No va cifrado (las contraseñas de chats e historias viajan como hash con sal, como en el móvil). Los modelos de IA no se incluyen.
 */
object Backup {
    const val EXT = "storia"
    private const val FORMAT = 1
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = false }
    private val idRe = Regex("[A-Za-z0-9_-]{1,80}")
    /** Ajustes que no se copian entre móviles. */
    private val skipKeys = setOf("tutorialDone")

    class Result(val added: Int, val skipped: Int, val settings: Boolean)

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("storia", Context.MODE_PRIVATE)

    fun export(ctx: Context, out: OutputStream, onProgress: (Float) -> Unit = {}) {
        val storiaDir = File(ctx.filesDir, "storia"); val mediaDir = File(ctx.filesDir, "media"); val facesDir = File(ctx.filesDir, "caras")
        val files = (facesDir.walkTopDown().filter { it.isFile }.map { "caras/" + it.relativeTo(facesDir).invariantSeparatorsPath to it }.toList() + storiaDir.walkTopDown().filter { it.isFile && !it.name.endsWith(".tmp") }.map { "storia/" + it.relativeTo(storiaDir).invariantSeparatorsPath to it }.toList() +
            mediaDir.walkTopDown().filter { it.isFile }.map { "media/" + it.relativeTo(mediaDir).invariantSeparatorsPath to it }.toList())
        ZipOutputStream(out.buffered()).use { z ->
            fun text(name: String, s: String) { z.putNextEntry(ZipEntry(name)); z.write(s.toByteArray()); z.closeEntry() }
            text("manifest.json", buildJsonObject { put("app", "storia"); put("format", FORMAT); put("version", BuildConfig.VERSION_NAME); put("created", System.currentTimeMillis()) }.toString())
            text("settings.json", settingsJson(ctx).toString())
            files.forEachIndexed { i, (name, f) ->
                z.putNextEntry(ZipEntry(name)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
                onProgress((i + 1f) / files.size)
            }
        }
    }

    private fun settingsJson(ctx: Context): JsonObject = buildJsonObject {
        for ((k, v) in prefs(ctx).all) {
            if (k in skipKeys) continue
            when (v) {
                is Boolean -> put(k, buildJsonObject { put("t", "b"); put("v", v) })
                is Int -> put(k, buildJsonObject { put("t", "i"); put("v", v) })
                is Long -> put(k, buildJsonObject { put("t", "l"); put("v", v) })
                is Float -> put(k, buildJsonObject { put("t", "f"); put("v", v) })
                is String -> put(k, buildJsonObject { put("t", "s"); put("v", v) })
                is Set<*> -> put(k, buildJsonObject { put("t", "ss"); put("v", JsonArray(v.filterIsInstance<String>().map { JsonPrimitive(it) })) })
            }
        }
    }

    /** Importa sumando: lo que ya existe (mismo id) se conserva y no se toca. Con [withSettings] también restaura los ajustes. */
    fun import(ctx: Context, input: InputStream, withSettings: Boolean): Result {
        val store = com.dskmusic.storia.StoriaApp.store
        val have = mapOf(
            "characters" to store.characters.map { it.id }.toSet(),
            "chats" to store.chats.map { it.id }.toSet(),
            "stories" to store.stories.map { it.id }.toSet(),
        )
        val skippedOwners = HashSet<String>(); val addedOwners = HashSet<String>()
        var added = 0; var skipped = 0; var settings = false; var checked = false
        val storiaDir = File(ctx.filesDir, "storia"); val mediaDir = File(ctx.filesDir, "media")
        var labelsText: String? = null
        var facesAdded = false
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val name = e.name
                if (e.isDirectory || name.contains("..") || name.startsWith("/") || name.contains("\\")) continue
                if (name == "manifest.json") {
                    val m = runCatching { json.parseToJsonElement(z.readBytes().decodeToString()).jsonObject }.getOrNull()
                    if (m?.get("app")?.jsonPrimitive?.contentOrNull != "storia") error("not a Storia backup")
                    checked = true; continue
                }
                if (!checked) error("not a Storia backup")
                val p = name.split('/')
                when {
                    name == "settings.json" -> {
                        val text = z.readBytes().decodeToString()
                        if (withSettings) { applySettings(ctx, text); settings = true }
                    }
                    name == "storia/labels.json" -> labelsText = z.readBytes().decodeToString()
                    p.size == 3 && p[0] == "storia" && p[1] in have && p[2].endsWith(".json") -> {
                        val id = p[2].removeSuffix(".json")
                        if (!idRe.matches(id)) continue
                        val bytes = z.readBytes()
                        if (id in have.getValue(p[1])) { skipped++; skippedOwners.add(id); continue }
                        // que sea un JSON válido del tipo esperado antes de guardarlo
                        val ok = runCatching {
                            val t = bytes.decodeToString()
                            when (p[1]) { "characters" -> json.decodeFromString<Character>(t); "chats" -> json.decodeFromString<Chat>(t); else -> json.decodeFromString<Story>(t) }
                        }.isSuccess
                        if (!ok) continue
                        File(storiaDir, p[1]).apply { mkdirs() }.let { File(it, p[2]).writeBytes(bytes) }
                        added++; addedOwners.add(id)
                    }
                    p.size == 2 && p[0] == "caras" && Regex("[A-Za-z0-9_-]{1,80}\\.(json|bin|jpg)").matches(p[1]) -> {
                        val f = File(File(ctx.filesDir, "caras").apply { mkdirs() }, p[1])
                        if (!f.exists()) { f.outputStream().use { z.copyTo(it) }; facesAdded = true }
                    }
                    p.size == 3 && p[0] == "media" && idRe.matches(p[1]) && p[2].isNotEmpty() -> {
                        if (p[1] in skippedOwners) continue
                        File(mediaDir, p[1]).apply { mkdirs() }.let { d -> File(d, p[2]).outputStream().use { z.copyTo(it) } }
                    }
                }
            }
        }
        if (!checked) error("not a Storia backup")
        // etiquetas de la galería: solo las de lo recién importado
        labelsText?.let { t ->
            runCatching {
                val extra = json.decodeFromString<Map<String, String>>(t).filter { (k, _) -> k.substringBefore('/') in addedOwners }
                if (extra.isNotEmpty()) {
                    val f = File(storiaDir, "labels.json")
                    val cur = runCatching { json.decodeFromString<Map<String, String>>(f.readText()) }.getOrDefault(emptyMap())
                    f.writeText(json.encodeToString(kotlinx.serialization.serializer<Map<String, String>>(), cur + extra))
                }
            }
        }
        store.reload()
        if (facesAdded) com.dskmusic.storia.StoriaApp.faces.reload()
        return Result(added, skipped, settings)
    }

    private fun applySettings(ctx: Context, text: String) {
        val o = json.parseToJsonElement(text).jsonObject
        val ed = prefs(ctx).edit()
        for ((k, el) in o) {
            if (k in skipKeys) continue
            val t = el.jsonObject["t"]?.jsonPrimitive?.contentOrNull; val v = el.jsonObject["v"] ?: continue
            when (t) {
                "b" -> ed.putBoolean(k, v.jsonPrimitive.boolean)
                "i" -> ed.putInt(k, v.jsonPrimitive.content.toInt())
                "l" -> ed.putLong(k, v.jsonPrimitive.content.toLong())
                "f" -> ed.putFloat(k, v.jsonPrimitive.content.toFloat())
                "s" -> ed.putString(k, v.jsonPrimitive.content)
                "ss" -> ed.putStringSet(k, v.jsonArray.map { it.jsonPrimitive.content }.toSet())
            }
        }
        ed.apply()
    }
}
