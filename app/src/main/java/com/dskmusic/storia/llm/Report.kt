package com.dskmusic.storia.llm

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.dskmusic.storia.BuildConfig
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import java.io.File

/** Informe de rendimiento para soporte: dispositivo, ajustes de IA, núcleos permitidos a los hilos del modelo y las últimas generaciones. No contiene textos de chats ni historias. */
object Report {
    fun build(ctx: Context): String = buildString {
        val am = ctx.getSystemService(ActivityManager::class.java)
        val mi = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
        val pm = ctx.getSystemService(PowerManager::class.java)
        val p = StoriaApp.prefs
        appendLine("Storia ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.SUPPORTED_ABIS.firstOrNull()}")
        appendLine("CPU cores: ${Runtime.getRuntime().availableProcessors()} · RAM: ${mi.totalMem / 1048576} MB total, ${mi.availMem / 1048576} MB free${if (mi.lowMemory) " (LOW)" else ""}")
        appendLine("Power saver: ${pm?.isPowerSaveMode} · thermal status: ${if (Build.VERSION.SDK_INT >= 29) pm?.currentThermalStatus else "n/a"}")
        appendLine("LLM: ${StoriaApp.models.selected(Catalog.LLM)?.id ?: "none"} · loaded: ${Llm.isLoaded}")
        appendLine("Threads mode: ${p.threadMode} (0=6/6, 1=6/8, 2=4/4) · performance mode: ${p.perfMode} · keep models: ${p.keepModels} · image accel: ${p.accel}")
        appendLine("Cores allowed per model thread: ${allowed()}")
        appendLine()
        appendLine("Last generations:")
        appendLine(logLines())
    }

    /** Núcleos permitidos a los hilos de trabajo (si salen pocos, el sistema los está confinando). */
    private fun allowed(): String = runCatching {
        File("/proc/self/task").listFiles().orEmpty().mapNotNull { d ->
            if (File(d, "comm").readText().trim().startsWith("DefaultDispatch")) File(d, "status").readLines().firstOrNull { it.startsWith("Cpus_allowed_list") }?.substringAfter(':')?.trim() else null
        }.groupingBy { it }.eachCount().entries.joinToString("; ") { "${it.key} x${it.value}" }.ifEmpty { "n/a" }
    }.getOrDefault("n/a")

    /** Las últimas líneas del registro propio de la app (tok/s, carga de modelos, rendimiento). */
    private fun logLines(): String = runCatching {
        val proc = ProcessBuilder("logcat", "-d", "-v", "time", "-s", "Storia:I").redirectErrorStream(true).start()
        val lines = proc.inputStream.bufferedReader().readLines().filter { it.contains("gen[") || it.contains("llm load") || it.contains("perf:") || it.contains("hilos") }
        lines.takeLast(25).joinToString("\n").ifEmpty { "(no data yet)" }
    }.getOrDefault("(log not available)")
}
