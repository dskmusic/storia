package com.dskmusic.storia.llm

import android.content.Context
import androidx.compose.runtime.mutableStateMapOf
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.ai.ImgReq
import com.dskmusic.storia.data.Msg
import com.dskmusic.storia.ui.aiMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

private fun newSeed(): Long = (System.nanoTime() xor System.currentTimeMillis()) and 0xFFFFFFFFL

/** Chat con personaje: el trabajo vive aquí (no en la pantalla) para seguir si el usuario sale y volver sin perder nada. */
object ChatRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Texto de la respuesta mientras se escribe, por chat. */
    val live = mutableStateMapOf<String, String>()
    val errors = mutableStateMapOf<String, String>()
    /** Ids "chat:mensaje" a los que se está escribiendo el prompt de la imagen (antes de entrar en la cola de dibujo). */
    val drafting = mutableStateMapOf<String, Boolean>()
    private val jobs = HashMap<String, Job>()

    fun busy(chatId: String) = live.containsKey(chatId)

    fun send(ctx: Context, chatId: String, text: String) {
        if (busy(chatId) || text.isBlank()) return
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return
        st.save(chat.copy(msgs = chat.msgs + Msg(role = "user", text = text.trim()), title = autoTitle(chat, text)))
        reply(ctx, chatId)
    }

    /** Las conversaciones del Asistente toman su título del primer mensaje. */
    private fun autoTitle(c: com.dskmusic.storia.data.Chat, t: String) = if (c.assistant && c.title.isBlank()) t.trim().replace('\n', ' ').take(40) else c.title

    /** Escribe la siguiente respuesta del personaje. */
    fun reply(ctx: Context, chatId: String) {
        if (busy(chatId)) return
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return
        val c = st.character(chat.charId)
        if (c == null && !chat.assistant) return
        errors.remove(chatId)
        live[chatId] = ""
        Timers.start("$chatId:reply")
        val t0 = System.currentTimeMillis()
        jobs[chatId] = scope.launch {
            try {
                // personaje: prompt de rol y memoria; Asistente: el modelo tal cual, con el texto sin tocar (sin quitar asteriscos ni emojis)
                val r = if (c != null) Engine.chatReply(ctx.applicationContext, c, chat) { live[chatId] = it } else null
                val out = r?.text ?: Engine.assistant(ctx.applicationContext, chat.msgs.filter { it.text.isNotBlank() }.map { ChatML.M(if (it.role == "user") "user" else "assistant", it.text) }) { live[chatId] = it }.trim()
                val fresh = st.chat(chatId) ?: return@launch
                val text = out.ifBlank { return@launch }
                st.save(fresh.copy(msgs = fresh.msgs + Msg(role = "bot", text = text, ms = System.currentTimeMillis() - t0), summary = r?.chat?.summary ?: fresh.summary, summarized = r?.chat?.summarized ?: fresh.summarized))
                if (!com.dskmusic.storia.StoriaApp.visible && StoriaApp.prefs.notifyDone) BusyService.done(ctx.applicationContext, com.dskmusic.storia.R.string.notif_done)
            } catch (e: CancellationException) {
                val part = live[chatId].orEmpty().trim()
                val fresh = st.chat(chatId)
                if (part.isNotEmpty() && fresh != null) st.save(fresh.copy(msgs = fresh.msgs + Msg(role = "bot", text = part, ms = System.currentTimeMillis() - t0)))
            } catch (e: Throwable) {
                android.util.Log.e("Storia", "chat reply failed", e)
                errors[chatId] = aiMessage(ctx, e)
            } finally { live.remove(chatId); jobs.remove(chatId); Timers.stop("$chatId:reply") }
        }
    }

    fun cancel(chatId: String) { jobs[chatId]?.cancel() }

    /** Borra la última respuesta del personaje y escribe otra. */
    fun regenerate(ctx: Context, chatId: String) {
        if (busy(chatId)) return
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return
        val last = chat.msgs.lastOrNull() ?: return
        if (last.role != "bot") { reply(ctx, chatId); return }
        st.save(chat.copy(msgs = chat.msgs.dropLast(1)))
        reply(ctx, chatId)
    }

    /** El LLM escribe el prompt de imagen en inglés a partir del mensaje y la ficha; se dibuja en segundo plano. Devuelve false si falta el modelo de imagen. */
    fun illustrate(ctx: Context, chatId: String, msgId: String, source: String? = null): Boolean {
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return true
        val msg = chat.msgs.firstOrNull { it.id == msgId } ?: return true
        val c = st.character(chat.charId)
        if (!imageReady()) { ImageGen.needModel = com.dskmusic.storia.ai.Catalog.GEN; return false }
        val key = "$chatId:$msgId"
        if (drafting[key] == true || ImageGen.isQueued(key)) return true
        drafting[key] = true
        val t0 = System.currentTimeMillis()
        scope.launch {
            try {
                val p = Engine.imagePrompt(ctx.applicationContext, source ?: msg.text, c?.let { Engine.english(ctx.applicationContext, it) }.orEmpty())
                ImageGen.enqueue(ctx.applicationContext, ImgReq(key, ImageGen.compose(p), newSeed(), st.media(chatId, "$msgId.jpg"),
                    faceId = c?.faceId.orEmpty()) { res ->
                    if (res.ok) st.chat(chatId)?.let { ch -> st.save(ch.copy(msgs = ch.msgs.map { if (it.id == msgId) it.copy(img = "$msgId.jpg", imgMs = System.currentTimeMillis() - t0) else it })) }
                    else if (res.err != 0) errors[chatId] = ctx.getString(res.err)
                })
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { errors[chatId] = aiMessage(ctx, e) } finally { drafting.remove(key); if (!ImageGen.isQueued(key)) Timers.stop(key) }
        }
        return true
    }

    /** Modo "imagen" del Asistente: el texto escrito es la petición. Añade el mensaje y una burbuja que recibirá la imagen. Devuelve false si falta el modelo de imagen. */
    fun drawFrom(ctx: Context, chatId: String, text: String): Boolean {
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return true
        if (text.isBlank() || busy(chatId)) return true
        if (!imageReady()) { ImageGen.needModel = com.dskmusic.storia.ai.Catalog.GEN; return false }
        val bot = Msg(role = "bot", text = "")
        st.save(chat.copy(msgs = chat.msgs + Msg(role = "user", text = text.trim()) + bot, title = autoTitle(chat, text)))
        return illustrate(ctx, chatId, bot.id, source = text.trim())
    }

    /** Modo "audio" del Asistente: añade el texto como mensaje y devuelve su id para leerlo en voz alta. */
    fun addUser(chatId: String, text: String): String? {
        val st = StoriaApp.store
        val chat = st.chat(chatId) ?: return null
        if (text.isBlank() || busy(chatId)) return null
        val m = Msg(role = "user", text = text.trim())
        st.save(chat.copy(msgs = chat.msgs + m, title = autoTitle(chat, text)))
        return m.id
    }

    fun imageReady() = StoriaApp.models.selected(com.dskmusic.storia.ai.Catalog.GEN)?.let { StoriaApp.models.isReady(it.id) } == true
}

/** Historias interactivas: igual que [ChatRunner], el trabajo vive fuera de la pantalla. */
object StoryRunner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    /** Narración del turno que se está escribiendo, por historia. */
    val live = mutableStateMapOf<String, String>()
    /** Qué hace la IA en este turno: 0 leyendo la historia, 1 narrando, 2 preparando opciones, 3 últimos detalles, 4 resumiendo. */
    val phase = mutableStateMapOf<String, Int>()
    /** % de la historia ya leída por la IA en la fase 0 (0 = sin dato). */
    val readPct = mutableStateMapOf<String, Int>()
    val errors = mutableStateMapOf<String, String>()
    val drafting = mutableStateMapOf<String, Boolean>()
    private val jobs = HashMap<String, Job>()

    fun busy(id: String) = live.containsKey(id)

    /** Siguiente turno. [action] vacía = empezar la historia. */
    fun act(ctx: Context, storyId: String, action: String) {
        if (busy(storyId)) return
        val st = StoriaApp.store
        val story = st.story(storyId) ?: return
        errors.remove(storyId)
        live[storyId] = ""
        Timers.start("$storyId:turn")
        val t0 = System.currentTimeMillis()
        jobs[storyId] = scope.launch {
            try {
                val r = Engine.turn(ctx.applicationContext, story, action.trim(), { phase[storyId] = it }, { readPct[storyId] = it }) { live[storyId] = it }
                val fresh = st.story(storyId) ?: return@launch
                val s2 = r.story.copy(turns = fresh.turns + r.turn.copy(ms = System.currentTimeMillis() - t0))
                st.save(s2)
                if (StoriaApp.prefs.autoImages && r.turn.imgPrompt.isNotBlank()) illustrate(ctx, storyId, s2.turns.lastIndex)
                if (!StoriaApp.visible && StoriaApp.prefs.notifyDone) BusyService.done(ctx.applicationContext, com.dskmusic.storia.R.string.notif_done)
            } catch (e: CancellationException) {
                // cancelado: el turno a medias se descarta
            } catch (e: Throwable) {
                android.util.Log.e("Storia", "story turn failed", e)
                errors[storyId] = aiMessage(ctx, e)
            } finally { live.remove(storyId); phase.remove(storyId); readPct.remove(storyId); jobs.remove(storyId); Timers.stop("$storyId:turn") }
        }
    }

    fun cancel(storyId: String) { jobs[storyId]?.cancel() }

    /** Deshace el último turno (para volver a elegir). */
    fun undo(storyId: String) {
        if (busy(storyId)) return
        val st = StoriaApp.store
        val s = st.story(storyId) ?: return
        if (s.turns.isEmpty()) return
        val keep = s.turns.dropLast(1)
        st.save(s.copy(turns = keep, summarized = minOf(s.summarized, keep.size)))
    }

    /** Dibuja el turno [index] (usa el prompt del narrador o, si no hay, lo escribe el LLM). Devuelve false si falta el modelo de imagen. */
    fun illustrate(ctx: Context, storyId: String, index: Int, rewrite: Boolean = false): Boolean {
        val st = StoriaApp.store
        val s = st.story(storyId) ?: return true
        val t = s.turns.getOrNull(index) ?: return true
        if (!ChatRunner.imageReady()) { ImageGen.needModel = com.dskmusic.storia.ai.Catalog.GEN; return false }
        val key = "$storyId:t$index"
        if (drafting[key] == true || ImageGen.isQueued(key)) return true
        drafting[key] = true
        val t0 = System.currentTimeMillis()
        scope.launch {
            try {
// a mano ("generar imagen"): un prompt nuevo centrado en la escena (lugar, acción, luz), no en el retrato de un personaje
                val p = (if (rewrite || t.imgPrompt.isBlank()) runCatching { Engine.scenePrompt(ctx.applicationContext, s, t.narration) }.getOrNull() else null)
                    ?.takeIf { it.isNotBlank() } ?: t.imgPrompt.ifBlank { Engine.imagePrompt(ctx.applicationContext, t.narration, "") }
                enqueue(ctx, storyId, key, ImageGen.compose(p), newSeed(), "t$index.jpg") { name ->
                    st.story(storyId)?.let { cur -> st.save(cur.copy(turns = cur.turns.mapIndexed { i, x -> if (i == index) x.copy(img = name, imgPrompt = x.imgPrompt.ifBlank { p }, imgMs = System.currentTimeMillis() - t0) else x })) }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { errors[storyId] = aiMessage(ctx, e) } finally { drafting.remove(key); if (!ImageGen.isQueued(key)) Timers.stop(key) }
        }
        return true
    }

    /** Portada: imagen del título y el mundo. */
    fun cover(ctx: Context, storyId: String): Boolean {
        val st = StoriaApp.store
        val s = st.story(storyId) ?: return true
        if (!ChatRunner.imageReady()) { ImageGen.needModel = com.dskmusic.storia.ai.Catalog.GEN; return false }
        val key = "$storyId:cover"
        if (drafting[key] == true || ImageGen.isQueued(key)) return true
        drafting[key] = true
        scope.launch {
            try {
                // portada sin pasar por la IA (tarda lo que tarda la imagen): descripción visual en inglés del primer episodio si el narrador la escribió; si no, primeras frases (sin título)
                val ep = s.turns.firstOrNull()
                // sin título ni la palabra "cover": el generador de imágenes (SDXS) escribe texto ilegible si los ve
                val raw = ep?.imgPrompt?.trim().orEmpty().ifBlank {
                    (ep?.narration?.trim().orEmpty().ifBlank { s.setting }).split(Regex("(?<=[.!?…])\\s+")).take(2).joinToString(" ").take(220)
                }
                val p = raw.replace(Regex("(?i)\\b(?:(?:book\\s+)?cover|title|text|caption|poster|logo|letter(?:s|ing)?|typography|words?|writing|sign(?:age)?)\\b"), "").replace(Regex("\\s{2,}"), " ").trim()
                enqueue(ctx, storyId, key, ImageGen.compose("wide cinematic illustration, $p"), newSeed(), "cover.jpg") { name ->
                    st.story(storyId)?.let { cur -> st.save(cur.copy(cover = name)) }
                }
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { errors[storyId] = aiMessage(ctx, e) } finally { drafting.remove(key); if (!ImageGen.isQueued(key)) Timers.stop(key) }
        }
        return true
    }

    /** Retrato fijo de un personaje de la historia (semilla y descripción propias: se parece en todas las imágenes). */
    fun portrait(ctx: Context, storyId: String, charIndex: Int, reseed: Boolean = false): Boolean {
        val st = StoriaApp.store
        var s = st.story(storyId) ?: return true
        var c = s.chars.getOrNull(charIndex) ?: return true
        if (reseed) {   // regenerar: otra semilla, si no saldría exactamente la misma cara
            val ns = (System.nanoTime() xor c.name.hashCode().toLong()) and 0xFFFFFFFFL
            st.save(s.copy(chars = s.chars.mapIndexed { i, x -> if (i == charIndex) x.copy(seed = ns) else x }))
            s = st.story(storyId) ?: return true; c = s.chars[charIndex]
        }
        if (!ChatRunner.imageReady()) { ImageGen.needModel = com.dskmusic.storia.ai.Catalog.GEN; return false }
        val key = "$storyId:c$charIndex"
        if (ImageGen.isQueued(key)) return true
        enqueue(ctx, storyId, key, ImageGen.compose("portrait of ${c.desc}, face closeup, looking at the camera"), c.seed, "char$charIndex.jpg", portrait = true) { name ->
            st.story(storyId)?.let { cur -> st.save(cur.copy(chars = cur.chars.mapIndexed { i, x -> if (i == charIndex) x.copy(img = name) else x })) }
        }
        return true
    }

    private fun enqueue(ctx: Context, storyId: String, key: String, prompt: String, seed: Long, file: String, portrait: Boolean = false, ok: (String) -> Unit) {
        ImageGen.enqueue(ctx.applicationContext, ImgReq(key, prompt, seed, StoriaApp.store.media(storyId, file), portrait = portrait) { res ->
            if (res.ok) ok(file) else if (res.err != 0) errors[storyId] = ctx.getString(res.err)
        })
    }
}
