package com.dskmusic.storia.ai

import android.content.Context
import android.graphics.Bitmap
import java.util.concurrent.CancellationException
import kotlin.math.max
import kotlin.math.min

/**
 * Ampliación con Real-ESRGAN general x4v3 (BSD-3) ejecutada con ncnn: Vulkan en la GPU y, si no hay o falla, CPU.
 * El modelo (2,4 MB) va en assets. Siempre amplía x4; para 2x cada tesela se reduce promediando 2x2 (supermuestreo).
 * Se procesa por teselas con margen para que no se vean costuras y la memoria no dependa del tamaño de la foto.
 */
object Upscale {
    /** Límite de píxeles de salida (memoria): 36 MP ≈ 144 MB de bitmap. */
    const val MAX_OUT_PIXELS = 36_000_000L

    private const val PARAM = "sr/general_x4.param"
    private const val BIN = "sr/general_x4.bin"
    private const val NATIVE = 4
    private const val TILE = 256
    private const val MARGIN = 12

    fun allowed(w: Int, h: Int, scale: Int) = scale <= 1 || w.toLong() * scale * h * scale <= MAX_OUT_PIXELS

    /** Devuelve la imagen ampliada ([scale] = 2 o 4), o lanza si falla. Cancelable entre teselas con [cancelled]. */
    fun run(ctx: Context, src: Bitmap, scale: Int, progress: (Float) -> Unit, cancelled: () -> Boolean): Bitmap {
        require(scale == 2 || scale == 4)
        val assets = ctx.applicationContext.assets
        // Solo CPU: compilar los shaders de Vulkan (glslang) revienta con std::bad_cast al convivir con el libc++ de ggml en el mismo proceso. El modelo es pequeño y en CPU va bien.
        var gpu = false
        var handle = NcnnSr.create(assets, PARAM, BIN, gpu)
        if (handle == 0L) error("ncnn create")
        val w = src.width; val h = src.height
        val pixels = IntArray(w * h).also { src.getPixels(it, 0, w, 0, 0, w, h) }
        val out = Bitmap.createBitmap(w * scale, h * scale, Bitmap.Config.ARGB_8888)
        try {
            val k = NATIVE / scale
            val tilesX = (w + TILE - 1) / TILE; val tilesY = (h + TILE - 1) / TILE
            var done = 0
            for (ty in 0 until tilesY) for (tx in 0 until tilesX) {
                if (cancelled()) throw CancellationException()
                val x0 = tx * TILE; val y0 = ty * TILE
                val cw = min(TILE, w - x0); val ch = min(TILE, h - y0)
                val sx = max(0, x0 - MARGIN); val sy = max(0, y0 - MARGIN)
                val inW = min(w, x0 + cw + MARGIN) - sx; val inH = min(h, y0 + ch + MARGIN) - sy
                val input = IntArray(inW * inH)
                for (yy in 0 until inH) System.arraycopy(pixels, (sy + yy) * w + sx, input, yy * inW, inW)
                var o = NcnnSr.run(handle, input, inW, inH, NATIVE)
                if (o == null && gpu) {          // Vulkan falló en este móvil: se repite la tesela en CPU
                    gpu = false
                    NcnnSr.destroy(handle)
                    handle = NcnnSr.create(assets, PARAM, BIN, false)
                    if (handle == 0L) error("ncnn create cpu")
                    o = NcnnSr.run(handle, input, inW, inH, NATIVE)
                }
                if (o == null) error("ncnn run")
                val oW = inW * NATIVE
                val offX = (x0 - sx) * NATIVE; val offY = (y0 - sy) * NATIVE
                val ow = cw * scale; val oh = ch * scale
                val tile = IntArray(ow * oh)
                if (k == 1) {
                    for (yy in 0 until oh) System.arraycopy(o, (offY + yy) * oW + offX, tile, yy * ow, ow)
                } else {
                    val area = k * k
                    for (yy in 0 until oh) for (xx in 0 until ow) {
                        var r = 0; var g = 0; var b = 0
                        for (dy in 0 until k) {
                            val row = (offY + yy * k + dy) * oW + offX + xx * k
                            for (dx in 0 until k) { val p = o[row + dx]; r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255 }
                        }
                        tile[yy * ow + xx] = (255 shl 24) or ((r + area / 2) / area shl 16) or ((g + area / 2) / area shl 8) or ((b + area / 2) / area)
                    }
                }
                out.setPixels(tile, 0, ow, x0 * scale, y0 * scale, ow, oh)
                done++
                progress(done / (tilesX * tilesY).toFloat())
            }
        } catch (e: Throwable) {
            out.recycle(); throw e
        } finally {
            if (handle != 0L) NcnnSr.destroy(handle)
        }
        return out
    }
}
