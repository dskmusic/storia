package com.dskmusic.storia.llm

import android.app.ActivityManager
import android.content.Context
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Diffusion
import com.dskmusic.storia.ai.FaceSwap
import com.dskmusic.storia.ai.Ort
import com.dskmusic.storia.tts.Voice
import kotlinx.coroutines.sync.Mutex

/**
 * Gestor único de "modelo residente": un trabajo pesado cada vez ([lock]) y, con menos de 10 GB de RAM (o sin "mantener modelos"),
 * el resto de modelos grandes se descarga antes de cargar el siguiente.
 */
object Resident {
    enum class Kind { LLM, DIFF, FACE, TTS }

    /** Chats ya abiertos en esta sesión: al entrar por primera vez se libera la memoria. */
    val visited: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())

    /** Solo un trabajo de IA a la vez: texto, imagen o voz. */
    val lock = Mutex()

    fun totalRamGb(ctx: Context): Float {
        val mi = ActivityManager.MemoryInfo()
        ctx.getSystemService(ActivityManager::class.java).getMemoryInfo(mi)
        return mi.totalMem / (1024f * 1024f * 1024f)
    }

    private fun keepAll(ctx: Context) = StoriaApp.prefs.keepModels && totalRamGb(ctx) >= 10f

    /** Prepara la memoria para usar [kind]: descarga los demás si hace falta. Llamar con [lock] tomado. */
    fun prepare(ctx: Context, kind: Kind) {
        if (keepAll(ctx)) return
        if (kind != Kind.LLM) Llm.free()
        if (kind != Kind.DIFF) Diffusion.release()
        if (kind != Kind.FACE) FaceSwap.release()
        if (kind != Kind.TTS) Voice.release()
    }

    /** Descarga todos los modelos de la RAM si no hay un trabajo de IA en marcha (false si lo hay). */
    fun tryReleaseAll(): Boolean {
        if (!lock.tryLock()) return false
        try { releaseAll() } finally { lock.unlock() }
        return true
    }

    /** Libera imagen, cara y voz pero NO el modelo de texto: abrir un chat no debe obligar a recargar 1,8 GB y releer todo el prompt. */
    fun tryReleaseKeepText(): Boolean {
        if (!lock.tryLock()) return false
        try { Diffusion.release(); FaceSwap.release(); Voice.release(); if (!Ort.busy && !Ort.pinned) Ort.releaseAll() } finally { lock.unlock() }
        return true
    }

    fun releaseAll() {
        Llm.free(); Diffusion.release(); FaceSwap.release(); Voice.release()
        if (!Ort.busy && !Ort.pinned) Ort.releaseAll()
    }
}
