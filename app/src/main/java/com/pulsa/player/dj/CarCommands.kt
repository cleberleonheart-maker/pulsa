package com.pulsa.player.dj

/**
 * Comandos de veículo para o modo carro (`DriveActivity`).
 *
 * **Por que puro:** decidir se um comando de voz é do carro (ar-condicionado, volume do
 * veículo, modo dia/noite) é analisar texto, sem Android, sem carro, sem aparelho. O
 * matcher recebe o texto reconhecido e devolve o comando correspondente, ou null se não
 * for um comando de carro.
 *
 * Esses comandos não tocam música — eles controlam o veículo. No Android Automotive OS
 * real, seriam enviados via `CarContext`; aqui ficam prontos para quando houver um carro
 * para validar.
 */
object CarCommands {

    /** Comandos de veículo reconhecidos. */
    enum class Command {
        AC_ON,          // "ativa o ar-condicionado"
        AC_OFF,         // "desliga o ar-condicionado"
        AC_TEMP_UP,     // "aumente a temperatura"
        AC_TEMP_DOWN,   // "diminua a temperatura"
        VOLUME_UP,      // "aumente o volume do carro"
        VOLUME_DOWN,    // "diminua o volume do carro"
        MODE_DAY,       // "modo dia"
        MODE_NIGHT,     // "modo noite"
        HELP            // "comandos de carro"
    }

    /** Resultado do matcher: o comando reconhecido e a resposta falada. */
    data class Match(val command: Command, val spokenResponse: String)

    /**
     * Palavras que indicam que o comando é para o carro (não para a Virgínia).
     * Sem acento de propósito: o texto chega dobrado em [fold], e palavra-chave com acento
     * nunca casaria com a forma normalizada que o dispatcher entrega ("veiculo").
     */
    private val CAR_KEYWORDS = setOf("carro", "veiculo", "volante", "painel")

    /** Palavras de temperatura. */
    private val TEMP_UP = setOf("aumente", "suba", "mais quente", "esquentar")
    private val TEMP_DOWN = setOf("diminua", "desça", "mais frio", "esfriar")

    /**
     * Analisa um texto reconhecido e devolve o comando de carro correspondente, ou null se
     * não for um comando de veículo. Aceita o texto cru do reconhecedor ou o normalizado do
     * dispatcher — [fold] dobra as duas formas no mesmo canal.
     */
    fun match(text: String): Match? {
        val t = fold(text)

        // Comandos específicos de carro funcionam sozinhos (modo dia/noite, ar-condicionado,
        // temperatura, volume do carro). Outros precisam de contexto de carro.
        val isCarCommand = t.contains("modo dia") || t.contains("modo noite") ||
            t.contains("ar-condicionado") || t.contains("ar condicionado") ||
            t.contains("temperatura") || t.contains("volume do carro") ||
            t.contains("comandos de carro")

        val isCarContext = isCarCommand || CAR_KEYWORDS.any { t.contains(it) }

        if (!isCarContext) return null

        if (t.contains("ativa o ar") || t.contains("ligar o ar") || t.contains("ar ligado")) {
            return Match(Command.AC_ON, "Ar-condicionado ligado.")
        }
        if (t.contains("desliga o ar") || t.contains("desligar o ar") || t.contains("ar desligado")) {
            return Match(Command.AC_OFF, "Ar-condicionado desligado.")
        }
        if (t.contains("volume do carro") || t.contains("volume do veiculo")) {
            if (t.contains("aumente") || t.contains("mais")) {
                return Match(Command.VOLUME_UP, "Volume do carro aumentado.")
            }
            if (t.contains("diminua") || t.contains("menos")) {
                return Match(Command.VOLUME_DOWN, "Volume do carro diminuído.")
            }
        }
        if (TEMP_UP.any { t.contains(it) }) {
            return Match(Command.AC_TEMP_UP, "Temperatura aumentada.")
        }
        if (TEMP_DOWN.any { t.contains(it) }) {
            return Match(Command.AC_TEMP_DOWN, "Temperatura diminuída.")
        }
        if (t.contains("modo dia")) {
            return Match(Command.MODE_DAY, "Modo dia ativado.")
        }
        if (t.contains("modo noite")) {
            return Match(Command.MODE_NIGHT, "Modo noite ativado.")
        }
        if (t.contains("comandos de carro") || t.contains("o que posso dizer no carro")) {
            return Match(Command.HELP, "Você pode dizer: ativa o ar-condicionado, aumente a temperatura, modo dia, modo noite, aumento o volume do carro.")
        }

        return null
    }

    /**
     * Minúsculas + sem acento — a mesma normalização do `DjCommander.norm`, que é o que o
     * dispatcher entrega; o reconhecedor de voz também devolve às vezes "veículo" com
     * acento. Dobrando entrada e palavras-chave no mesmo canal, as duas formas casam.
     */
    private fun fold(text: String): String = text.lowercase()
        .replace('á', 'a').replace('à', 'a').replace('â', 'a').replace('ã', 'a').replace('ä', 'a')
        .replace('é', 'e').replace('è', 'e').replace('ê', 'e').replace('ë', 'e')
        .replace('í', 'i').replace('ì', 'i').replace('î', 'i').replace('ï', 'i')
        .replace('ó', 'o').replace('ò', 'o').replace('ô', 'o').replace('õ', 'o').replace('ö', 'o')
        .replace('ú', 'u').replace('ù', 'u').replace('û', 'u').replace('ü', 'u')
        .replace('ç', 'c')
}
