package com.pulsa.player.media

/** Resultado de um campo numérico opcional: vazio é válido, texto inválido não é. */
data class OptionalNumber(val value: Int?, val valid: Boolean)

object MusicTagRules {
    const val MAX_NUMBER = 9999

    fun optionalNumber(raw: String): OptionalNumber {
        val text = raw.trim()
        if (text.isEmpty()) return OptionalNumber(null, true)
        val number = text.toIntOrNull() ?: return OptionalNumber(null, false)
        if (number !in 0..MAX_NUMBER) return OptionalNumber(null, false)
        return OptionalNumber(number, true)
    }

    fun text(raw: String): String = raw.trim()

    fun optionalText(raw: String): String? = text(raw).ifBlank { null }
}
