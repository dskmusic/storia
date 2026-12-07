package com.dskmusic.storia.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Personaje del chat. [lang] vacío = el idioma de contenido de Ajustes. [mouth] = [x, y, ancho] (fracciones) si el retrato tiene cara detectada. */
@Serializable
data class Character(
    val id: String = UUID.randomUUID().toString(),
    val name: String = "",
    /** "f" o "m": decide qué voces se ofrecen. */
    val gender: String = "f",
    val personality: String = "",
    val speech: String = "",
    /** Descripción física, en el idioma del usuario. */
    val desc: String = "",
    /** [desc] traducida al inglés (la usa el generador de imágenes) y el hash de [desc] del que salió, para no retraducir si no cambia. */
    val descEn: String = "",
    val descEnSrc: Int = 0,
    val greeting: String = "",
    val lang: String = "",
    /** Voz 0..4 dentro de su género. */
    val voice: Int = 0,
    val seed: Long = (System.nanoTime() xor System.currentTimeMillis()) and 0xFFFFFFFFL,
    val portrait: Boolean = false,
    val mouth: List<Float> = emptyList(),
    /** Cara guardada (cambio de cara) para el retrato; "" = ninguna. */
    val faceId: String = "",
    /** "<historia>:<n.º>" si se copió de un personaje de una historia (para no duplicarlo). */
    val origin: String = "",
/** Favorito y carpeta (vacía = ninguna). */
val fav: Boolean = false,
val folder: String = "",
    val created: Long = System.currentTimeMillis(),
)

@Serializable
data class Msg(
    val id: String = UUID.randomUUID().toString(),
    /** "user" o "bot". */
    val role: String,
    val text: String,
    val img: String = "",
    val audio: String = "",
    val time: Long = System.currentTimeMillis(),
    /** Lo que tardó la IA en escribirlo (ms); 0 = no se midió. */
    val ms: Long = 0,
    /** Lo que tardó en dibujarse su imagen (ms), incluido escribir el prompt. */
    val imgMs: Long = 0,
)

@Serializable
data class Chat(
    val id: String = UUID.randomUUID().toString(),
    val charId: String,
    val title: String = "",
    val msgs: List<Msg> = emptyList(),
    /** Resumen de lo antiguo y cuántos mensajes cubre. */
    val summary: String = "",
    val summarized: Int = 0,
    val created: Long = System.currentTimeMillis(),
    val updated: Long = System.currentTimeMillis(),
    /** "sal:hash" de la contraseña; vacío = sin protección. */
    val lock: String = "",
val fav: Boolean = false,
val folder: String = "",
/** Conversación del Asistente (el modelo sin personaje): no sale en la lista de chats de personajes. */
val assistant: Boolean = false,
)

/** Personaje de una historia (de la ficha del mundo). [seed] y [desc] fijan su aspecto en las imágenes. */
@Serializable
data class SChar(val name: String, val gender: String = "f", val desc: String = "", val seed: Long = 0, val img: String = "", val voice: Int = 0,
    /** Aspecto en el idioma de la historia, solo para mostrar; [desc] (inglés) es lo que va al generador de imágenes. */
    val look: String = "")

@Serializable
data class Turn(
    val action: String,
    val narration: String,
    val options: List<String> = emptyList(),
    val imgPrompt: String = "",
    val img: String = "",
    val audio: String = "",
    val state: String = "",
    val ms: Long = 0,
    val imgMs: Long = 0,
)

/** Opciones de creación de una historia. Valores 0/1/2 = bajo/normal/alto. [person]: "1", "2" (historias antiguas) o "3". [pgender]: "", "f", "m", "nb", "fl" o "x:texto libre". */
@Serializable
data class StoryOpts(
    val pgender: String = "",
    val pname: String = "",
    val others: List<String> = emptyList(),
    val complexity: Int = 1,
    /** -1 = sin límite (historias antiguas). */
    val length: Int = -1,
    val difficulty: Int = 1,
    val pace: Int = 1,
    val person: String = "2",
)

@Serializable
data class Story(
    val id: String = UUID.randomUUID().toString(),
    val title: String = "",
    val idea: String = "",
    val genre: String = "",
    val tone: String = "",
    val setting: String = "",
    val goal: String = "",
    val rules: String = "",
    val lang: String = "es",
    val chars: List<SChar> = emptyList(),
    val turns: List<Turn> = emptyList(),
    val summary: String = "",
    val summarized: Int = 0,
    val state: String = "",
    /** Imagen de portada (fichero dentro de la carpeta de la historia). */
    val cover: String = "",
    val voiceNarrator: Int = 0,
    val narratorGender: String = "f",
    val opts: StoryOpts = StoryOpts(),
    val created: Long = System.currentTimeMillis(),
    val updated: Long = System.currentTimeMillis(),
    val lock: String = "",
val fav: Boolean = false,
val folder: String = "",
    /** Diario del jugador (se genera a petición): lugares, pistas y el nº de turnos con que se hizo. */
    val diaryPlaces: List<String> = emptyList(),
    val diaryClues: List<String> = emptyList(),
    val diaryAt: Int = -1,
)

/** Persistencia en `filesDir/storia/{characters,chats,stories}/<id>.json` y medios en `filesDir/media/<id>/`. */
class Store(private val ctx: Context) {
    private val root = File(ctx.filesDir, "storia")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    val characters = mutableStateListOf<Character>()
    val chats = mutableStateListOf<Chat>()
    val stories = mutableStateListOf<Story>()

    /** Nombres puestos por el usuario a las imágenes de la galería: clave "<dueño>/<fichero>". */
    val labels = mutableStateMapOf<String, String>()
    private val labelsFile get() = File(root, "labels.json")

    init { reload() }

    /** Vuelve a leer todo del disco (tras importar una copia de seguridad). */
    fun reload() {
        characters.clear(); chats.clear(); stories.clear(); labels.clear()
        runCatching { labels.putAll(json.decodeFromString<Map<String, String>>(labelsFile.readText())) }
        characters.addAll(loadAll<Character>("characters").sortedBy { it.name.lowercase() })
        chats.addAll(loadAll<Chat>("chats").sortedByDescending { it.updated })
        stories.addAll(loadAll<Story>("stories").sortedByDescending { it.updated })
    }

    private inline fun <reified T> loadAll(dir: String): List<T> =
        File(root, dir).listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString<T>(it.readText()) }.getOrNull() }

    private fun write(dir: String, id: String, text: String) {
        val d = File(root, dir).apply { mkdirs() }
        val tmp = File(d, "$id.json.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(File(d, "$id.json"))) { File(d, "$id.json").writeText(text); tmp.delete() }
    }

    fun imageKey(f: File) = f.parentFile?.name + "/" + f.name
    fun setLabel(key: String, v: String) {
        if (v.isBlank()) labels.remove(key) else labels[key] = v.trim()
        root.mkdirs(); labelsFile.writeText(json.encodeToString(labels.toMap()))
    }
    fun deleteImage(f: File) { f.delete(); if (labels.containsKey(imageKey(f))) setLabel(imageKey(f), "") }

    /** Quita la imagen de un mensaje del chat: borra el fichero (y con él desaparece de la galería) y deja el mensaje sin imagen. */
    fun dropChatImage(chatId: String, msgId: String) {
        val c = chat(chatId) ?: return
        c.msgs.firstOrNull { it.id == msgId }?.img?.takeIf { it.isNotEmpty() }?.let { deleteImage(media(chatId, it)) }
        save(c.copy(msgs = c.msgs.map { if (it.id == msgId) it.copy(img = "", imgMs = 0) else it }), keepDate = true)
    }
    /** Igual para el turno [i] de una historia. */
    fun dropTurnImage(storyId: String, i: Int) {
        val s = story(storyId) ?: return
        s.turns.getOrNull(i)?.img?.takeIf { it.isNotEmpty() }?.let { deleteImage(media(storyId, it)) }
        save(s.copy(turns = s.turns.mapIndexed { j, t -> if (j == i) t.copy(img = "", imgMs = 0) else t }), keepDate = true)
    }

    fun media(owner: String, name: String): File = File(File(ctx.filesDir, "media/$owner").apply { mkdirs() }, name)
    fun mediaDir(owner: String) = File(ctx.filesDir, "media/$owner")

    fun character(id: String) = characters.firstOrNull { it.id == id }
    fun chat(id: String) = chats.firstOrNull { it.id == id }
    fun story(id: String) = stories.firstOrNull { it.id == id }

    fun save(c: Character) {
        write("characters", c.id, json.encodeToString(c))
        val i = characters.indexOfFirst { it.id == c.id }
        if (i >= 0) characters[i] = c else characters.add(c)
        characters.sortBy { it.name.lowercase() }
    }

    fun save(c: Chat, keepDate: Boolean = false) {
        val x = if (keepDate) c else c.copy(updated = System.currentTimeMillis())
        write("chats", x.id, json.encodeToString(x))
        val i = chats.indexOfFirst { it.id == x.id }
        if (i >= 0) chats.removeAt(i)
        chats.add(0, x)
    }

    fun save(s: Story, keepDate: Boolean = false) {
        val x = if (keepDate) s else s.copy(updated = System.currentTimeMillis())
        write("stories", x.id, json.encodeToString(x))
        val i = stories.indexOfFirst { it.id == x.id }
        if (i >= 0) stories.removeAt(i)
        stories.add(0, x)
    }

    fun deleteCharacter(id: String) { File(root, "characters/$id.json").delete(); mediaDir(id).deleteRecursively(); characters.removeAll { it.id == id } }
    fun deleteChat(id: String) { File(root, "chats/$id.json").delete(); mediaDir(id).deleteRecursively(); chats.removeAll { it.id == id } }
    fun deleteStory(id: String) { File(root, "stories/$id.json").delete(); mediaDir(id).deleteRecursively(); stories.removeAll { it.id == id } }

    /** Todas las imágenes generadas (retratos, chats y historias) para la galería. */
    fun allImages(): List<File> = File(ctx.filesDir, "media").walkTopDown().filter { it.isFile && it.extension == "jpg" }.sortedByDescending { it.lastModified() }.toList()
}
