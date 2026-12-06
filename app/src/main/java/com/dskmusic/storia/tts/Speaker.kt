package com.dskmusic.storia.tts

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.data.SChar
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.llm.Resident
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import java.io.File

/** Reproducción de voz bajo demanda (nunca automática). Un solo audio a la vez; el audio generado se guarda para repetirlo y exportarlo. */
object Speaker {
    /** Clave de lo que suena (p. ej. el id del mensaje); null si nada. */
    var playing by mutableStateOf<String?>(null); private set
    /** Estado "generando la voz" de la clave. */
    var preparing by mutableStateOf<String?>(null); private set
    /** Nivel 0..1 de lo que suena (anima la boca del avatar). */
    var level by mutableFloatStateOf(0f); private set
    var error by mutableStateOf<Int?>(null)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var job: Job? = null

    fun ready() = StoriaApp.models.selected(Catalog.TTS)?.let { StoriaApp.models.isReady(it.id) } == true

    fun stop() { job?.cancel(); Voice.stop(); playing = null; preparing = null; level = 0f }

    /** Si ya hay [file] se reproduce; si no, se sintetiza [segs] y se guarda. [onSaved] avisa de que el fichero nuevo existe. Devuelve false si falta el modelo de voz. */
    fun speak(ctx: Context, key: String, segs: List<Pair<String, Int>>, lang: String, file: File, onSaved: () -> Unit): Boolean {
        if (playing == key || preparing == key) { stop(); return true }
        if (!file.isFile && !ready()) return false
        stop()
        val app = ctx.applicationContext
        val had = file.isFile
        playing = key; if (!had) preparing = key
        job = scope.launch {
            try {
                if (had) Voice.playFile(file) { level = it }
                else Resident.lock.withLock {
                    Resident.prepare(app, Resident.Kind.TTS)
                    val tmp = File(file.path + ".tmp")
                    com.dskmusic.storia.BusyService.start(app, com.dskmusic.storia.R.string.busy_voice)
                    try {
                        Voice.say(app, segs, lang, tmp, true) { level = it; if (preparing == key) preparing = null }
                    } finally { com.dskmusic.storia.BusyService.stop(app) }
                    if (tmp.isFile && tmp.length() > 44) { tmp.renameTo(file); onSaved() } else tmp.delete()
                }
            } catch (e: CancellationException) {
                File(file.path + ".tmp").delete()
            } catch (e: Throwable) {
                android.util.Log.e("Storia", "speak failed", e)
                error = if (e is OutOfMemoryError) com.dskmusic.storia.R.string.err_memory else com.dskmusic.storia.R.string.err_ai
                File(file.path + ".tmp").delete()
            } finally {
                if (playing == key) playing = null
                if (preparing == key) preparing = null
                level = 0f
            }
        }
        return true
    }

    /**
     * Reparte la narración en voces: lo entrecomillado (« », " ", —) se lee con la voz del personaje cuyo nombre aparece junto a él (la mención más cercana
     * en la propia frase); lo demás, con la del narrador. Heurística simple: sin nombre cerca, voz del narrador.
     */
    fun segments(text: String, chars: List<SChar>, narrator: Int): List<Pair<String, Int>> {
        val out = ArrayList<Pair<String, Int>>()
        val re = Regex("«[^»]+»|“[^”]+”|\"[^\"]+\"")
        var last = 0
        fun voiceFor(ch: SChar?) = if (ch == null) narrator else Voice.sid(ch.gender, ch.voice)
        for (m in re.findAll(text)) {
            if (m.range.first > last) out.add(text.substring(last, m.range.first) to narrator)
            val around = text.substring(maxOf(0, m.range.first - 60), minOf(text.length, m.range.last + 61))
            val who = chars.filter { it.name.isNotBlank() }.mapNotNull { c ->
                val first = c.name.split(' ').first()
                val i = around.indexOf(first, ignoreCase = true)
                if (i >= 0) c to i else null
            }.minByOrNull { Math.abs(it.second - (m.range.first - maxOf(0, m.range.first - 60))) }?.first
            out.add(m.value to voiceFor(who))
            last = m.range.last + 1
        }
        if (last < text.length) out.add(text.substring(last) to narrator)
        return out.filter { it.first.isNotBlank() }
    }
}
