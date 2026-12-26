package com.pulsa.player.dj

object DjCommander {

    // Conectivos de comando encadeado: "toca X e depois pausa", "próxima, entao curti".
    private val CHAIN_SEPS = arrayOf(
        " e depois ", " e em seguida ", " e entao ", " e logo ",
        " depois ", " em seguida ", " entao ", " logo "
    )

    /** Divide um comando encadeado em até duas partes; vazio quando não há conectivo. */
    fun chain(norm: String): List<String> {
        // "para depois dessa" contém " depois ", mas é um comando único (sleep end-of-track).
        // Sem esta guarda o chain quebraria em ["para", "dessa"] e o sleep_end nunca seria visto.
        if (sleepEndQuery(norm)) return emptyList()
        for (sep in CHAIN_SEPS) {
            val i = norm.indexOf(sep)
            if (i >= 0) {
                val before = norm.substring(0, i).trim()
                val after = norm.substring(i + sep.length).trim()
                if (before.isEmpty() || after.isEmpty()) continue
                return listOf(before, after)
            }
        }
        return emptyList()
    }

    fun norm(text: String): String {
        return text.lowercase()
            .replace('á', 'a').replace('à', 'a').replace('â', 'a').replace('ã', 'a').replace('ä', 'a')
            .replace('é', 'e').replace('è', 'e').replace('ê', 'e').replace('ë', 'e')
            .replace('í', 'i').replace('ì', 'i').replace('î', 'i').replace('ï', 'i')
            .replace('ó', 'o').replace('ò', 'o').replace('ô', 'o').replace('õ', 'o').replace('ö', 'o')
            .replace('ú', 'u').replace('ù', 'u').replace('û', 'u').replace('ü', 'u')
            .replace('ç', 'c')
            .trim()
    }

    // ----- Detecção de idioma da pergunta (pt/en/es) -----

    private val EN_MARKERS = listOf(
        "the ", " and ", " you", " your", " i ", " me ", " my ", " with ", " please",
        " thank", " thanks", " what", " who", " how", " which", " welcome",
        " can you", " could you", " would you", " are you", " do you", " is this",
        " play it", " play the", " next song", " wake up", " good morning",
        " good afternoon", " good evening", " good night", " louder", " quieter",
        " really", " just ", " yeah", " let's", " let me", " don't", " didn't"
    )

    private val ES_MARKERS = listOf(
        " por favor", " gracias", " hola", " buenos", " buenas", " qué", " cómo",
        " cuál", " quién", " dónde", " cuando", " puedes", " puede poner",
        " quiero", " necesito", " canción", " canciones", " siguiente",
        " anterior", " favorita", " favorito", " álbum", " artista",
        " volumen", " más fuerte", " más alto", " dime", " eres", " tú ",
        " tu nombre", " habla", " despierta", " cuántas", " cuántos",
        " una canción", " la música", " el volumen", " es tu"
    )

    /**
     * Heurística simples: conta marcadores de inglês e espanhol no texto cru.
     * Sem marcadores claros, assume português (padrão da Virgin).
     */
    fun languageOf(text: String): String {
        val t = " " + text.lowercase() + " "
        val en = EN_MARKERS.count { t.contains(it) }
        val es = ES_MARKERS.count { t.contains(it) }
        return when {
            en >= 2 && en > es && es == 0 -> "en"
            es >= 2 && es > en && en == 0 -> "es"
            en >= 1 && es == 0 -> "en"
            es >= 1 && en == 0 -> "es"
            else -> "pt"
        }
    }

    // Lê a intenção do usuário contornando a pontuacao/enj of the recognizer
    // (ex: "sim.", "Sim!", "sim, pode" -> afirmacao; "nao.", "nao!" -> negacao).
    private fun affirm(norm: String): Boolean =
        norm == "sim" || norm == "afirmativo" || norm == "confirmo" ||
            norm == "pode" || norm == "claro" || norm == "pode apagar" ||
            norm.contains("sim,") || norm.contains("sim ") || norm.endsWith("sim.") ||
            norm.endsWith("sim!") || norm.endsWith("sim?") ||
            norm.contains("pode apagar") || norm.contains("pode excluir") ||
            norm.contains("pode deleta") || norm.contains("pode apaga") ||
            norm.contains("pode exclui") || norm.contains("pode remove") ||
            norm.contains("confirma") || norm.contains("confirmo")

    fun hasWake(norm: String): Boolean =
        norm.contains("virgin") || norm.contains("virgem") ||
            norm.contains("virgene") || norm.contains("vargin")

    fun onlyArtist(norm: String): String? {
        val markers = listOf(
            "toca so ", "toque so ", "tocar so ", "toca somente ", "toque somente ",
            "tocar somente ", "somente ", "apenas "
        )
        for (m in markers) {
            val i = norm.indexOf(m)
            if (i >= 0) {
                val rest = norm.substring(i + m.length).trim().trim(',', '.', '!', '?', ' ')
                if (rest.isNotEmpty()) return rest
            }
        }
        return null
    }

    fun mixArtist(norm: String): String? {
        val markers = listOf("mistura com ", "misturar com ", "mixar com ", "mixa com ")
        for (m in markers) {
            val i = norm.indexOf(m)
            if (i >= 0) {
                val rest = norm.substring(i + m.length).trim().trim(',', '.', '!', '?', ' ')
                if (rest.isNotEmpty()) return rest
            }
        }
        return null
    }

    private fun sleepMatch(norm: String): Boolean =
        listOf("dormir", "dorme", "dormi", "sono", "descansar", "modo sono")
            .any { norm.contains(it) }

    private fun relaxMatch(norm: String): Boolean =
        listOf("relaxar", "relaxa", "relax", "chill", "lounge", "descontrair",
            "calma", "calmo", "acalma", "tranquila", "tranquilo").any { norm.contains(it) }

    /**
     * Pedido de mix por curva de energia (warm-up → pico → cool-down), organizado por BPM.
     *
     * Fica separado de [moodWildMatch] ("energia total", "bombar") que já vira mix selvagem,
     * e de [sceneQuery] ("malhar", "estudar", "viajar", "dirigir") que filtra por cena.
     * Aqui a ordem é pela curva de BPM, não por gênero ou intensidade.
     */
    private fun energyMatch(norm: String): Boolean =
        listOf("toca por energia", "playlist de energia", "curva de energia",
            "mix por energia", "fila de energia", "modo energia", "warm up",
            "pico e cool down", "sequencia de energia", "sequência de energia").any { norm.contains(it) }

    /**
     * Comando de veículo (ar-condicionado, temperatura, volume do carro, modo dia/noite).
     * O matcher puro exige contexto de carro explícito, então frase de música não vira
     * comando de carro — "toca uma música no carro" continua sendo play. E o nome de uma
     * playlist vence: [playlistPlay] é checado antes no [action], porque o nome pode ser
     * qualquer palavra (até "modo noite").
     */
    fun carMatch(norm: String): CarCommands.Match? = CarCommands.match(norm)

    private fun monthFavsMatch(norm: String): Boolean {
        val ptEsPeriod = norm.contains("do mes") || norm.contains("desse mes") ||
            norm.contains("deste mes") || norm.contains("este mes") || norm.contains("del mes")
        val likedWord = norm.contains("favorit") || norm.contains("curtid") ||
            norm.contains("gost") || norm.contains("lik") || norm.contains("amei")
        return (ptEsPeriod || norm.contains("month")) && likedWord
    }

    private fun moodWildMatch(norm: String): Boolean =
        listOf("bombar", "bombra", "anima", "animar", "acelera", "acelerar",
            "festa", "agit", "empolg", "firmeza", "pancadao",
            "hype", "pump", "boost", "energia total").any { norm.contains(it) }

    /**
     * Rádio do humor: "tô nervoso" → fila calmante; "tô pra baixo" → fila pra cima.
     * Devolve "calm" / "up" / null. Frases fechadas ("tô ...", "me acalma") para não
     * confundir com prédio de música — "toca triste" não casa (não tem "tô triste").
     */
    fun moodStateMatch(norm: String): String? {
        val calm = listOf(
            "to nervoso", "estou nervoso", "to ansioso", "estou ansioso",
            "estressado", "to bravo", "estou bravo", "to irritado", "estou irritado",
            "to pilhado", "estou pilhado", "to preocupado", "estou preocupado",
            "me acalma", "me acalmar", "to precisando de calma", "quero calma"
        )
        if (calm.any { norm.contains(it) }) return "calm"
        val up = listOf(
            "to pra baixo", "estou pra baixo", "to desanimado", "estou desanimado",
            "to triste", "estou triste", "to na bad", "to na pior",
            "to sem energia", "estou sem energia", "to cansado", "estou cansado",
            "to deprimido", "estou deprimido", "me levanta", "levanta meu astral",
            "meu astral", "quero animo", "to desmotivado", "estou desmotivado"
        )
        if (up.any { norm.contains(it) }) return "up"
        return null
    }

    private fun resumeMatch(norm: String): Boolean =
        norm.contains("de onde parou") || norm.contains("da onde parou") ||
            norm.contains("de onde eu parei") || norm.contains("onde parei") ||
            norm.contains("onde eu parei") ||
            norm.contains("volta pra musica") || norm.contains("volta a musica") ||
            norm.contains("voltar a musica") ||
            norm.contains("volta pra tocar") || norm.contains("volta a tocar") ||
            norm.contains("voltar a tocar") ||
            norm.contains("volta de onde") || norm.contains("voltar de onde") ||
            norm.contains("retoma") || norm.contains("retomar") ||
            norm.contains("recomeca") || norm.contains("recomecar")

    /**
     * F2 · Vídeo por voz. `norm` já tirou o acento, então é "video" e nunca "vídeo".
     */
    private fun videoWord(norm: String): Boolean =
        norm.contains("filme") || norm.contains("video") || norm.contains("episodio")

    /**
     * "volta pra tras" é retrocesso no tempo; "volta pro filme" é voltar para a tela.
     * Separar as duas coisas aqui evita que "volta pro filme" caia no retrocesso de 30 s.
     */
    private fun videoSeekBackWord(norm: String): Boolean =
        norm.contains("atras") || norm.contains("pra tras") || norm.contains("para tras")

    /**
     * Retomar o vídeo ([video_play]) é separado de abrir a tela ([video_open]) porque só o
     * segundo pede Activity — e `startActivity` a partir do fundo é bloqueado pelo Android
     * 10+. Por isso "continua o filme" ao fundo respondia "Abrindo X" e não abria nada: o
     * comando era o errado para o que o usuário quer. Retomar só mexe no motor, e vale de
     * qualquer lugar, inclusive com o app fechado.
     */
    private fun videoPlayMatch(norm: String): Boolean =
        videoWord(norm) &&
            (norm.contains("continua") || norm.contains("continuar") || norm.contains("retoma") ||
                norm.contains("retomar") || norm.contains("retome") || norm.contains("toca"))

    private fun videoOpenMatch(norm: String): Boolean =
        videoWord(norm) && !videoSeekBackWord(norm) &&
            (norm.contains("abre") || norm.contains("abrir") || norm.contains("mostra") ||
                norm.contains("volta pro") || norm.contains("volta pra") ||
                norm.contains("volta para o") || norm.contains("volta ao"))

    private fun videoBackMatch(norm: String): Boolean =
        // "atras"/"pra tras"/"para tras" na branch sem [videoWord]: nao existe comando de
        // musica com essas palavras, e sem videoWord a frase "virgin, manda pra tras"
        // cairia em prev por causa do "volta" generico la embaixo. So a palavra de
        // direcao e liberada assim; "volta"/"recua" continuam exigindo citar o filme,
        // porque "volta" puro e trilha anterior de musica.
        videoSeekBackWord(norm) ||
            (videoWord(norm) &&
                (norm.contains("volta") || norm.contains("voltar") || norm.contains("volte") ||
                    norm.contains("recua") || norm.contains("recuar") || norm.contains("back")))

    private fun videoPauseMatch(norm: String): Boolean =
        videoWord(norm) &&
            (norm.contains("pausa") || norm.contains("pausar") || norm.contains("para") ||
                norm.contains("parar") || norm.contains("pare") || norm.contains("stop"))

    /**
     * "próximo filme"/"próximo vídeo" é masculino — o `next` genérico só olha
     * "proxima", então essas frases não eram reconhecidas. "pula o filme" fica de
     * fora de propósito: continua sendo o skip com aprendizado.
     */
    private fun videoNextMatch(norm: String): Boolean =
        videoWord(norm) &&
            (norm.contains("proximo") || norm.contains("proxima") ||
                norm.contains("avanca") || norm.contains("avancar"))

    private fun videoPrevMatch(norm: String): Boolean =
        videoWord(norm) && norm.contains("anterior")


    // ----- Fila universal: reordenação por voz ("joga o vídeo pro fim") -----

    /**
     * Fila universal — o pedido de mover um item para o fim da fila.
     *
     * `kind` é o tipo citado na frase ("joga o vídeo pro fim" → [Kinds.VIDEO]), com os
     * mesmos nomes que o histórico usa — um vocabulário só ([Kinds]). Quando a frase não
     * cita tipo, `kind` é `null` e o alvo é o item atual (`any`).
     *
     * Quem escolhe **qual** item do tipo mover é o motor
     * ([com.pulsa.player.playback.Playback], que conhece a fila) — aqui só o texto decide a
     * intenção.
     */
    data class QueueMove(val kind: String?) {
        val any: Boolean get() = kind == null
    }

    /**
     * As palavras de cada tipo, em pt/en/es.
     *
     * Uma lista só por tipo, usada pela reordenação e pelo histórico: quando as duas coisas
     * tinham listas separadas, rádio e stream entraram em uma e não na outra.
     */
    private val VIDEO_WORDS = listOf("video", "videos", "filme", "filmes", "movie", "movies")
    private val PODCAST_WORDS = listOf(
        "podcast", "podcasts", "episodio", "episodios", "episode", "episodes",
        "serie", "series"
    )
    private val MUSIC_WORDS = listOf(
        "musica", "musicas", "cancao", "cancoes", "song", "songs", "music"
    )
    private val RADIO_WORDS = listOf(
        "radio", "radios", "estacao", "estacoes", "station", "stations"
    )
    private val STREAM_WORDS = listOf("stream", "streams")

    /** "Ontem", em pt/en/es — o dia do histórico. */
    private val YESTERDAY_WORDS = listOf("ontem", "yesterday", "ayer", "anoche")

    private val MOVE_END_VERBS = listOf(
        "joga", "manda", "bota", "poe", "coloca", "move", "leva", "deixa",
        "tira", "empurra", "ponha", "coloque", "mueva", "mueve", "put", "send"
    )

    private fun moveToEndSignal(norm: String): Boolean =
        listOf(
            "pro fim", "para o fim", "pro final", "para o final", "ao fim", "ao final",
            "no fim", "no final", "final da fila", "fim da fila", "por ultimo",
            "at the end", "to the end", "al final", "para el final", "pon al final"
        ).any { norm.contains(it) }

    /**
     * "virgi, joga o vídeo pro fim" → `QueueMove(kind="video")`; "manda essa pro fim da
     * fila" → `QueueMove(kind=null)` (o item atual). `null` quando a frase não é reordenação.
     *
     * O verbo é obrigatório de propósito: "o que você faria para o fim do mês" tem o sinal
     * mas nenhum verbo de mover, e sem essa trava a frase ia para o "para" do vídeo.
     *
     * Os tipos são os mesmos do histórico ([Kinds]): vídeo, podcast, rádio e stream. A
     * ordem é a de quem manda: quando a frase cita mais de um ("joga o vídeo e o episódio
     * pro fim"), vale o primeiro — o vídeo, como já era.
     */
    fun moveToEndQuery(norm: String): QueueMove? {
        if (!moveToEndSignal(norm)) return null
        if (MOVE_END_VERBS.none { norm.contains(it) }) return null
        val kind = when {
            VIDEO_WORDS.any { norm.contains(it) } -> Kinds.VIDEO
            PODCAST_WORDS.any { norm.contains(it) } -> Kinds.PODCAST
            RADIO_WORDS.any { norm.contains(it) } -> Kinds.RADIO
            STREAM_WORDS.any { norm.contains(it) } -> Kinds.STREAM
            else -> null
        }
        return QueueMove(kind)
    }

    // ----- Histórico do que já tocou, por tipo ("o que já tocou de vídeo hoje?") -----

    /**
     * F4 · Download por voz — "virgi, baixa esse episódio pra ouvir no carro".
     *
     * Verbos curtos de propósito ("baixa"/"baixe") seguidos de "episodio"/"podcast". O verbo
     * não pode virar catch-all ("baixa essa música X" é outra coisa), por isso a checagem
     * exige os dois lados: sem verbo não é pedido de download; sem alvo de episódio não é
     * este comando.
     */
    fun downloadQuery(norm: String): Boolean {
        val verb = listOf("baixa", "baixe", "baixar").any { norm.contains(it) }
        if (!verb) return false
        return listOf("episodio", "episodios", "episode", "episodes", "podcast").any { norm.contains(it) }
    }

    fun downloadVideoQuery(norm: String): Boolean {
        val verb = listOf("baixa", "baixe", "baixar").any { norm.contains(it) }
        if (!verb) return false
        return listOf("video", "videos", "filme", "filmes").any { norm.contains(it) }
    }

    /**
     * F4 · Limpeza por voz — "virgi, limpa o que tá ocupando espaço".
     *
     * Frases fixas, não palavras soltas: "limpa" sozinho e "memoria"/"apaga" pertencem a
     * outros ramos ([pendrive], delete de música), e este comando não pode roubá-las.
     */
    fun cleanQuery(norm: String): Boolean =
        listOf(
            "limpa o que", "limpar o que", "limpe o que",
            "limpa espaco", "limpar espaco", "limpe o espaco", "limpa o espaco",
            "libera espaco", "liberar espaco", "libere espaco",
            "apaga os downloads", "apagar os downloads", "apague os downloads",
            "limpa os downloads", "limpar os downloads", "limpe os downloads",
            "limpa a memoria", "limpar a memoria",
            "free up space", "clean up space", "clean space",
            "libera espacio", "liberar espacio", "limpiar espacio", "limpiar el espacio"
        ).any { norm.contains(it) }

    /**
     * Limpeza do que nunca tocou: "apaga as músicas que eu nunca ouvi".
     *
     * Só dispara com a marca de "nunca tocou" **e** um verbo de apagar/limpar ou uma pergunta
     * ("quais/quantas/lista"). Sem essa guarda, "toca uma que eu nunca ouvi" — que é pedir
     * música nova — cairia aqui e apagaria a biblioteca. Fica antes de "play"/"delete" no
     * `action` porque "nunca toquei"/"apaga" contêm "toca"/"apag".
     */
    fun neverPlayedQuery(norm: String): Boolean {
        val neverExplicit =
            norm.contains("nunca ouvi") || norm.contains("nunca escutei") ||
                norm.contains("nunca toquei") || norm.contains("nunca ouviu") ||
                norm.contains("nao ouvi") || norm.contains("nao escutei") ||
                norm.contains("nao toquei") ||
                norm.contains("never played") || norm.contains("never listened") ||
                norm.contains("never heard") || norm.contains("nunca escuche") ||
                norm.contains("nunca oi")
        if (!neverExplicit) return false
        val ask = norm.contains("quais") || norm.contains("quantas") || norm.contains("lista")
        val erase = norm.contains("apag") || norm.contains("exclui") || norm.contains("delet") ||
            norm.contains("remove") || norm.contains("limpa")
        return ask || erase
    }

    private val HISTORY_SIGNALS = listOf(
        "historico", "historial", "play history", "recent",
        "o que ja tocou", "o que ja toceu", "o que tocou", "o que toceu", "o que ja passou",
        "o que passou", "o que andou tocando",
        "quais tocaram", "quais passaram", "quais podcasts tocaram", "quais musicas tocaram",
        "podcasts tocaram", "musicas tocaram", "videos tocaram", "filmes tocaram",
        "what played", "what has played", "what did i play", "what have i played",
        "que sonaron", "que ha sonado", "que sono hoy", "que pasaron"
    )

    /**
     * Histórico de reprodução por tipo: "o que já tocou de vídeo hoje?" → `video`;
     * "quais podcasts tocaram?" → `podcast`; "o que já passou hoje?" → `all`. `null` quando a
     * frase não pede histórico.
     *
     * Usa o **"tocou"** (3ª pessoa) de propósito: o "o que toquei"/"toquei ontem" já é o
     * [playedYesterdayMatch], e misturar os dois faria "o que toquei" cair no histórico de
     * hoje. O tipo ausente é `all` — "o que já passou hoje" fala de tudo.
     *
     * O tipo é o do [Kinds] — o mesmo que o `play_log` grava, então "o que já tocou de
     * stream" responde dos streams e "de vídeo" responde dos vídeos **e** dos streams (um
     * stream é um vídeo para quem pergunta).
     */
    fun historyQuery(norm: String): String? {
        if (HISTORY_SIGNALS.none { norm.contains(it) }) return null
        val kind = when {
            VIDEO_WORDS.any { norm.contains(it) } -> Kinds.VIDEO
            PODCAST_WORDS.any { norm.contains(it) } -> Kinds.PODCAST
            MUSIC_WORDS.any { norm.contains(it) } -> Kinds.MUSIC
            RADIO_WORDS.any { norm.contains(it) } -> Kinds.RADIO
            STREAM_WORDS.any { norm.contains(it) } -> Kinds.STREAM
            else -> Kinds.ALL
        }
        return kind
    }

    /**
     * De qual dia é a pergunta de histórico: `-1` para ontem, `0` para hoje.
     *
     * O sinal "o que tocou" serve aos dois dias, e sem esta trava "o que tocou **ontem**"
     * respondia com o histórico de **hoje** — a Virgin falava um dia que ninguém perguntou.
     */
    fun historyDayOffset(norm: String): Int = if (YESTERDAY_WORDS.any { norm.contains(it) }) -1 else 0



    /**
     * F2 · Nome do vídeo depois do verbo. Devolve `null` quando não há nome — aí o comando
     * continua sendo retomar/abrir o que já está tocando ([video_play]/[video_open]).
     *
     * "toca o filme Matrix" precisa virar `video_by_name` com query `matrix`. O que sobra
     * depois de cortar verbo + artigo + palavra de vídeo **é** o nome: "do Lobo de Wall
     * Street" fica com o "do" de propósito, porque o fuzzy match do [VirginMedia.findVideo]
     * aceita sobra e um título sem artigo costuma casar mesmo assim.
     */
    fun videoQuery(norm: String): String? {
        if (!videoWord(norm)) return null
        // "volta pra tras no video" é retrocesso, não busca por nome: sem esta guarda o
        // "volta pra " virava marcador e o resto ("tras no video") era lido como título.
        if (videoSeekBackWord(norm)) return null
        // "toca o próximo filme" contém verbo + artigo + palavra de vídeo, então sem esta
        // guarda o "próximo filme" viraria o nome procurado e a biblioteca seria varrida.
        if (videoNextMatch(norm) || videoPrevMatch(norm)) return null
        val markers = listOf(
            "toca ", "toque ", "tocar ", "abre ", "abrir ", "mostra ", "mostrar ",
            "continua ", "continuar ", "retoma ", "retomar ",
            "coloca ", "manda ", "roda ", "rodar ",
            "volta pro ", "volta pra ", "volta para o ", "volta para a ", "volta ao "
        )
        var rest: String? = null
        for (m in markers) {
            val i = norm.indexOf(m)
            if (i >= 0) {
                rest = norm.substring(i + m.length)
                break
            }
        }
        if (rest == null) return null
        // Tira do começo artigo/possessivo + palavra de vídeo, em qualquer repetição:
        // "o filme do lobo de wall street" → "do lobo de wall street". É por token, não por
        // prefixo de string, senão um "filme" no fim (sem espaço depois) sobrevivia e virava
        // um falso nome — e aí "mostra o video"/"volta pro filme" deixariam de ser
        // video_play/video_open para virar busca por uma palavra que é o próprio comando.
        val stop = setOf(
            "o", "a", "os", "as", "um", "uma",
            "meu", "minha", "meus", "minhas",
            "filme", "filmes", "video", "videos", "episodio", "episodios",
            "serie", "series", "documentario", "documentarios"
        )
        val tokens = rest.trim().split(' ').filter { it.isNotBlank() }
        var start = 0
        while (start < tokens.size && tokens[start] in stop) start++
        return tokens.drop(start).joinToString(" ")
            .trim(',', '.', '!', '?', ' ', '-', ':')
            .takeIf { it.isNotBlank() }
    }

    /**
     * Pedido de música na sessão "Ouvir juntos" (item 133): o convidado fala
     * "viri, pede <faixa>" e o anfitrião toca. Dispara só com verbo de pedido
     * explícito (não rouba o "toca <faixa>" normal, que é reprodução local).
     */
    private val REQUEST_VERBS = setOf(
        "pede", "pedir", "pedi", "solicita", "solicitar", "encomenda", "encomendar"
    )

    /** Índice do token do verbo de pedido, ou -1. Casa só o token exato ("pedido" não conta). */
    private fun requestVerbAt(clean: List<String>): Int =
        clean.indexOfFirst { it in REQUEST_VERBS }

    /** Há verbo de pedido explícito (mesmo sem nome de faixa: aí a Virgin pergunta qual). */
    fun requestMatch(norm: String): Boolean {
        val clean = norm.split(' ')
            .filter { it.isNotBlank() }
            .map { it.trim(',', '.', '!', '?', ' ', '-', ':') }
        return requestVerbAt(clean) >= 0
    }

    /** Nome da faixa pedida, ou null se não há verbo de pedido ou não sobra nome. */
    fun requestQuery(norm: String): String? {
        val clean = norm.split(' ')
            .filter { it.isNotBlank() }
            .map { it.trim(',', '.', '!', '?', ' ', '-', ':') }
        val idx = requestVerbAt(clean)
        if (idx < 0) return null
        val stop = setOf(
            "que", "pra", "para", "pro", "o", "a", "os", "as", "um", "uma",
            "no", "na", "de", "do", "da", "ai", "ao", "ele", "ela",
            "essa", "esse", "esta", "este", "aquela", "aquele",
            "musica", "musicas", "faixa", "som", "toca", "tocar", "toque", "poe", "coloca"
        )
        var start = idx + 1
        while (start < clean.size && clean[start] in stop) start++
        return clean.drop(start).joinToString(" ").trim().takeIf { it.isNotBlank() }
    }

    private fun playedYesterdayMatch(norm: String): Boolean =
        norm.contains("que toquei ontem") || norm.contains("toquei ontem") ||
            norm.contains("cantei ontem") || norm.contains("ouvi ontem") ||
            (norm.contains("ontem") && (norm.contains("toquei") || norm.contains("mudei"))) ||
            norm.contains("o que toquei") || norm.contains("o que eu toquei")

    private fun dailySetMatch(norm: String): Boolean =
        norm.contains("set do dia") || norm.contains("set de hoje") ||
            norm.contains("set de hj") || norm.contains("set diario") ||
            norm.contains("mix do dia") || norm.contains("mix de hoje") ||
            norm.contains("playlist do dia") || norm.contains("playlist de hoje") ||
            norm.contains("set of the day") || norm.contains("daily set") ||
            norm.contains("playlist of the day") || norm.contains("todays set") ||
            norm.contains("set del dia") || norm.contains("set de hoy") ||
            norm.contains("playlist del dia") || norm.contains("playlist de hoy")

    private fun countMatch(norm: String): Boolean {
        val amount = listOf("quantas", "quantos", "quanta", "numero de", "total de",
            "conta as", "conte as", "conte os", "conte as", "how many", "count my",
            "count the", "cuantas", "cuantos", "numero de canciones")
        val musicWord = listOf("musica", "mudica", "faixa", "faixas", "biblioteca",
            "aparelho", "song", "songs", "track", "tracks", "cancion", "canciones")
        return amount.any { norm.contains(it) } && musicWord.any { norm.contains(it) }
    }

    private fun dedicateMatch(norm: String): Boolean = norm.contains("dedic")

    /** "dedica essa pra Ana" (faixa atual) vs "dedica a próxima" (a próxima, já existente). */
    fun dedicateNow(norm: String): Boolean {
        if (!dedicateMatch(norm)) return false
        return listOf("dedica essa", "dedica essa musica", "dedica esta", "dedica esta musica",
            "dedicar essa", "dedicar essa musica", "dedica la", "dedicala",
            "dedicate this", "dedica esta cancion").any { norm.contains(it) }
    }

    /** "quantas vezes toquei essa" / "como foi essa" → toques da faixa atual no play_log. */
    fun playCountQuery(norm: String): Boolean {
        val askCount = listOf("quantas vezes", "quantas vez", "quanta vez",
            "how many times", "cuantas veces", "cuantas vez")
        val current = listOf("essa", "essa musica", "esta", "esta musica",
            "tocando", "a que esta", "this song", "esta cancion")
        return askCount.any { norm.contains(it) } &&
            (current.any { norm.contains(it) } || norm.contains("toquei"))
    }

    /** "para depois dessa" / "para quando acabar" → sleep timer no fim da faixa atual. */
    fun sleepEndQuery(norm: String): Boolean {
        if (norm.contains("para em") || norm.contains("parar em") ||
            norm.contains("pausa em") || norm.contains("daqui a")
        ) return false
        return listOf(
            "para depois dessa", "para depois que essa", "para quando acabar",
            "para quando terminar", "para no fim da musica", "para ao terminar",
            "para quando acabar essa", "para depois que essa terminar",
            "para quando essa acabar", "para quando essa terminar",
            "stop after this", "stop after this song",
            "para al final de esta", "para cuando termine esta"
        ).any { norm.contains(it) }
    }

    /** "salva essa fila como playlist viagem" / "salva a fila como rock". */
    fun queueSaveQuery(norm: String): Boolean {
        if (!(norm.contains("salva") || norm.contains("salvar") ||
                norm.contains("guarda") || norm.contains("guardar"))
        ) return false
        if (!(norm.contains("fila") || norm.contains("queue"))) return false
        return norm.contains("playlist") || norm.contains("lista")
    }

    /** Nome da playlist em "salva a fila como playlist viagem". */
    fun queueSaveName(norm: String): String? {
        for (marker in listOf("como playlist ", "como a playlist ", "na playlist ",
            "na lista ", "como lista ", "com o nome ")) {
            val i = norm.indexOf(marker)
            if (i >= 0) {
                val rest = norm.substring(i + marker.length)
                    .trim().trim(',', '.', '!', '?', ' ')
                if (rest.length >= 2) return rest
            }
        }
        return null
    }

    fun dedicatee(norm: String): String? {
        if (!dedicateMatch(norm)) return null
        val songRefs = listOf(
            "essa musica", "esta musica", "essa cancion", "esta cancion", "this song",
            "proxima musica", "a proxima musica", "proxima faixa", "essa faixa",
            "esta faixa", "essa cancao", "essa", "esta", "proxima", "a musica",
            "a faixa", "this", "essa faixa", "la"
        )
        fun isSongRef(s: String): Boolean = songRefs.any { s == it || s.startsWith("$it ") }
        fun clean(s: String): String? {
            var r = s.trim().trim(',', '.', '!', '?', ';', ':')
            for (art in listOf("a ", "o ", "as ", "os ", "the ", "el ", "la ")) {
                if (r.startsWith(art)) { r = r.substring(art.length); break }
            }
            r = r.trim().trim(',', '.', '!', '?', ';', ':')
            return if (r.length >= 2 && !isSongRef(r)) r else null
        }
        // 1) conectivo antes do nome: "dedico a próxima música PARA a Maria".
        for (m in listOf(
            " para a ", " para o ", " pra a ", " pra o ",
            " para ", " pra ", " to ", " for "
        )) {
            val i = norm.lastIndexOf(m)
            if (i >= 0) clean(norm.substring(i + m.length))?.let { return it }
        }
        // 2) "dedica a NAME" — só vale se NAME não for referência à faixa.
        for (m in listOf(
            "dedica a ", "dedico a ", "dedicar a ", "dedique a ",
            "dedicada a ", "dedica o ", "dedico o ", "dedicada para "
        )) {
            val i = norm.lastIndexOf(m)
            if (i >= 0) clean(norm.substring(i + m.length))?.let { return it }
        }
        return null
    }

    private fun memoryKey(norm: String): Boolean =
        listOf("numero", "telefone", "whats", "zap", "watss", "bluetooth", "bitu",
            "fone", "contato", "ligar").any { norm.contains(it) }

    private fun hasPhoneDigits(norm: String): Boolean {
        if (norm.filter { it.isDigit() }.length in 8..15) return true
        return Regex("""[0-9]+(?:\s*-?\s*[0-9]+)*""").findAll(norm).any {
            it.value.filter { c -> c.isDigit() }.length in 8..13
        }
    }

    private fun memorySave(norm: String): Boolean {
        if (!memoryKey(norm)) return false
        if (hasPhoneDigits(norm)) return true
        if (norm.contains("qual") || norm.contains("lembra")) return false
        return norm.contains("bluetooth") || norm.contains("bitu") || norm.contains("fone")
    }

    private fun memoryRecall(norm: String): Boolean {
        if (!memoryKey(norm)) return false
        if (hasPhoneDigits(norm)) return false
        return norm.contains("qual") || norm.contains("meu") || norm.contains("minha") ||
            norm.contains("lembra")
    }

    // ----- Controle do som ambiente por voz -----

    data class AmbientVol(val up: Boolean)

    private val AMBIENT_WORDS = listOf(
        "ambiente", "som ambiente",
        "chuva", "chuvinha", "torocó", "toroco", "ocean", "oceano", "mar",
        "floresta", "mata", "vento", "noite",
        "trovoada", "tempestade", "storm", "trovao", "tromba d água", "tromba de agua",
        "fogueira", "lareira", "fire", "fogao a lenha",
        "riacho", "rio", "cachoeira", "queda d agua", "river",
        "passaros", "passarinhos", "manha", "pajaro", "birds",
        "ruido branco", "ruido branca", "white", "branco",
        "pink", "rosa", "brown", "marrom"
    )

    private val VOL_UP_WORDS = listOf(
        "mais alta", "mais alto", "aumenta", "aumentar", "aumente",
        "sobe", "subir", "aumenta o", "mais volume", "deixa mais alto", "deixa mais alta"
    )

    private val VOL_DOWN_WORDS = listOf(
        "mais baixa", "mais baixo", "diminui", "diminuir", "diminua",
        "reduz", "reduza", "abaixa", "abaixar", "menos volume",
        "deixa mais baixo", "deixa mais baixa"
    )

    /** "virgi, chuva mais alta" → sobe o som ambiente; "abaixa o oceano" → desce. */
    fun ambientVolume(norm: String): AmbientVol? {
        if (!AMBIENT_WORDS.any { norm.contains(it) }) return null
        val up = VOL_UP_WORDS.any { norm.contains(it) }
        val down = VOL_DOWN_WORDS.any { norm.contains(it) }
        if (up == down) return null
        return AmbientVol(up = up)
    }

    /**
     * Mistura ambiente + música: "toca chuva com a música" liga o som ambiente SEM trocar a
     * faixa que está tocando (a fila fica intocada, ao contrário das cenas). Devolve o modo
     * do ambiente ou null quando a frase não pede a mistura.
     */
    fun ambientMix(norm: String): String? {
        val mode = ambientModeOf(norm) ?: return null
        val withMusic = listOf(
            "com a musica", "com musica", "com a faixa", "junto com a musica",
            "junto da musica", "junto a musica", "por cima da musica",
            "som de fundo", "de fundo", "mais a musica", "e a musica"
        )
        return if (withMusic.any { norm.contains(it) }) mode else null
    }

    /** Item 76 — direção do tom do passa-banda do som ambiente. */
    enum class AmbientTone { DARKER, BRIGHTER, NEUTRAL }

    private val AMBIENT_DARK_WORDS = listOf(
        "mais fechad", "fechad", "abafad", "mais abafad", "mais surd", "surdin",
        "mais grave", "mais escur", "mais morna", "mais morno"
    )

    private val AMBIENT_BRIGHT_WORDS = listOf(
        "mais presenc", "presenc", "mais present", "mais brilhante", "mais brilho", "brilho",
        "mais viv", "mais abert", "mais clar", "mais agud", "mais nitid"
    )

    private val AMBIENT_TONE_NEUTRAL_WORDS = listOf(
        "tom normal", "tom padrao", "tom neutr", "neutr", "sem filtro",
        "ambiente normal", "ambiente padrao", "tom de fabrica"
    )

    /**
     * Item 76 — "ambiente mais fechado" / "chuva mais abafada" afundam o tom; "oceano com mais
     * presença" / "ambiente mais brilhante" abrem; "tom normal" volta ao neutro.
     *
     * Exige uma palavra de ambiente ([AMBIENT_WORDS]) para não roubar frases soltas como "mais
     * brilhante" ou "normal" (que pertencem ao despertador). O neutro é checado antes: "tom
     * normal" contém "normal" e não deve virar outra coisa.
     */
    fun ambientTone(norm: String): AmbientTone? {
        if (!AMBIENT_WORDS.any { norm.contains(it) }) return null
        if (AMBIENT_TONE_NEUTRAL_WORDS.any { norm.contains(it) }) return AmbientTone.NEUTRAL
        if (AMBIENT_DARK_WORDS.any { norm.contains(it) }) return AmbientTone.DARKER
        if (AMBIENT_BRIGHT_WORDS.any { norm.contains(it) }) return AmbientTone.BRIGHTER
        return null
    }

    // ----- Playlist dinâmica com regras faladas ("rock que nao toco ha 2 meses") -----

    data class DynQuery(
        val genres: List<String>,
        val maxAgeDays: Int?,
        val playsLessThan: Int?,
        val skipsLessThan: Int?,
        val favoritesOnly: Boolean
    ) {
        val hasRule: Boolean
            get() = maxAgeDays != null || playsLessThan != null || skipsLessThan != null || favoritesOnly
    }

    private const val DEFAULT_AGE_DAYS = 30
    private const val DEFAULT_LOW_COUNT = 4

    private val GENRES = listOf(
        "sertanejo", "pagode", "samba", "choro", "funk", "rock", "pop rock", "metal",
        "punk", "pop", "mpb", "forro", "axe", "folk", "indie", "jazz", "blues", "rap",
        "hip hop", "trap", "reggae", "eletronica", "clasica", "classica", "kpop",
        "instrumental", "country", "gospel", "bossa nova", "soul", "rnb", "disco", "dance"
    )

    private val PLAYLIST_INTENT = listOf(
        "toca", "toque", "tocar", "monta", "montar", "cria", "criar", "fila", "play",
        "mixa", "mix de", "mistura", "sobe", "so ", "somente", "apenas"
    )

    private val NUM_WORD = "(?:\\d+|uma|um|duas|dois|tres|quatro|cinco|seis|sete|oito|nove|dez)"

    private fun numOf(s: String): Int = when (s) {
        "um", "uma" -> 1
        "dois", "duas" -> 2
        "tres" -> 3
        "quatro" -> 4
        "cinco" -> 5
        "seis" -> 6
        "sete" -> 7
        "oito" -> 8
        "nove" -> 9
        "dez" -> 10
        else -> s.toIntOrNull() ?: 1
    }

    private fun daysOf(unit: String, n: Int): Int = when (unit) {
        "mes", "meses" -> n * 30
        "semana", "semanas" -> n * 7
        "ano", "anos" -> n * 365
        else -> n
    }

    /** Números falados de 0 a 100 (o reconhecimento às vezes volta escrito, não em dígitos). */
    private val NUMBER_WORDS = mapOf(
        "zero" to 0, "um" to 1, "uma" to 1, "dois" to 2, "duas" to 2, "tres" to 3,
        "quatro" to 4, "cinco" to 5, "seis" to 6, "meia" to 6, "sete" to 7, "oito" to 8,
        "nove" to 9, "dez" to 10, "onze" to 11, "doze" to 12, "treze" to 13,
        "quatorze" to 14, "catorze" to 14, "quinze" to 15, "dezesseis" to 16,
        "dezessete" to 17, "dezoito" to 18, "dezenove" to 19, "vinte" to 20,
        "trinta" to 30, "quarenta" to 40, "cinquenta" to 50, "sessenta" to 60,
        "setenta" to 70, "oitenta" to 80, "noventa" to 90, "cem" to 100, "cento" to 100
    )

    private val NUMBER_WORD_ALT =
        "(?:\\d+|zero|um|uma|dois|duas|tres|quatro|cinco|seis|meia|sete|oito|nove|dez|" +
            "onze|doze|treze|quatorze|catorze|quinze|dezesseis|dezessete|dezoito|dezenove|" +
            "vinte|trinta|quarenta|cinquenta|sessenta|setenta|oitenta|noventa|cem|cento)"

    /**
     * Primeiro número falado da frase, em dígito ou por extenso ("vinte e um" → 21). `null`
     * quando não há número. Usado pelo quiz ("adivinha quantas vezes") para comparar o chute.
     */
    fun spokenNumber(norm: String): Int? {
        Regex("""\b(\d{1,4})\b""").find(norm)?.let { return it.groupValues[1].toIntOrNull() }
        val toks = norm.split(Regex("[^a-z0-9]+")).filter { it.isNotBlank() }
        for (i in toks.indices) {
            val base = NUMBER_WORDS[toks[i]] ?: continue
            if (base >= 20 && base % 10 == 0 && i + 2 < toks.size && toks[i + 1] == "e") {
                val unit = NUMBER_WORDS[toks[i + 2]]
                if (unit != null && unit in 1..9) return base + unit
            }
            return base
        }
        return null
    }

    /** Tokens de gênero presentes (deduplica: "pop" sai quando "pop rock" já casou). */
    private fun genresOf(norm: String): List<String> {
        val found = GENRES.filter { it.length >= 3 && norm.contains(it) }
        return found.filterNot { a -> found.any { b -> b != a && a in b } }
    }

    /** Gênero falado vs. tag do MediaStore: compara sem acentos/espaços/hífens. */
    fun matchesGenre(tag: String?, keyword: String): Boolean {
        if (tag == null) return false
        val t = norm(tag).replace(Regex("[^a-z0-9]"), "")
        val k = norm(keyword).replace(Regex("[^a-z0-9]"), "")
        return t.isEmpty() || k.isEmpty() || t.contains(k) || k.contains(t)
    }

    // ----- Playlists por voz ("cria a playlist X" / "toca a playlist X") -----
    //
// Duas regras de não-regressão:
    //
    // 1. "toca a playlist do dia" é o set diário (ver [dailySetMatch]), não uma playlist
    //    chamada "do dia". Por isso [dailySetMatch] barra os dois sentidos aqui.
    // 2. "monta uma lista de rock" já era fila dinâmica (ver [dynamicQuery], que ouve
    //    "monta"/"fila"). Criar NÃO pode roubar esse comando: a criação exige que a frase
    //    não seja ao mesmo tempo uma regra de fila. Tocar é diferente — lá quem decide é o
    //    `MainVirgin`, porque depende de existir uma playlist salva com aquele nome.

    private val PLAYLIST_WORDS = listOf(
        "playlist", "play list", "playlists",
        "lista", "listas",
        "lista de reproducao", "lista de reproduccion", "lista de reproducción"
    )

    private val CREATE_WORDS = listOf(
        "cria", "criar", "crio", "criando", "cria uma", "faz", "fazer", "faz uma",
        "nova", "novo", "nova uma", "monte", "montar", "monta uma",
        "create", "make", "new playlist",
        "crea", "crear", "haz", "nueva"
    )

    private val OPEN_WORDS = listOf(
        "toca", "toque", "tocar", "toca ai", "play", "abre", "abrir", "aberta", "open",
        "empieza", "reproduce", "coloca", "bota", "manda"
    )

    /** Conectivos que aparecem entre "playlist" e o nome; o nome é o que fica depois. */
    private val NAME_FILLER = listOf(
        "que se chama", "que chama", "chamada", "chamando", "chame", "chamo",
        "de nome", "com nome", "com o nome", "com a nome", "de la",
        "intitulada", "intulado", "titulada", "titulado", "denominada",
        "llamada", "llamando", "se llama", "called", "named",
        "com", "de", "do", "da", "la", "el"
    )

    /** Cortesia que a VIRGIN transcreve junto e que não faz parte do nome da playlist. */
    private val POLITE_TAIL = listOf(
        " por favor", " porfa", " pfv", " obrigada", " obrigado", " valeu", " entao",
        " agora", " ai", " vai", " bora", " please", " let's", " lets"
    )

    /** Posição da primeira palavra de playlist no texto, ou -1 se não houver. */
    private fun playlistWordAt(norm: String): Int {
        var best = -1
        for (w in PLAYLIST_WORDS) {
            val i = norm.indexOf(w)
            if (i >= 0 && (best < 0 || i < best)) best = i
        }
        return best
    }

    private fun cleanPlaylistName(raw: String): String? {
        var s = raw.trim().trim(',', '.', '!', '?', ' ').trim()
        var changed = true
        while (changed) {
            changed = false
            for (f in NAME_FILLER) {
                if (s.startsWith("$f ") || s == f) {
                    s = s.substring(f.length).trim()
                    changed = true
                }
            }
        }
        for (t in POLITE_TAIL) {
            if (s.endsWith(t) && s.length > t.length) {
                s = s.dropLast(t.length).trim()
            }
        }
        s = s.trim().trim(',', '.', '!', '?', ' ').trim()
        // Uma ou duas letras não são nome de playlist, são resto da frase.
        return if (s.length >= 2) s else null
    }

    /**
     * O nome falado depois da palavra "playlist".
     *
     * "toca a playlist de morning workout" → "morning workout"; "cria a playlist chamada
     * minha lista boa, por favor" → "minha lista boa".
     */
    fun playlistName(norm: String): String? {
        val i = playlistWordAt(norm)
        if (i < 0) return null
        // A palavra mais longa que casa em i: "lista de reproducao" precisa ganhar de "lista".
        val word = PLAYLIST_WORDS.filter { norm.startsWith(it, i) }.maxByOrNull { it.length } ?: return null
        return cleanPlaylistName(norm.substring(i + word.length))
    }

    /**
     * "virgi, cria uma playlist chamada X" / "faz uma nova playlist X".
     *
     * Não exige nome: uma frase sem nome ainda é um pedido de criação, e o `MainVirgin`
     * responde pedindo o nome em vez de cair no silêncio.
     */
    fun playlistCreate(norm: String): Boolean {
        if (playlistWordAt(norm) < 0) return false
        if (dailySetMatch(norm)) return false
        if (!CREATE_WORDS.any { norm.contains(it) }) return false
        // Não roubar a fila dinâmica: "monta uma lista de rock" já era dynq.
        val dyn = dynamicQuery(norm)
        if (dyn != null && (dyn.genres.isNotEmpty() || dyn.hasRule)) return false
        return true
    }

    /** "virgi, toca a playlist X" / "abre minha playlist X". */
    fun playlistPlay(norm: String): Boolean {
        if (playlistWordAt(norm) < 0) return false
        if (dailySetMatch(norm)) return false
        if (!OPEN_WORDS.any { norm.contains(it) }) return false
        return playlistName(norm) != null
    }

    fun dynamicQuery(norm: String): DynQuery? {
        val genres = genresOf(norm)

        var maxAge: Int? = null
        val dur = Regex("(ha|faz)\\s+($NUM_WORD)\\s+(meses|mes|semanas|semana|dias|dia|anos|ano)").find(norm)
        if (dur != null) {
            maxAge = daysOf(dur.groupValues[3], numOf(dur.groupValues[2]))
        } else if (Regex("nao\\s+(toco|toquei|ouvi|ouco|cantei|escutei|tenho tocado|ouca)").containsMatchIn(norm)) {
            maxAge = DEFAULT_AGE_DAYS
        }

        var playsLess: Int? = null
        Regex("(?:toquei|tocou|ouvi|ouco|cantei|escutei)\\s+menos de\\s*($NUM_WORD)\\s*vezes?").find(norm)
            ?.let { playsLess = numOf(it.groupValues[1]) }
        if (playsLess == null &&
            Regex("(?:toquei|tocou|ouvi|ouco|cantei|escutei)\\s+pouco").containsMatchIn(norm)
        ) playsLess = DEFAULT_LOW_COUNT

        var skipsLess: Int? = null
        Regex("(?:pulei|pulou|pulava)\\s+menos de\\s*($NUM_WORD)\\s*vezes?").find(norm)
            ?.let { skipsLess = numOf(it.groupValues[1]) }
        if (skipsLess == null && Regex("(?:pulei|pulou)\\s+pouco").containsMatchIn(norm)
        ) skipsLess = DEFAULT_LOW_COUNT

        val favoritesOnly = norm.contains("favorit")

        if (genres.isEmpty() && maxAge == null && playsLess == null && skipsLess == null && !favoritesOnly) {
            return null
        }
        val rule = maxAge != null || playsLess != null || skipsLess != null || favoritesOnly
        val intent = rule || PLAYLIST_INTENT.any { norm.contains(it) } || norm.trim() in genres
        if (!intent) return null
        return DynQuery(genres, maxAge, playsLess, skipsLess, favoritesOnly)
    }

    // ----- Sessão com objetivo ("monta uma sessão de 40 minutos pra dormir") -----

    /** Sessão pedida por voz: a escolha das faixas é pela **duração somada**, não só pelo gênero. */
    data class SessionPlan(
        val durationMin: Int,
        val mood: String?,
        val genre: String?,
        val songs: Int?,
        val podcasts: Int?
    )

    private val SESSION_WORDS = listOf("sessao", "session", "sesion")

    /** "meia hora" vira 30; "uma hora"/"1 hora" → 60; "40 minutos" → 40. */
    private fun sessionDurationMin(norm: String): Int? {
        if (norm.contains("meia hora")) return 30
        Regex("(\\d+|$NUMBER_WORD_ALT)\\s*(?:min\\b|minutos?)\\b").find(norm)
            ?.let { return numOf(it.groupValues[1]).coerceIn(1, 600) }
        Regex("(\\d+|$NUMBER_WORD_ALT)\\s*(?:h\\b|horas?)\\b").find(norm)
            ?.let { return (numOf(it.groupValues[1]) * 60).coerceIn(1, 600) }
        return null
    }

    private fun sessionMood(norm: String): String? = when {
        listOf("dormir", "dorme", "sono", "dormi", "relaxar", "relaxa",
            "acalma", "calma", "calmo", "tranquil", "descans").any { norm.contains(it) } -> "dormir"
        listOf("malhar", "treino", "treinar", "academia", "correr", "corrida",
            "bike", "pedalar").any { norm.contains(it) } -> "malhar"
        listOf("estudar", "estudo", "estuda", "trabalhar", "focar", "foco",
            "concentr").any { norm.contains(it) } -> "estudar"
        listOf("festa", "animar", "bombar").any { norm.contains(it) } -> "festa"
        listOf("viajar", "viagem", "estrada").any { norm.contains(it) } -> "viajar"
        listOf("dirigir", "volante").any { norm.contains(it) } -> "dirigir"
        else -> null
    }

    /**
     * "virgi, monta uma sessão de 40 minutos pra dormir: 2 músicas calmas e 1 podcast".
     * Exige a palavra "sessão" mais algum detalhe (duração, humor, gênero ou contagem)
     * para não roubar outros comandos. Sem duração explícita, a sessão dura 40 min.
     */
    fun sessionQuery(norm: String): SessionPlan? {
        if (SESSION_WORDS.none { norm.contains(it) }) return null
        val duration = sessionDurationMin(norm)
        val mood = sessionMood(norm)
        val genre = genresOf(norm).firstOrNull()
        val songs = Regex("(\\d+|$NUMBER_WORD_ALT)\\s+(?:musicas?|musics?|faixas?|canc(?:o|õ)es?)")
            .find(norm)?.let { numOf(it.groupValues[1]) }
        val podcasts = Regex("(\\d+|$NUMBER_WORD_ALT)\\s+(?:podcasts?|episodios?|podres?)")
            .find(norm)?.let { numOf(it.groupValues[1]) }
        if (duration == null && mood == null && genre == null && songs == null && podcasts == null) {
            return null
        }
        return SessionPlan(
            durationMin = duration ?: 40,
            mood = mood,
            genre = genre,
            songs = songs,
            podcasts = podcasts
        )
    }

    // ----- Relançar antigas (mix das faixas esquecidas) -----

    /**
     * "Relança antigas", "toca umas antigas", "toca as esquecidas" → verdadeiro.
     *
     * Fica logo **depois** de [dynamicQuery]: "toca rock que não ouço há 6 meses" tem gênero
     * e vira fila dinâmica; aqui só entram os pedidos genéricos de coisas paradas há muito
     * tempo sem filtro. Frases de playlist ("toca a playlist antiga") já foram pegas antes.
     */
    fun relaunchQuery(norm: String): Boolean {
        if (norm.contains("relanc")) return true
        if (norm.contains("esquecid")) return true
        if (norm.contains("antigas") || norm.contains("velhas") ||
            norm.contains("antigona") || norm.contains("antigonas")
        ) return true
        val stale = norm.contains("faz tempo") || norm.contains("muito tempo") ||
            norm.contains("ha tempos") || norm.contains("nao ouvia")
        if (stale && (norm.contains("nao toco") || norm.contains("nao toca") ||
                norm.contains("nao ouco") || norm.contains("nao ouvi") ||
                norm.contains("nao escuto") || norm.contains("sem tocar"))
        ) return true
        return false
    }

    // ----- Som ambiente por palavra falada (modo para o alarme/cenas) -----

    /** "com chuva", "com trovoada", "com oceano" → identifica o modo do ambiente. */
    fun ambientModeOf(norm: String): String? {
        if (norm.contains("chuva") || norm.contains("chuvinha") || norm.contains("toroco") ||
            norm.contains("rain")
        ) return com.pulsa.player.audio.Ambient.RAIN
        if (norm.contains("trovoada") || norm.contains("tempestade") || norm.contains("trovao") ||
            norm.contains("storm")
        ) return com.pulsa.player.audio.Ambient.STORM
        if (norm.contains("oceano") || norm.contains("ocean") || norm.contains("mar")) return com.pulsa.player.audio.Ambient.OCEAN
        if (norm.contains("floresta") || norm.contains("mata") || norm.contains("forest")) return com.pulsa.player.audio.Ambient.FOREST
        if (norm.contains("vento") || norm.contains("wind")) return com.pulsa.player.audio.Ambient.WIND
        if (norm.contains("fogueira") || norm.contains("lareira") || norm.contains("fire")) return com.pulsa.player.audio.Ambient.FIRE
        if (norm.contains("riacho") || norm.contains("cachoeira") || norm.contains("queda d agua") ||
            norm.contains("river")
        ) return com.pulsa.player.audio.Ambient.RIVER
        if (norm.contains("passaro") || norm.contains("passarinho") || norm.contains("pajaro") ||
            norm.contains("bird")
        ) return com.pulsa.player.audio.Ambient.BIRDS
        if (norm.contains("ruido branco") || norm.contains("white") || norm.contains("branco")) return com.pulsa.player.audio.Ambient.WHITE
        if (norm.contains("pink") || norm.contains("rosa")) return com.pulsa.player.audio.Ambient.PINK
        if (norm.contains("brown") || norm.contains("marrom")) return com.pulsa.player.audio.Ambient.BROWN
        if (norm.contains("noite") && !norm.contains("da noite") && !norm.contains("de noite")) return com.pulsa.player.audio.Ambient.NIGHT
        return null
    }

    // ----- Rádio por cena ("toca pra malhar/estudar/viajar/dirigir") -----

    const val SCENE_MALHAR = "malhar"
    const val SCENE_ESTUDAR = "estudar"
    const val SCENE_VIAJAR = "viajar"
    const val SCENE_DIRIGIR = "dirigir"

    private val SCENE_WORDS = mapOf(
        SCENE_MALHAR to listOf("malhar", "malho", "treina", "treino", "academia", "workout", "musculacao", "correr", "corrida"),
        SCENE_ESTUDAR to listOf("estudar", "estuda", "estudo", "study"),
        SCENE_VIAJAR to listOf("viajar", "viaja", "estrada", "roadtrip", "road trip", "passeio"),
        SCENE_DIRIGIR to listOf("dirigir", "dirige", "dirigindo", "volante", "drive")
    )

    private val SCENE_PLAYLIST_INTENT = listOf(
        "toca", "toque", "tocar", "monta", "radio", "modo", "ativa", "play", "mixa", "da um"
    )

    /** "virgi, toca pra malhar" → SCENE_MALHAR; "modo estudo" → SCENE_ESTUDAR. */
    fun sceneQuery(norm: String): String? {
        val scene = SCENE_WORDS.entries.firstOrNull { (_, words) -> words.any { norm.contains(it) } }?.key
            ?: return null
        val intent = SCENE_PLAYLIST_INTENT.any { norm.contains(it) } || norm.contains("pra ")
        return if (intent) scene else null
    }

    fun radioSceneMatch(norm: String): Boolean =
        sceneQuery(norm) != null && listOf("radio", "radios", "estacao", "estacoes", "station", "stations").any { norm.contains(it) }

    fun radioMoodMatch(norm: String): String? {
        if (!listOf("radio", "radios", "estacao", "estacoes", "station", "stations").any { norm.contains(it) }) return null
        val mood = moodStateMatch(norm)
        if (mood != null) return mood
        return if (moodWildMatch(norm)) "wild" else null
    }

    fun radioEnergyQuery(norm: String): String? {
        if (!listOf("radio", "radios", "estacao", "estacoes", "station", "stations").any { norm.contains(it) }) return null
        if (radioSceneMatch(norm) || radioMoodMatch(norm) != null) return null
        val wild = listOf("animada", "animadas", "agitada", "agitadas", "energia", "energetica", "energeticas", "pra cima", "upbeat").any { norm.contains(it) }
        val calm = listOf("calma", "calmas", "tranquila", "tranquilas", "relax", "relaxante", "relaxantes", "suave", "suaves").any { norm.contains(it) }
        return when {
            wild && !calm -> "wild"
            calm && !wild -> "calm"
            else -> null
        }
    }

    // ----- Resumo semanal falado -----

    /**
     * Resumo do fim de semana: "resumo do fim de semana", "como foi meu fim de semana",
     * "o que ouvi no sábado". Fica **antes** do [weekMatch] de propósito — "fim de semana"
     * contém "semana" e o resumo semanal o pegaria primeiro.
     */
    private fun weekendMatch(norm: String): Boolean {
        if (norm.contains("fim de semana") || norm.contains("final de semana") ||
            norm.contains("weekend") || norm.contains("fin de semana")
        ) return true
        val day = norm.contains("sabado") || norm.contains("domingo") ||
            norm.contains("saturday") || norm.contains("sunday")
        val ask = norm.contains("resumo") || norm.contains("como foi") ||
            norm.contains("o que ouvi") || norm.contains("o que eu ouvi") ||
            norm.contains("o que tocou") || norm.contains("recap") || norm.contains("resumen")
        return day && ask
    }

    private fun weekMatch(norm: String): Boolean =
        (norm.contains("resumo") && norm.contains("semana")) ||
            norm.contains("o que ouvi essa semana") || norm.contains("o que eu ouvi essa semana") ||
            norm.contains("o que ouvi esta semana") || norm.contains("o que eu ouvi esta semana") ||
            norm.contains("como foi minha semana") || norm.contains("como foi a minha semana") ||
            norm.contains("quais foram as mais tocadas") || norm.contains("minha semana") ||
            norm.contains("weekly") || norm.contains("this week recap") ||
            norm.contains("resumen de la semana") || norm.contains("resumen semanal") ||
            norm.contains("como fue mi semana") || norm.contains("mi semana") ||
            norm.contains("semana passada")

    /**
     * Replay anual falado: "resumo do ano", "replay anual", "meu ano", "o que ouvi esse ano".
     * Só frases fechadas — "anos 80" é coisa do [decadeQuery], não daqui.
     */
    private fun yearMatch(norm: String): Boolean {
        if (norm.contains("resumo") && (norm.contains("ano") || norm.contains("year"))) return true
        if (norm.contains("replay") &&
            (norm.contains("anual") || norm.contains("ano") || norm.contains("year"))
        ) return true
        return norm.contains("meu ano") || norm.contains("mi ano") ||
            norm.contains("o que ouvi esse ano") || norm.contains("o que ouvi este ano") ||
            norm.contains("o que eu ouvi este ano") || norm.contains("o que eu ouvi esse ano") ||
            norm.contains("ano passado") || norm.contains("last year") ||
            norm.contains("my year") || norm.contains("annual replay") ||
            norm.contains("resumen anual") || norm.contains("resumen del ano")
    }

    // ----- Despertador ("me acorda às 7h") + sleep timer ("para em 20 min") -----

    data class AlarmSpec(
        val hour: Int,
        val minute: Int,
        val ambient: String?,
        /** Item 170: `true` = progressivo (suave), `false` = de uma vez, `null` = manter. */
        val gentle: Boolean? = null
    )

    private fun alarmGentleQuery(norm: String): Boolean? = when {
        listOf("progressiv", "suave", "sem susto", "devagarinho", "bem devagar",
            "gentle", "soft", "despacito", "sin ruido", "tranquilo").any { norm.contains(it) } -> true
        listOf("de uma vez", "de repente", "normal", "nao progressiv", "sem suavidade",
            "sin suavidad", "fuerte", "alto").any { norm.contains(it) } -> false
        else -> null
    }

    private val HOUR_WORDS = mapOf(
        "uma" to 1, "um" to 1, "duas" to 2, "dois" to 2, "tres" to 3, "quatro" to 4,
        "cinco" to 5, "seis" to 6, "sete" to 7, "oito" to 8, "nove" to 9, "dez" to 10,
        "onze" to 11, "doze" to 12
    )

    private fun ambientAlarmMode(norm: String): String? {
        if (norm.contains("com chuva") || norm.contains("com a chuva") || norm.contains("com trovoes") ||
            norm.contains("com trovoada") || norm.contains("de chuva") || norm.contains("com oceano") ||
            norm.contains("com a floresta") || norm.contains("com passaros") || norm.contains("com noite")
        ) return ambientModeOf(norm)
        return null
    }

    private fun alarmTime(norm: String): Pair<Int, Int>? {
        // "7:30" / "07h15"
        Regex("""(\d{1,2})\s*[:h]\s*(\d{1,2})""").find(norm)?.let {
            val h = it.groupValues[1].toIntOrNull() ?: return null
            val m = it.groupValues[2].toIntOrNull() ?: return null
            if (h > 23 || m > 59) return null
            return Pair(h, m)
        }
        // "às 7h", "as 9 horas", "7 horas"
        Regex("""(\d{1,2})\s*(?:h|hs|hrs|horas)\b""").find(norm)?.let {
            val h = it.groupValues[1].toIntOrNull() ?: return null
            if (h > 23) return null
            return Pair(h, minuteOf(norm))
        }
        // por extenso: "sete horas", "acordas às sete e meia"
        if (norm.contains("horas") || norm.contains("hora") || norm.contains("e meia") ||
            norm.contains("e quinze") || norm.contains("e quarenta")
        ) {
            HOUR_WORDS.forEach { (word, value) ->
                if (Regex("""\b$word\b""").containsMatchIn(norm)) return Pair(value, minuteOf(norm))
            }
        }
        return null
    }

    private fun minuteOf(norm: String): Int = when {
        norm.contains("e meia") -> 30
        norm.contains("e quinze") -> 15
        norm.contains("e quarenta") -> 45
        else -> 0
    }

    private fun isAfternoonNorm(norm: String): Boolean =
        norm.contains("da tarde") || norm.contains("de tarde") ||
            norm.contains("da noite") || norm.contains("de noite")

    /** "virgi, me acorda às 7h com chuva" → AlarmSpec(7, 0, "rain"). */
    fun alarmQuery(norm: String): AlarmSpec? {
        val gate = norm.contains("acorda") || norm.contains("acorde") || norm.contains("acordar") ||
            norm.contains("desperta") || norm.contains("despertad") || norm.contains("alarme") ||
            norm.contains("me acorde") || norm.contains("wake me") || norm.contains("alarm at") ||
            norm.contains("despierta") || norm.contains("alarma")
        if (!gate) return null
        val t = alarmTime(norm) ?: return null
        var hour = t.first
        if (isAfternoonNorm(norm) && hour in 1..11) hour += 12
        return AlarmSpec(hour, t.second, ambientAlarmMode(norm), alarmGentleQuery(norm))
    }

    /** "para em 20 min", "pausa em meia hora" → minutos (1..720). */
    fun sleepTimerQuery(norm: String): Int? {
        if (!(norm.contains("para em") || norm.contains("parar em") || norm.contains("pausa em") ||
                norm.contains("para daqui a") || norm.contains("parar daqui a"))
        ) return null
        Regex("""(?:para|parar|pausa)\s+(?:em\s+|daqui a\s+)?(\d+)\s*(min|minuto|minutos|hora|horas)\b""")
            .find(norm)?.let {
                val n = it.groupValues[1].toIntOrNull() ?: return null
                val minutes = if (it.groupValues[2].startsWith("h")) n * 60 else n
                return minutes.coerceIn(1, 720)
            }
        Regex("""(?:para|parar|pausa)\s+em\s+(meia hora|uma hora|hora e meia)\b""").find(norm)?.let {
            return when (it.groupValues[1]) {
                "meia hora" -> 30
                "uma hora" -> 60
                else -> 90
            }
        }
        return null
    }

    // ----- Cronômetro de treino por voz ("cronometra 3 rounds de 1 min com chuva") -----

    data class IntervalSpec(val rounds: Int, val seconds: Int, val ambient: String?)

    private val INTERVAL_TRIGGERS = listOf(
        "cronometra", "cronometro", "cronometrar", "round", "rounds", "tabata",
        "hiit", "hitt", "circuito", "timer de treino"
    )

    /** Cancelar o cronômetro: "cancela o treino", "para o cronômetro", "acaba o intervalo". */
    fun intervalCancelQuery(norm: String): Boolean {
        val target = norm.contains("cronometro") || norm.contains("cronometra") ||
            norm.contains("timer") || norm.contains("treino") || norm.contains("intervalo") ||
            norm.contains("round")
        val stop = norm.contains("cancela") || norm.contains("cancelar") ||
            norm.contains("acaba") || norm.contains("acabar") || norm.contains("encerra") ||
            norm.contains("encerrar") || norm.contains("para o") || norm.contains("parar o") ||
            norm.contains("para a ") || norm.contains("para as ") || norm.contains("para os ")
        return target && stop
    }

    /**
     * Cronômetro de treino: "cronometra 3 rounds de 1 min com chuva" → 3 rounds de 60s com
     * ambiente de chuva. Sem número de rounds assume 4; sem duração assume 1 min. A guarda
     * do "intervalo" só dispara com duração explícita, para não roubar "no intervalo de X".
     */
    fun intervalQuery(norm: String): IntervalSpec? {
        if (intervalCancelQuery(norm)) return null
        val strong = INTERVAL_TRIGGERS.any { norm.contains(it) }
        val loose = norm.contains("intervalo") &&
            Regex("""($NUMBER_WORD_ALT)\s*(?:seg|segundo|min|minuto)""").containsMatchIn(norm)
        if (!strong && !loose) return null
        val rounds = Regex(
            """($NUMBER_WORD_ALT)\s*(?:rounds?|series?|circuitos?|blocos?|repeticoes?|repeticoes|vezes)"""
        ).find(norm)?.groupValues?.get(1)?.let { numOf(it) }
        val sec = Regex("""($NUMBER_WORD_ALT)\s*(seg|segundos?|min|minutos?)\b""")
            .find(norm)?.let {
                val n = numOf(it.groupValues[1])
                if (it.groupValues[2].startsWith("min")) n * 60 else n
            }
        val roundsN = (rounds ?: 4).coerceIn(1, 30)
        val secN = (sec ?: 60).coerceIn(5, 3600)
        return IntervalSpec(roundsN, secN, ambientModeOf(norm))
    }

    /** "virgi, vamos brincar / quiz / adivinha quantas" → abre o jogo de adivinhação. */
    fun quizQuery(norm: String): Boolean =
        norm.contains("quiz") || norm.contains("trivia") ||
            norm.contains("brincar") || norm.contains("brinca") ||
            (norm.contains("adivinha") &&
                (norm.contains("quanto") || norm.contains("quantas") ||
                    norm.contains("quantos") || norm.contains("numero")))

    // ----- Capítulos de podcast por voz ("pula pro capítulo 3", "próximo capítulo") -----

    /** `mode`: "next" | "prev" | "list" | "go" (com `index` 1-based). */
    data class ChapterQuery(val mode: String, val index: Int?)

    /**
     * Reconhece o comando de capítulo. Só dispara quando a frase cita "capítulo"/"chapter" —
     * por isso pode vir antes do skip/next genérico ("pula o capítulo" seria skip de faixa).
     */
    fun chapterQuery(norm: String): ChapterQuery? {
        if (!norm.contains("capitulo") && !norm.contains("capitulos") &&
            !norm.contains("chapter") && !norm.contains("chapters")
        ) return null
        if (listOf("lista", "quais", "mostra", "ver os", "todos", "o que tem").any { norm.contains(it) }) {
            return ChapterQuery("list", null)
        }
        if (listOf("anterior", "volta", "voltar", "retrocede", "precedente", "pra tras", "para tras").any { norm.contains(it) }) {
            return ChapterQuery("prev", null)
        }
        spokenNumber(norm)?.let { return ChapterQuery("go", it) }
        return ChapterQuery("next", null)
    }

    // ----- Transcrição / busca no episódio por voz -----

    data class PodcastAskQuery(
        val question: String
    )

    /**
     * "Virgin, o que falaram sobre bitcoin nesse episódio?"
     * "o que disseram sobre IA nesse podcast?"
     */
    fun podcastAskQuery(norm: String): PodcastAskQuery? {
        if (!norm.contains("episodio") && !norm.contains("episode") &&
            !norm.contains("podcast")) {
            return null
        }
        if (!(norm.contains("falaram") || norm.contains("disseram") ||
                norm.contains("mencionaram") || norm.contains("pergunt") ||
                norm.contains("o que") && norm.contains("nesse") ||
                norm.contains("o que") && norm.contains("neste"))) {
            return null
        }
        val sobre = Regex("sobre\\s+(.+?)(?:\\s+nesse|\\s+neste|\\s+no|$)").find(norm)
        if (sobre != null) {
            val q = sobre.groupValues[1].trim()
            if (q.isNotEmpty()) return PodcastAskQuery(q)
        }
        if (norm.contains("falaram")) {
            val rest = norm.substringAfter("falaram").trim()
            if (rest.isNotEmpty()) return PodcastAskQuery(rest.replace(Regex("^sobre\\s+"), ""))
        }
        return null
    }

    // ----- Marcadores de podcast por voz ("marca esse momento", "quais marcadores") -----

    /** `mode`: "mark" | "list" | "remove". O `title` é o nome falado depois de "como". */
    data class BookmarkQuery(val mode: String, val title: String? = null)

    private val BOOKMARK_NOUNS = setOf("marcador", "marcadores", "bookmark", "bookmarks")

    private val BOOKMARK_MARK_VERBS = setOf(
        "marca", "marcar", "marque", "cria", "criar", "crie", "adiciona", "adicionar",
        "salva", "salvar", "salve", "guarda", "guardar", "anota", "anotar",
        "mark", "save", "store"
    )

    /** Verbos que, sozinhos, já dizem "marcar aqui". */
    private val BOOKMARK_STRONG_MARK = setOf("marca", "marcar", "marque", "mark")

    private val BOOKMARK_LIST_WORDS = setOf(
        "lista", "liste", "listar", "quais", "qual", "mostra", "mostrar", "mostre",
        "todos", "todas", "list", "show"
    )

    private val BOOKMARK_REMOVE_WORDS = setOf(
        "apaga", "apagar", "apague", "remove", "remover", "deleta", "deletar", "delete",
        "exclui", "excluir", "tira", "tirar"
    )

    /** Objeto do marcador: "marca aqui", "salva o ponto", "guarda esse instante". */
    private val BOOKMARK_MOMENT_WORDS = setOf(
        "momento", "momentos", "ponto", "pontos", "instante", "aqui", "agora", "trecho",
        "moment", "here", "now"
    )

    /** Ruído da frase: o que sobrar é o que define o comando. */
    private val BOOKMARK_FILLER = setOf(
        "virgin", "virgi", "virgem", "vargin", "o", "a", "os", "as", "um", "uma",
        "esse", "esta", "isso", "isto", "por", "favor", "obrigado", "obrigada", "please"
    )

    /**
     * Palavras de outro ramo. Sem a palavra "marcador", uma frase que fala de música, de
     * playlist ou de fila **não** é marcador — é o comando de sempre ("salva a fila como
     * playlist", "marca essa música como favorita").
     */
    private val BOOKMARK_OTHER_WORDS = setOf(
        "playlist", "playlists", "lista", "listas", "fila", "queue",
        "musica", "musicas", "faixa", "faixas", "cancion", "canciones", "song", "songs",
        "album", "banda", "video", "filme"
    )

    /**
     * Reconhece o comando de marcador.
     *
     * Por token, e não por `contains`: "marca" está dentro de "marcador", e um `contains`
     * transformaria "quais marcadores" num pedido de marcar.
     *
     * Com a palavra "marcador", o verbo é que decide (marcar, listar ou apagar). Sem ela, só
     * vale com verbo de marcar **e** objeto de momento ("marca aqui", "salva o ponto") — senão
     * "salva" seria a fila e "cria" seria playlist.
     */
    fun bookmarkQuery(norm: String): BookmarkQuery? {
        val tokens = norm.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return null
        val title = bookmarkTitle(tokens)
        if (tokens.any { it in BOOKMARK_NOUNS }) {
            if (tokens.any { it in BOOKMARK_REMOVE_WORDS }) return BookmarkQuery("remove")
            if (tokens.any { it in BOOKMARK_LIST_WORDS }) return BookmarkQuery("list")
            if (tokens.any { it in BOOKMARK_MARK_VERBS }) return BookmarkQuery("mark", title)
            return null
        }
        if (tokens.any { it in BOOKMARK_OTHER_WORDS }) return null
        if (tokens.any { it in BOOKMARK_MARK_VERBS } && tokens.any { it in BOOKMARK_MOMENT_WORDS }) {
            return BookmarkQuery("mark", title)
        }
        // "Virgin, marca" — o verbo sozinho, sem nenhum outro conteúdo.
        if (tokens.any { it in BOOKMARK_STRONG_MARK } &&
            tokens.all { it in BOOKMARK_FILLER || it in BOOKMARK_STRONG_MARK }
        ) {
            return BookmarkQuery("mark", title)
        }
        return null
    }

    /** O nome falado depois de "como": "marca esse momento como bitcoin". */
    private fun bookmarkTitle(tokens: List<String>): String? {
        val idx = tokens.indexOfFirst {
            it == "como" || it == "chamado" || it == "chamada" || it == "nome"
        }
        if (idx < 0) return null
        val text = tokens.drop(idx + 1)
            .filterNot { it in BOOKMARK_FILLER }
            .joinToString(" ")
            .trim()
        return text.takeIf { it.length >= 2 }?.take(40)
    }

    // ----- Túnel do tempo por década ("anos 80", "década de 90", "anos 2000") -----

    private val DECADE_WORD_YEARS = mapOf(
        "cinquenta" to 1950,
        "sessenta" to 1960,
        "setenta" to 1970,
        "oitenta" to 1980,
        "noventa" to 1990
    )

    /** "virgi, toca anos 80" → 1980; "década de 90" → 1990; "anos 2000" → 2000. */
    fun decadeQuery(norm: String): Int? {
        Regex("(?:anos?|decad[ao]?)\\s+(?:de\\s*)?(\\d{4})").find(norm)?.let {
            return it.groupValues[1].toIntOrNull()
        }
        Regex("(?:anos?|decad[ao]?)\\s+(?:de\\s*)?('?\\d{2})\\s*s?\\b").find(norm)?.let {
            val n = it.groupValues[1].replace("'", "").toIntOrNull() ?: return null
            return if (n in 41..99) 1900 + n else 2000 + n
        }
        DECADE_WORD_YEARS.forEach { (word, base) ->
            if (norm.contains("anos $word") || norm.contains("decada de $word")) return base
        }
        return null
    }

    fun macroMatch(norm: String, macros: List<VoiceMacro> = emptyList()): VoiceMacro? =
        VoiceMacroCodec.match(norm, macros)

    fun action(norm: String, macros: List<VoiceMacro> = emptyList()): String? = when {

        // Salvar a fila vem antes das playlists: "salva a fila como playlist X" contém a
        // palavra "playlist" (e o "play" dentro dela faz o [playlistPlay] casar), então sem
        // esta prioridade o comando viraria "toca a playlist X" em vez de salvar a fila.
        queueSaveQuery(norm) -> "queue_save"

        // Pedir música na sessão "Ouvir juntos" (item 133): verbo de pedido explícito.
        // Fica no topo para o nome da faixa não ser lido como playlist/cena/etc.
        requestMatch(norm) -> "request"

        // Sessão com objetivo (item 266) acima de sleep/scene/mood/dynq: "monta uma
        // sessão de 40 minutos pra dormir" tem "dormir" (sleep) e "monta" (dynq), mas a
        // palavra "sessão" com duração é o comando específico.
        sessionQuery(norm) != null -> "session"

        macroMatch(norm, macros) != null -> "macro"


        // Playlists ficam no topo porque o nome da playlist pode ser qualquer palavra — até
        // "malhar" ou "chuva" podem ser o nome de uma playlist salva. Quem tem a palavra
        // "playlist" na frase vence; se não existir uma com esse nome, o `MainVirgin` devolve
        // o comando para a fila dinâmica normal.
        // "playlist de energia" é exceção: a palavra "playlist" contém "play" e casaria com
        // [playlistPlay], mas a intenção é curva de energia, não abrir playlist. Por isso
        // [energyMatch] vem ANTES de [playlistCreate]/[playlistPlay].
        energyMatch(norm) -> "energy_mix"
        playlistCreate(norm) -> "playlist_new"
        playlistPlay(norm) -> "playlist_play"
        // Comandos de veículo (ar/temperatura/volume do carro/modo dia-noite). Depois das
        // playlists de propósito: "toca a playlist modo noite" tem que continuar abrindo a
        // playlist, pois o nome dela pode ser qualquer palavra. O matcher exige contexto de
        // carro explícito, então música nenhuma é roubada por estar aqui.
        carMatch(norm) != null -> "car_cmd"
        // Tom do passa-banda (item 76) antes do volume: "ambiente com tom mais grave" tem
        // palavra de tom e não deve virar "abaixa o volume". As frases de tom não usam as
        // palavras de volume (alta/baixa), então não há sobreposição real.
        ambientTone(norm) != null -> "ambient_tone"
        ambientVolume(norm) != null -> "ambient_vol"
        ambientMix(norm) != null -> "ambient_mix"
        // Cronômetro/quiz antes de "scene": "treino" é palavra de cena e "para o treino"
        // seria lido como pausa. A cancelagem vem antes do próprio cronômetro.
        intervalCancelQuery(norm) -> "interval_cancel"
        intervalQuery(norm) != null -> "interval"
        quizQuery(norm) -> "quiz"
        chapterQuery(norm) != null -> "chapter"
        // Marcador antes de "podcast_ask" e do "delete"/"info" do fim: "quais marcadores" tem
        // "qual" (que seria "info") e "apaga o marcador" tem "apaga" (que seria "delete").
        bookmarkQuery(norm) != null -> "bookmark"
        podcastAskQuery(norm) != null -> "podcast_ask"
        radioSceneMatch(norm) -> "radio_scene"
        radioMoodMatch(norm) != null -> "radio_mood"
        radioEnergyQuery(norm) != null -> "radio_energy"
        sceneQuery(norm) != null -> "scene"
        weekendMatch(norm) -> "weekend"
        weekMatch(norm) -> "weekly"
        yearMatch(norm) -> "year"
        sleepEndQuery(norm) -> "sleep_end"
        sleepTimerQuery(norm) != null -> "sleeptimer"
        (norm.contains("cancel") || norm.contains("desliga") || norm.contains("remove") ||
            norm.contains("apaga") || norm.contains("delete") || norm.contains("clear")) &&
            (norm.contains("alarme") || norm.contains("alarm") || norm.contains("despertad")) -> "alarm_cancel"
        alarmQuery(norm) != null -> "alarm"
        dynamicQuery(norm) != null -> "dynq"
        relaunchQuery(norm) -> "relaunch"
        decadeQuery(norm) != null -> "decade"
        playCountQuery(norm) -> "playcount"
        countMatch(norm) -> "count"
        dailySetMatch(norm) -> "daily_set"
        memorySave(norm) -> "memory_save"
        memoryRecall(norm) -> "memory_recall"
        moodStateMatch(norm) != null -> "mood"
        moodWildMatch(norm) -> "mood_wild"
        relaxMatch(norm) -> "relax"
        sleepMatch(norm) -> "sleep"
        monthFavsMatch(norm) -> "month_favs"
        norm.contains("repete essa") || norm.contains("repete a musica") ||
            norm.contains("repetir essa") || norm.contains("repita essa") -> "repeat"
        onlyArtist(norm) != null -> "only"
        mixArtist(norm) != null -> "mixwith"
        norm.contains("mix") || norm.contains("mistura") || norm.contains("mixa") -> "mix"
        // F2 · Vídeo por voz. Fica ACIMA de skip/next/prev/pause/play de propósito: "volta",
        // "pausa" e "continua" são palavras de música muito mais usadas, e um comando de
        // vídeo que chega depois nunca seria alcançado. O [videoWord] é o que impede o
        // contrário — roubar a música quando ela está tocando.
        // `video_play` ANTES de `video_open`: "continua o filme" retoma, não abre tela.
        // "toca" também é o play da música (mais abaixo), então o `videoWord` é o que
        // separa os dois.
        // `video_by_name` ANTES de video_play/video_open: "toca o filme Matrix" tem nome e
        // precisa achar na biblioteca/histórico; "toca o filme" sem nome continua retomando.
        // O [videoQuery] só devolve algo quando sobra texto depois do verbo+artigo+filme.

        // Fila universal: reordenação por voz. Fica ANTES do bloco de vídeo de propósito:
        // "joga o vídeo **para** o fim" contém "para", que a [videoPauseMatch] leria como
        // pausa. Verbo de mover + "fim/final" é sinal específico o bastante para não roubar
        // "volta pro filme" nem "toca pra malhar".
        // Histórico por tipo antes do bloco de vídeo: "o que já tocou de vídeo" tem a palavra
        // "vídeo", e o [videoQuery]/[videoOpenMatch] a leria como comando de vídeo.
        // Download por voz antes do bloco de vídeo: "baixa esse episódio" tem "episodio",
        // que o [videoWord] leria como "toca o episódio". "limpa o que tá ocupando espaço"
        // tem "apaga"/"memoria", que os ramos de delete de música e de pendrive pegariam.
        downloadQuery(norm) -> "download_episode"
        downloadVideoQuery(norm) -> "download_video"
        cleanQuery(norm) -> "clean_space"
        neverPlayedQuery(norm) -> "never_played"
        historyQuery(norm) != null -> "queue_history"
        moveToEndQuery(norm) != null -> "queue_move"


        videoQuery(norm) != null -> "video_by_name"
        // Próximo/anterior antes de video_play: "toca o próximo filme" contém "toca" e
        // seria retomado como play em vez de avançar.
        videoNextMatch(norm) -> "video_next"
        videoPrevMatch(norm) -> "video_prev"
        videoPlayMatch(norm) -> "video_play"
        videoOpenMatch(norm) -> "video_open"
        videoBackMatch(norm) -> "video_back"
        videoPauseMatch(norm) -> "video_pause"
        // Dedicatória bem acima de skip/next/prev/pause: "dedica a próxima pra Ana"
        // contém "próxima" e era roubada pelo "next", que trocava a música em vez de
        // só anotar a dedicatória. "dedica essa" também contém "essa" (info).
        dedicateMatch(norm) -> "dedicate"
        norm.contains("odia") || norm.contains("odeio") || norm.contains("nao gostei") -> "dislike"
        norm.contains("pula") || norm.contains("pular") || norm.contains("pule") ||
            norm.contains("skip") -> "skip"
        norm.contains("proximo") || norm.contains("proxima") ||
            norm.contains("passa") || norm.contains("avanc") -> "next"
        resumeMatch(norm) -> "resume"
        playedYesterdayMatch(norm) -> "yesterday"
        norm.contains("anterior") || norm.contains("volta") || norm.contains("voltar") -> "prev"
        norm.contains("pausa") || norm.contains("pausar") || norm.contains("parar") ||
            norm.contains("pare") || norm.contains("stop") ||
            norm == "para" || norm.endsWith("para") ||
            norm.contains("para a musica") || norm.contains("para o som") ||
            norm.contains("para de tocar") || norm.contains("para agora") -> "pause"
        norm.contains("toca") || norm.contains("toque") || norm.contains("continua") -> "play"
        norm.contains("favorit") || norm.contains("curti") || norm.contains("gostei") ||
            norm.contains("amei") -> "fav"
        norm.contains("reconhec") || norm.contains("identif") || norm.contains("que musica") ||
            norm.contains("o que esta") || norm.contains("o que ta") -> "recognize"
        norm.contains("visualizador") || norm.contains("visualize") || norm.contains("barrinhas") ||
            norm.contains("barras de") || norm.contains("visualizer") -> "visualizer"
        norm.contains("skin") || norm.contains("tema") ||
            norm.contains("shader") || norm.contains("fundo") || norm.contains("efeito visual") ||
            norm.contains("aurora") || norm.contains("particula") || norm.contains("neon") -> "skin"
        norm.contains("karaoke") || norm.contains("karoke") || norm.contains("sem vocal") ||
            norm.contains("tira o vocal") || norm.contains("instrumental") -> "karaoke"
        norm.contains("stem") || norm.contains("separ") -> "stems"
        norm.contains("buscar") || norm.contains("busca") || norm.contains("novidade") ||
            norm.contains("importar") || norm.contains("escanear") || norm.contains("scan") -> "scan"
        norm.contains("repetid") || norm.contains("repitid") || norm.contains("repeti") ||
            norm.contains("duplic") || norm.contains("copias") || norm.contains("iguais") -> "duplicates"
        norm.contains("pendrive") || norm.contains("pendr") || norm.contains("pen drive") ||
            norm.contains("pen-drive") || norm.contains("pen d") || norm.contains("cartao") ||
            norm.contains("usb") || norm.contains("memoria") -> "pendrive"
        norm.contains("confirm") || affirm(norm) || norm == "pode" ||
            norm.contains("pode apagar") || norm.contains("pode excluir") ||
            norm.contains("pode deleta") -> "confirm"
        norm.contains("cancel") || norm.contains("esquece") || norm == "nao" -> "cancel"
        norm.contains("delet") || norm.contains("apag") || norm.contains("exclui") ||
            norm.contains("remove") -> "delete"
        norm.contains("qual") || norm.contains("essa") || norm.contains("tocando") -> "info"
        norm.contains("suger") || norm.contains("sugest") || norm.contains("recomend") ||
            norm.contains("indica uma") || norm.contains("o que voce tocaria") ||
            norm.contains("o que vc tocaria") -> "suggest"
        norm.contains("quem e voce") || norm.contains("quem e vc") || norm.contains("quem voce e") ||
            norm.contains("se apresenta") || norm.contains("se apresente") || norm.contains("conte sua historia") ||
            norm.contains("conta sua historia") || norm.contains("fale de voce") || norm.contains("fala de voce") ||
            norm.contains("o que voce faz") || norm.contains("voce e quem") ||
            norm.contains("como voce nasceu") || norm.contains("sua identidade") -> "identity"
        norm.contains("obrigad") || norm.contains("valeu") -> "thanks"
        norm.contains("oi") || norm.contains("ola") -> "hello"
        else -> null
    }
}
