package com.dskmusic.storia.ai

import java.text.Normalizer
import java.util.Locale

/**
 * Filtro mínimo de contenido (política de Google Play sobre contenido generado con IA): rechaza peticiones sexuales explícitas
 * (desactivable en Ajustes) y, siempre, cualquier combinación sexual con menores. Es una lista corta y conservadora (es/en), no un
 * moderador completo; la app ofrece además "Reportar contenido" y avisa de los usos prohibidos de las licencias de los modelos.
 */
object PromptFilter {
    private val minors = Regex(
        "\\b(nin[oa]s?|ninit[oa]s?|menor(es)?|adolescentes?|colegial(a|as|es)?|escolar(es)?|infantil(es)?|preadolescentes?|chiquill[oa]s?|criaturas?|bebes?|lolit[ao]s?|loli|shota|" +
            "child(ren)?|kids?|minors?|under-?age|teen(s|agers?)?|toddlers?|schoolgirls?|schoolboys?|pre-?teens?|juveniles?|prepubescent|infants?|babies|baby|little (girl|boy))\\b" +
            "|\\b([0-9]|1[0-7])\\s*(anos?|years?[- ]old|yo|y\\.o\\.)\\b",
    )
    private val sexual = Regex(
        "\\b(sex(o|ual(es)?|y|ting)?|porn\\w*|erotic\\w*|erotica|desnud\\w*|nud[eo]s?|naked|nsfw|xxx|hentai|foll\\w*|cogiendo|penetra\\w*|orgasm\\w*|masturb\\w*|mamada|blowjob|handjob|" +
            "cum(shot|ming)?|semen|eyacul\\w*|vagina|pene|polla|cono|tetas|pezon\\w*|nipples?|boobs?|breasts?|genital\\w*|clitor\\w*|violacion|rape|incest\\w*|fetish\\w*|bdsm|bondage|lingerie|topless|stripp\\w*|" +
            "pechos desnudos|tocar(le)? (los )?pechos|me corro|culo desnudo|ass naked)\\b",
    )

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
