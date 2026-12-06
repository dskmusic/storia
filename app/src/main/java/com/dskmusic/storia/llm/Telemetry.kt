package com.dskmusic.storia.llm

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

/** Una medida de velocidad. Solo números: nunca se guarda ningún texto del usuario. [kind]: "text", "image" o "voice". */
@Serializable
data class Run(
    val ts: Long, val kind: String, val model: String, val bench: Boolean,
    val readTok: Int = 0, val readSec: Float = 0f, val writeTok: Int = 0, val writeSec: Float = 0f,
    val totalMs: Long = 0, val threads: Int = 0, val perf: Boolean = false, val ramMb: Int = 0,
) {
    val readTps get() = if (readSec > 0) readTok / readSec else 0f
    val writeTps get() = if (writeSec > 0) writeTok / writeSec else 0f
}

/** Historial local de velocidades (últimas 500) y estado en vivo de la generación en curso para la pantalla "Rendimiento de la IA". */
object Telemetry {
    private const val MAX = 500
    private val json = Json { ignoreUnknownKeys = true }
    private var file: File? = null
    val runs = mutableStateListOf<Run>()

    // ---- estado en vivo ----
    /** 0 = nada en marcha, 1 = leyendo el prompt, 2 = escribiendo. */
    var phase by mutableStateOf(0); private set
    var readDone by mutableStateOf(0); private set
    var readTotal by mutableStateOf(0); private set
    var startMs by mutableStateOf(0L); private set
    var partial by mutableStateOf(""); private set
    var liveModel by mutableStateOf(""); private set
    /** Marca para las medidas hechas desde la pantalla de pruebas. */
    @Volatile var benchmarking = false

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "telemetry.json")
        runCatching { runs.addAll(json.decodeFromString<List<Run>>(file!!.readText())) }
    }

    fun begin(model: String) { phase = 1; readDone = 0; readTotal = 0; startMs = System.currentTimeMillis(); partial = ""; liveModel = model }
    fun reading(done: Int, total: Int) { readDone = done; readTotal = total }
    fun writing(piece: String) { phase = 2; partial = (partial + piece).takeLast(4000) }
    fun end() { phase = 0 }

    @Synchronized fun add(r: Run) {
        runs.add(r)
        while (runs.size > MAX) runs.removeAt(0)
        runCatching { file?.writeText(json.encodeToString(runs.toList())) }
    }

    @Synchronized fun clear() { runs.clear(); runCatching { file?.delete() } }

    /** Mediana de [f] sobre las medidas de ese modelo y tipo (0 si no hay). */
    fun median(kind: String, model: String, benchOnly: Boolean = false, f: (Run) -> Float): Float {
        val l = runs.filter { it.kind == kind && it.model == model && (!benchOnly || it.bench) }.map(f).filter { it > 0 }.sorted()
        return if (l.isEmpty()) 0f else l[l.size / 2]
    }

    /** Tiempo total típico (ms) de una generación de este modelo, para estimar cuánto falta. */
    fun typicalMs(kind: String, model: String): Long {
        val l = runs.filter { it.kind == kind && it.model == model && !it.bench }.map { it.totalMs }.filter { it > 0 }.sorted()
        return if (l.size < 2) 0 else l[l.size / 2]
    }
}
