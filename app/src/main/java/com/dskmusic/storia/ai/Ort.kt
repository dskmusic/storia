package com.dskmusic.storia.ai

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Envoltorio mínimo de ONNX Runtime con "huecos" (slots): cada hueco guarda como máximo una sesión.
 * - "main": modelos grandes (LaMa, MobileSAM encoder…); "aux": pequeños (decoder de SAM).
 * - "te", "unet", "dec", "venc": piezas de difusión (se cargan por turnos: nunca dos modelos grandes a la vez).
 * Intenta XNNPACK solo si [accel] y, si falla, cae a CPU.
 */
object Ort {
    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }

    private class Entry(val key: String, val session: OrtSession)
    private val slots = HashMap<String, Entry>()
    @Volatile private var activeRun: OrtSession.RunOptions? = null
    private val running = java.util.concurrent.atomic.AtomicInteger()

    /** Hay una inferencia en curso: cerrar la sesión ahora cuelga/crashea el código nativo. */
    val busy get() = running.get() > 0

    private val pins = java.util.concurrent.atomic.AtomicInteger()
    /** Una tarea de IA completa (varias etapas) está en marcha: aunque ahora no haya un `run`, no se liberan sesiones desde fuera. */
    val pinned get() = pins.get() > 0
    fun pin() { pins.incrementAndGet() }
    fun unpin() { pins.updateAndGet { (it - 1).coerceAtLeast(0) } }

    private val noXnnpack = listOf("sdxs-fp16", "/u2netp/", "/isnet/", "/ppocr_det/", "/yolox_")

    private fun open(slot: String, path: String, accel: Boolean): OrtSession {
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 6)
        fun options(xnn: Boolean) = OrtSession.SessionOptions().also { o ->
            o.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            // Con XNNPACK (guía de ONNX Runtime): 1 hilo en la sesión sin spinning y todos los hilos en el pool de XNNPACK, para que no compitan.
            // medido en el móvil: TAESD va mejor así (12,5 → 7,5 s) y el VAE completo peor (56 → 66 s), por eso este se excluye
            val split = xnn && !path.contains("vae_full") && com.dskmusic.storia.StoriaApp.prefs.xnnSplit
            o.setIntraOpNumThreads(if (split) 1 else threads)
            if (split) o.addConfigEntry("session.intra_op.allow_spinning", "0")
            if (xnn) o.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
        }
        // Sin XNNPACK (solo CPU), en el Xiaomi 14T Pro con ORT 1.32 (04/12/2026): SDXS fp16 genera ruido; U²-Netp aborta (SIGABRT 'terminating') al crear la sesión.
        // Los modelos de Borrar y recortar son pequeños: en CPU van de sobra. No reactivar sin probar en el móvil.
        if (accel && noXnnpack.none { path.contains(it) }) {
            try {
                return options(true).use { env.createSession(path, it) }
            } catch (_: Throwable) { /* sin XNNPACK: CPU */ }
        }
        return options(false).use { env.createSession(path, it) }
    }

    /** Sesión del hueco [slot]; si había otra distinta en ese hueco se cierra antes. */
    @Synchronized fun session(slot: String, key: String, path: String, accel: Boolean): OrtSession {
        slots[slot]?.let { if (it.key == key) return it.session }
        release(slot)
        val t0 = System.nanoTime()
        val s = open(slot, path, accel)
        android.util.Log.i("Storia", "session $slot/$key loaded in ${(System.nanoTime() - t0) / 1_000_000} ms")
        slots[slot] = Entry(key, s)
        return s
    }

    fun main(key: String, path: String, accel: Boolean) = session("main", key, path, accel)
    fun aux(key: String, path: String, accel: Boolean) = session("aux", key, path, accel)

    @Synchronized fun release(slot: String) {
        if (busy) return
        slots.remove(slot)?.let { try { it.session.close() } catch (_: Throwable) {} }
    }
    fun releaseMain() = release("main")
    fun releaseAux() = release("aux")
    @Synchronized fun releaseAll() { if (busy || pinned) return; slots.keys.toList().forEach { release(it) } }

    /** Ejecuta la sesión; [cancelActive] puede abortar la ejecución en curso. */
    fun run(s: OrtSession, inputs: Map<String, OnnxTensor>): OrtSession.Result {
        val ro = OrtSession.RunOptions()
        activeRun = ro; running.incrementAndGet()
        try { return s.run(inputs, ro) } finally { running.decrementAndGet(); activeRun = null; ro.close() }
    }

    fun cancelActive() { try { activeRun?.setTerminate(true) } catch (_: Throwable) {} }

    fun floats(data: FloatArray, vararg shape: Long): OnnxTensor {
        val fb = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        fb.put(data); fb.rewind()
        return OnnxTensor.createTensor(env, fb, shape)
    }

    fun ints(data: IntArray, vararg shape: Long): OnnxTensor {
        val ib = ByteBuffer.allocateDirect(data.size * 4).order(ByteOrder.nativeOrder()).asIntBuffer()
        ib.put(data); ib.rewind()
        return OnnxTensor.createTensor(env, ib, shape)
    }

    fun longs(data: LongArray, vararg shape: Long): OnnxTensor {
        val lb = ByteBuffer.allocateDirect(data.size * 8).order(ByteOrder.nativeOrder()).asLongBuffer()
        lb.put(data); lb.rewind()
        return OnnxTensor.createTensor(env, lb, shape)
    }

    fun bytes(data: ByteArray, vararg shape: Long): OnnxTensor {
        val bb = ByteBuffer.allocateDirect(data.size).order(ByteOrder.nativeOrder())
        bb.put(data); bb.rewind()
        return OnnxTensor.createTensor(env, bb, shape, OnnxJavaType.UINT8)
    }

    fun floatsOut(r: OrtSession.Result, index: Int): FloatArray {
        val fb = (r.get(index) as OnnxTensor).floatBuffer
        return FloatArray(fb.remaining()).also { fb.get(it) }
    }

    fun bytesOut(r: OrtSession.Result, index: Int): ByteArray {
        val bb = (r.get(index) as OnnxTensor).byteBuffer
        return ByteArray(bb.remaining()).also { bb.get(it) }
    }
}
