package com.dskmusic.storia.ai

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.runtime.mutableStateListOf
import com.dskmusic.storia.R
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID

/** Cara guardada: [n] = fotos con las que se creó (una identidad de 512 números por foto). */
@Serializable
data class SavedFace(val id: String, val name: String, val n: Int, val created: Long)

/**
 * Caras guardadas con nombre, en filesDir/caras/: `<id>.json` (metadatos), `<id>.bin` (n × 512 float32 little-endian) y `<id>.jpg` (miniatura).
 * Nunca se guardan las fotos, solo la identidad.
 */
class FaceStore(ctx: Context) {
    private val dir = File(ctx.filesDir, "caras").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true }
    val items = mutableStateListOf<SavedFace>()

    init { reload() }

    @Synchronized fun reload() {
        val l = dir.listFiles { f -> f.extension == "json" }.orEmpty()
            .mapNotNull { runCatching { json.decodeFromString<SavedFace>(it.readText()) }.getOrNull() }
            .sortedBy { it.name.lowercase() }
        items.clear(); items.addAll(l)
    }

    fun get(id: String) = items.firstOrNull { it.id == id }
    fun thumb(id: String) = File(dir, "$id.jpg")
    private fun bin(id: String) = File(dir, "$id.bin")
    private fun writeMeta(f: SavedFace) = File(dir, "${f.id}.json").writeText(json.encodeToString(f))

    /** Código de recurso del error del nombre, o 0 si es válido. */
    fun nameError(name: String, exceptId: String? = null): Int = when {
        name.isBlank() -> R.string.fm_err_empty
        items.any { it.id != exceptId && it.name.equals(name.trim(), ignoreCase = true) } -> R.string.fm_err_dup
        else -> 0
    }

    private fun writeEmb(id: String, list: List<FloatArray>) {
        val bb = ByteBuffer.allocate(list.size * 512 * 4).order(ByteOrder.LITTLE_ENDIAN)
        list.forEach { e -> e.forEach { bb.putFloat(it) } }
        bin(id).writeBytes(bb.array())
    }

    fun embeddings(id: String): List<FloatArray> {
        val fb = ByteBuffer.wrap(bin(id).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return List(fb.remaining() / 512) { FloatArray(512).also { fb.get(it) } }
    }

    /** Identidad media (norma 1) de todas las fotos de la cara. */
    fun identity(id: String): FloatArray {
        val acc = FloatArray(512)
        val all = embeddings(id)
        all.forEach { e -> for (i in 0 until 512) acc[i] += e[i] }
        var s = 0.0; for (x in acc) s += x * x
        val n = Math.sqrt(s).toFloat()
        return FloatArray(512) { acc[it] / n }
    }

    @Synchronized fun create(name: String, embs: List<FloatArray>, thumb: Bitmap): SavedFace {
        val f = SavedFace(UUID.randomUUID().toString().replace("-", "").take(12), name.trim().take(40), embs.size, System.currentTimeMillis())
        writeEmb(f.id, embs)
        thumb(f.id).outputStream().use { thumb.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        writeMeta(f); reload()
        return f
    }

    @Synchronized fun addPhotos(id: String, embs: List<FloatArray>) {
        val f = get(id) ?: return
        val all = embeddings(id) + embs
        writeEmb(id, all); writeMeta(f.copy(n = all.size)); reload()
    }

    @Synchronized fun rename(id: String, name: String) {
        val f = get(id) ?: return
        writeMeta(f.copy(name = name.trim().take(40))); reload()
    }

    /** Copia de seguridad: ficheros en bruto de una cara (identidad y miniatura). */
    fun rawBin(id: String) = bin(id).readBytes()
    fun rawThumb(id: String) = thumb(id).takeIf { it.isFile }?.readBytes()

    /** Restaura una cara de una copia de seguridad (misma id = se sobrescribe). */
    @Synchronized fun restore(f: SavedFace, bin: ByteArray, thumb: ByteArray?) {
        bin(f.id).writeBytes(bin); thumb?.let { thumb(f.id).writeBytes(it) }; writeMeta(f); reload()
    }

    @Synchronized fun delete(id: String) {
        listOf(File(dir, "$id.json"), bin(id), thumb(id)).forEach { it.delete() }
        reload()
    }
}
