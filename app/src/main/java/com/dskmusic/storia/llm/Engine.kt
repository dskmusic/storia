package com.dskmusic.storia.llm

import android.content.Context
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.PromptFilter
import com.dskmusic.storia.data.Character
import com.dskmusic.storia.data.Chat
import com.dskmusic.storia.data.SChar
import com.dskmusic.storia.data.Story
import com.dskmusic.storia.data.Turn
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.builtins.serializer

/** Fallo de IA con un mensaje ya traducido (recurso de texto). */
class AiException(val res: Int) : Exception()

object Lang {
    /** Código ISO del idioma del contenido: el del personaje/historia si lo tiene; si no, el ajuste; si no, el de la interfaz. */
    fun code(own: String = ""): String {
        if (own.isNotEmpty()) return own
        val p = StoriaApp.prefs
        return when (p.contentLang) {
            1 -> "es"; 2 -> "en"
            else -> when (p.lang) { 1 -> "es"; 2 -> "en"; else -> if (java.util.Locale.getDefault().language == "es") "es" else "en" }
        }
    }
    fun name(code: String) = if (code == "es") "Spanish" else "English"
}

/** Orquesta el LLM: prompts, gramáticas, memoria (resumen) y lectura de la salida. Todo bajo el candado de IA. */
object Engine {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun grammar(ctx: Context, name: String) = ctx.assets.open("grammars/$name.gbnf").bufferedReader().use { it.readText() }
    private fun q(s: String) = json.encodeToString(String.serializer(), s)

    // ---------- ejecución ----------

    /** Una sesión con el LLM cargado: toma el candado, descarga otros modelos si hace falta y mantiene el proceso vivo (servicio). */
    suspend fun <T> session(ctx: Context, block: suspend () -> T): T {
        val app = ctx.applicationContext
        return Resident.lock.withLock {
            Resident.prepare(app, Resident.Kind.LLM)
            val err = withContext(Dispatchers.Default) { try { Llm.ensure(app) } catch (e: OutOfMemoryError) { Resident.releaseAll(); "oom" } }
            if (err != null) throw AiException(if (err == "model") R.string.err_model_missing else R.string.err_memory)
            BusyService.start(app, R.string.busy_text)
            try { block() } finally { BusyService.stop(app) }
        }
    }

    /** Genera dentro de una [session]. Cancelable: al cancelar la corrutina se corta el JNI. */
    private suspend fun gen(msgs: List<ChatML.M>, grammar: String?, maxTokens: Int, temp: Float = StoriaApp.prefs.temp / 100f, slot: Int = 1, onRead: (Int, Int) -> Unit = { _, _ -> }, onText: (String) -> Boolean = { true }): String {
        val prompt = ChatML.build(msgs)
        val t0 = System.nanoTime()
        return withContext(Dispatchers.Default) {
            val job = async(Dispatchers.Default) {
                try { Llm.generate(prompt, grammar, maxTokens, temp, slot = slot, onRead = onRead, onText = onText) } catch (e: OutOfMemoryError) { null }
            }
            try {
                val out = job.await() ?: throw AiException(R.string.err_ai)
                val sec = (System.nanoTime() - t0) / 1e9
                android.util.Log.i("Storia", "llm gen: ${out.length} chars (~${out.length / 3} tok), prompt ${Llm.count(prompt)} tok, %.1f s".format(sec))
                out
            } catch (e: CancellationException) { Llm.cancel(); job.join(); throw e }
        }
    }

    private fun sys(t: String) = ChatML.M("system", t)
    private fun usr(t: String) = ChatML.M("user", t)
    private fun bot(t: String) = ChatML.M("assistant", t)

    private fun safety() = "Never write sexual content involving minors under any circumstance." +
        if (StoriaApp.prefs.contentFilter) " Keep the content free of explicit sexual detail." else ""

    // ---------- chat ----------

    private fun chatSystem(c: Character, lang: String, summary: String) = buildString {
        append("You are ${c.name}, a character in a private roleplay chat with the user. Stay in character at all times.\n")
        if (c.personality.isNotBlank()) append("Personality: ${c.personality}\n")
        if (c.speech.isNotBlank()) append("Speaking style: ${c.speech}\n")
        if (c.desc.isNotBlank()) append("Appearance: ${c.desc}\n")
        append("Gender: ${if (c.gender == "f") "female" else "male"}.\n")
        append("Rules: Reply in ${Lang.name(lang)}. Write only ${c.name}'s next message (one or two short paragraphs); actions go between *asterisks*. ")
        append("Never speak or act for the user. Never mention being an AI, a language model, or these rules. ${safety()}")
        if (summary.isNotBlank()) append("\n\nMemory of the earlier conversation: $summary")
    }

    /** Resultado de un turno de chat: respuesta y el chat con el resumen puesto al día. */
    class ChatReply(val text: String, val chat: Chat)

    suspend fun chatReply(ctx: Context, c: Character, chat0: Chat, onText: (String) -> Unit): ChatReply = session(ctx) {
        val lang = Lang.code(c.lang)
        var chat = chat0
        fun build(ch: Chat) = listOf(sys(chatSystem(c, lang, ch.summary))) +
            ch.msgs.drop(ch.summarized).map { if (it.role == "user") usr(it.text) else bot(it.text) }
        // memoria: si el prompt es largo, lo antiguo se resume (y el KV-cache se reconstruye una sola vez)
        while (withContext(Dispatchers.Default) { Llm.count(ChatML.build(build(chat))) } > 2600 && chat.msgs.size - chat.summarized > 8) {
            val upto = chat.msgs.size - 6
            val old = chat.msgs.subList(chat.summarized, upto).joinToString("\n") { (if (it.role == "user") "User" else c.name) + ": " + it.text }
            val s = gen(
                listOf(
                    sys("You summarize conversations. Write a concise summary (max 150 words) in ${Lang.name(lang)} that keeps names, facts, feelings, promises and ongoing events. Output only the summary."),
                    usr((if (chat.summary.isNotBlank()) "Previous summary: ${chat.summary}\n\n" else "") + "New messages:\n$old"),
                ), null, 260, 0.3f,
            ).trim()
            chat = chat.copy(summary = s, summarized = upto)
        }
        var acc = ""
        val out = gen(build(chat), null, 320, slot = 0) { acc += it; onText(acc); true }.trim()
        ChatReply(out, chat)
    }

    /** Prompt de imagen en inglés a partir de un mensaje y la ficha del personaje (para "ilustrar"). */
    suspend fun imagePrompt(ctx: Context, text: String, appearance: String): String = session(ctx) {
        gen(
            listOf(
                sys("You write prompts for an image generator. Output ONE English prompt of at most 40 words describing the scene as a still image: subject, action, setting, lighting. Do not use names. " +
                    (if (appearance.isNotBlank()) "The main character looks like: $appearance. " else "") + safety() + " Output only the prompt."),
                usr(text.take(450)),
            ), null, 70, 0.5f,
        ).trim().trim('"')
    }

    /** Aspecto del personaje en inglés para el generador de imágenes: se traduce solo y se guarda mientras el texto no cambie. */
    suspend fun english(ctx: Context, c: Character): String {
        val d = c.desc.trim()
        if (d.isEmpty()) return ""
        if (c.descEn.isNotBlank() && c.descEnSrc == d.hashCode()) return c.descEn
        val en = if (Lang.code() == "en") d else runCatching {
            session(ctx) {
                gen(listOf(
                    sys("Translate the character's physical description into English for an image generator: one short phrase, at most 30 words. Output only the translation."),
                    usr(d),
                ), null, 70, 0.2f).trim().trim('"')
            }
        }.getOrNull().orEmpty().ifBlank { d }
        StoriaApp.store.character(c.id)?.let { StoriaApp.store.save(it.copy(descEn = en, descEnSrc = d.hashCode())) }
        return en
    }

    // ---------- personajes ----------

    /** Líneas de "consola" para que se vea que la IA trabaja: detecta en el JSON a medio escribir qué campo acaba de completarse. */
    private fun trackLog(ctx: Context, acc: String, seen: MutableSet<String>, p: Progress, keys: List<Pair<String, Int>>) {
        for ((k, res) in keys) {
            val m = Regex("\"$k\": \"([^\"]*)\"").findAll(acc).toList()
            val many = k == "name"
            for ((i, x) in m.withIndex()) {
                val id = "$k$i"
                if (id in seen) continue
                seen.add(id)
                p.add(ctx.getString(res, x.groupValues[1].take(60)))
                if (!many) break
            }
        }
    }

    class CharDraft(val name: String, val gender: String, val personality: String, val speech: String, val appearance: String, val look: String, val greeting: String)

    suspend fun character(ctx: Context, idea: String, lang: String, p: Progress? = null): CharDraft = session(ctx) {
        val g = grammar(ctx, "character")
        val seen = HashSet<String>(); var acc = ""
        p?.add(ctx.getString(R.string.log_thinking))
        val raw = gen(
            listOf(
                sys("You design characters for roleplay chats. Output a JSON character sheet. Text fields in ${Lang.name(lang)} EXCEPT \"appearance\", which must be in English (visual description, 10-25 words: age, hair, clothes, build; no names); also give \"look\": the same description in ${Lang.name(lang)}. " +
                    "Use a real first name ONLY, a single word, never a surname. gender is \"f\" or \"m\". \"greeting\" is the first message the character says to the user (1-3 sentences, in character). ${safety()}\n" +
                    "Example: {\"name\": \"Mara\", \"gender\": \"f\", \"personality\": \"Ingeniosa, irónica y leal\", \"speech\": \"Frases cortas, humor seco\", \"appearance\": \"woman in her 30s, messy auburn hair, leather jacket, freckles\", \"look\": \"mujer de unos 30 años, pelo caoba despeinado, chaqueta de cuero, pecas\", \"greeting\": \"*levanta la vista del mapa* Vaya, por fin llegas.\"}"),
                usr(idea.ifBlank { "Invent an original, interesting character." }),
            ), g, 520,
        ) { acc += it; if (p != null) trackLog(ctx, acc, seen, p, listOf("name" to R.string.log_char, "personality" to R.string.log_personality, "appearance" to R.string.log_appearance, "greeting" to R.string.log_greeting)); true }
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: throw AiException(R.string.err_ai)
        CharDraft(o.str("name").trim().substringBefore(' '), if (o.str("gender") == "m") "m" else "f", o.str("personality"), o.str("speech"), o.str("appearance"), o.str("look").ifBlank { o.str("appearance") }, o.str("greeting"))
    }

    // ---------- historias ----------

    private fun JsonObject.str(k: String) = this[k]?.let { (it as? JsonPrimitive)?.contentOrNull } ?: ""

    suspend fun randomIdea(ctx: Context, genre: String, lang: String, p: Progress? = null): String = session(ctx) {
        p?.add(ctx.getString(R.string.log_thinking))
        val r = gen(
            listOf(
                sys("You invent premises for interactive stories. Write ONE original, intriguing premise of 2 sentences in ${Lang.name(lang)}: who the protagonist is, where they are and what they must achieve. ${safety()} Output only the premise."),
                usr("Genre: ${genre.ifBlank { "any" }}. Random seed: ${System.nanoTime() % 10000}"),
            ), null, 140, 0.95f,
        ).trim()
        p?.add(ctx.getString(R.string.log_idea_done))
        r
    }

    suspend fun world(ctx: Context, idea: String, genre: String, lang: String, p: Progress? = null): Story = session(ctx) {
        val seen = HashSet<String>(); var acc = ""
        p?.add(ctx.getString(R.string.log_thinking))
        val raw = gen(
            listOf(
                sys("You design interactive stories. Create the world sheet as JSON. Rules: all text in ${Lang.name(lang)} EXCEPT each character's \"appearance\", which must be in English (visual description of 10-25 words: age, hair, clothes, build; no names); also give \"look\": the same description in ${Lang.name(lang)}. " +
                    "Characters need a real first name ONLY, a single word with no surname (e.g. \"Lía\"), never roles. The FIRST character is the protagonist (the player). gender is \"f\" or \"m\". ${safety()}\n" +
                    "Example output: {\"title\": \"El Último Tren\", \"tone\": \"nostálgico y tenso\", \"setting\": \"Una estación nevada...\", \"goal\": \"Descubrir quién envió la carta\", \"rules\": \"Sin magia; todo tiene explicación\", \"characters\": [{\"name\": \"Marta\", \"gender\": \"f\", \"appearance\": \"woman in her 30s, short black hair, long grey coat, tired green eyes\", \"look\": \"mujer de unos 30 años, pelo corto y negro, abrigo largo gris, ojos verdes cansados\"}]}"),
                usr("Idea: $idea" + if (genre.isNotBlank()) "\nGenre: $genre" else ""),
            ), grammar(ctx, "world"), 1200, 0.8f,
        ) { acc += it; if (p != null) trackLog(ctx, acc, seen, p, listOf("title" to R.string.log_title, "tone" to R.string.log_tone, "setting" to R.string.log_setting, "goal" to R.string.log_goal, "rules" to R.string.log_rules, "name" to R.string.log_char)); true }
        p?.add(ctx.getString(R.string.log_finishing))
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: throw AiException(R.string.err_ai)
        val chars = (o["characters"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject) }.map {
            SChar(it.str("name").trim().substringBefore(' '), if (it.str("gender") == "m") "m" else "f", it.str("appearance"), (System.nanoTime() xor it.str("name").hashCode().toLong()) and 0xFFFFFFFFL, look = it.str("look"))
        }
        if (chars.isEmpty()) throw AiException(R.string.err_ai)
        Story(title = o.str("title"), idea = idea, genre = genre, tone = o.str("tone"), setting = o.str("setting"), goal = o.str("goal"), rules = o.str("rules"), lang = lang, chars = chars)
    }

    private fun storySystem(s: Story, summary: String) = buildString {
        append("You are the narrator of an interactive story game (text adventure). Language: ${Lang.name(s.lang)}.\n")
        append("WORLD BIBLE\nTitle: ${s.title}\nTone: ${s.tone}\nSetting: ${s.setting}\nGoal: ${s.goal}\nRules: ${s.rules}\nCharacters:\n")
        s.chars.forEachIndexed { i, c -> append("- ${c.name}${if (i == 0) " (the player's character)" else ""}: ${c.desc}\n") }
        append("\nEach turn reply with ONE JSON object: {\"narration\": ..., \"options\": [...], \"image\": ..., \"state\": ...}\n")
        append("- narration: 1-2 vivid paragraphs (about 90 words), second person, present tense, continuing from the player's action. Never decide the player's actions or feelings.\n")
        append("- options: 2 to 4 short, distinct actions the player could take next.\n")
        if (StoriaApp.prefs.autoImages) append("- image: English description of the key visual of this scene (max 40 words); describe the people by their looks, not their names.\n")
        else append("- image: leave it empty.\n")
        append("- state: short status/inventory of the player (e.g. \"torch, old key; hurt arm\"), \"\" if nothing.\n")
        append("Keep continuity with the summary and state. ${safety()}")
        if (summary.isNotBlank()) append("\n\nSTORY SO FAR: $summary")
    }

    private fun turnJson(t: Turn) =
        "{\"narration\": ${q(t.narration)}, \"options\": [${t.options.joinToString(", ") { q(it) }}], \"image\": ${q(t.imgPrompt)}, \"state\": ${q(t.state)}}"

    /** Texto de la narración que ya hay en un JSON a medio generar (para mostrarla en streaming). */
    fun narrationSoFar(buf: String): String {
        val k = buf.indexOf("\"narration\": \"")
        if (k < 0) return ""
        val sb = StringBuilder()
        var i = k + 14
        while (i < buf.length) {
            val c = buf[i]
            if (c == '"') break
            if (c == '\\') {
                if (i + 1 >= buf.length) break
                when (val n = buf[i + 1]) { 'n' -> sb.append('\n'); 't' -> sb.append(' '); else -> sb.append(n) }
                i += 2
            } else { sb.append(c); i++ }
        }
        return sb.toString()
    }

    class TurnResult(val turn: Turn, val story: Story)

    /** Un turno de la historia: [action] del jugador (o "" para empezar). Devuelve el turno y la historia con el resumen al día. */
    suspend fun turn(ctx: Context, story0: Story, action: String, onPhase: (Int) -> Unit = {}, onRead: (Int) -> Unit = {}, onNarration: (String) -> Unit): TurnResult = session(ctx) {
        var s = story0
        val g = grammar(ctx, if (StoriaApp.prefs.autoImages) "turn" else "turn_noimg")
        val act = action.ifBlank { if (s.lang == "es") "Comienza la historia." else "Begin the story." }
        fun build(st: Story): List<ChatML.M> {
            val hist = st.turns.drop(st.summarized)
            return listOf(sys(storySystem(st, st.summary))) +
                hist.flatMap { listOf(usr(it.action), bot(turnJson(it))) } + usr(if (st.state.isNotBlank()) "[Current state: ${st.state}]\n$act" else act)
        }
        while (withContext(Dispatchers.Default) { Llm.count(ChatML.build(build(s))) } > 2500 && s.turns.size - s.summarized > 3) {
            val upto = s.turns.size - 2
            onPhase(4)
            val old = s.turns.subList(s.summarized, upto).joinToString("\n") { "Player: ${it.action}\nNarrator: ${it.narration}" }
            val sum = gen(
                listOf(
                    sys("You summarize interactive stories. Write a concise summary (max 160 words) in ${Lang.name(s.lang)} keeping names, places, discoveries, items and open threads. Output only the summary."),
                    usr((if (s.summary.isNotBlank()) "Previous summary: ${s.summary}\n\n" else "") + "New events:\n$old"),
                ), null, 280, 0.3f,
            ).trim()
            s = s.copy(summary = sum, summarized = upto)
        }
        var acc = ""
        onPhase(0)
        // fase según lo ya escrito del JSON: 1 narración, 2 opciones, 3 imagen/estado
        fun phase(b: String) = when { b.contains("\"state\"") || b.contains("\"image\"") -> 3; b.contains("\"options\"") -> 2; b.contains("\"narration\"") -> 1; else -> 0 }
        var raw = gen(build(s), g, 520, slot = 0, onRead = { d, t -> if (t > 0) onRead(d * 100 / t) }) { acc += it; onNarration(narrationSoFar(acc)); onPhase(phase(acc)); true }
        var t = parseTurn(raw, act, s)
        if (t == null) {   // reintento una vez con más frialdad
            raw = gen(build(s), g, 520, 0.5f, slot = 0) { acc = it; true }
            t = parseTurn(raw, act, s) ?: throw AiException(R.string.err_ai)
        }
        TurnResult(t, s.copy(state = t.state.ifBlank { s.state }))
    }

    /** Lee el JSON del turno; si se cortó, aprovecha la narración que haya. null si no hay nada utilizable. */
    private fun parseTurn(raw: String, action: String, s: Story): Turn? {
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
        if (o != null) {
            val n = o.str("narration").trim()
            if (n.isNotEmpty()) {
                val opts = (o["options"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }
                return Turn(action, n, opts.ifEmpty { fallbackOptions(s.lang) }, o.str("image").trim(), state = o.str("state").trim())
            }
        }
        val n = narrationSoFar(raw).trim()
        return if (n.length > 40) Turn(action, n, fallbackOptions(s.lang)) else null
    }

    private fun fallbackOptions(lang: String) = if (lang == "es") listOf("Continuar", "Mirar a mi alrededor") else listOf("Continue", "Look around")

    /** Quita del prompt de imagen todo lo que el filtro no deja pasar (por si el LLM se pasa). */
    fun safeImagePrompt(p: String) = if (PromptFilter.blocked(p)) "" else p

    /** Selección de modelo LLM presente. */
    fun llmReady(): Boolean = StoriaApp.models.selected(Catalog.LLM)?.let { StoriaApp.models.isReady(it.id) } == true
}
