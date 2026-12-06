package com.dskmusic.storia.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.layout.ContentScale
import com.dskmusic.storia.Nav
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.dskmusic.storia.ai.ImageGen
import com.dskmusic.storia.ai.ImgReq
import com.dskmusic.storia.llm.*
import com.dskmusic.storia.tts.Speaker
import com.dskmusic.storia.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

private const val BENCH_PROMPT = "Write a long, detailed story about a lighthouse keeper who finds a mysterious glass bottle on the beach after a storm. Describe the sea, the weather, the keeper's thoughts and what the message inside says. "
private const val BENCH_ES = "Escribe un relato largo y detallado sobre un farero que encuentra una botella de cristal misteriosa en la playa tras una tormenta. Describe el mar, el tiempo, los pensamientos del farero y el mensaje que hay dentro. "
private const val BENCH_IMG = "a lighthouse on a rocky coast at sunset, dramatic clouds, detailed painting"
private const val BENCH_VOICE_ES = "El viejo farero caminaba despacio por la playa, buscando cualquier cosa que la tormenta hubiera dejado."
private const val BENCH_VOICE = "The old lighthouse keeper walked slowly along the beach, looking for anything the storm had left behind."

/** Estrellas (1-5) solo por velocidad. Texto: tok/s de escritura (umbrales ajustados con 10 modelos medidos en un 14T Pro: 14-37 tok/s). Imagen: medido con 3 modelos SDXS en ahorro de batería (15-26 s), umbrales algo generosos. Voz: estimado, sin datos. */
private fun stars(kind: String, r: Run): Int = when (kind) {
    "text" -> r.writeTps.let { if (it >= 30f) 5 else if (it >= 24f) 4 else if (it >= 16f) 3 else if (it >= 12f) 2 else 1 }
    "image" -> r.totalMs.let { if (it <= 8_000) 5 else if (it <= 12_000) 4 else if (it <= 18_000) 3 else if (it <= 25_000) 2 else 1 }
    else -> r.totalMs.let { if (it <= 1_500) 5 else if (it <= 3_000) 4 else if (it <= 5_000) 3 else if (it <= 8_000) 2 else 1 }
}

@Composable private fun Stars(n: Int) = Row {
    repeat(5) { Icon(if (it < n) Icons.Default.Star else Icons.Default.StarBorder, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.primary) }
}

private fun f1(x: Float) = "%.1f".format(x)

/** Resumen de las medidas de prueba de un modelo (mediana). */
private fun summary(kind: String, model: String): Run? {
    val l = Telemetry.runs.filter { it.kind == kind && it.model == model && it.bench }
    if (l.isEmpty()) return null
    fun m(f: (Run) -> Float) = Telemetry.median(kind, model, true, f)
    return Run(l.last().ts, kind, model, true, l.last().readTok, m { it.readSec }, l.last().writeTok, m { it.writeSec }, m { it.totalMs.toFloat() }.toLong(), l.last().threads, l.last().perf, l.last().ramMb)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun PerfScreen(nav: Nav) {
    val ctx = LocalContext.current.applicationContext
    val mm = StoriaApp.models
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf("text") }
    var model by remember { mutableStateOf("") }
    var job by remember { mutableStateOf<Job?>(null) }
    var status by remember { mutableStateOf("") }
    var sample by remember { mutableStateOf("") }
    var sampleImg by remember { mutableStateOf<File?>(null) }
    var sampleWav by remember { mutableStateOf<File?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    val group = when (kind) { "text" -> Catalog.LLM; "image" -> Catalog.GEN; else -> Catalog.TTS }
    val ready = mm.variants(group).filter { mm.isReady(it.id) }
    if (ready.none { it.id == model }) model = ready.firstOrNull { it.id == mm.selected(group)?.id }?.id ?: ready.firstOrNull()?.id.orEmpty()
    var running by remember { mutableStateOf(false) }

    fun measure() {
        val def = mm.def(model) ?: return
        val prev = StoriaApp.prefs.model(group)
        running = true
        job = scope.launch {
            Telemetry.benchmarking = true; sample = ""; sampleImg = null; sampleWav = null; Speaker.stop()
            try {
                StoriaApp.prefs.setModel(group, def.id)
                val n = if (kind == "text") 3 else if (kind == "image") 2 else 3
                repeat(n) { i ->
                    status = ctx.getString(R.string.perf_run, i + 1, n)
                    when (kind) {
                        "text" -> Engine.session(ctx, fresh = i == 0) {
                            val prompt = ChatML.build(listOf(ChatML.M("user", (if (StoriaApp.prefs.let { it.lang == 1 || (it.lang == 0 && java.util.Locale.getDefault().language == "es") }) BENCH_ES else BENCH_PROMPT).repeat(3))))
                            withContext(Dispatchers.Default) { Llm.resetCache(); Llm.generate(prompt, null, 250, 0.7f, seed = 42, slot = 1) }?.let { sample = it }
                        }
                        "image" -> {
                            val out = File(ctx.cacheDir, "bench.jpg"); val t0 = System.currentTimeMillis()
                            val done = CompletableDeferred<com.dskmusic.storia.ai.ImgResult>()
                            if (i == 0) Resident.lock.withLock { withContext(Dispatchers.Default) { com.dskmusic.storia.ai.Diffusion.release() } }
                            if (!ImageGen.enqueue(ctx, ImgReq("bench", ImageGen.compose(BENCH_IMG), 42L, out) { done.complete(it) })) throw AiException(R.string.err_ai)
                            try { val res = done.await(); if (!res.ok) throw AiException(if (res.err != 0) res.err else R.string.err_ai); run { Telemetry.add(Run(System.currentTimeMillis(), "image", def.id, true, totalMs = System.currentTimeMillis() - t0, threads = StoriaApp.prefs.threadMode, perf = StoriaApp.prefs.perfMode)); sampleImg = out; StoriaApp.imageStamp++ } }
                            catch (e: kotlinx.coroutines.CancellationException) { ImageGen.cancel("bench"); throw e }
                        }
                        else -> Resident.lock.withLock {
                            Resident.prepare(ctx, Resident.Kind.TTS)
                            if (i == 0) Voice.release()
                            val tmp = File(ctx.cacheDir, "bench_voice.wav"); val t0 = System.currentTimeMillis()
                            withContext(Dispatchers.Default) { Voice.say(ctx, listOf((if (def.langs == listOf("es")) BENCH_VOICE_ES else BENCH_VOICE) to Voice.sid("f", 0)), if (def.langs == listOf("es")) "es" else "en", tmp, false) }
                            Telemetry.add(Run(System.currentTimeMillis(), "voice", def.id, true, totalMs = System.currentTimeMillis() - t0, threads = StoriaApp.prefs.threadMode, perf = StoriaApp.prefs.perfMode))
                            if (tmp.isFile) sampleWav = tmp
                        }
                    }
                }
                status = ctx.getString(R.string.perf_done)
            } catch (e: kotlinx.coroutines.CancellationException) { status = ctx.getString(R.string.perf_stopped); Llm.cancel(); throw e
            } catch (e: AiException) { status = ctx.getString(e.res)
            } catch (e: Throwable) { android.util.Log.e("Storia", "bench failed", e); status = ctx.getString(R.string.err_ai)
            } finally { running = false; Telemetry.benchmarking = false; StoriaApp.prefs.setModel(group, prev) }
        }
    }

    Scaffold(topBar = { StoriaTopBar(nav) }) { pad ->
        Column(Modifier.padding(pad).fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.perf_title), style = MaterialTheme.typography.titleLarge)
            val pm = ctx.getSystemService(android.os.PowerManager::class.java)
            if ((android.os.Build.VERSION.SDK_INT >= 29 && (pm?.currentThermalStatus ?: 0) >= 2) || pm?.isPowerSaveMode == true)
                Text(stringResource(R.string.perf_throttle), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)

            // ---- consola en vivo ----
            SectionCard(R.string.perf_live, Icons.Default.Speed) {
                if (Telemetry.phase == 0) Text(stringResource(R.string.perf_idle), color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    Text(stringResource(if (Telemetry.phase == 1) R.string.perf_reading else R.string.perf_writing) + (if (Telemetry.phase == 1 && Telemetry.readTotal > 0) " ${Telemetry.readDone * 100 / Telemetry.readTotal} %" else ""), style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { run {
                    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(250); now = System.currentTimeMillis() } }
                    val sec = ((now - Telemetry.startMs) / 1000).coerceAtLeast(0)
                    Text("%d:%02d".format(sec / 60, sec % 60))
                }; if (Llm.tps > 0) Text("${f1(Llm.tps)} tok/s") }
                    if (Telemetry.partial.isNotEmpty()) Box(Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState(), reverseScrolling = true)) { Text(Telemetry.partial, style = MaterialTheme.typography.bodySmall) }
                }
            }

            // ---- prueba ----
            SectionCard(R.string.perf_test, Icons.Default.Speed) {
                Text(stringResource(R.string.perf_test_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("text" to R.string.perf_k_text, "image" to R.string.perf_k_image, "voice" to R.string.perf_k_voice).forEach { (k, l) ->
                        FilterChip(kind == k, { if (!running) { kind = k; sample = ""; sampleImg = null; status = "" } }, { Text(stringResource(l), maxLines = 1) })
                    }
                }
                if (ready.isEmpty()) Text(stringResource(R.string.perf_no_models), color = MaterialTheme.colorScheme.error)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    ready.forEach { d -> FilterChip(model == d.id, { if (!running) model = d.id }, { Text(d.name, maxLines = 1) }) }
                }
                if (running) OutlinedButton({ job?.cancel(); Llm.cancel() }, Modifier.fillMaxWidth()) { Text(stringResource(R.string.stop)) }
                else Button({ measure() }, Modifier.fillMaxWidth(), enabled = model.isNotEmpty() && Telemetry.phase == 0) { Text(stringResource(R.string.perf_measure)) }
                if (running) Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) { CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Text(status); LiveTimer() }
                else if (status.isNotEmpty()) Text(status)
                summary(kind, model)?.let { r ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Stars(stars(kind, r)); Text(stringResource(when (stars(kind, r)) { 4, 5 -> R.string.perf_fast; 2, 3 -> R.string.perf_ok; else -> R.string.perf_slow }), style = MaterialTheme.typography.titleSmall)
                    }
                    when (kind) {
                        "text" -> Text(stringResource(R.string.perf_text_res, f1(r.readTps), f1(r.writeTps), f1(r.totalMs / 1000f)))
                        else -> Text(stringResource(R.string.perf_time_res, f1(r.totalMs / 1000f)))
                    }
                    Text(stringResource(R.string.perf_cond, r.threads, stringResource(if (r.perf) R.string.perf_on else R.string.perf_off), r.ramMb), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (sample.isNotEmpty()) {
                    Text(stringResource(R.string.perf_sample), style = MaterialTheme.typography.titleSmall)
                    Box(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) { SelectionContainer { Text(sample, style = MaterialTheme.typography.bodyMedium) } }
                }
                sampleWav?.let { w ->
                    val playing = Speaker.playing == "bench"
                    OutlinedButton({ if (playing) Speaker.stop() else { Speaker.stop(); Speaker.speak(ctx, "bench", emptyList(), "en", w) {} } }, Modifier.fillMaxWidth()) {
                        Icon(if (playing) Icons.Default.Stop else Icons.Default.PlayArrow, null, Modifier.size(18.dp)); Text(stringResource(if (playing) R.string.stop else R.string.listen), Modifier.padding(start = 6.dp))
                    }
                }
                sampleImg?.let { f -> rememberImage(f, 768, StoriaApp.imageStamp.toLong())?.let { Image(it, null, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) } }
            }

            // ---- comparador ----
            SectionCard(R.string.perf_compare, Icons.Default.Speed) {
                val rows = listOf("text", "image", "voice").flatMap { k -> Telemetry.runs.filter { it.kind == k && it.bench }.map { it.model }.distinct().mapNotNull { summary(k, it) } }
                if (rows.isEmpty()) Text(stringResource(R.string.perf_compare_empty), color = MaterialTheme.colorScheme.onSurfaceVariant)
                listOf("text" to R.string.perf_k_text, "image" to R.string.perf_k_image, "voice" to R.string.perf_k_voice).forEach { (k, l) ->
                    val g = rows.filter { it.kind == k }.sortedWith(compareByDescending<Run> { if (k == "text") it.writeTps else -it.totalMs.toFloat() })
                    if (g.isNotEmpty()) {
                        Text(stringResource(l), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        g.forEachIndexed { i, r ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Stars(stars(k, r))
                                Column(Modifier.weight(1f)) {
                                    Text((mm.def(r.model)?.name ?: r.model) + if (i == 0 && g.size > 1) "  ★" else "", maxLines = 1)
                                    Text(if (k == "text") stringResource(R.string.perf_text_short, f1(r.readTps), f1(r.writeTps)) else stringResource(R.string.perf_time_res, f1(r.totalMs / 1000f)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }

            // ---- historial ----
            SectionCard(R.string.perf_history, Icons.Default.Speed) {
                val real = Telemetry.runs.count { !it.bench }
                Text(stringResource(R.string.perf_history_n, Telemetry.runs.size, real))
                val tm = Telemetry.runs.filter { it.kind == "text" && !it.bench }.groupBy { it.model }
                tm.forEach { (m, l) -> Text("${mm.def(m)?.name ?: m}: " + stringResource(R.string.perf_text_short, f1(Telemetry.median("text", m) { it.readTps }), f1(Telemetry.median("text", m) { it.writeTps })) + "  (${l.size})", style = MaterialTheme.typography.bodySmall) }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        val csv = "time,kind,model,bench,readTok,readSec,writeTok,writeSec,totalMs,threadMode,perfMode,ramMb\n" + Telemetry.runs.joinToString("\n") { "${it.ts},${it.kind},${it.model},${it.bench},${it.readTok},${it.readSec},${it.writeTok},${it.writeSec},${it.totalMs},${it.threads},${it.perf},${it.ramMb}" }
                        (ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Storia", csv))
                        android.widget.Toast.makeText(ctx, ctx.getString(R.string.report_copied), android.widget.Toast.LENGTH_SHORT).show()
                    }, enabled = Telemetry.runs.isNotEmpty()) { Text(stringResource(R.string.perf_copy), maxLines = 1) }
                    OutlinedButton({ confirmClear = true }, enabled = Telemetry.runs.isNotEmpty()) { Text(stringResource(R.string.perf_clear), maxLines = 1) }
                }
                Text(stringResource(R.string.perf_privacy), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (confirmClear) ConfirmDialog(R.string.perf_clear, stringResource(R.string.perf_clear_body), R.string.perf_clear, { confirmClear = false }) { confirmClear = false; Telemetry.clear() }
}
