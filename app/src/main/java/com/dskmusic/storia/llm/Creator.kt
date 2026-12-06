package com.dskmusic.storia.llm

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.data.Character
import com.dskmusic.storia.ui.aiMessage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Trabajos de creación (mundo de historia, premisa aleatoria, personaje con IA) a nivel de app: no dependen de que la pantalla siga abierta,
 * y su estado (consola incluida) se recupera al volver a entrar. La pantalla que esté abierta se registra en [onStoryReady] / [onCharReady].
 */
object Creator {
    var storyBusy by mutableStateOf(false)
    var storyProg by mutableStateOf<Progress?>(null)
    var ideaBusy by mutableStateOf(false)
    var ideaProg by mutableStateOf<Progress?>(null)
    var ideaResult by mutableStateOf<String?>(null)
    var charBusy by mutableStateOf(false)
    var charProg by mutableStateOf<Progress?>(null)
    /** Último error pendiente de mostrar (lo consume la pantalla abierta). */
    var error by mutableStateOf<String?>(null)
    var onStoryReady: ((String) -> Unit)? = null
    var onCharReady: ((String) -> Unit)? = null

    val storyActive get() = storyBusy || ideaBusy
    private var storyJob: kotlinx.coroutines.Job? = null
    private var charJob: kotlinx.coroutines.Job? = null

    /** Detiene la creación del mundo (o de la premisa): se descarta lo que se estaba generando. */
    fun cancelStory() { storyJob?.cancel() }
    fun cancelChar() { charJob?.cancel() }

    fun idea(ctx: Context, genre: String, lang: String, opts: com.dskmusic.storia.data.StoryOpts = com.dskmusic.storia.data.StoryOpts()) {
        if (storyActive) return
        val app = ctx.applicationContext
        ideaBusy = true
        val p = Progress().also { it.add(app.getString(R.string.log_loading)); ideaProg = it }
        storyJob = StoriaApp.appScope.launch {
            try { ideaResult = Engine.randomIdea(app, genre, lang, opts, p) }
            catch (e: CancellationException) { throw e }
            catch (e: Throwable) { error = aiMessage(app, e) }
            finally { ideaBusy = false }
        }
    }

    fun story(ctx: Context, idea: String, genre: String, lang: String, narrator: String, opts: com.dskmusic.storia.data.StoryOpts = com.dskmusic.storia.data.StoryOpts()) {
        if (storyActive) return
        val app = ctx.applicationContext
        storyBusy = true
        val p = Progress().also { it.add(app.getString(R.string.log_loading)); storyProg = it }
        storyJob = StoriaApp.appScope.launch {
            try {
                val o = if (opts.person == "?") opts.copy(person = listOf("1", "3").random()) else opts
                val w = Engine.world(app, idea.trim(), genre, lang, o, p)
                val s = w.copy(narratorGender = narrator, voiceNarrator = (0..4).random(), chars = w.chars.map { it.copy(voice = (0..4).random()) })
                StoriaApp.store.save(s)
                onStoryReady?.invoke(s.id)
                StoryRunner.act(app, s.id, "")
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { error = aiMessage(app, e) } finally { storyBusy = false }
        }
    }

    fun character(ctx: Context, idea: String) {
        if (charBusy) return
        val app = ctx.applicationContext
        charBusy = true
        val p = Progress().also { it.add(app.getString(R.string.log_loading)); charProg = it }
        charJob = StoriaApp.appScope.launch {
            try {
                val d = Engine.character(app, idea, Lang.code(), p)
                val c = Character(name = d.name, gender = d.gender, personality = d.personality, speech = d.speech, desc = d.look, descEn = d.appearance, descEnSrc = d.look.trim().hashCode(), greeting = d.greeting, voice = (0..4).random())
                StoriaApp.store.save(c)
                onCharReady?.invoke(c.id)
                if (!StoriaApp.visible && StoriaApp.prefs.notifyDone) BusyService.done(app, R.string.notif_done)
            } catch (e: CancellationException) { throw e
            } catch (e: Throwable) { error = aiMessage(app, e) } finally { charBusy = false }
        }
    }
}
