package com.pulsa.player.sync

/**
 * Tradução de letras de música, linha por linha.
 *
 * **Por que puro:** traduzir letra é decidir palavra por palavra, sem Android, sem rede,
 * sem contexto de player. Mantemos um dicionário embaralhado (pt ↔ en ↔ es) para as
 * palavras mais comuns de letra de música, e devolvemos a palavra original quando não há
 * tradução — assim a letra nunca some, só fica parcialmente traduzida.
 *
 * O dicionário é intencionalmente pequeno: é o bastante para o usuário entender o sentido
 * da música, não para substituir uma tradução profissional. Quem quiser tradução completa
 * pode usar a rota online (servidor/Gemini) quando estiver disponível.
 */
object LyricsTranslator {

    /** Idiomas suportados pelo dicionário embaralhado. */
    enum class Lang { PT, EN, ES }

    /** Duas linhas: a original e a tradução. */
    data class TranslatedLine(
        val timeMs: Long,
        val original: String,
        val translation: String
    )

    /** Mapeia palavra normalizada (sem acento, lowercase) para sua tradução em outro idioma. */
    private val DICT: Map<Pair<String, Lang>, Map<String, String>> = buildDictionary()

    /**
     * Traduz uma linha inteira, palavra por palavra. Pontuação e acento da palavra original
     * são preservados o máximo possível: só o "radical" da palavra é traduzido.
     */
    fun translateLine(text: String, from: Lang, to: Lang): String {
        if (text.isBlank()) return ""
        return text.split(" ").map { word ->
            translateWord(word, from, to)
        }.joinToString(" ")
    }

    /** Traduz uma lista de [Lyrics.Line] inteira, preservando os timestamps. */
    fun translateLines(lines: List<Lyrics.Line>, from: Lang, to: Lang): List<TranslatedLine> =
        lines.map { TranslatedLine(it.timeMs, it.text, translateLine(it.text, from, to)) }

    /**
     * Traduz uma única palavra, tentando manter sufixos/prefixos (plural, verbos) o máximo
     * possível. Devolve a palavra original se não houver tradução no dicionário.
     */
    private fun translateWord(word: String, from: Lang, to: Lang): String {
        if (word.isBlank()) return word
        // Separa a palavra do seu sufixo de pontuação (vírgula, ponto, exclamação, etc.).
        val (core, suffix) = splitWordAndSuffix(word)
        val coreLower = normalize(core)
        val translation = DICT[Pair(coreLower, from)]?.get(to.name.toLowerCase()) ?: return word
        // Restaura a maiúscula inicial se a palavra original começava com maiúscula.
        val result = if (core.first().isUpperCase()) translation.capitalize() else translation
        return result + suffix
    }

    /** Separa a palavra do sufixo de pontuação anexado no final. */
    private fun splitWordAndSuffix(word: String): Pair<String, String> {
        var end = word.length
        while (end > 0 && !word[end - 1].isLetterOrDigit()) end--
        return word.substring(0, end) to word.substring(end)
    }

    /** Remove acento e coloca em lowercase para buscar no dicionário. */
    private fun normalize(s: String): String =
        s.lowercase().replace(Regex("[àáâãäå]"), "a")
            .replace(Regex("[èéêë]"), "e")
            .replace(Regex("[ìíîï]"), "i")
            .replace(Regex("[òóôõö]"), "o")
            .replace(Regex("[ùúûü]"), "u")
            .replace(Regex("[ç]"), "c")
            .replace(Regex("[ñ]"), "n")

    /** Monta o dicionário embaralhado: palavra normalizada -> {idioma alvo: tradução}. */
    private fun buildDictionary(): Map<Pair<String, Lang>, Map<String, String>> {
        // Entradas: (palavra em PT, EN, ES) -> tradução em cada idioma alvo.
        val entries = listOf(
            // amor / love / amor
            triple("amor", "love", "amor"),
            // coração / heart / corazón
            triple("coração", "heart", "corazón"),
            // vida / life / vida
            triple("vida", "life", "vida"),
            // tempo / time / tiempo
            triple("tempo", "time", "tiempo"),
            // dia / day / día
            triple("dia", "day", "día"),
            // noite / night / noche
            triple("noite", "night", "noche"),
            // sol / sun / sol
            triple("sol", "sun", "sol"),
            // lua / moon / luna
            triple("lua", "moon", "luna"),
            // estrela / star / estrella
            triple("estrela", "star", "estrella"),
            // céu / sky / cielo
            triple("céu", "sky", "cielo"),
            // mar / sea / mar
            triple("mar", "sea", "mar"),
            // vento / wind / viento
            triple("vento", "wind", "viento"),
            // chuva / rain / lluvia
            triple("chuva", "rain", "lluvia"),
            // fogo / fire / fuego
            triple("fogo", "fire", "fuego"),
            // dor / pain / dolor
            triple("dor", "pain", "dolor"),
            // alegria / joy / alegría
            triple("alegria", "joy", "alegría"),
            // tristeza / sadness / tristeza
            triple("tristeza", "sadness", "tristeza"),
            // medo / fear / miedo
            triple("medo", "fear", "miedo"),
            // esperança / hope / esperanza
            triple("esperança", "hope", "esperanza"),
            // sonho / dream / sueño
            triple("sonho", "dream", "sueño"),
            // verdade / truth / verdad
            triple("verdade", "truth", "verdad"),
            // mentira / lie / mentira
            triple("mentira", "lie", "mentira"),
            // amigo / friend / amigo
            triple("amigo", "friend", "amigo"),
            // inimigo / enemy / enemigo
            triple("inimigo", "enemy", "enemigo"),
            // família / family / familia
            triple("família", "family", "familia"),
            // casa / house / casa
            triple("casa", "house", "casa"),
            // estrada / road / camino
            triple("estrada", "road", "camino"),
            // viagem / trip / viaje
            triple("viagem", "trip", "viaje"),
            // tempo / time / tiempo (reforço)
            // olhar / look / mirada
            triple("olhar", "look", "mirada"),
            // ouvir / hear / oír
            triple("ouvir", "hear", "oír"),
            // falar / speak / hablar
            triple("falar", "speak", "hablar"),
            // cantar / sing / cantar
            triple("cantar", "sing", "cantar"),
            // dançar / dance / bailar
            triple("dançar", "dance", "bailar"),
            // correr / run / correr
            triple("correr", "run", "correr"),
            // andar / walk / caminar
            triple("andar", "walk", "caminar"),
            // parar / stop / parar
            triple("parar", "stop", "parar"),
            // começar / start / comenzar
            triple("começar", "start", "comenzar"),
            // terminar / end / terminar
            triple("terminar", "end", "terminar"),
            // ficar / stay / quedar
            triple("ficar", "stay", "quedar"),
            // ir / go / ir
            triple("ir", "go", "ir"),
            // vir / come / venir
            triple("vir", "come", "venir"),
            // ver / see / ver
            triple("ver", "see", "ver"),
            // saber / know / saber
            triple("saber", "know", "saber"),
            // sentir / feel / sentir
            triple("sentir", "feel", "sentir"),
            // pensar / think / pensar
            triple("pensar", "think", "pensar"),
            // querer / want / querer
            triple("querer", "want", "querer"),
            // poder / can / poder
            triple("poder", "can", "poder"),
            // dever / must / deber
            triple("dever", "must", "deber"),
            // hoje / today / hoy
            triple("hoje", "today", "hoy"),
            // amanhã / tomorrow / mañana
            triple("amanhã", "tomorrow", "mañana"),
            // ontem / yesterday / ayer
            triple("ontem", "yesterday", "ayer"),
            // sempre / always / siempre
            triple("sempre", "always", "siempre"),
            // nunca / never / nunca
            triple("nunca", "never", "nunca"),
            // talvez / maybe / quizá
            triple("talvez", "maybe", "quizá"),
            // aqui / here / aquí
            triple("aqui", "here", "aquí"),
            // lá / there / allá
            triple("lá", "there", "allá"),
            // onde / where / dónde
            triple("onde", "where", "dónde"),
            // quando / when / cuándo
            triple("quando", "when", "cuándo"),
            // como / how / cómo
            triple("como", "how", "cómo"),
            // por que / why / por qué
            triple("por que", "why", "por qué"),
            // quem / who / quién
            triple("quem", "who", "quién"),
            // o que / what / qué
            triple("o que", "what", "qué"),
            // sim / yes / sí
            triple("sim", "yes", "sí"),
            // não / no / no
            triple("não", "no", "no"),
            // talvez / perhaps / quizás
            // nada / nothing / nada
            triple("nada", "nothing", "nada"),
            // tudo / everything / todo
            triple("tudo", "everything", "todo"),
            // algo / something / algo
            triple("algo", "something", "algo"),
            // alguém / someone / alguien
            triple("alguém", "someone", "alguien"),
            // ninguém / no one / nadie
            triple("ninguém", "no one", "nadie"),
            // outro / other / otro
            triple("outro", "other", "otro"),
            // mesmo / same / mismo
            triple("mesmo", "same", "mismo"),
            // novo / new / nuevo
            triple("novo", "new", "nuevo"),
            // velho / old / viejo
            triple("velho", "old", "viejo"),
            // bom / good / bueno
            triple("bom", "good", "bueno"),
            // ruim / bad / malo
            triple("ruim", "bad", "malo"),
            // bonito / beautiful / bonito
            triple("bonito", "beautiful", "bonito"),
            // feio / ugly / feo
            triple("feio", "ugly", "feo"),
            // grande / big / grande
            triple("grande", "big", "grande"),
            // pequeno / small / pequeño
            triple("pequeno", "small", "pequeño"),
            // alto / high / alto
            triple("alto", "high", "alto"),
            // baixo / low / bajo
            triple("baixo", "low", "bajo"),
            // rápido / fast / rápido
            triple("rápido", "fast", "rápido"),
            // lento / slow / lento
            triple("lento", "slow", "lento"),
            // forte / strong / fuerte
            triple("forte", "strong", "fuerte"),
            // fraco / weak / débil
            triple("fraco", "weak", "débil"),
            // leve / light / ligero
            triple("leve", "light", "ligero"),
            // pesado / heavy / pesado
            triple("pesado", "heavy", "pesado"),
            // quente / hot / caliente
            triple("quente", "hot", "caliente"),
            // frio / cold / frío
            triple("frio", "cold", "frío"),
            // claro / clear / claro
            triple("claro", "clear", "claro"),
            // escuro / dark / oscuro
            triple("escuro", "dark", "oscuro"),
            // branco / white / blanco
            triple("branco", "white", "blanco"),
            // preto / black / negro
            triple("preto", "black", "negro"),
            // vermelho / red / rojo
            triple("vermelho", "red", "rojo"),
            // azul / blue / azul
            triple("azul", "blue", "azul"),
            // verde / green / verde
            triple("verde", "green", "verde"),
            // amarelo / yellow / amarillo
            triple("amarelo", "yellow", "amarillo"),
        )
        val out = mutableMapOf<Pair<String, Lang>, Map<String, String>>()
        for ((pt, en, es) in entries) {
            val normPt = normalize(pt)
            val normEn = normalize(en)
            val normEs = normalize(es)
            // PT -> EN
            out[Pair(normPt, Lang.PT)] = mapOf("en" to normEn, "es" to normEs)
            // EN -> PT
            out[Pair(normEn, Lang.EN)] = mapOf("pt" to normPt, "es" to normEs)
            // ES -> PT
            out[Pair(normEs, Lang.ES)] = mapOf("pt" to normPt, "en" to normEn)
        }
        return out
    }

    private fun triple(a: String, b: String, c: String) = Triple(a, b, c)
}
