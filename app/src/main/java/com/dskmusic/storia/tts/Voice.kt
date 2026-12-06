package com.dskmusic.storia.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import com.dskmusic.storia.StoriaApp
import com.dskmusic.storia.ai.Catalog
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.RandomAccessFile
import kotlin.math.sqrt

/**
 * Voz local: Supertonic 3 (sherpa-onnx). 10 voces: sid 0-4 femeninas y 5-9 masculinas (medido por el tono: 164-201 Hz y 92-148 Hz).
 * Sin efectos: la voz es la del modelo. El idioma es el código ISO ("es", "en", …).
 */
object Voice {
    val FEMALE = listOf(0, 1, 2, 3, 4)
    val MALE = listOf(5, 6, 7, 8, 9)
    const val STEPS = 6      // 4 pasos RTF 0,14 y 8 pasos RTF 0,24 en escritorio; 6 = compromiso calidad/velocidad

    @Volatile private var tts: OfflineTts? = null
    @Volatile private var track: AudioTrack? = null

    /** sid de la voz n.º [idx] (0..4) del género [gender] ("f" / "m"). */
    fun sid(gender: String, idx: Int): Int = (if (gender == "f") FEMALE else MALE)[idx.mod(5)]

    private var ttsKey = ""
    /** Motor de la voz cargada ("", "kokoro" o "piper") y nº de voces reales, para traducir la voz abstracta (0-4 femeninas, 5-9 masculinas). */
    private var kind = ""

    /** Kokoro (inglés/español): voces femeninas y masculinas por idioma (sid del paquete v1.0 de sherpa-onnx). */
    private val KOKORO = mapOf(
        "en" to (listOf(3, 2, 6, 20, 21) to listOf(16, 11, 24, 26, 13)),
        "es" to (listOf(28) to listOf(29)),
    )

    @Synchronized private fun engine(lang: String): OfflineTts {
        val mm = StoriaApp.models
        val d = mm.selected(Catalog.TTS) ?: error("tts def")
        check(mm.isReady(d.id)) { "tts model missing" }
        val key = d.id + if (d.engine == "kokoro") ":$lang" else ""
        tts?.let { if (ttsKey == key) return it }
        tts?.release(); tts = null
        val p = { i: Int -> mm.path(d, i) }
        val espeak = File(File(mm.path(d, 0)).parentFile!!.parentFile!!, "_espeak/espeak-ng-data").path
        val model = when (d.engine) {
            "kokoro" -> OfflineTtsModelConfig(
                kokoro = OfflineTtsKokoroModelConfig(model = p(0), voices = p(1), tokens = p(2), dataDir = espeak, lexicon = p(3) + "," + p(4), lang = if (lang == "es") "es" else "en-us", dictDir = "", lengthScale = 1f),
                numThreads = 4, debug = false, provider = "cpu",
            )
            "piper" -> OfflineTtsModelConfig(
                vits = OfflineTtsVitsModelConfig(model = p(0), lexicon = "", tokens = p(1), dataDir = espeak, dictDir = "", noiseScale = 0.667f, noiseScaleW = 0.8f, lengthScale = 1f),
                numThreads = 4, debug = false, provider = "cpu",
            )
            else -> OfflineTtsModelConfig(
                supertonic = OfflineTtsSupertonicModelConfig(p(0), p(1), p(2), p(3), p(4), p(5), p(6)),
                numThreads = 4, debug = false, provider = "cpu",
            )
        }
        kind = d.engine
        return OfflineTts(config = OfflineTtsConfig(model = model)).also { tts = it; ttsKey = key }
    }

    /** Voces distintas que ofrece el modelo de voz elegido por idioma y género (Supertonic 5, Kokoro 5 en inglés y 1 en español, Piper 1). */
    fun count(lang: String): Int = when (StoriaApp.models.selected(Catalog.TTS)?.engine) { "kokoro" -> if (lang == "es") 1 else 5; "piper" -> 1; else -> 5 }

    /** Frase corta para probar una voz. */
    fun sample(lang: String) = if (lang == "es") "Hola, así suena mi voz." else "Hello, this is how my voice sounds."

    /** Voz real del motor para la voz abstracta [sid] (0-4 femeninas, 5-9 masculinas) en el idioma [lang]. */
    private fun realSid(e: OfflineTts, sid: Int, lang: String): Int {
        val fem = sid < 5
        return when (kind) {
            "kokoro" -> (KOKORO[lang] ?: KOKORO.getValue("en")).let { (f, m) -> (if (fem) f else m).let { it[(sid % 5) % it.size] } }
            "piper" -> e.numSpeakers().let { n -> if (n > 1) (if (fem) 0 else 1) % n else 0 }
            else -> sid
        }
    }

    @Synchronized fun release() { stop(); tts?.release(); tts = null }

    fun stop() { runCatching { track?.pause(); track?.flush(); track?.release() }; track = null }

    /** Parte el texto en frases de ≤ ~220 caracteres (la síntesis va por trozos: la primera voz sale pronto). */
    fun chunks(text: String): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        for (s in text.replace("\n", " ").split(Regex("(?<=[.!?…])\\s+"))) {
            if (sb.isNotEmpty() && sb.length + s.length > 220) { out.add(sb.toString().trim()); sb.clear() }
            sb.append(s).append(' ')
        }
        if (sb.isNotBlank()) out.add(sb.toString().trim())
        return out.filter { it.any(Char::isLetterOrDigit) }
    }

    /** Quita lo que no se lee bien: marcas de formato y emojis. */
    fun clean(text: String): String = text.replace(Regex("[*_#`>]+"), "").replace(Regex("[\\p{So}\\p{Cs}]"), "").trim()

    /**
     * Sintetiza [segs] (texto, voz sid) en el idioma [lang] y lo reproduce a la vez. Si [file] no es null, guarda el audio en WAV 16 bit.
     * [level] recibe el nivel 0..1 de lo que suena (para animar la boca). Bloquea hasta terminar; se cancela con la corrutina.
     */
    suspend fun say(ctx: Context, segs: List<Pair<String, Int>>, lang: String, file: File?, play: Boolean = true, level: (Float) -> Unit = {}) {
        val e = engine(lang)
        val parts = segs.flatMap { (t, sid) -> chunks(clean(t)).map { it to sid } }
        if (parts.isEmpty()) return
        val rate = e.sampleRate()
        val all = ArrayList<ShortArray>()
        var tr: AudioTrack? = null
        if (play) {
            val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
            tr = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setBufferSizeInBytes(maxOf(minBuf, rate * 2 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
            track = tr; tr.play()
        }
        val speed = StoriaApp.prefs.ttsSpeed / 100f
        var written = 0L
        try {
            for ((part, sid) in parts) {
                currentCoroutineContext().ensureActive()
                val g = GenerationConfig(sid = realSid(e, sid, lang), speed = speed, numSteps = STEPS, extra = mapOf("lang" to lang))
                val a = e.generateWithConfig(part, g)
                val pcm = ShortArray(a.samples.size) { (a.samples[it].coerceIn(-1f, 1f) * 32767f).toInt().toShort() }
                all.add(pcm)
                if (tr != null) {
                    var off = 0
                    while (off < pcm.size) {
                        currentCoroutineContext().ensureActive()
                        val n = tr.write(pcm, off, minOf(4410, pcm.size - off))   // 0,1 s por escritura: el nivel sigue al audio
                        if (n <= 0) break
                        var s = 0.0
                        for (i in off until off + n) { val v = pcm[i] / 32768.0; s += v * v }
                        level(minOf(1f, (sqrt(s / n) * 5).toFloat()))
                        off += n
                    }
                    written += pcm.size
                }
            }
            if (tr != null) {   // espera a que acabe de sonar lo escrito
                while (tr.playbackHeadPosition < written && tr.playState == AudioTrack.PLAYSTATE_PLAYING) { currentCoroutineContext().ensureActive(); kotlinx.coroutines.delay(60) }
            }
        } finally {
            level(0f)
            if (tr != null) { runCatching { tr.stop() }; runCatching { tr.release() }; if (track === tr) track = null }
        }
        if (file != null && all.isNotEmpty()) writeWav(file, all, rate)
    }

    /** Reproduce un WAV ya guardado (el que generó [say]). */
    suspend fun playFile(f: File, level: (Float) -> Unit = {}) {
        val raw = f.readBytes()
        if (raw.size <= 44) return
        val rate = java.nio.ByteBuffer.wrap(raw, 24, 4).order(java.nio.ByteOrder.LITTLE_ENDIAN).int
        val n = (raw.size - 44) / 2
        val pcm = ShortArray(n)
        java.nio.ByteBuffer.wrap(raw, 44, n * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(pcm)
        val minBuf = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val tr = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minBuf, rate * 2 * 2)).setTransferMode(AudioTrack.MODE_STREAM).build()
        track = tr; tr.play()
        try {
            var off = 0
            while (off < n) {
                currentCoroutineContext().ensureActive()
                val k = tr.write(pcm, off, minOf(4410, n - off))
                if (k <= 0) break
                var s = 0.0
                for (i in off until off + k) { val v = pcm[i] / 32768.0; s += v * v }
                level(minOf(1f, (sqrt(s / k) * 5).toFloat()))
                off += k
            }
            while (tr.playbackHeadPosition < n && tr.playState == AudioTrack.PLAYSTATE_PLAYING) { currentCoroutineContext().ensureActive(); kotlinx.coroutines.delay(60) }
        } finally {
            level(0f)
            runCatching { tr.stop() }; runCatching { tr.release() }; if (track === tr) track = null
        }
    }

    private fun writeWav(f: File, parts: List<ShortArray>, rate: Int) {
        f.parentFile?.mkdirs()
        val total = parts.sumOf { it.size }
        RandomAccessFile(f, "rw").use { raf ->
            raf.setLength(0)
            val h = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            h.put("RIFF".toByteArray()).putInt(36 + total * 2).put("WAVE".toByteArray()).put("fmt ".toByteArray())
            h.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            h.put("data".toByteArray()).putInt(total * 2)
            raf.write(h.array())
            val buf = java.nio.ByteBuffer.allocate(8192 * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            for (p in parts) {
                var o = 0
                while (o < p.size) {
                    val n = minOf(8192, p.size - o)
                    buf.clear(); for (i in 0 until n) buf.putShort(p[o + i])
                    raf.write(buf.array(), 0, n * 2); o += n
                }
            }
        }
    }
}
