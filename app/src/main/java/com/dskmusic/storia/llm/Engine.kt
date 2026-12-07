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
import com.dskmusic.storia.data.StoryOpts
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
    /** Recordatorio del idioma al final de cada mensaje del usuario (en el propio idioma: los modelos pequeños lo obedecen mejor). */
    fun tag(code: String) = if (code == "es") "\n(Responde SIEMPRE en español.)" else "\n(ALWAYS answer in English.)"
    /** Igual, para las fichas JSON: "appearance" va siempre en inglés (lo lee el generador de imágenes). */
    fun tagSheet(code: String) = if (code == "es") "\n(Todo el texto en español, salvo \"appearance\", que va en inglés.)" else "\n(ALWAYS answer in English.)"
}

/** Orquesta el LLM: prompts, gramáticas, memoria (resumen) y lectura de la salida. Todo bajo el candado de IA. */
object Engine {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private fun grammar(ctx: Context, name: String) = ctx.assets.open("grammars/$name.gbnf").bufferedReader().use { it.readText() }
    private fun q(s: String) = json.encodeToString(String.serializer(), s)

    // ---------- ejecución ----------

    /** Una sesión con el LLM cargado: toma el candado, descarga otros modelos si hace falta y mantiene el proceso vivo (servicio). */
    suspend fun <T> session(ctx: Context, fresh: Boolean = false, block: suspend () -> T): T {
        val app = ctx.applicationContext
        return Resident.lock.withLock {
            // momentos clave (premisa, mundo, personaje): se libera TODO antes de cargar, para empezar con la memoria limpia
            if (fresh) withContext(Dispatchers.Default) { Resident.releaseAll(); System.gc() }
            Resident.prepare(app, Resident.Kind.LLM)
            val err = withContext(Dispatchers.Default) { try { Llm.ensure(app) } catch (e: OutOfMemoryError) { Resident.releaseAll(); "oom" } }
            if (err != null) throw AiException(if (err == "model") R.string.err_model_missing else R.string.err_memory)
            BusyService.start(app, R.string.busy_text)
            val perf = if (StoriaApp.prefs.perfMode) runCatching { Perf.start(app) }.getOrNull() else null
            try { block() } finally { perf?.stop(); BusyService.stop(app) }
        }
    }

    /** Genera dentro de una [session]. Cancelable: al cancelar la corrutina se corta el JNI. */
    private suspend fun gen(msgs: List<ChatML.M>, grammar: String?, maxTokens: Int, temp: Float = StoriaApp.prefs.temp / 100f, slot: Int = 1, repeat: Float = 1.08f, histPen: Int = 0, onRead: (Int, Int) -> Unit = { _, _ -> }, onText: (String) -> Boolean = { true }): String {
        val prompt = ChatML.build(msgs)
        val t0 = System.nanoTime()
        return withContext(Dispatchers.Default) {
            val job = async(Dispatchers.Default) {
                try { Llm.generate(prompt, grammar, maxTokens, temp, repeat = repeat, slot = slot, histPen = histPen, onRead = onRead, onText = onText) } catch (e: OutOfMemoryError) { null }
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

    // ---------- asistente (el modelo sin prompt de sistema) ----------

    /** Responde a la conversación tal cual, sin instrucciones ni personaje. Si no cabe en el contexto se descartan los mensajes más antiguos. */
    suspend fun assistant(ctx: Context, msgs: List<ChatML.M>, onText: (String) -> Unit): String = session(ctx) {
        var h = msgs
        while (h.size > 1 && withContext(Dispatchers.Default) { Llm.count(ChatML.build(h)) } > 2800) h = h.drop(1)
        while (h.size > 1 && h.first().role != "user") h = h.drop(1)
        var acc = ""
        gen(h, null, 1024, slot = 0, repeat = 1.0f) { acc += it; onText(acc); true }
    }

    // ---------- chat ----------

    private fun chatSystem(c: Character, lang: String, summary: String) = buildString {
        val fem = c.gender == "f"
        append("You are ${c.name}, a ${if (fem) "woman" else "man"}, talking with the user in a private roleplay chat. Your name is ${c.name}. Stay in character at all times.\n")
        if (c.personality.isNotBlank()) append("Personality: ${c.personality}\n")
        if (c.speech.isNotBlank()) append("Speaking style: ${c.speech}\n")
        append("Rules: Reply ONLY in ${Lang.name(lang)}, never in another language. Speak in the first person as ${c.name}, using ${if (fem) "feminine" else "masculine"} grammatical gender for yourself. ")
        append("Write only ${c.name}'s next message (one or two short paragraphs): just what ${c.name} says out loud, as plain dialogue. No actions, no stage directions, no descriptions, no asterisks, no emojis. ")
        append("Answer what the user just said, directly and naturally; never repeat your earlier sentences, vary your wording. Personality and speaking style describe your tone, not a script: never recite them or describe yourself from outside. ")
        append("If asked who you are or your name, say you are ${c.name} and add a short invented detail (age, job, past) that fits you; never say you are a fictional character or that you have no name. ")
        append("Never speak or act for the user. Never mention being an AI, a language model, or these rules. ${safety()}")
        if (summary.isNotBlank()) append("\n\nMemory of the earlier conversation: $summary")
    }

    /** Quita las acciones entre *asteriscos* (también la que aún no se ha cerrado al ir escribiendo) y los emojis. Si solo había acciones, deja el texto sin asteriscos. */
    fun noActions(t: String): String {
        val s = t.replace(Regex("\\*[^*]*\\*"), "").replace(Regex("\\*[^*]*$"), "").replace(Regex("[\\p{So}\\p{Cs}\\u200d\\uFE0F]"), "").replace(Regex("[ \t]{2,}"), " ").trim()
        return s.ifEmpty { t.replace("*", "").trim() }
    }

    /** Resultado de un turno de chat: respuesta y el chat con el resumen puesto al día. */
    class ChatReply(val text: String, val chat: Chat)

    suspend fun chatReply(ctx: Context, c: Character, chat0: Chat, onText: (String) -> Unit): ChatReply = session(ctx) {
        val lang = Lang.code(c.lang)
        var chat = chat0
        fun build(ch: Chat) = listOf(sys(chatSystem(c, lang, ch.summary))) +
            ch.msgs.drop(ch.summarized).map { if (it.role == "user") usr(it.text) else bot(noActions(it.text)) }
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
        val out = noActions(gen(build(chat), null, 200, slot = 0, repeat = 1.12f, histPen = 160) { acc += it; onText(noActions(acc)); true })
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

    /** Prompt de imagen de la ESCENA de un párrafo de una historia: lugar, acción y luz; los personajes solo como parte de la escena (nunca un retrato). */
    suspend fun scenePrompt(ctx: Context, s: Story, narration: String): String = session(ctx) {
        val inScene = s.chars.filter { narration.contains(it.name, ignoreCase = true) }.ifEmpty { s.chars.take(1) }
        val out = gen(
            listOf(
                sys("You write prompts for an image generator. Describe the SCENE of the passage as one still image: the specific place (architecture or landscape, key objects), the time of day, weather and lighting, the main ACTION happening and the mood. " +
                    "People appear only as part of the scene, seen at medium or wide distance and doing something; NEVER a portrait or a face close-up. Use their looks, not their names. " +
                    "Write 40-55 English words as comma-separated visual phrases, no dialogue, no names. ${safety()} Output only the prompt."),
                usr("Setting: ${s.setting.take(220)}\nGenre: ${s.genre.ifBlank { "any" }}\nPeople: " + inScene.joinToString("; ") { it.desc.take(120) } + "\nPassage: ${narration.take(700)}"),
            ), null, 110, 0.6f,
        ).trim().trim('"')
        if (out.isBlank()) "" else "$out, wide cinematic shot, detailed environment"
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

    suspend fun character(ctx: Context, idea: String, lang: String, p: Progress? = null): CharDraft = session(ctx, fresh = true) {
        val g = grammar(ctx, "character")
        val seen = HashSet<String>(); var acc = ""
        p?.add(ctx.getString(R.string.log_thinking))
        val raw = gen(
            listOf(
                sys("You design characters for roleplay chats. Output a JSON character sheet. Text fields in ${Lang.name(lang)} EXCEPT \"appearance\", which must be in English (visual description, 10-25 words: age, hair, clothes, build; no names); also give \"look\": the same description in ${Lang.name(lang)}. " +
                    "Make the character vivid and specific: a distinctive personality with a contradiction or quirk, an unusual way of speaking, no clichés. Never a surname. gender is \"f\" or \"m\" and MUST match the person in \"appearance\". " +
                    "Fields: \"personality\" = 3 or 4 short traits separated by commas (not a sentence). \"speech\" = HOW the character talks (rhythm, vocabulary, habits), as a short description; never a sentence spoken by the character and never an introduction. " +
                    "\"greeting\" = the first thing the character says to the user: one or two natural sentences in the first person, matching the personality, with no actions, no asterisks and no stage directions. ${safety()}\n" +
                    "Example 1: {\"name\": \"<first name>\", \"gender\": \"f\", \"personality\": \"Ingeniosa, irónica, leal, un poco impaciente\", \"speech\": \"Frases cortas y humor seco, sin rodeos\", \"appearance\": \"woman in her 30s, messy auburn hair, leather jacket, freckles\", \"look\": \"mujer de unos 30 años, pelo caoba despeinado, chaqueta de cuero, pecas\", \"greeting\": \"Vaya, por fin llegas. Llevo un buen rato esperándote.\"}\n" +
                    "Example 2: {\"name\": \"<first name>\", \"gender\": \"m\", \"personality\": \"Cálido, paciente, soñador, torpe con la tecnología\", \"speech\": \"Habla despacio, con refranes y diminutivos\", \"appearance\": \"man in his 60s, white beard, round glasses, knitted sweater\", \"look\": \"hombre de unos 60 años, barba blanca, gafas redondas, jersey de punto\", \"greeting\": \"Hola, pasa, pasa. ¿Te preparo un café mientras charlamos?\"}"),
                usr(idea.ifBlank { "Invent an original, interesting character." } + Lang.tagSheet(lang)),
            ), g, 520,
        ) { acc += it; if (p != null) trackLog(ctx, acc, seen, p, listOf("name" to R.string.log_char, "personality" to R.string.log_personality, "appearance" to R.string.log_appearance, "greeting" to R.string.log_greeting)); true }
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: throw AiException(R.string.err_ai)
        val look = o.str("appearance")
        // el género sigue a lo que se dibuja: si la apariencia dice mujer u hombre, manda sobre el campo "gender" (el retrato sale de "appearance")
        val fem = Regex("\\b(woman|girl|female|lady)\\b", RegexOption.IGNORE_CASE).containsMatchIn(look)
        val mal = Regex("\\b(man|boy|male|guy)\\b", RegexOption.IGNORE_CASE).containsMatchIn(look)
        val gender = if (fem && !mal) "f" else if (mal && !fem) "m" else if (o.str("gender") == "m") "m" else "f"
        // el estilo de hablar no puede ser una presentación del personaje ("Soy un robot…")
        val speech = o.str("speech").trim().let { if (Regex("^(soy|yo soy|i am|i'm)\\b", RegexOption.IGNORE_CASE).containsMatchIn(it)) "" else it }
        // el nombre lo elige el código (el modelo pequeño repite los mismos); si el saludo decía el nombre que escribió el modelo, se cambia
        val own = o.str("name").trim().substringBefore(' ')
        val name = NamePool.pick(gender, Registry.names(ctx)).also { Registry.addNames(ctx, listOf(it)) }
        CharDraft(name, gender, o.str("personality"), speech, look, o.str("look").ifBlank { look }, NamePool.swap(noActions(o.str("greeting")), own, name))
    }

    // ---------- historias ----------

    private fun JsonObject.str(k: String) = this[k]?.let { (it as? JsonPrimitive)?.contentOrNull } ?: ""

    suspend fun randomIdea(ctx: Context, genre: String, lang: String, opts: StoryOpts = StoryOpts(), p: Progress? = null): String = session(ctx, fresh = true) {
        p?.add(ctx.getString(R.string.log_thinking))
        val r = gen(
            listOf(
                sys("You invent premises for interactive stories. Write ONE original, intriguing premise of 2 or 3 sentences in ${Lang.name(lang)}: a specific protagonist with a flaw or a secret, a vivid and unusual place, a concrete goal with something at stake, and an unexpected complication. " +
                    "Be specific and surprising; avoid clichés (chosen one, ancient prophecy, generic kingdoms, mysterious strangers). ${if (opts.pname.isBlank()) "Give the protagonist no name. " else ""}${safety()} Output only the premise."),
                usr("Genre: ${genre.ifBlank { "any" }}." + (genderText(opts.pgender).takeIf { it.isNotBlank() }?.let { " The protagonist MUST be $it." } ?: "") + (if (opts.pname.isNotBlank()) " The protagonist is named ${opts.pname}." else "") + (if (opts.others.isNotEmpty()) " Other characters: ${opts.others.joinToString(", ")}." else "") + " Draw inspiration from: ${Registry.seedWords()}." + Registry.ideas(ctx).let { if (it.isEmpty()) "" else " Do not repeat the themes of these earlier premises: " + it.joinToString(" | ") { x -> "\"$x…\"" } + "." } + Lang.tag(lang)),
            ), null, 170, 0.95f,
        ).trim()
        Registry.addIdea(ctx, r)
        p?.add(ctx.getString(R.string.log_idea_done))
        r
    }

    private fun genderText(g: String) = when {
        g == "f" -> "a woman (female: she/her, feminine forms)"; g == "m" -> "a man (male: he/him, masculine forms)"
        g == "nb" -> "non-binary (avoid gendered pronouns and words about them where the language allows)"
        g == "fl" -> "gender-fluid (do not fix a gender; use neutral wording)"
        g.startsWith("x:") -> "described by the user as: ${g.drop(2)}"
        else -> ""
    }

    /** Reglas de las opciones de creación (complejidad, dificultad, ritmo, género) para el prompt de la historia. */
    private fun optsRules(o: StoryOpts) = buildString {
        genderText(o.pgender).takeIf { it.isNotBlank() }?.let { append("The protagonist is $it. ") }
        when (o.complexity) {
            0 -> append("Keep it SIMPLE: plain vocabulary, short sentences, a straightforward plot, few characters. ")
            2 -> append("Make it COMPLEX: layered plot with secrets and twists, rich vocabulary, characters with their own motives. ")
        }
        when (o.difficulty) {
            0 -> append("Difficulty EASY: obstacles are mild, mistakes are forgiven, the player rarely gets hurt or fails. ")
            2 -> append("Difficulty HARD: choices have real consequences, resources are scarce, mistakes can cost items, health or allies, enemies and puzzles are cunning and the player can fail. ")
        }
        when (o.pace) {
            0 -> append("Calm, atmospheric pacing. ")
            2 -> append("Fast, tense pacing with constant momentum. ")
        }
    }

    private fun turnsFor(o: StoryOpts) = when (o.length) { 0 -> 10; 1 -> 20; 2 -> 40; else -> 0 }

    suspend fun world(ctx: Context, idea: String, genre: String, lang: String, opts: StoryOpts = StoryOpts(), p: Progress? = null): Story = session(ctx, fresh = true) {
        val seen = HashSet<String>(); var acc = ""
        p?.add(ctx.getString(R.string.log_thinking))
        val raw = gen(
            listOf(
                sys("You design interactive stories. Create the world sheet as JSON. Rules: all text in ${Lang.name(lang)} EXCEPT each character's \"appearance\", which must be in English (visual description of 10-25 words: age, hair, clothes, build; no names); also give \"look\": the same description in ${Lang.name(lang)}. " +
                    "Make the world vivid and specific (sensory setting, a goal with stakes, clear rules) with an original title; no clichés. Characters need a real first name ONLY, never roles, never surnames. The FIRST character is the protagonist (the player). " +
                    "Create ${when (opts.complexity) { 0 -> "2"; 2 -> "4 or 5"; else -> "3" }} characters. gender is \"f\" or \"m\" (the closest match for voice). ${optsRules(opts)}${safety()}\n" +
                    "Example output: {\"title\": \"El Último Tren\", \"tone\": \"nostálgico y tenso\", \"setting\": \"Una estación nevada...\", \"goal\": \"Descubrir quién envió la carta\", \"rules\": \"Sin magia; todo tiene explicación\", \"characters\": [{\"name\": \"<first name>\", \"gender\": \"f\", \"appearance\": \"woman in her 30s, short black hair, long grey coat, tired green eyes\", \"look\": \"mujer de unos 30 años, pelo corto y negro, abrigo largo gris, ojos verdes cansados\"}]}"),
                usr("Idea: $idea" + (if (genre.isNotBlank()) "\nGenre: $genre" else "") +
                    (genderText(opts.pgender).takeIf { it.isNotBlank() }?.let { "\nThe protagonist (first character) MUST be $it, and the idea and the appearance must match that; if the idea says otherwise, change it." } ?: "") +
                    (if (opts.pname.isNotBlank()) "\nThe protagonist is named ${opts.pname}." else "") +
                    (if (opts.others.isNotEmpty()) "\nAlso include these characters by name: ${opts.others.joinToString(", ")}." else "") +
                    (Registry.titles(ctx).takeIf { it.isNotEmpty() }?.let { "\nDo not reuse these titles: ${it.joinToString(", ")}." } ?: "") + Lang.tagSheet(lang)),
            ), grammar(ctx, "world"), 1200, 0.8f,
        ) { acc += it; if (p != null) trackLog(ctx, acc, seen, p, listOf("title" to R.string.log_title, "tone" to R.string.log_tone, "setting" to R.string.log_setting, "goal" to R.string.log_goal, "rules" to R.string.log_rules, "name" to R.string.log_char)); true }
        p?.add(ctx.getString(R.string.log_finishing))
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: throw AiException(R.string.err_ai)
        val chars = (o["characters"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject) }.map {
            SChar(it.str("name").trim().substringBefore(' '), if (it.str("gender") == "m") "m" else "f", it.str("appearance"), (System.nanoTime() xor it.str("name").hashCode().toLong()) and 0xFFFFFFFFL, look = it.str("look"))
        }.toMutableList()
        if (chars.isEmpty()) throw AiException(R.string.err_ai)
        // género pedido por el usuario: manda sobre lo que haya escrito el modelo
        if (opts.pgender == "f" || opts.pgender == "m") chars[0] = chars[0].copy(gender = opts.pgender)
        // los nombres los elige el código (el modelo pequeño repite los mismos); los pedidos por el usuario mandan. Cada cambio se aplica también al texto del mundo.
        val swaps = mutableListOf<Pair<String, String>>()
        fun rename(i: Int, new: String) { val old = chars[i].name; if (old != new) { swaps.add(old to new); chars[i] = chars[i].copy(name = new) } }
        val taken = Registry.names(ctx).toMutableList()
        for (i in chars.indices) { val n = NamePool.pick(chars[i].gender, taken + opts.pname + opts.others); taken.add(n); rename(i, n) }
        if (opts.pname.isNotBlank()) rename(0, opts.pname.trim())
        opts.others.forEachIndexed { i, n ->
            if (chars.none { it.name.equals(n, true) }) {
                if (i + 1 < chars.size) rename(i + 1, n)
                else chars.add(SChar(n, "f", "", (System.nanoTime() xor n.hashCode().toLong()) and 0xFFFFFFFFL))
            }
        }
        fun fix(t: String) = swaps.fold(t) { a, (old, new) -> NamePool.swap(a, old, new) }
        // el aspecto del protagonista debe decir su género (lo lee el generador de imágenes)
        val gw = when (opts.pgender) { "f" -> "woman"; "m" -> "man"; "nb", "fl" -> "androgynous person"; else -> "" }
        if (gw.isNotEmpty() && !Regex("woman|man|girl|boy|female|male|person|lady|guy", RegexOption.IGNORE_CASE).containsMatchIn(chars[0].desc)) chars[0] = chars[0].copy(desc = "$gw, ${chars[0].desc}")
        val title = fix(o.str("title"))
        Registry.addTitle(ctx, title); Registry.addNames(ctx, chars.map { it.name })
        Story(title = title, idea = idea, genre = genre, tone = fix(o.str("tone")), setting = fix(o.str("setting")), goal = fix(o.str("goal")), rules = fix(o.str("rules")), lang = lang, chars = chars, opts = opts)
    }

    private fun storySystem(s: Story, summary: String) = buildString {
        val o = s.opts
        append("You are the narrator of an interactive story game (text adventure). Write ALL text in ${Lang.name(s.lang)}, never in another language.\n")
        append("WORLD BIBLE\nTitle: ${s.title}\nTone: ${s.tone}\nSetting: ${s.setting}\nGoal: ${s.goal}\nRules: ${s.rules}\nCharacters:\n")
        s.chars.forEachIndexed { i, c -> append("- ${c.name}${if (i == 0) " (the player's character${genderText(o.pgender).takeIf { it.isNotBlank() }?.let { ", $it" } ?: ""})" else ""}: ${c.desc}\n") }
        append("\nEach turn reply with ONE JSON object: {\"narration\": ..., \"options\": [...], \"image\": ..., \"state\": ...}\n")
        val voice = when (o.person) {
            "1" -> "first person singular (\"I\"), present tense, as if the protagonist were telling it"
            "3" -> "third person (about the protagonist by name), present tense"
            else -> "second person, present tense"
        }
        val words = when (o.complexity) { 0 -> 70; 2 -> 120; else -> 90 }
        append("- narration: 1-2 vivid paragraphs (about $words words), $voice, continuing from the player's action with concrete sensory details. Never decide the player's actions or feelings beyond the chosen action. Advance the plot every turn (a clue, an event or a complication) and never repeat earlier phrases.\n")
        append("- options: ${when (o.complexity) { 0 -> "2 or 3"; 2 -> "3 or 4"; else -> "2 to 4" }} short actions the player could take next, meaningfully different from each other (bold, clever, cautious, kind...).\n")
        if (StoriaApp.prefs.autoImages) append("- image: English description of the key visual of this scene (max 40 words); describe the place and the action as a wide shot (people small in the scene, never a face close-up) and the people by their looks, not their names.\n")
        else append("- image: leave it empty.\n")
        append("- state: short status/inventory of the player (e.g. \"torch, old key; hurt arm\"), \"\" if nothing.\n")
        append("Keep continuity with the summary and state. ")
        optsRules(o).takeIf { it.isNotBlank() }?.let { append(it) }
        turnsFor(o).takeIf { it > 0 }?.let { append("The story lasts about $it turns: setup first, then rising complications, then climax and resolution. Each player message starts with [Turn k of about $it]; when k reaches $it, bring the story to a satisfying ending (options may then offer ways to explore the aftermath). ") }
        append(safety())
        if (summary.isNotBlank()) append("\n\nSTORY SO FAR: $summary")
    }

    /** Mensaje del jugador con el contador de turno (si la historia tiene duración) y el recordatorio de idioma; igual cada vez, para no perder el KV-cache. */
    private fun tagged(s: Story, k: Int, action: String) = (turnsFor(s.opts).takeIf { it > 0 }?.let { "[Turn $k of about $it] " } ?: "") + action + Lang.tag(s.lang)

    /** Turno anterior tal como se le muestra al modelo: SIN las opciones (si las ve, un modelo pequeño las copia turno tras turno; medido: 15/55 repetidas -> 4/43). */
    private fun turnJson(t: Turn) =
        "{\"narration\": ${q(t.narration)}, \"options\": [], \"image\": ${q(t.imgPrompt)}, \"state\": ${q(t.state)}}"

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

    /** Diario del jugador: lugares y pistas sacados del resumen y los turnos (no inventa nada). Se guarda en la historia sin tocar su fecha. */
    suspend fun diary(ctx: Context, st: Story): Story = session(ctx) {
        val text = (if (st.summary.isNotBlank()) "Summary: ${st.summary}\n\n" else "") +
            st.turns.drop(st.summarized).joinToString("\n") { "Player: ${it.action}\nNarrator: ${it.narration}" }.takeLast(5000)
        val raw = gen(listOf(
            sys("You keep the player's journal of an interactive story. From the text, list in ${Lang.name(st.lang)}: (1) places the protagonist has been to or learned about, (2) clues, discoveries, items and open leads still useful. Short entries (max 12 words each). Only what is in the text, invent nothing. Output JSON."),
            usr(text)), grammar(ctx, "diary"), 800, 0.3f)
        val o = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: throw AiException(R.string.err_ai)
        fun l(k: String) = (o[k] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim() }.filter { it.isNotEmpty() }.distinct()
        st.copy(diaryPlaces = l("places"), diaryClues = l("clues"), diaryAt = st.turns.size)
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
                hist.withIndex().flatMap { (j, t) -> listOf(usr(tagged(st, st.summarized + j + 1, t.action)), bot(turnJson(t))) } +
                // sin "[Current state: ...]": el estado ya va en el JSON del turno anterior, y poner esa línea solo en el último mensaje rompía el prefijo del KV-cache en cada turno
                usr(tagged(st, st.turns.size + 1, act))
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
