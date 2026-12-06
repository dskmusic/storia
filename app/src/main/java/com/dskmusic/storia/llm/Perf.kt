package com.dskmusic.storia.llm

import android.content.Context
import android.os.Build
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Modo rendimiento": mientras la IA trabaja, sube la prioridad de los hilos del modelo y abre una sesión de pistas de rendimiento
 * de Android (ADPF) diciendo que van justos de tiempo, para que el sistema no les baje la frecuencia de CPU. Si el móvil no lo soporta, no hace nada.
 */
object Perf {
    private const val TARGET_NS = 20_000_000L

    class Handle(private val onStop: () -> Unit) { fun stop() = onStop() }

    /** Hilos de trabajo del proceso (los de las corrutinas y los del modelo comparten nombre). */
    private fun workerTids(): List<Int> =
        File("/proc/self/task").listFiles().orEmpty().mapNotNull { d ->
            val t = d.name.toIntOrNull() ?: return@mapNotNull null
            if (runCatching { File(d, "comm").readText().trim() }.getOrDefault("").startsWith("DefaultDispatch")) t else null
        }

    fun start(ctx: Context): Handle {
        val pm = ctx.getSystemService(PowerManager::class.java)
        Log.i("Storia", "perf: ahorro=${pm?.isPowerSaveMode} térmico=${if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus else -1} adpf=${Build.VERSION.SDK_INT >= 31}")
        val run = AtomicBoolean(true)
        val raised = HashSet<Int>()
        Thread {
            var session: PerformanceHintManager.Session? = null
            var sessTids = emptyList<Int>()
            val hm = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(PerformanceHintManager::class.java) else null
            var tick = 0
            while (run.get()) {
                if (tick++ % 12 == 0) {   // cada ~0,5 s: hilos nuevos
                    runCatching { Llm.unpin() }
                    val tids = workerTids()
                    for (t in tids) if (raised.add(t)) runCatching { Process.setThreadPriority(t, -8) }
                    if (hm != null && tids.isNotEmpty() && tids != sessTids) {
                        runCatching { session?.close() }
                        session = runCatching { hm.createHintSession(tids.toIntArray(), TARGET_NS) }.getOrNull()
                        sessTids = tids
                        Log.i("Storia", "perf: sesión de pistas ${if (session != null) "activa" else "no disponible"} con ${tids.size} hilos")
                    }
                }
                runCatching { session?.reportActualWorkDuration(TARGET_NS * 2) }   // "voy justo": que suba la frecuencia
                try { Thread.sleep(40) } catch (_: InterruptedException) { break }
            }
            runCatching { session?.close() }
            for (t in raised) runCatching { Process.setThreadPriority(t, 0) }
        }.apply { isDaemon = true; name = "perf-hint"; start() }
        return Handle { run.set(false) }
    }
}
