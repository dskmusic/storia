package com.dskmusic.storia.ai

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
/** [mirrors]: copias alternativas (p. ej. en las Releases del repo) por si la fuente original ya no está disponible. */
data class ModelFile(val name: String, val size: Long, val sha256: String, val url: String, val mirrors: List<String> = emptyList())

/**
 * [minRamGb]: RAM total recomendada (aviso si el móvil tiene menos). [steps]: pasos de difusión que soporta (0 = no aplica).
 * [maxSide]: lado máximo que admite (0 = libre). Solo difusión: [kind] "euler1" (1 paso, p. ej. SDXS, SD-Turbo) o "lcm" (varios pasos);
 * [guidance] y [condDim]: guidance embebida del LCM (entrada timestep_cond); [embedDim]: ancho del embedding de texto (768 CLIP-L, 1024 OpenCLIP-H);
 * [padId]: id de relleno del tokenizador (49407 en SD 1.x, 0 en SD 2.x).
 */
@Serializable
data class ModelDef(
    val id: String,
    val group: String,
    val tier: String,
    val name: String,
    val license: String,
    val files: List<ModelFile>,
    val minRamGb: Int = 0,
    val steps: Int = 0,
    val maxSide: Int = 0,
    val kind: String = "euler1",
    val guidance: Float = 8f,
    val condDim: Int = 0,
    val embedDim: Int = 768,
    val padId: Int = 49407,
    /** Plantilla de chat del LLM: "chatml" (Qwen, Falcon, Dolphin…), "gemma" o "llama". */
    val template: String = "chatml",
    /** Idiomas en los que rinde bien (para filtrar el listado según el idioma de contenido): "es", "en" o ambos. */
    val langs: List<String> = listOf("es", "en"),
    /** Solo LLM: sin filtros de seguridad, velocidad 1 media / 2 rápida / 3 muy rápida, arquitectura híbrida (relee la historia cada turno) y nº de parámetros para mostrar.  */
    val uncensored: Boolean = false,
    val speed: Int = 2,
    val hybrid: Boolean = false,
    val params: String = "",
    /** Modelo con filtros de seguridad (no abliterado): solo se ofrece si el usuario lo activa en Ajustes. */
    val filtered: Boolean = false,
    /** Muestreo para modelos muy pequeños (1B): min_p 0,05, sin penalización de repetición. Con el de siempre (penalización 1,12) se descentran. */
    val lite: Boolean = false,
) {
    val totalSize: Long get() = files.sumOf { it.size }
}

@Serializable
private data class CatalogFile(val models: List<ModelDef>)

/** Catálogo de modelos: datos en assets/models.json (añadir o cambiar un modelo no toca la lógica). */
object Catalog {
    /** LLM (chat e historias, llama.cpp, GGUF). */
    const val LLM = "llm"
    /** Voz (sherpa-onnx, Supertonic). */
    const val TTS = "tts"
    /** Generación de imágenes (texto → imagen): texto + UNet + VAE decoder + VAE encoder. */
    const val GEN = "gen"
    /** Restauración y cambio de caras: detector, identidad, intercambiador y GFPGAN (un solo paquete). */
    const val FACES = "faces"
    /** Ampliar el prompt de imagen con un modelo de texto pequeño (MagicPrompt). */
    const val PROMPT = "prompt"
    val groups = listOf(LLM, TTS, GEN, FACES, PROMPT)

    /** Modelo por defecto de cada función (LLM: Llama 3.2 3B, el que mejor escribe en español en las pruebas). */
    private val defaults = mapOf(LLM to "llama32-3b-abl", TTS to "supertonic3", GEN to "sdxs-fp16", FACES to "faceswap", PROMPT to "magicprompt")

    fun load(ctx: Context): List<ModelDef> =
        Json { ignoreUnknownKeys = true }
            .decodeFromString<CatalogFile>(ctx.assets.open("models.json").bufferedReader().use { it.readText() }).models

    fun defaultId(group: String) = defaults[group] ?: ""
}
