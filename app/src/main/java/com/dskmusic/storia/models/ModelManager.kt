package com.dskmusic.storia.models

import android.content.Context
import android.net.ConnectivityManager
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import com.dskmusic.storia.ai.ModelDef
import com.dskmusic.storia.settings.Prefs
import com.dskmusic.storia.ai.Catalog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.isActive
import com.dskmusic.storia.BusyService
import com.dskmusic.storia.R
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

enum class Status { NONE, DOWNLOADING, READY, ERROR }
enum class Err { NETWORK, NO_NET, SPACE, CORRUPT }

/** Estado de un modelo: [progress] 0..1 (en NONE con progress > 0 hay una descarga a medias que se puede reanudar). */
data class ModelState(val status: Status = Status.NONE, val progress: Float = 0f, val err: Err? = null, /** bytes/s durante la descarga */ val speed: Long = 0L)

/**
 * Descarga y almacenamiento de modelos en filesDir/models/<id>/.
 * Descarga a fichero .part (con reanudación por Range), verifica SHA-256 y renombra de forma atómica.
 */
class ModelManager(private val ctx: Context, private val builtin: List<ModelDef>, private val prefs: Prefs) {
    /** Modelos que el usuario añadió desde el buscador (Hugging Face); se guardan en user_models.json. */
    val userDefs = mutableStateListOf<ModelDef>()
    private val userFile = File(ctx.filesDir, "user_models.json")
    val defs: List<ModelDef> get() = builtin + userDefs
    private val dir = File(ctx.filesDir, "models")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    val states = mutableStateMapOf<String, ModelState>()

    init {
        // los modelos del usuario se cargan ANTES de la limpieza: si no, se borrarían al abrir la app
        runCatching { userDefs.addAll(kotlinx.serialization.json.Json { ignoreUnknownKeys = true }.decodeFromString<List<ModelDef>>(userFile.readText())) }
        // limpieza: toda carpeta de modelo que ya no está en el catálogo (retirado o probado y descartado) se borra para liberar espacio
        dir.listFiles { f -> f.isDirectory && defs.none { it.id == f.name } }?.forEach { it.deleteRecursively() }
        defs.forEach { refresh(it) }
    }

    fun def(id: String): ModelDef? = defs.firstOrNull { it.id == id }
    /** Los modelos con filtros solo se ofrecen si el usuario lo activó en Ajustes. */
    private fun visible(d: ModelDef) = !d.filtered || prefs.showFiltered
    fun variants(group: String) = defs.filter { it.group == group && visible(it) }

    /** Modelo elegido (o el de por defecto) para una función. */
    fun selected(group: String): ModelDef? {
        val id = prefs.model(group)
        return def(id)?.takeIf { it.group == group && visible(it) } ?: def(Catalog.defaultId(group)) ?: variants(group).firstOrNull()
    }

    fun file(def: ModelDef, index: Int = 0) = File(dir, "${def.id}/${def.files[index].name}")
    fun path(def: ModelDef, index: Int = 0): String = file(def, index).absolutePath

    /** Piezas de difusión del modelo (texto, UNet, decodificador, codificador) con sus parámetros; [steps] se limita a lo que admite. */
    fun diffusion(def: ModelDef, steps: Int = prefs.genSteps, needFull: Boolean = false): com.dskmusic.storia.ai.DiffusionFiles =
        com.dskmusic.storia.ai.DiffusionFiles(
            path(def, 0), path(def, 1), path(def, 2), path(def, 3),
            if ((prefs.fullDecoder || needFull) && def.files.size > 4 && def.files[4].name == "vae_full.onnx") path(def, 4) else null,
            def.kind, if (def.kind == "lcm") steps.coerceIn(2, def.steps.coerceAtLeast(2)) else 1, def.guidance, def.condDim, def.embedDim, def.padId,
        )
    fun state(id: String): ModelState = states[id] ?: ModelState()
    fun isReady(id: String) = state(id).status == Status.READY

    private fun complete(def: ModelDef) = def.files.indices.all { file(def, it).let { f -> f.isFile && f.length() == def.files[it].size } }

    private fun refresh(def: ModelDef) {
        // Restos del UNet dinámico (ya no se usa): se libera el espacio.
        File(dir, "${def.id}").listFiles { f -> f.name.startsWith("unet_dyn") }?.forEach { it.delete() }
        if (complete(def)) { states[def.id] = ModelState(Status.READY, 1f); return }
        val have = def.files.indices.sumOf { i ->
            val f = file(def, i)
            if (f.isFile) f.length() else File(f.path + ".part").takeIf { it.isFile }?.length() ?: 0L
        }
        states[def.id] = ModelState(Status.NONE, (have.toFloat() / def.totalSize).coerceIn(0f, 0.99f))
    }

    fun isOnline(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork != null
    }

    /** true si la conexión actual es de datos móviles (o de pago por uso). */
    fun isMetered(): Boolean = ctx.getSystemService(ConnectivityManager::class.java).isActiveNetworkMetered

    fun download(id: String) {
        val def = def(id) ?: return
        if (jobs[id]?.isActive == true || isReady(id)) return
        val from = state(id).progress
        states[id] = ModelState(Status.DOWNLOADING, from)
        jobs[id] = scope.launch {
            // Servicio en primer plano + CPU despierta: sin él, con la pantalla apagada Android frena la descarga (son varios GB).
            BusyService.start(ctx, R.string.downloading_model)
            val ticker = launch { while (true) { BusyService.update(ctx, R.string.downloading_model, state(id).progress); kotlinx.coroutines.delay(1000) } }
            try {
                if (!isOnline()) { states[id] = ModelState(Status.NONE, from, Err.NO_NET); return@launch }
                dir.mkdirs()
                var attempt = 0
                while (true) {
                    try { fetch(def); break } catch (e: IOException) {
                        if (e is SpaceException || e is CorruptException || ++attempt >= 3) throw e
                        kotlinx.coroutines.delay(1500L * attempt)
                    }
                }
                states[id] = ModelState(Status.READY, 1f)
            } catch (e: CancellationException) {
                refresh(def)
            } catch (e: SpaceException) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.SPACE)
            } catch (e: CorruptException) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.CORRUPT)
            } catch (e: Exception) {
                refresh(def); states[id] = state(id).copy(status = Status.ERROR, err = Err.NETWORK)
            } finally {
                ticker.cancel()
                if (!com.dskmusic.storia.ai.Ort.pinned) BusyService.stop(ctx)
            }
        }
    }

    fun cancel(id: String) { jobs[id]?.cancel() }

    fun delete(id: String) {
        val def = def(id) ?: return
        jobs[id]?.cancel()
        File(dir, id).deleteRecursively()
        if (isUser(id)) { userDefs.removeAll { it.id == id }; saveUser(); states.remove(id) } else refresh(def)
    }

    fun isUser(id: String) = userDefs.any { it.id == id }

    /** Añade un modelo elegido en el buscador (si ya estaba, no se duplica). */
    fun addUser(def: ModelDef) {
        if (userDefs.none { it.id == def.id }) { userDefs.add(def); saveUser() }
        refresh(def)
    }

    private fun saveUser() { runCatching { userFile.writeText(kotlinx.serialization.json.Json.encodeToString(kotlinx.serialization.builtins.ListSerializer(ModelDef.serializer()), userDefs.toList())) } }

    private class SpaceException : IOException()
    private class CorruptException : IOException()

    private suspend fun fetch(def: ModelDef) {
        val total = def.totalSize
        var done = 0L
        // Espacio libre: lo que falta + margen.
        val missing = def.files.indices.sumOf { i ->
            val f = file(def, i)
            if (f.isFile) 0L else def.files[i].size - (File(f.path + ".part").takeIf { it.isFile }?.length() ?: 0L)
        }
        if (dir.usableSpace < missing + (32L shl 20)) throw SpaceException()
        def.files.forEachIndexed { i, mf ->
            val target = file(def, i)
            target.parentFile?.mkdirs()
            if (target.isFile && target.length() == mf.size) { done += mf.size; return@forEachIndexed }
            val part = File(target.path + ".part")
            if (part.length() > mf.size) part.delete()
            // Fuente original primero y, si falla (o el archivo no coincide con su SHA-256), las copias del repo.
            suspend fun attempt(url: String) {
                var have = part.length()
                val c = URL(url).openConnection() as HttpURLConnection
                try {
                    c.connectTimeout = 15000; c.readTimeout = 30000
                    c.setRequestProperty("User-Agent", "Storia")
                    if (have > 0) c.setRequestProperty("Range", "bytes=$have-")
                    val code = c.responseCode
                    val append = when (code) {
                        206 -> true
                        200 -> { have = 0; false }          // el servidor ignoró Range: se empieza de cero
                        416 -> { part.delete(); throw IOException("range") }
                        else -> throw IOException("HTTP $code")
                    }
                    var lastTick = 0L; var spdT = System.nanoTime(); var spdB = have; var speed = 0L
                    c.inputStream.use { inp ->
                        java.io.FileOutputStream(part, append).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var got = have
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                got += n
                                val now = System.nanoTime()
                                if (now - lastTick > 100_000_000L) {
                                    lastTick = now
                                                    coroutineContext.ensureActive()
                                    if (now - spdT > 1_000_000_000L) { speed = (got - spdB) * 1_000_000_000L / (now - spdT); spdT = now; spdB = got }
                                    states[def.id] = ModelState(Status.DOWNLOADING, ((done + got).toFloat() / total).coerceIn(0f, 0.99f), null, speed)
                                }
                            }
                        }
                    }
                } finally { c.disconnect() }
                coroutineContext.ensureActive()
                if (part.length() != mf.size || sha256(part) != mf.sha256) { part.delete(); throw CorruptException() }
                if (!part.renameTo(target)) throw IOException("rename")
            }
            var lastErr: IOException? = null
            for ((k, url) in (listOf(mf.url) + mf.mirrors).withIndex()) {
                try { attempt(url); lastErr = null; break } catch (e: SpaceException) { throw e } catch (e: IOException) {
                    lastErr = e
                    android.util.Log.w("Storia", "download failed from source ${k + 1}: ${e.javaClass.simpleName} ${e.message}")
                    if (e is CorruptException) part.delete()
                }
            }
            lastErr?.let { throw it }
            done += mf.size
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i ->
            val buf = ByteArray(256 * 1024)
            while (true) { val n = i.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
