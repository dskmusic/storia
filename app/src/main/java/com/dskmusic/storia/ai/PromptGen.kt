package com.dskmusic.storia.ai

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** Tokenizador GPT-2 (BPE a nivel de bytes). Datos: assets/gpt2/vocab.json y merges.txt. */
private class Gpt2Tok(ctx: Context) {
    private val vocab = HashMap<String, Int>(52000)
    private val inv = HashMap<Int, String>(52000)
    private val ranks = HashMap<String, Int>(51000)
    private val byteToChar = HashMap<Int, Char>()
    private val charToByte = HashMap<Char, Int>()
    private val cache = HashMap<String, List<String>>()
    private val pat = Regex("'s|'t|'re|'ve|'m|'ll|'d| ?\\p{L}+| ?\\p{N}+| ?[^\\s\\p{L}\\p{N}]+|\\s+(?!\\S)|\\s+")

    init {
        val json = ctx.assets.open("gpt2/vocab.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        for ((k, v) in Json.parseToJsonElement(json).jsonObject) { val id = v.jsonPrimitive.int; vocab[k] = id; inv[id] = k }
        ctx.assets.open("gpt2/merges.txt").bufferedReader(Charsets.UTF_8).useLines { ls -> ls.drop(1).forEachIndexed { i, l -> if (l.isNotEmpty()) ranks[l] = i } }
        val bs = ArrayList<Int>()
        for (b in 33..126) bs += b
        for (b in 161..172) bs += b
        for (b in 174..255) bs += b
        var n = 0
        for (b in 0..255) { val c = if (b in bs) b.toChar() else (256 + n++).toChar(); byteToChar[b] = c; charToByte[c] = b }
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        var w = token.map { it.toString() }
        while (w.size > 1) {
            var best = Int.MAX_VALUE; var bi = -1
            for (i in 0 until w.size - 1) { val r = ranks[w[i] + " " + w[i + 1]] ?: continue; if (r < best) { best = r; bi = i } }
            if (bi < 0) break
            val a = w[bi]; val b = w[bi + 1]; val nw = ArrayList<String>(w.size); var i = 0
            while (i < w.size) { if (i < w.size - 1 && w[i] == a && w[i + 1] == b) { nw += a + b; i += 2 } else { nw += w[i]; i++ } }
            w = nw
        }
        return w.also { cache[token] = it }
    }

    fun encode(text: String): List<Int> {
        val out = ArrayList<Int>()
        for (m in pat.findAll(text)) {
            val s = String(m.value.toByteArray(Charsets.UTF_8).map { byteToChar[it.toInt() and 255]!! }.toCharArray())
            for (p in bpe(s)) vocab[p]?.let { out += it }
        }
        return out
    }

    fun decode(ids: List<Int>): String {
        val bytes = ArrayList<Byte>()
        for (id in ids) inv[id]?.forEach { c -> charToByte[c]?.let { bytes += it.toByte() } }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}

/**
 * Amplía una idea corta a un prompt de Stable Diffusion con MagicPrompt (GPT-2 de 124 M, int8, MIT) en el móvil.
 * El ONNX es propio (`past` y `present` apilados: [12, 2, 1, 12, P, 64]); la posición 0 del `past` es un hueco ficticio que nunca se atiende,
 * así no hay tensores vacíos. Solo CPU: es pequeño y va de sobra.
 */
object PromptGen {
    private const val EOS = 50256
    private const val MAX_NEW = 50
    private const val TOP_K = 50
    private const val TEMP = 0.9f
    private var tok: Gpt2Tok? = null
    private const val MIN_NEW = 8   // sin EOS antes: desde el vacío a veces terminaba al primer token y salía un texto en blanco
    private val STARTERS = listOf(
        "a portrait of", "a landscape of", "a futuristic city", "an old man", "a beautiful woman", "a cat", "a dragon", "a castle on a hill",
        "a robot", "a forest at night", "a spaceship", "an astronaut", "a girl in a field", "a warrior", "a lighthouse", "a mountain lake",
        "a cyberpunk street", "a wizard", "a small village", "a wolf", "an underwater city", "a samurai", "a garden", "a vintage car",
    )

    /** Devuelve [seed] seguido de lo que añade el modelo (la semilla de texto puede estar vacía). */
    fun expand(ctx: Context, path: String, seed: String, cancelled: () -> Boolean = { false }): String {
        val t = tok ?: Gpt2Tok(ctx).also { tok = it }
        val s = Ort.session("pgen", "magicprompt", path, false)
        val base = seed.trim().ifEmpty { STARTERS.random() }   // caja vacía: un tema al azar para que el modelo no empiece de la nada
        var inp = IntArray(1) { EOS } + t.encode(base).take(40)
        var past = FloatArray(12 * 2 * 12 * 64)   // hueco ficticio (P = 1)
        var p = 1
        val out = ArrayList<Int>()
        val rnd = java.util.Random()
        var ended = false
        for (step in 0 until MAX_NEW) {
            if (cancelled()) throw java.util.concurrent.CancellationException()
            val ids = LongArray(inp.size) { inp[it].toLong() }
            val (logits, present) = Ort.longs(ids, 1, inp.size.toLong()).use { a ->
                Ort.floats(past, 12, 2, 1, 12, p.toLong(), 64).use { b ->
                    Ort.run(s, mapOf("input_ids" to a, "past" to b)).use { r -> Ort.floatsOut(r, 0) to Ort.floatsOut(r, 1) }
                }
            }
            past = present; p += inp.size
            if (out.size < MIN_NEW) logits[EOS] = Float.NEGATIVE_INFINITY
            val next = sample(logits, rnd)
            if (next == EOS) { ended = true; break }
            out += next; inp = intArrayOf(next)
        }
        var gen = t.decode(out)
        if (!ended) gen.lastIndexOf(',').let { if (it > 0) gen = gen.substring(0, it) }   // sin frase cortada a medias
        return (base + gen).trim().trimStart(',', ' ')
    }

    /** Top-k con temperatura. */
    private fun sample(logits: FloatArray, rnd: java.util.Random): Int {
        val sorted = logits.copyOf().also { it.sort() }
        val thr = sorted[sorted.size - TOP_K]
        val idx = ArrayList<Int>(TOP_K)
        for (i in logits.indices) if (logits[i] >= thr) idx += i
        val mx = idx.maxOf { logits[it] }
        val w = FloatArray(idx.size) { kotlin.math.exp((logits[idx[it]] - mx) / TEMP) }
        var r = rnd.nextFloat() * w.sum()
        for (i in w.indices) { r -= w[i]; if (r <= 0f) return idx[i] }
        return idx.last()
    }
}
