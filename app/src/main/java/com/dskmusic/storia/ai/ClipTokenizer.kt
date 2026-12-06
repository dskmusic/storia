package com.dskmusic.storia.ai

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.text.Normalizer
import java.util.Locale

/**
 * Tokenizador CLIP (BPE a nivel de bytes), portado de la implementación de referencia de OpenAI/HF.
 * Datos: assets/clip/vocab.json y merges.txt (iguales en todos los modelos SD 1.x). Salida: 77 ids
 * (BOS=49406, EOS/relleno=49407). Verificado contra `tokenizers` (HF) con un espejo en Python (ver PLAN.md).
 */
class ClipTokenizer(ctx: Context) {
    private val vocab = HashMap<String, Int>(50000)
    private val ranks = HashMap<String, Int>(50000)
    private val byteToChar = HashMap<Int, Char>()
    private val cache = HashMap<String, List<String>>()

    init {
        val json = ctx.assets.open("clip/vocab.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        for ((k, v) in Json.parseToJsonElement(json).jsonObject) vocab[k] = v.jsonPrimitive.int
        val lines = ctx.assets.open("clip/merges.txt").bufferedReader(Charsets.UTF_8).use { it.readLines() }
        // La primera línea es la cabecera "#version"; solo se usan los primeros 48894 merges (como CLIP).
        for (i in 1 until minOf(lines.size, 1 + 48894)) if (lines[i].isNotEmpty()) ranks[lines[i]] = i - 1
        // Tabla bytes → caracteres imprimibles (GPT-2).
        val bs = ArrayList<Int>()
        for (b in 33..126) bs += b
        for (b in 161..172) bs += b
        for (b in 174..255) bs += b
        var n = 0
        for (b in 0..255) byteToChar[b] = if (b in bs) b.toChar() else (256 + n++).toChar()
    }

    private val pat = Regex("'s|'t|'re|'ve|'m|'ll|'d|\\p{L}+|\\p{N}|[^\\s\\p{L}\\p{N}]+", RegexOption.IGNORE_CASE)
    private val ws = Regex("\\s+")

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        var w = token.map { it.toString() }.toMutableList()
        w[w.lastIndex] = w.last() + "</w>"
        while (w.size > 1) {
            var best = Int.MAX_VALUE; var bi = -1
            for (i in 0 until w.size - 1) {
                val r = ranks[w[i] + " " + w[i + 1]] ?: continue
                if (r < best) { best = r; bi = i }
            }
            if (bi < 0) break
            val a = w[bi]; val b = w[bi + 1]
            val nw = ArrayList<String>(w.size)
            var i = 0
            while (i < w.size) {
                if (i < w.size - 1 && w[i] == a && w[i + 1] == b) { nw += a + b; i += 2 } else { nw += w[i]; i++ }
            }
            w = nw
        }
        return w.also { cache[token] = it }
    }

    /** 77 ids para [text] (truncado a 77 con EOS al final). */
    fun encode(text: String, padId: Int = 49407): IntArray {
        var t = Normalizer.normalize(text, Normalizer.Form.NFC)
            .replace("<|startoftext|>", " ", ignoreCase = true).replace("<|endoftext|>", " ", ignoreCase = true)
        t = ws.replace(t, " ").trim().lowercase(Locale.ROOT)
        val ids = ArrayList<Int>(77)
        ids += 49406
        for (m in pat.findAll(t)) {
            val mapped = StringBuilder()
            for (b in m.value.toByteArray(Charsets.UTF_8)) mapped.append(byteToChar[b.toInt() and 255]!!)
            for (p in bpe(mapped.toString())) vocab[p]?.let { ids += it }
        }
        val out = IntArray(77) { padId }
        val n = minOf(ids.size, 76)
        for (i in 0 until n) out[i] = ids[i]
        out[n] = 49407   // EOS; el resto es relleno ([padId]: 49407 en SD 1.x, 0 en SD 2.x)
        return out
    }
}
