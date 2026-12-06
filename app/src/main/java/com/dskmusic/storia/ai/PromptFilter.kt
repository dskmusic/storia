package com.dskmusic.storia.ai

import java.text.Normalizer
import java.util.Locale

/**
 * Filtro mínimo de contenido (política de Google Play sobre contenido generado con IA): rechaza peticiones sexuales explícitas
 * (desactivable en Ajustes) y, siempre, cualquier combinación sexual con menores. Es una lista corta y conservadora (es/en), no un
 * moderador completo; la app ofrece además "Reportar contenido" y avisa de los usos prohibidos de las licencias de los modelos.
 */
object PromptFilter {
    private val minors = Regex("sensura")
    private val sexual = Regex("sensura")

    /** Minúsculas y sin acentos ("niño" → "nino"), para que el filtro no se esquive con tildes. */
    private fun norm(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "").lowercase(Locale.ROOT)

    /** Textos reportados por el usuario en la app (se guardan en Prefs): se bloquean a partir de entonces. */
    @Volatile var reported: Set<String> = emptySet()

    /** Ajustes → "Filtro de contenido". Apagado, solo se bloquea lo reportado y lo sexual con menores (siempre). */
    @Volatile var enabled: Boolean = true

    /** true si el texto no debe enviarse al modelo de imágenes. */
    fun blocked(prompt: String): Boolean {
        val t = norm(prompt)
        if (key(prompt) in reported) return true
        if (involvesMinors(prompt)) return true
        return enabled && sexual.containsMatchIn(t)
    }

    fun key(prompt: String) = norm(prompt).trim()

    /** true si mezcla sexo con menores: nunca se permite, esté el filtro como esté. */
    fun involvesMinors(prompt: String): Boolean = norm(prompt).let { minors.containsMatchIn(it) && sexual.containsMatchIn(it) }
}
