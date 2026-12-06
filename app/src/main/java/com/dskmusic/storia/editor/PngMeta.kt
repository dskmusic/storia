package com.dskmusic.storia.editor

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32

/** Datos para reproducir una imagen generada (se guardan en los metadatos del PNG y en el historial). */
data class GenMeta(val prompt: String, val seed: Long, val model: String, val steps: Int = 1, val kind: String = "txt2img") {
    fun toMap(): Map<String, String> = linkedMapOf(
        "Software" to "Storia by DSK",
        "Comment" to "AI-generated image",
        "Prompt" to prompt,
        "Seed" to seed.toString(),
        "Model" to model,
        "Steps" to steps.toString(),
        "Mode" to kind,
    )
}

/** Inserta fragmentos de texto (tEXt; iTXt/UTF-8 si algún carácter no cabe en Latin-1) en un PNG ya codificado. */
object PngMeta {
    private val SIGNATURE = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)

    private fun chunk(type: String, data: ByteArray): ByteArray {
        val crc = CRC32().apply { update(type.toByteArray(Charsets.US_ASCII)); update(data) }
        return ByteBuffer.allocate(12 + data.size).putInt(data.size).put(type.toByteArray(Charsets.US_ASCII)).put(data).putInt(crc.value.toInt()).array()
    }

    private fun textChunk(key: String, value: String): ByteArray {
        val v = value.replace('\u0000', ' ')
        return if (v.all { it.code in 1..255 }) {
            chunk("tEXt", key.toByteArray(Charsets.ISO_8859_1) + 0 + v.toByteArray(Charsets.ISO_8859_1))
        } else {
            // iTXt: clave\0 compresión(0) método(0) idioma\0 clave traducida\0 texto UTF-8
            chunk("iTXt", key.toByteArray(Charsets.ISO_8859_1) + byteArrayOf(0, 0, 0, 0, 0) + v.toByteArray(Charsets.UTF_8))
        }
    }

    /** Devuelve [png] con los textos de [meta] tras el chunk IHDR; si [png] no parece un PNG, lo devuelve igual. */
    fun inject(png: ByteArray, meta: Map<String, String>): ByteArray {
        if (png.size < 33 || !png.copyOfRange(0, 8).contentEquals(SIGNATURE)) return png
        val ihdrEnd = 8 + 12 + 13
        val out = ByteArrayOutputStream(png.size + 512)
        out.write(png, 0, ihdrEnd)
        for ((k, v) in meta) if (v.isNotEmpty()) out.write(textChunk(k, v))
        out.write(png, ihdrEnd, png.size - ihdrEnd)
        return out.toByteArray()
    }
}
