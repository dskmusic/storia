package com.dskmusic.storia.ai

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import com.dskmusic.storia.models.ModelManager
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Rutas de los modelos de caras (paquete "faceswap" del catálogo, en este orden). */
/** [accel] siempre false: con XNNPACK (ajuste "aceleración") el detector SCRFD aborta en este móvil (SIGABRT en libonnxruntime al crear la sesión). */
class FaceFiles(val det: String, val rec: String, val swap: String, val emap: String, val restore: String, val accel: Boolean) {
    companion object {
        fun of(mm: ModelManager): FaceFiles? {
            val d = mm.def("faceswap") ?: return null
            if (!mm.isReady(d.id)) return null
            return FaceFiles(mm.path(d, 0), mm.path(d, 1), mm.path(d, 2), mm.path(d, 3), mm.path(d, 4), false)
        }
    }
}

/**
 * Cambio de caras 100 % local. Port de caras.py (PC): detección SCRFD, identidad ArcFace, intercambio inswapper_128.
 * Hito 1: detección + identidad. Cada modelo va en su hueco de [Ort] y se libera con [release].
 */
object FaceSwap {
    class Face(val box: FloatArray, val kps: FloatArray, val score: Float)

    private const val SIZE = 640
    /** Plantilla ArcFace de 5 puntos para 112 px (x, y por punto). */
    val ARC = floatArrayOf(38.2946f, 51.6963f, 73.5318f, 51.5014f, 56.0252f, 71.7366f, 41.5493f, 92.3655f, 70.7299f, 92.2041f)

    fun release() { Ort.release("fdet"); Ort.release("frec"); Ort.release("fswp") }

    /** Semejanza (escala + giro + traslación) que lleva 5 puntos [src] a [dst]; devuelve [a, -b, tx, b, a, ty]. Umeyama sin reflexión (2D: forma cerrada, sin SVD). */
    fun similarity(src: FloatArray, dst: FloatArray): FloatArray {
        var smx = 0.0; var smy = 0.0; var dmx = 0.0; var dmy = 0.0
        for (i in 0 until 5) { smx += src[2 * i]; smy += src[2 * i + 1]; dmx += dst[2 * i]; dmy += dst[2 * i + 1] }
        smx /= 5; smy /= 5; dmx /= 5; dmy /= 5
        var dot = 0.0; var cross = 0.0; var den = 0.0
        for (i in 0 until 5) {
            val sx = src[2 * i] - smx; val sy = src[2 * i + 1] - smy; val dx = dst[2 * i] - dmx; val dy = dst[2 * i + 1] - dmy
            dot += sx * dx + sy * dy; cross += sx * dy - sy * dx; den += sx * sx + sy * sy
        }
        val a = dot / den; val b = cross / den
        val tx = dmx - (a * smx - b * smy); val ty = dmy - (b * smx + a * smy)
        return floatArrayOf(a.toFloat(), (-b).toFloat(), tx.toFloat(), b.toFloat(), a.toFloat(), ty.toFloat())
    }

    private fun matrix(m: FloatArray) = Matrix().apply { setValues(floatArrayOf(m[0], m[1], m[2], m[3], m[4], m[5], 0f, 0f, 1f)) }

    /** Imagen [size]×[size] resultado de aplicar [m] (origen → destino) a [src]; fuera de la foto, negro. */
    fun warp(src: Bitmap, m: FloatArray, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.BLACK)
        c.drawBitmap(src, matrix(m), Paint(Paint.FILTER_BITMAP_FLAG))
        return out
    }

    /** CHW, RGB, (v - [off]) / [div]. */
    private fun blob(b: Bitmap, off: Float, div: Float): FloatArray {
        val w = b.width; val h = b.height; val n = w * h
        val px = IntArray(n).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val o = FloatArray(3 * n)
        for (i in 0 until n) {
            val p = px[i]
            o[i] = (((p shr 16) and 255) - off) / div
            o[n + i] = (((p shr 8) and 255) - off) / div
            o[2 * n + i] = ((p and 255) - off) / div
        }
        return o
    }

    private fun iou(a: FloatArray, b: FloatArray): Float {
        val iw = max(0f, min(a[2], b[2]) - max(a[0], b[0])); val ih = max(0f, min(a[3], b[3]) - max(a[1], b[1]))
        val inter = iw * ih
        return inter / ((a[2] - a[0]) * (a[3] - a[1]) + (b[2] - b[0]) * (b[3] - b[1]) - inter)
    }

    /** Caras de la imagen, la más grande primero. */
    fun detect(bmp: Bitmap, f: FaceFiles, thr: Float = 0.5f): List<Face> {
        val w = bmp.width; val h = bmp.height
        val ratio = min(SIZE / h.toFloat(), SIZE / w.toFloat())
        val nw = max(1, (w * ratio).toInt()); val nh = max(1, (h * ratio).toInt())
        val small = Bitmap.createScaledBitmap(bmp, nw, nh, true)
        val px = IntArray(nw * nh).also { small.getPixels(it, 0, nw, 0, 0, nw, nh) }
        if (small !== bmp) small.recycle()
        val plane = SIZE * SIZE
        val data = FloatArray(3 * plane) { -127.5f / 128f }       // lienzo negro: (0 - 127.5) / 128
        for (y in 0 until nh) for (x in 0 until nw) {
            val p = px[y * nw + x]; val i = y * SIZE + x
            data[i] = (((p shr 16) and 255) - 127.5f) / 128f
            data[plane + i] = (((p shr 8) and 255) - 127.5f) / 128f
            data[2 * plane + i] = ((p and 255) - 127.5f) / 128f
        }
        val s = Ort.session("fdet", "fdet", f.det, f.accel)
        val outs = Ort.floats(data, 1, 3, SIZE.toLong(), SIZE.toLong()).use { t ->
            Ort.run(s, mapOf(s.inputNames.first() to t)).use { r -> Array(9) { Ort.floatsOut(r, it) } }
        }
        val found = ArrayList<Face>()
        for ((i, stride) in intArrayOf(8, 16, 32).withIndex()) {
            val sc = outs[i]; val bb = outs[i + 3]; val kp = outs[i + 6]; val n = SIZE / stride
            for (k in sc.indices) {
                if (sc[k] < thr) continue
                val cell = k / 2                                   // 2 anclas por celda, mismo centro
                val cx = (cell % n * stride).toFloat(); val cy = (cell / n * stride).toFloat()
                val box = floatArrayOf(
                    (cx - bb[4 * k] * stride) / ratio, (cy - bb[4 * k + 1] * stride) / ratio,
                    (cx + bb[4 * k + 2] * stride) / ratio, (cy + bb[4 * k + 3] * stride) / ratio,
                )
                val kps = FloatArray(10) { j -> ((kp[10 * k + j] * stride) + (if (j % 2 == 0) cx else cy)) / ratio }
                found.add(Face(box, kps, sc[k]))
            }
        }
        found.sortByDescending { it.score }
        val keep = ArrayList<Face>()
        for (c in found) if (keep.none { iou(it.box, c.box) > 0.4f }) keep.add(c)
        keep.sortByDescending { (it.box[2] - it.box[0]) * (it.box[3] - it.box[1]) }
        return keep
    }

    private fun norm(v: FloatArray): FloatArray {
        var s = 0.0; for (x in v) s += x * x
        val n = sqrt(s).toFloat()
        return FloatArray(v.size) { v[it] / n }
    }

    /** Identidad (512, norma 1) de la cara con esos puntos. */
    fun identity(bmp: Bitmap, kps: FloatArray, f: FaceFiles): FloatArray {
        val crop = warp(bmp, similarity(kps, ARC), 112)
        val data = blob(crop, 127.5f, 127.5f); crop.recycle()
        val s = Ort.session("frec", "frec", f.rec, f.accel)
        val e = Ort.floats(data, 1, 3, 112, 112).use { t -> Ort.run(s, mapOf(s.inputNames.first() to t)).use { Ort.floatsOut(it, 0) } }
        return norm(e)
    }

    private fun mirror(b: Bitmap) = Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(-1f, 1f) }, true)

    /** Como ImageOps.autocontrast(cutoff = 2 %) de PIL: por canal, se recorta el 2 % de cada extremo y se estira a 0..255. */
    private fun autocontrast(b: Bitmap, cutoff: Float = 2f): Bitmap {
        val w = b.width; val h = b.height; val n = w * h
        val px = IntArray(n).also { b.getPixels(it, 0, w, 0, 0, w, h) }
        val lut = Array(3) { IntArray(256) { v -> v } }
        for (ch in 0 until 3) {
            val shift = 16 - 8 * ch
            val hist = IntArray(256); for (p in px) hist[(p shr shift) and 255]++
            val cut = (cutoff * n / 100f).toInt()
            var lo = 0; var acc = 0
            while (lo < 255 && acc + hist[lo] <= cut) { acc += hist[lo]; lo++ }
            var hi = 255; acc = 0
            while (hi > 0 && acc + hist[hi] <= cut) { acc += hist[hi]; hi-- }
            if (hi > lo) { val sc = 255f / (hi - lo); for (v in 0..255) lut[ch][v] = ((v - lo) * sc).toInt().coerceIn(0, 255) }
        }
        for (i in 0 until n) {
            val p = px[i]
            px[i] = (p and (255 shl 24)) or (lut[0][(p shr 16) and 255] shl 16) or (lut[1][(p shr 8) and 255] shl 8) or lut[2][p and 255]
        }
        return Bitmap.createBitmap(px, w, h, Bitmap.Config.ARGB_8888)
    }

    /**
     * Identidad (512) de la cara principal de una foto: media de 4 versiones (original, espejo, autocontraste, espejo + autocontraste)
     * para que un selfi con mala luz pese menos. Lanza IllegalStateException si no hay cara.
     */
    fun identities(bmp: Bitmap, f: FaceFiles, onStep: (Int) -> Unit = {}): FloatArray {
        val acc = FloatArray(512); var count = 0
        val auto = autocontrast(bmp)
        for ((i, v) in listOf(bmp, mirror(bmp), auto, mirror(auto)).withIndex()) {
            detect(v, f).firstOrNull()?.let { face -> val e = identity(v, face.kps, f); for (j in 0 until 512) acc[j] += e[j]; count++ }
            if (v !== bmp) v.recycle()
            onStep(i + 1)
        }
        check(count > 0) { "no face" }
        return norm(acc)
    }

    /**
     * Recorte de [outW]×[outH] px que encuadra todas las [boxes] (cajas de caras) con margen, sin salirse de la foto;
     * sin cajas, el centro. Nunca devuelve [bmp] (el llamante puede reciclar la suya).
     */
    fun framed(bmp: Bitmap, boxes: List<FloatArray>, outW: Int, outH: Int): Bitmap {
        val w = bmp.width; val h = bmp.height; val aspect = outW / outH.toFloat()
        var cx = w / 2f; var cy = h / 2f
        var ch = min(h.toFloat(), w / aspect)
        if (boxes.isNotEmpty()) {
            val x0 = boxes.minOf { it[0] }; val y0 = boxes.minOf { it[1] }; val x1 = boxes.maxOf { it[2] }; val y1 = boxes.maxOf { it[3] }
            cx = (x0 + x1) / 2; cy = (y0 + y1) / 2
            ch = max((y1 - y0) * 1.9f, (x1 - x0) * 1.9f / aspect)
        }
        var cw = ch * aspect
        if (cw > w) { cw = w.toFloat(); ch = cw / aspect }
        if (ch > h) { ch = h.toFloat(); cw = ch * aspect }
        val l = (cx - cw / 2).coerceIn(0f, w - cw).toInt(); val t = (cy - ch / 2).coerceIn(0f, h - ch).toInt()
        val sub = Bitmap.createBitmap(bmp, l, t, min(cw.toInt(), w - l).coerceAtLeast(1), min(ch.toInt(), h - t).coerceAtLeast(1))
        val out = Bitmap.createScaledBitmap(sub, outW, outH, true)
        if (sub !== bmp && sub !== out) sub.recycle()
        return if (out === bmp) out.copy(Bitmap.Config.ARGB_8888, false) else out
    }

    /** Miniatura cuadrada de [size] px centrada en la cara principal (o el centro si no hay cara). */
    fun faceCrop(bmp: Bitmap, f: FaceFiles, size: Int): Bitmap = framed(bmp, detect(bmp, f).take(1).map { it.box }, size, size)

    // ---- intercambio (inswapper_128) ----

    class SwapStats(val faces: Int, val swapMs: Long, val restoreMs: Long, val ramMb: Long, val detected: Int = 0)

    private var emapCache: FloatArray? = null
    private var emapPath = ""

    /** Matriz 512×512 (float32 little-endian, fila a fila) del recurso emap.bin. */
    private fun emap(path: String): FloatArray {
        emapCache?.let { if (emapPath == path) return it }
        val fb = java.nio.ByteBuffer.wrap(java.io.File(path).readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(512 * 512).also { fb.get(it); emapCache = it; emapPath = path }
    }

    /** latente = normalizar(identidad (1×512) · emap (512×512)). */
    private fun latent(ident: FloatArray, em: FloatArray): FloatArray {
        val o = FloatArray(512)
        for (i in 0 until 512) { val v = ident[i]; val row = i * 512; for (j in 0 until 512) o[j] += v * em[row + j] }
        return norm(o)
    }

    /** Máscara [size]×[size]: elipse (l, t, r, b) con desenfoque gaussiano de [sigma] (como PIL GaussianBlur); valores 0..1. */
    private fun makeMask(size: Int, l: Float, t: Float, r: Float, b: Float, sigma: Float): FloatArray {
        val bm = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        Canvas(bm).drawOval(android.graphics.RectF(l, t, r, b), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE })
        val px = IntArray(size * size).also { bm.getPixels(it, 0, size, 0, 0, size, size) }; bm.recycle()
        var cur = FloatArray(size * size) { (px[it] ushr 24) / 255f }
        val rad = kotlin.math.ceil(sigma * 3).toInt()
        val k = FloatArray(2 * rad + 1) { kotlin.math.exp(-((it - rad) * (it - rad)) / (2 * sigma * sigma)) }.let { w -> val s = w.sum(); FloatArray(w.size) { w[it] / s } }
        repeat(2) { pass ->           // horizontal y vertical
            val nxt = FloatArray(size * size)
            for (y in 0 until size) for (x in 0 until size) {
                var acc = 0f
                for (d in -rad..rad) {
                    val xx = if (pass == 0) (x + d).coerceIn(0, size - 1) else x
                    val yy = if (pass == 0) y else (y + d).coerceIn(0, size - 1)
                    acc += cur[yy * size + xx] * k[d + rad]
                }
                nxt[y * size + x] = acc
            }
            cur = nxt
        }
        return cur
    }

    /** Intercambio: elipse (14, 10, 114, 120) en el recorte de 128, sigma 7 (igual que caras.py). */
    private val MASK: FloatArray by lazy { makeMask(128, 14f, 10f, 114f, 120f, 7f) }
    /** Restauración: cara (sin pelo ni cuello) en el recorte FFHQ de 512, con borde suave. ponytail: sustituye al mapa de segmentación de facexlib (ParseNet, 85 MB). */
    private val RMASK: FloatArray by lazy { makeMask(512, 110f, 135f, 402f, 445f, 14f) }
    /** Plantilla FFHQ de 5 puntos para 512 px (la de facexlib/GFPGAN). */
    private val FFHQ = floatArrayOf(192.98138f, 239.94708f, 318.90277f, 240.1936f, 256.63416f, 314.01935f, 201.26117f, 371.41043f, 313.08905f, 371.15118f)

    private fun bilinear(src: FloatArray, off: Int, size: Int, u: Float, v: Float): Float {
        val x = u.coerceIn(0f, size - 1f); val y = v.coerceIn(0f, size - 1f)
        val x0 = x.toInt(); val y0 = y.toInt(); val x1 = min(x0 + 1, size - 1); val y1 = min(y0 + 1, size - 1)
        val fx = x - x0; val fy = y - y0
        val a = src[off + y0 * size + x0] * (1 - fx) + src[off + y0 * size + x1] * fx
        val b = src[off + y1 * size + x0] * (1 - fx) + src[off + y1 * size + x1] * fx
        return a * (1 - fy) + b * fy
    }

    /**
     * Devuelve [pred] (CHW 3×[size]×[size], 0..1 o -1..1 si [signed]) al lugar de [out] con la transformación inversa de [m] y [mask] (por [strength]).
     */
    private fun paste(out: Bitmap, pred: FloatArray, m: FloatArray, size: Int, mask: FloatArray, signed: Boolean, strength: Float = 1f) {
        val inv = Matrix(); matrix(m).invert(inv)
        val sz = size.toFloat()
        val pts = floatArrayOf(0f, 0f, sz, 0f, 0f, sz, sz, sz); inv.mapPoints(pts)
        val x0 = kotlin.math.floor(minOf(pts[0], pts[2], pts[4], pts[6])).toInt().coerceAtLeast(0)
        val y0 = kotlin.math.floor(minOf(pts[1], pts[3], pts[5], pts[7])).toInt().coerceAtLeast(0)
        val x1 = kotlin.math.ceil(maxOf(pts[0], pts[2], pts[4], pts[6])).toInt().coerceAtMost(out.width)
        val y1 = kotlin.math.ceil(maxOf(pts[1], pts[3], pts[5], pts[7])).toInt().coerceAtMost(out.height)
        val w = x1 - x0; val h = y1 - y0
        if (w <= 0 || h <= 0) return
        val px = IntArray(w * h).also { out.getPixels(it, 0, w, x0, y0, w, h) }
        val plane = size * size
        val hi = size - 1f
        fun chan(c: Int, u: Float, v: Float): Float { val s = bilinear(pred, c * plane, size, u, v); return (if (signed) (s + 1f) * 0.5f else s).coerceIn(0f, 1f) * 255f }
        for (y in 0 until h) for (x in 0 until w) {
            val X = x0 + x + 0.5f; val Y = y0 + y + 0.5f
            val u = m[0] * X + m[1] * Y + m[2] - 0.5f; val v = m[3] * X + m[4] * Y + m[5] - 0.5f   // índice de píxel en el recorte
            if (u < 0f || v < 0f || u > hi || v > hi) continue
            val a = bilinear(mask, 0, size, u, v) * strength
            if (a <= 0.003f) continue
            val p = px[y * w + x]
            val r = ((p shr 16) and 255) * (1 - a) + chan(0, u, v) * a
            val g = ((p shr 8) and 255) * (1 - a) + chan(1, u, v) * a
            val b = (p and 255) * (1 - a) + chan(2, u, v) * a
            px[y * w + x] = (p and (255 shl 24)) or (r.toInt().coerceIn(0, 255) shl 16) or (g.toInt().coerceIn(0, 255) shl 8) or b.toInt().coerceIn(0, 255)
        }
        out.setPixels(px, 0, w, x0, y0, w, h)
    }

    enum class FaceStep { LOAD_SWAP, SWAP, LOAD_RESTORE, RESTORE }

    /**
     * Pone en cada cara de [targets] (ya detectadas en [src]) su identidad (cara, identidad) y las restaura con GFPGAN en la proporción [restore] (0..1;
     * 0 = solo el cambio). Devuelve la imagen nueva. [step] avisa de cada paso (paso, n.º de cara, total); [cancelled] se mira entre pasos.
     * Un solo modelo grande cargado a la vez: inswapper (554 MB) → se libera → GFPGAN (337 MB).
     */
    fun swap(
        src: Bitmap, f: FaceFiles, targets: List<Pair<Face, FloatArray>>, restore: Float,
        cancelled: () -> Boolean = { false }, step: (FaceStep, Int, Int) -> Unit = { _, _, _ -> },
    ): Pair<Bitmap, SwapStats> {
        Ort.release("frec"); Ort.release("fdet")
        step(FaceStep.LOAD_SWAP, 0, targets.size)
        val t0 = System.nanoTime()
        val em = emap(f.emap)
        val lats = HashMap<FloatArray, FloatArray>()   // una identidad por cara destino (distintas caras guardadas en la misma foto)
        val s = Ort.session("fswp", "swap", f.swap, f.accel)
        val names = s.inputNames.toList()
        val tpl = FloatArray(10) { ARC[it] * 128f / 112f }
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        var ram = 0L
        fun sample() { ram = maxOf(ram, android.os.Debug.getNativeHeapAllocatedSize() shr 20) }
        for ((n, tgt) in targets.withIndex()) {
            val face = tgt.first; val lat = lats.getOrPut(tgt.second) { latent(tgt.second, em) }
            if (cancelled()) throw java.util.concurrent.CancellationException()
            step(FaceStep.SWAP, n + 1, targets.size)
            val m = similarity(face.kps, tpl)
            val crop = warp(out, m, 128)
            val data = blob(crop, 0f, 255f); crop.recycle()
            val pred = Ort.floats(data, 1, 3, 128, 128).use { t ->
                Ort.floats(lat, 1, 512).use { l -> Ort.run(s, mapOf(names[0] to t, names[1] to l)).use { Ort.floatsOut(it, 0) } }
            }
            sample()
            paste(out, pred, m, 128, MASK, false)
        }
        val swapMs = (System.nanoTime() - t0) / 1_000_000
        var restoreMs = 0L
        if (restore > 0f) {
            val t1 = System.nanoTime()
            ram = maxOf(ram, restoreInPlace(out, f, targets.map { it.first }, restore, cancelled, step))
            restoreMs = (System.nanoTime() - t1) / 1_000_000
        }
        return out to SwapStats(targets.size, swapMs, restoreMs, ram)
    }

    /** Solo restaura (GFPGAN) las caras [faces] de [src], sin cambiar identidad. Devuelve una imagen nueva. */
    fun restore(src: Bitmap, f: FaceFiles, faces: List<Face>, strength: Float, cancelled: () -> Boolean = { false }): Bitmap {
        val out = src.copy(Bitmap.Config.ARGB_8888, true)
        restoreInPlace(out, f, faces, strength, cancelled) { _, _, _ -> }
        return out
    }

    /** Pasa cada cara de [faces] por GFPGAN y la pega en [out]. Devuelve el pico de RAM nativa (MB). */
    private fun restoreInPlace(out: Bitmap, f: FaceFiles, faces: List<Face>, strength: Float, cancelled: () -> Boolean, step: (FaceStep, Int, Int) -> Unit): Long {
        if (cancelled()) throw java.util.concurrent.CancellationException()
        step(FaceStep.LOAD_RESTORE, 0, faces.size)
        val g = Ort.session("fswp", "restore", f.restore, f.accel)      // mismo hueco: cierra el intercambiador antes de cargar GFPGAN
        var ram = 0L
        for ((n, face) in faces.withIndex()) {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            step(FaceStep.RESTORE, n + 1, faces.size)
            val m = similarity(face.kps, FFHQ)
            val crop = warp(out, m, 512)
            val data = blob(crop, 127.5f, 127.5f); crop.recycle()
            val pred = Ort.floats(data, 1, 3, 512, 512).use { t -> Ort.run(g, mapOf(g.inputNames.first() to t)).use { Ort.floatsOut(it, 0) } }
            ram = maxOf(ram, android.os.Debug.getNativeHeapAllocatedSize() shr 20)
            paste(out, pred, m, 512, RMASK, true, strength)
        }
        return ram
    }
}
