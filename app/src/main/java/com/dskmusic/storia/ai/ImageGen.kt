package com.dskmusic.storia.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.SnapshotStateList
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.R
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.llm.Resident
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** Petición de imagen. [prompt] ya va en inglés. [faceId]: cara guardada para el rostro (se ignora en modo adulto). */
class ImgReq(
    val id: String, val prompt: String, val seed: Long, val out: File,
    val portrait: Boolean = false, val faceId: String = "",
    val onDone: (ImgResult) -> Unit,
)

/** [mouth]: [x, y, ancho] de la boca como fracción de la imagen (si se detectó una cara). [err]: recurso de texto del fallo o 0. */
class ImgResult(val ok: Boolean, val mouth: FloatArray? = null, val err: Int = 0)

/** Cola de generación de imágenes en segundo plano (una a la vez, sin bloquear el texto). */
object ImageGen {
    private const val QUALITY = ", highly detailed, sharp focus, intricate details"

    /** Ids pendientes o en curso (la UI muestra "dibujando…"). */
    val queued: SnapshotStateList<String> = mutableStateListOf()
    var progress by mutableFloatStateOf(0f); private set
    var needModel by mutableStateOf<String?>(null)   // grupo de modelo que falta (la UI ofrece descargarlo)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val chan = Channel<ImgReq>(Channel.UNLIMITED)
    private val cancelled = HashSet<String>()
    private var current: Job? = null
    @Volatile private var currentId: String? = null
    private var started = false

    private fun ensureWorker(ctx: Context) {
        if (started) return
        started = true
        scope.launch { for (r in chan) { if (r.id in cancelled) { cancelled.remove(r.id); finish(r.id); continue }; run(ctx, r) } }
    }

    private fun finish(id: String) { scope.launch(Dispatchers.Main) { queued.remove(id); com.dskmusic.storia.llm.Timers.stop(id) } }

    /** Prompt final: prefijo de estilo del usuario + descripción + coletilla de calidad. */
    fun compose(desc: String, style: String = StoriaApp.prefs.imgStyle): String =
        (if (style.isBlank()) desc else "${style.trim().trimEnd(',')}, $desc") + QUALITY

    /** Encola [r]. Devuelve false si no se puede (modelo de imagen sin descargar o prompt bloqueado): [needModel] indica cuál falta. */
    fun enqueue(ctx: Context, r: ImgReq): Boolean {
        val mm = StoriaApp.models
        if (PromptFilter.blocked(r.prompt)) { r.onDone(ImgResult(false, err = R.string.err_blocked)); return false }
        if (mm.selected(Catalog.GEN)?.takeIf { mm.isReady(it.id) } == null) { needModel = Catalog.GEN; return false }
        ensureWorker(ctx.applicationContext)
        cancelled.remove(r.id)
        if (r.id !in queued) queued.add(r.id)
        com.dskmusic.storia.llm.Timers.start(r.id)
        chan.trySend(r)
        return true
    }

    fun isQueued(id: String) = id in queued

    fun cancel(id: String) {
        cancelled.add(id)
        if (currentId == id) { Ort.cancelActive(); current?.cancel() }
    }

    fun cancelAll() { queued.toList().forEach { cancel(it) } }

    private suspend fun run(app: Context, r: ImgReq) {
        val mm = StoriaApp.models
        val prefs = StoriaApp.prefs
        val def = mm.selected(Catalog.GEN)?.takeIf { mm.isReady(it.id) }
        if (def == null) { finish(r.id); r.onDone(ImgResult(false, err = R.string.err_model_missing)); return }
        val job = scope.launch {
            var res = ImgResult(false, err = R.string.err_ai)
            Resident.lock.withLock {
                Resident.prepare(app, Resident.Kind.DIFF)
                Ort.pin()
                BusyService.start(app, R.string.busy_img)
                try {
                    withContext(Dispatchers.Default) {
                        currentId = r.id; progress = 0.05f; val t0 = System.nanoTime(); fun lap(n: String) = android.util.Log.i("Storia", "img $n " + (System.nanoTime() - t0) / 1_000_000 + " ms")
                        val f = mm.diffusion(def)
                        val emb = Diffusion.embedCached(StoriaApp.tokenizer, r.prompt, f, prefs.accel)
                        lap("embed"); Diffusion.prepareUnet(f, prefs.accel); progress = 0.2f; lap("prepareUnet")
                        val x0 = Diffusion.generateLatent(emb, r.seed, f, prefs.accel); progress = 0.6f; lap("unet")
                        var bmp = Diffusion.decode(x0, f, prefs.accel); progress = 0.8f; lap("decode")
                        var mouth: FloatArray? = null
                        val files = if (prefs.fixFaces || r.portrait) FaceFiles.of(mm) else null
                        if (files != null) {
                            Resident.prepare(app, Resident.Kind.FACE)
                            try {
                                val faces = FaceSwap.detect(bmp, files)
                                if (faces.isNotEmpty()) {
                                    val ident = if (r.faceId.isNotEmpty() && !prefs.adult && StoriaApp.faces.get(r.faceId) != null)
                                        runCatching { StoriaApp.faces.identity(r.faceId) }.getOrNull() else null
                                    bmp = if (ident != null) FaceSwap.swap(bmp, files, faces.map { it to ident }, 1f).first
                                    else FaceSwap.restore(bmp, files, faces, 1f)
                                    if (r.portrait) {
                                        val k = faces.maxByOrNull { it.score }!!.kps
                                        mouth = floatArrayOf(
                                            (k[6] + k[8]) / 2f / bmp.width, (k[7] + k[9]) / 2f / bmp.height,
                                            kotlin.math.hypot(k[8] - k[6], k[9] - k[7]) / bmp.width,
                                        )
                                    }
                                }
                            } catch (e: CancellationException) { throw e
                            } catch (e: Throwable) { android.util.Log.e("Storia", "faces failed", e) }   // se conserva la imagen sin retocar
                        }
                        lap("faces")
                        r.out.parentFile?.mkdirs()
                        r.out.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
                        res = ImgResult(true, mouth)
                    }
                } catch (e: CancellationException) {
                    res = ImgResult(false, err = 0)
                } catch (e: OutOfMemoryError) {
                    android.util.Log.e("Storia", "image OOM", e); Resident.releaseAll(); res = ImgResult(false, err = R.string.err_memory)
                } catch (e: Throwable) {
                    android.util.Log.e("Storia", "image failed", e); res = ImgResult(false, err = if (r.id in cancelled) 0 else R.string.err_ai)
                } finally {
                    currentId = null; progress = 0f
                    Ort.unpin(); BusyService.stop(app)
                    if (!Resident.totalRamGb(app).let { it >= 10f } || !prefs.keepModels) { Diffusion.release(); FaceSwap.release() }
                }
            }
            withContext(Dispatchers.Main) {
                queued.remove(r.id); com.dskmusic.storia.llm.Timers.stop(r.id); cancelled.remove(r.id); r.onDone(res)
                if (res.ok && queued.isEmpty() && !StoriaApp.visible && prefs.notifyDone) BusyService.done(app, R.string.notif_done)
            }
        }
        current = job
        job.join()
        current = null
    }
}
