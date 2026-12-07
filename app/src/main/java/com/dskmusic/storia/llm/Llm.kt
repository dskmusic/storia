package com.dskmusic.storia.llm

import android.content.Context
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue

/** Progreso de la lectura del prompt: [done] de [total] tokens nuevos. */
fun interface ProgSink { fun onProgress(done: Int, total: Int) }

/** Receptor de texto del JNI: devuelve false para parar la generación. */
fun interface Sink { fun onText(b: ByteArray): Boolean }

/** llama.cpp por JNI: un solo modelo y contexto en memoria, con reutilización del KV-cache del prefijo común entre llamadas. */
object Llm {
    const val N_CTX = 4096
    /** Hilos (escribir, leer el prompt) según el ajuste: 0 = 6/6 (el mejor equilibrio medido en el 14T Pro), 1 = 6/8, 2 = 4/4. */
    private fun threads(mode: Int) = when (mode) { 1 -> 6 to 8; 2 -> 4 to 4; else -> 6 to 6 }

    init { System.loadLibrary("storiallm") }

    private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int, nThreadsBatch: Int, libDir: String): String
    private external fun nativeFree()
    private external fun nativeCancel()
    private external fun nativeUnpin(): Int
    private external fun nativeStats(): DoubleArray
    private external fun nativeResetCache()
    private external fun nativeCount(text: ByteArray): Int
    private external fun nativeTemplate(roles: Array<ByteArray>, texts: Array<ByteArray>): ByteArray?
    private external fun nativeGenerate(prompt: ByteArray, grammar: ByteArray?, maxTokens: Int, temp: Float, topP: Float, repeat: Float, seed: Int, slot: Int, histPen: Int, minP: Float, topK: Int, cb: Sink, prog: ProgSink): ByteArray?

    @Volatile private var loaded: String? = null
    @Volatile private var loadedMode = 0
    /** El modelo cargado usa el muestreo de modelos pequeños (ver [ModelDef.lite]). */
    @Volatile private var lite = false
    /** Qwen3 1.7B es híbrido (piensa por defecto): se le cierra un bloque de razonamiento vacío para que escriba directo. El 4B Instruct-2507 no lo necesita. */
    val noThink get() = loaded?.let { it.startsWith("qwen3-17b") || it.startsWith("qwen3-06b") } == true
    /** Familia de plantilla del modelo cargado: "gemma", "llama" o "chatml". */
    @Volatile var family = "chatml"; private set
    val isLoaded get() = loaded != null
    /** Tokens por segundo de la escritura en curso (solo informativo; 0 si no se está escribiendo). */
    var tps by mutableFloatStateOf(0f); private set

    /** Carga el modelo elegido si no lo está ya. Devuelve null si todo va bien o el motivo del fallo. */
    @Synchronized fun ensure(ctx: Context): String? {
        val mm = StoriaApp.models
        val def = mm.selected(Catalog.LLM)?.takeIf { mm.isReady(it.id) } ?: return "model"
        val mode = StoriaApp.prefs.threadMode
        if (loaded == def.id && loadedMode == mode) return null
        if (loaded != null) { nativeFree(); loaded = null }
        val t0 = System.nanoTime()
        val err = nativeLoad(mm.path(def, 0), N_CTX, threads(mode).first, threads(mode).second, ctx.applicationInfo.nativeLibraryDir)
        android.util.Log.i("Storia", "llm load ${def.id}: '$err' in ${(System.nanoTime() - t0) / 1_000_000} ms")
        if (err.isNotEmpty()) { loaded = null; return err }
        loaded = def.id; loadedMode = mode; family = def.template; lite = def.lite
        return null
    }

    fun free() { if (loaded != null) { nativeFree(); loaded = null } }
    fun cancel() = nativeCancel()
    /** Prompt con la plantilla que lleva el propio modelo (familia "auto"); null si no la tiene o no la reconoce. */
    fun modelTemplate(roles: List<String>, texts: List<String>): String? =
        if (loaded == null) null else runCatching { nativeTemplate(roles.map { it.toByteArray() }.toTypedArray(), texts.map { it.toByteArray() }.toTypedArray())?.let { String(it, Charsets.UTF_8) } }.getOrNull()
    /** Devuelve a los hilos del proceso el acceso a todos los núcleos (si el sistema los había confinado). */
    fun unpin(): Int = if (loaded != null) nativeUnpin() else 0
    fun resetCache() = nativeResetCache()
    fun count(text: String): Int = if (loaded == null) text.length / 3 else nativeCount(text.toByteArray())

    /**
     * Genera a partir de [prompt] (ya con la plantilla ChatML). [grammar] GBNF opcional (raíz "root"). [onText] recibe cada trozo de texto y devuelve false para parar.
     * [slot]: 0 = conversación/historia principal, 1 = tareas auxiliares (cada una con su propio KV-cache). Devuelve el texto completo (o null si falló). Bloquea: llamar desde un hilo de fondo.
     */
    fun generate(prompt: String, grammar: String?, maxTokens: Int, temp: Float = 0.75f, topP: Float = 0.9f, repeat: Float = 1.08f, seed: Int = (System.nanoTime() and 0x7FFFFFFF).toInt(), slot: Int = 0, histPen: Int = 0, onRead: (Int, Int) -> Unit = { _, _ -> }, onText: (String) -> Boolean = { true }): String? {
        var t0 = 0L; var n = 0
        val started = System.currentTimeMillis()
        Telemetry.begin(loaded.orEmpty())
        try {
            // modelos pequeños: sin penalización de repetición ni del historial y con min_p (medido con Llama 3.2 1B: con 1,12 contesta fuera de tema)
            val out = nativeGenerate(prompt.toByteArray(), grammar?.toByteArray(), maxTokens, temp, if (lite) 0.95f else topP, if (lite) 1.0f else repeat, seed, slot, if (lite) 0 else histPen,
                if (lite) 0.05f else 0f, if (lite) 40 else 50, { b ->
                val now = System.nanoTime()
                if (t0 == 0L) t0 = now else if (++n >= 3 && now > t0) tps = n * 1e9f / (now - t0)
                val piece = String(b, Charsets.UTF_8)
                Telemetry.writing(piece)
                onText(piece)
            }, { d, t -> Telemetry.reading(d, t); onRead(d, t) })
            if (out != null) runCatching {
                val st = nativeStats()
                val ram = (StoriaApp.appContext().getSystemService(android.app.ActivityManager::class.java)?.let { am -> android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem / 1048576 } ?: 0L).toInt()
                if (st[2] > 0) Telemetry.add(Run(System.currentTimeMillis(), "text", loaded.orEmpty(), Telemetry.benchmarking,
                    st[0].toInt(), st[1].toFloat(), st[2].toInt(), st[3].toFloat(), System.currentTimeMillis() - started,
                    StoriaApp.prefs.threadMode, StoriaApp.prefs.perfMode, ram))
            }
            return out?.let { String(it, Charsets.UTF_8) }
        } finally { tps = 0f; Telemetry.end() }
    }
}

/** Plantilla de chat según el modelo cargado: ChatML (Qwen, Falcon-H1, Dolphin…), Gemma, Llama 3, LFM2, Granite o Falcon3. El BOS va en el texto porque se tokeniza sin tokens especiales automáticos. */
object ChatML {
    class M(val role: String, val text: String)

    fun build(msgs: List<M>): String = when (Llm.family) {
        "auto" -> Llm.modelTemplate(msgs.map { it.role }, msgs.map { it.text }) ?: chatml(msgs)
        "gemma" -> buildString {
            // Gemma no tiene rol "system": se antepone al primer mensaje del usuario
            append("<bos>")
            val sys = msgs.filter { it.role == "system" }.joinToString("\n\n") { it.text }
            var first = true
            for (m in msgs) {
                if (m.role == "system") continue
                append("<start_of_turn>").append(if (m.role == "assistant") "model" else "user").append('\n')
                if (first && m.role == "user") { first = false; if (sys.isNotEmpty()) append(sys).append("\n\n") }
                append(m.text).append("<end_of_turn>\n")
            }
            append("<start_of_turn>model\n")
        }
        "llama" -> buildString {
            append("<|begin_of_text|>")
            for (m in msgs) append("<|start_header_id|>").append(m.role).append("<|end_header_id|>\n\n").append(m.text).append("<|eot_id|>")
            append("<|start_header_id|>assistant<|end_header_id|>\n\n")
        }
        "granite" -> buildString {
            for (m in msgs) append("<|start_of_role|>").append(m.role).append("<|end_of_role|>").append(m.text).append("<|end_of_text|>\n")
            append("<|start_of_role|>assistant<|end_of_role|>")
        }
        "falcon3" -> buildString {
            for (m in msgs) append("<|").append(m.role).append("|>\n").append(m.text).append(if (m.role == "assistant") "<|endoftext|>\n" else "\n")
            append("<|assistant|>\n")
        }
        // LFM2: ChatML precedido de su token de inicio
        "lfm2" -> buildString {
            append("<|startoftext|>")
            for (m in msgs) append("<|im_start|>").append(m.role).append('\n').append(m.text).append("<|im_end|>\n")
            append("<|im_start|>assistant\n")
        }
        else -> chatml(msgs)
    }

    private fun chatml(msgs: List<M>) = buildString {
        for (m in msgs) append("<|im_start|>").append(m.role).append('\n').append(m.text).append("<|im_end|>\n")
        append("<|im_start|>assistant\n")
        if (Llm.noThink) append("<think>\n\n</think>\n\n")
    }
}
