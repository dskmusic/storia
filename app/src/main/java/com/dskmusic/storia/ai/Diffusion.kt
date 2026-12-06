package com.dskmusic.storia.ai

import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import java.util.Random
import kotlin.math.sqrt

/** Rutas de las 4 piezas del modelo de difusión elegido (ver models.json: text_encoder, unet, vae_decoder, vae_encoder). */
class DiffusionFiles(
    val textEncoder: String, val unet: String, val decoder: String, val encoder: String,
    /** "euler1" (1 paso) o "lcm" (varios pasos), ver ModelDef. */
    val fullDecoder: String? = null, val kind: String = "euler1", val steps: Int = 1, val guidance: Float = 8f, val condDim: Int = 0, val embedDim: Int = 768, val padId: Int = 49407,
)

/** Zona conocida para rellenar: latente original [z0] y máscara [mask] 64×64 (1 = generar, 0 = conservar). */
class Known(val z0: FloatArray, val mask: FloatArray)

/**
 * SDXS-512-DreamShaper (1 paso, sin guidance) con ONNX Runtime. Formas fijas: 512×512 (latente 4×64×64).
 *
 * Planificador (Euler épsilon "trailing", 1 paso, t = 999) comprobado en escritorio contra la imagen de referencia:
 *   σ² = (1-ᾱ₉₉₉)/ᾱ₉₉₉ con β escalados lineales 0,00085→0,012 (1000 pasos) → σ = 14,614641229333639.
 *   Con z_t = √ᾱ·x0 + √(1-ᾱ)·n:  x0 = (z_t − √(1-ᾱ)·ε) / √ᾱ.  Para ruido puro z_t = n (el escalado de entrada se cancela).
 * VAE: latentes en escala SD (×0,18215 al codificar); el decodificador TAESD ya espera la escala de SDXS (1,0).
 * Salida del decodificador en [-1,1]: (y+1)/2 (sin ese ajuste la imagen sale sobresaturada).
 * Memoria: se cargan por turnos (texto → UNet → decodificador/codificador); nunca dos modelos grandes a la vez.
 */
object Diffusion {
    const val SIZE = 512
    const val LAT = 64
    private const val SIGMA = 14.614641229333639
    /** √ᾱ₉₉₉ y √(1-ᾱ₉₉₉). */
    private val S0 = (1.0 / sqrt(SIGMA * SIGMA + 1.0)).toFloat()
    private val S1 = (SIGMA / sqrt(SIGMA * SIGMA + 1.0)).toFloat()
    private const val VAE_SCALE = 0.18215f
    private const val TAG = "Storia"

    /** Ruido gaussiano determinista (java.util.Random está especificado: misma semilla → mismos valores en cualquier móvil). */
    fun noise(seed: Long, n: Int = 4 * LAT * LAT): FloatArray {
        val r = Random(seed)
        return FloatArray(n) { r.nextGaussian().toFloat() }
    }

    private inline fun <T> timed(label: String, block: () -> T): T {
        val t0 = System.nanoTime()
        try { return block() } finally { android.util.Log.i(TAG, "$label ${(System.nanoTime() - t0) / 1_000_000} ms") }
    }

    /** Embedding del prompt (77×768). Carga el codificador de texto y lo libera al terminar. */
    fun embed(tok: ClipTokenizer, prompt: String, f: DiffusionFiles, accel: Boolean): FloatArray = timed("text encoder") {
        val ids = tok.encode(prompt, f.padId)
        val s = Ort.session("te", f.textEncoder, f.textEncoder, accel)
        try {
            val name = s.inputNames.first()
            // Algunos exportes usan ids int32 y otros int64.
            val int32 = (s.inputInfo[name]?.info as? ai.onnxruntime.TensorInfo)?.type == ai.onnxruntime.OnnxJavaType.INT32
            val t = if (int32) Ort.ints(ids, 1, 77) else Ort.longs(LongArray(77) { ids[it].toLong() }, 1, 77)
            t.use { Ort.run(s, mapOf(name to it)).use { r -> Ort.floatsOut(r, 0) } }
        } finally { Ort.release("te") }
    }

    @Volatile private var cachedPrompt: String? = null
    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedEmb: FloatArray? = null

    /** Como [embed] pero recuerda el último (prompt → embedding, 236 KB): regenerar o rellenar de nuevo no recarga el codificador (492 MB). */
    fun embedCached(tok: ClipTokenizer, prompt: String, f: DiffusionFiles, accel: Boolean): FloatArray {
        val key = prompt.trim(); val mk = f.textEncoder
        cachedEmb?.let { if (key == cachedPrompt && mk == cachedKey) return it }
        return embed(tok, key, f, accel).also { cachedPrompt = key; cachedKey = mk; cachedEmb = it }
    }

    /** Carga el UNet (libera antes lo que hubiera en el hueco de texto: no coexisten). */
    fun prepareUnet(f: DiffusionFiles, accel: Boolean) { Ort.release("te"); Ort.session("unet", f.unet, f.unet, accel) }

    /** Predicción de ruido ε del UNet para [x] en el instante [t] (con timestep_cond si el modelo es LCM). */
    private fun predictEps(x: FloatArray, t: Int, emb: FloatArray, f: DiffusionFiles, accel: Boolean, lw: Int = LAT, lh: Int = LAT): FloatArray {
        val s = Ort.session("unet", f.unet, f.unet, accel)
        val cond = if (f.condDim > 0) guidanceEmbedding(f.guidance - 1f, f.condDim) else null
        return Ort.floats(x, 1, 4, lh.toLong(), lw.toLong()).use { tz ->
            // El UNet fp16 (blinkfy) pide el timestep como float32; el fp32 y el LCM, como int64.
            val tsFloat = (s.inputInfo["timestep"]?.info as? ai.onnxruntime.TensorInfo)?.type == ai.onnxruntime.OnnxJavaType.FLOAT
            (if (tsFloat) Ort.floats(floatArrayOf(t.toFloat()), 1) else Ort.longs(longArrayOf(t.toLong()), 1)).use { tt ->
                Ort.floats(emb, 1, 77, f.embedDim.toLong()).use { te ->
                    val inputs = mutableMapOf("sample" to tz, "timestep" to tt, "encoder_hidden_states" to te)
                    val tc = cond?.let { Ort.floats(it, 1, f.condDim.toLong()) }
                    try {
                        if (tc != null) inputs["timestep_cond"] = tc
                        Ort.run(s, inputs).use { Ort.floatsOut(it, 0) }
                    } finally { tc?.close() }
                }
            }
        }
    }

    /** Embedding sinusoidal de la guidance (w·1000) que usan los modelos LCM como entrada `timestep_cond`. */
    private fun guidanceEmbedding(w: Float, dim: Int): FloatArray {
        val half = dim / 2
        val k = Math.log(10000.0) / (half - 1)
        val out = FloatArray(dim)
        for (i in 0 until half) {
            val a = w * 1000.0 * Math.exp(-k * i)
            out[i] = Math.sin(a).toFloat(); out[half + i] = Math.cos(a).toFloat()
        }
        return out
    }

    /** Un paso del UNet: devuelve el latente x0 estimado a partir de [zt] (= ruido puro o mezcla con el latente conocido). */
    fun x0(zt: FloatArray, emb: FloatArray, f: DiffusionFiles, accel: Boolean, lw: Int = LAT, lh: Int = LAT): FloatArray = timed("unet") {
        val eps = predictEps(zt, 999, emb, f, accel, lw, lh)
        // Diagnóstico (logcat, etiqueta Storia): un ruido sano ronda ±4; NaN o valores enormes = el UNet devuelve basura.
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE; var bad = 0
        for (v in eps) { if (v.isNaN() || v.isInfinite()) bad++ else { if (v < lo) lo = v; if (v > hi) hi = v } }
        android.util.Log.i(TAG, "unet eps min=$lo max=$hi nan/inf=$bad")
        FloatArray(zt.size) { (zt[it] - S1 * eps[it]) / S0 }
    }

    /** ᾱ acumulado del planificador (β escalados lineales 0,00085→0,012, 1000 pasos): igual en SD 1.x/2.x, SDXS, LCM y SD-Turbo. */
    private val AC: DoubleArray by lazy {
        val a = DoubleArray(1000); var p = 1.0
        for (i in 0 until 1000) {
            val b = Math.pow(sqrt(0.00085) + (sqrt(0.012) - sqrt(0.00085)) * i / 999.0, 2.0)
            p *= 1.0 - b; a[i] = p
        }
        a
    }

    /** Instantes del LCM (50 pasos originales, espaciado "leading"): 4 pasos → 999, 759, 519, 279. */
    fun lcmTimesteps(steps: Int): IntArray {
        val skip = 50 / steps.coerceIn(1, 50)
        return IntArray(steps.coerceIn(1, 50)) { 999 - 20 * skip * it }
    }

    /**
     * Latente x0 final. Sin [known]: texto → imagen. Con [known]: relleno (ruido en la máscara y latente conocido, con el ruido
     * de cada instante, fuera; al final se mezcla con el original). [tick] recibe la fracción hecha (0..1) tras cada paso.
     * "euler1": un paso (x0 = (z − √(1−ᾱ)·ε)/√ᾱ). "lcm": el bucle del LCMScheduler de diffusers (comprobado en escritorio).
     */
    fun sample(emb: FloatArray, seed: Long, f: DiffusionFiles, accel: Boolean, known: Known? = null, lw: Int = LAT, lh: Int = LAT, tick: (Float) -> Unit = {}): FloatArray {
        if (f.kind != "lcm") {
            val zt = if (known == null) noise(seed, 4 * lw * lh) else blendInput(known.z0, known.mask, seed)
            val x0 = x0(zt, emb, f, accel, lw, lh)
            tick(1f)
            return if (known == null) x0 else blendOutput(x0, known.z0, known.mask)
        }
        val ts = lcmTimesteps(f.steps)
        val plane = LAT * LAT
        var x = noise(seed)
        if (known != null) {
            val sa = sqrt(AC[ts[0]]).toFloat(); val sb = sqrt(1.0 - AC[ts[0]]).toFloat()
            val n0 = x
            x = FloatArray(n0.size) { k -> val m = known.mask[k % plane]; m * n0[k] + (1f - m) * (sa * known.z0[k] + sb * n0[k]) }
        }
        for (i in ts.indices) {
            val t = ts[i]
            val e = timed("unet step ${i + 1}/${ts.size}") { predictEps(x, t, emb, f, accel) }
            val a = AC[t]; val sc = t * 10.0
            val cSkip = (0.25 / (sc * sc + 0.25)).toFloat(); val cOut = (sc / sqrt(sc * sc + 0.25)).toFloat()
            val ra = sqrt(a).toFloat(); val rb = sqrt(1.0 - a).toFloat()
            val xi = x
            val den = FloatArray(xi.size) { k -> cOut * ((xi[k] - rb * e[k]) / ra) + cSkip * xi[k] }
            if (i == ts.lastIndex) {
                x = if (known == null) den else blendOutput(den, known.z0, known.mask)
            } else {
                val ap = AC[ts[i + 1]]; val rap = sqrt(ap).toFloat(); val rbp = sqrt(1.0 - ap).toFloat()
                val n = noise(seed * 31L + 7919L * (i + 1))
                x = FloatArray(xi.size) { k ->
                    val g = rap * den[k] + rbp * n[k]
                    if (known == null) g else { val m = known.mask[k % plane]; m * g + (1f - m) * (rap * known.z0[k] + rbp * n[k]) }
                }
            }
            tick((i + 1f) / ts.size)
        }
        return x
    }

    /** Texto → latente x0 con la semilla dada. */
    /** [lw]×[lh] = tamaño del latente (imagen / 8); solo los modelos de 1 paso admiten otras proporciones. */
    fun generateLatent(emb: FloatArray, seed: Long, f: DiffusionFiles, accel: Boolean, lw: Int = LAT, lh: Int = LAT, tick: (Float) -> Unit = {}): FloatArray = sample(emb, seed, f, accel, null, lw, lh, tick)

    /** Entrada del UNet para inpainting: ruido donde [mask] (0..1 por celda de latente) y latente conocido con ruido fuera. */
    fun blendInput(z0: FloatArray, mask: FloatArray, seed: Long): FloatArray {
        val n = noise(seed)
        val plane = LAT * LAT
        val out = FloatArray(n.size)
        for (c in 0 until 4) for (i in 0 until plane) {
            val k = c * plane + i
            val known = S0 * z0[k] + S1 * n[k]
            out[k] = mask[i] * n[k] + (1f - mask[i]) * known
        }
        return out
    }

    /** Mezcla final en latente: IA dentro de la máscara, latente original fuera. */
    fun blendOutput(x0: FloatArray, z0: FloatArray, mask: FloatArray): FloatArray {
        val plane = LAT * LAT
        return FloatArray(x0.size) { k -> val m = mask[k % plane]; m * x0[k] + (1f - m) * z0[k] }
    }

    /** Latente → bitmap 512×512 opaco. Carga el decodificador TAESD (pequeño: 5 MB) y lo deja en su hueco. */
    fun decode(lat: FloatArray, f: DiffusionFiles, accel: Boolean, w: Int = SIZE, h: Int = SIZE): Bitmap = timed("vae decode") {
        fun run(path: String, scale: Float): FloatArray {
            val s = Ort.session("dec", path, path, accel)
            val inp = if (scale == 1f) lat else FloatArray(lat.size) { lat[it] / scale }
            return Ort.floats(inp, 1, 4, (h / 8).toLong(), (w / 8).toLong()).use { t -> Ort.run(s, mapOf(s.inputNames.first() to t)).use { Ort.floatsOut(it, 0) } }
        }
        // VAE completo de SD (más detalle, ~1 GB de pico); si no hay memoria o falla, TAESD (solo 512×512: su tamaño es fijo).
        val square = w == SIZE && h == SIZE
        val out = f.fullDecoder?.let { fd -> try { run(fd, 0.18215f) } catch (e: Throwable) { if (e is kotlinx.coroutines.CancellationException || !square) throw e; android.util.Log.w("Storia", "full VAE failed, TAESD", e); Ort.releaseAll(); null } } ?: run(f.decoder, 1f)
        val n = w * h
        val px = IntArray(n)
        for (i in 0 until n) {
            val r = (((out[i] + 1f) * 127.5f) + 0.5f).toInt().coerceIn(0, 255)
            val g = (((out[n + i] + 1f) * 127.5f) + 0.5f).toInt().coerceIn(0, 255)
            val b = (((out[2 * n + i] + 1f) * 127.5f) + 0.5f).toInt().coerceIn(0, 255)
            px[i] = (255 shl 24) or (r shl 16) or (g shl 8) or b
        }
        Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /** Bitmap 512×512 → latente escalado (×0,18215). Carga el codificador VAE (136 MB). */
    fun encode(bmp: Bitmap, f: DiffusionFiles, accel: Boolean): FloatArray = timed("vae encode") {
        require(bmp.width == SIZE && bmp.height == SIZE)
        val n = SIZE * SIZE
        val px = IntArray(n).also { bmp.getPixels(it, 0, SIZE, 0, 0, SIZE, SIZE) }
        val data = FloatArray(3 * n)
        for (i in 0 until n) {
            val p = px[i]
            data[i] = ((p shr 16) and 255) / 127.5f - 1f
            data[n + i] = ((p shr 8) and 255) / 127.5f - 1f
            data[2 * n + i] = (p and 255) / 127.5f - 1f
        }
        val s = Ort.session("venc", f.encoder, f.encoder, accel)
        val lat = Ort.floats(data, 1, 3, SIZE.toLong(), SIZE.toLong()).use { t -> Ort.run(s, mapOf(s.inputNames.first() to t)).use { Ort.floatsOut(it, 0) } }
        if (lat.size != 4 * LAT * LAT) throw IllegalStateException("vae encoder output ${lat.size}")
        FloatArray(lat.size) { lat[it] * VAE_SCALE }
    }

    /** Libera todo lo de difusión (al terminar o al salir). */
    fun release() { listOf("te", "unet", "dec", "venc").forEach { Ort.release(it) } }

    fun checkCancelled(c: () -> Boolean) { if (c()) throw CancellationException() }
}
