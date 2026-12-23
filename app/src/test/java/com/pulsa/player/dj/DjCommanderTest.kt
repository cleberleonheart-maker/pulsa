package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DjCommanderTest {

    @Test
    fun norm_removes_accents() {
        assertEquals(
            "campeira sertanejo parana coracao",
            DjCommander.norm("Campeira Sertanejo Paraná Coração")
        )
    }

    @Test
    fun action_pause_explicit_phrases() {
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, para a musica")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, para o som")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("pausa")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, pare")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("para")))
    }

    @Test
    fun action_preposition_para_does_not_pause() {
        assertEquals("suggest", DjCommander.action(DjCommander.norm("virgin, manda uma sugestao para mim")))
        assertEquals("scan", DjCommander.action(DjCommander.norm("virgin, busca para mim")))
        assertNull(DjCommander.action(DjCommander.norm("virgin, o que voce faria para melhorar hoje")))
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("virgin, o que voce faria para animar")))
    }

    @Test
    fun action_volume_is_not_prev() {
        assertNull(DjCommander.action(DjCommander.norm("virgin, aumenta o volume")))
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta")))
    }

    @Test
    fun action_confirm_beats_delete() {
        assertEquals("confirm", DjCommander.action(DjCommander.norm("pode apagar")))
        assertEquals("confirm", DjCommander.action(DjCommander.norm("sim")))
        assertEquals("delete", DjCommander.action(DjCommander.norm("apaga essa musica")))
    }

    @Test
    fun action_never_played_clean() {
        assertEquals("never_played", DjCommander.action(DjCommander.norm("apaga as musicas que eu nunca ouvi")))
        assertEquals("never_played", DjCommander.action(DjCommander.norm("limpa as que eu nunca toquei")))
        assertEquals("never_played", DjCommander.action(DjCommander.norm("quais musicas eu nunca escutei")))
        // Pedir música nova contém "nunca ouvi", mas não é limpeza: continua tocando.
        assertEquals("play", DjCommander.action(DjCommander.norm("toca uma musica que eu nunca ouvi")))
        // O delete comum não casa com a marca de "nunca tocou".
        assertEquals("delete", DjCommander.action(DjCommander.norm("apaga essa musica")))
    }

    @Test
    fun action_interval_timer() {
        val spec = DjCommander.intervalQuery(DjCommander.norm("cronometra 3 rounds de 1 min com chuva"))
        assertNotNull(spec)
        assertEquals(3, spec!!.rounds)
        assertEquals(60, spec.seconds)
        assertEquals("rain", spec.ambient)
        assertEquals("interval", DjCommander.action(DjCommander.norm("cronometra 3 rounds de 1 min com chuva")))
        // Sem números: 4 rounds de 1 min.
        val def = DjCommander.intervalQuery(DjCommander.norm("virgin, cronometro"))
        assertEquals(4, def!!.rounds)
        assertEquals(60, def.seconds)
        assertNull(def.ambient)
        // "intervalo" só dispara com duração explícita, para não roubar frases comuns.
        assertNull(DjCommander.intervalQuery(DjCommander.norm("no intervalo dessa musica")))
        assertEquals("interval", DjCommander.action(DjCommander.norm("cronometra 2 rounds de 30 segundos")))
    }

    @Test
    fun action_interval_cancel() {
        assertEquals("interval_cancel", DjCommander.action(DjCommander.norm("cancela o treino")))
        assertEquals("interval_cancel", DjCommander.action(DjCommander.norm("para o cronometro")))
        assertNull(DjCommander.intervalQuery(DjCommander.norm("cancela o treino")))
    }

    @Test
    fun action_quiz() {
        assertEquals("quiz", DjCommander.action(DjCommander.norm("quiz")))
        assertEquals("quiz", DjCommander.action(DjCommander.norm("virgin, vamos brincar")))
        assertEquals("quiz", DjCommander.action(DjCommander.norm("adivinha quantas musicas eu ja toquei")))
    }

    @Test
    fun spoken_number_parsing() {
        assertEquals(7, DjCommander.spokenNumber(DjCommander.norm("sete")))
        assertEquals(21, DjCommander.spokenNumber(DjCommander.norm("vinte e um")))
        assertEquals(42, DjCommander.spokenNumber(DjCommander.norm("acho que 42")))
        assertEquals(0, DjCommander.spokenNumber(DjCommander.norm("zero")))
        assertNull(DjCommander.spokenNumber(DjCommander.norm("nada")))
    }

    @Test
    fun action_chapter_navigation() {
        // Antes do skip/next genérico: "pula o capítulo" não é pulo de faixa.
        assertEquals("chapter", DjCommander.action(DjCommander.norm("pula o capitulo")))
        assertEquals("chapter", DjCommander.action(DjCommander.norm("proximo capitulo")))
        val next = DjCommander.chapterQuery(DjCommander.norm("proximo capitulo"))
        assertEquals("next", next!!.mode)
        assertNull(next.index)
        // Numeração explícita vira "go" (1-based).
        val go = DjCommander.chapterQuery(DjCommander.norm("pula pro capitulo 3"))
        assertEquals("go", go!!.mode)
        assertEquals(3, go.index)
        // "volta um capítulo" retrocede.
        assertEquals("prev", DjCommander.chapterQuery(DjCommander.norm("volta um capitulo"))!!.mode)
        assertEquals("list", DjCommander.chapterQuery(DjCommander.norm("lista os capitulos"))!!.mode)
        // Sem a palavra capítulo, não é comando de capítulo.
        assertNull(DjCommander.chapterQuery(DjCommander.norm("pula essa musica")))
        assertEquals("skip", DjCommander.action(DjCommander.norm("pula essa musica")))
    }

    @Test
    fun action_basic_navigation() {
        assertEquals("next", DjCommander.action(DjCommander.norm("proxima")))
        assertEquals("skip", DjCommander.action(DjCommander.norm("pula")))
        assertEquals("play", DjCommander.action(DjCommander.norm("toca")))
        assertEquals("hello", DjCommander.action(DjCommander.norm("oi")))
    }

    @Test
    fun action_resume_beats_prev_and_play() {
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, volta pra musica")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, volta a tocar")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, continua de onde parou")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, retoma a musica")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, recomeca a musica")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, de onde eu parei")))
    }

    @Test
    fun action_volta_alone_still_prev() {
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta")))
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta a anterior")))
    }

    @Test
    fun action_video_open() {
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, mostra o video")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, abre o video")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, volta pro filme")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, abre o episodio")))
    }

    @Test
    fun action_video_play() {
        // "continua"/"retoma"/"toca" RETOMAM, não abrem tela: `showPlaying` chama
        // `startActivity`, que do fundo o Android 10+ bloqueia, então abrir a tela ao
        // fundo só produzia a resposta "Abrindo X" sem abrir nada.
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, continua o filme")))
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, retoma o filme")))
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, toca o filme")))
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, continua o video")))
        // Acento: só bate depois do `norm`.
        assertEquals("video_play", DjCommander.action(DjCommander.norm("Virgin, continua o vídeo")))
        // "continua" sem citar o que é continua sendo o play da música.
        assertEquals("play", DjCommander.action(DjCommander.norm("virgin, continua")))
    }

    @Test
    fun action_video_next_prev() {
        assertEquals("video_next", DjCommander.action(DjCommander.norm("virgin, proximo filme")))
        assertEquals("video_next", DjCommander.action(DjCommander.norm("virgin, próximo vídeo")))
        // "toca" não pode transformar o pedido em play/retomada.
        assertEquals("video_next", DjCommander.action(DjCommander.norm("virgin, toca o proximo filme")))
        assertEquals("video_next", DjCommander.action(DjCommander.norm("virgin, avanca o episodio")))
        assertEquals("video_prev", DjCommander.action(DjCommander.norm("virgin, anterior filme")))
        assertEquals("video_prev", DjCommander.action(DjCommander.norm("virgin, toca o filme anterior")))
        // O "próximo filme" não pode ser confundido com nome de vídeo na busca.
        assertNull(DjCommander.videoQuery(DjCommander.norm("virgin, toca o proximo filme")))
        // Música continua no comando genérico.
        assertEquals("next", DjCommander.action(DjCommander.norm("virgin, proxima musica")))
        assertEquals("next", DjCommander.action(DjCommander.norm("virgin, proximo")))
        // "pula o filme" continua sendo skip (com aprendizado), não next.
        assertEquals("skip", DjCommander.action(DjCommander.norm("virgin, pula o filme")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, volta pro filme")))
    }

    @Test
    fun action_video_by_name() {
        // Com nome depois do verbo+artigo+palavra de vídeo, vira busca na biblioteca/histórico
        // em vez de retomar o que já está tocando.
        assertEquals("video_by_name", DjCommander.action(DjCommander.norm("virgin, toca o filme matrix")))
        assertEquals("video_by_name", DjCommander.action(DjCommander.norm("virgin, abre o filme matrix reloaded")))
        assertEquals("video_by_name", DjCommander.action(DjCommander.norm("virgin, mostra o video do show")))
        // Sem nome sobra retomar/abrir: a palavra de vídeo sozinha não é um nome.
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, toca o filme")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, mostra o video")))
    }

    @Test
    fun videoQuery_extrai_o_nome() {
        assertEquals("matrix", DjCommander.videoQuery(DjCommander.norm("virgin, toca o filme matrix")))
        assertEquals(
            "matrix reloaded",
            DjCommander.videoQuery(DjCommander.norm("virgin, abre o filme matrix reloaded"))
        )
        assertNull(DjCommander.videoQuery(DjCommander.norm("virgin, toca o filme")))
        assertNull(DjCommander.videoQuery(DjCommander.norm("virgin, pausa o filme")))
        assertNull(DjCommander.videoQuery(DjCommander.norm("virgin, pausa a musica")))
    }

    @Test
    fun action_video_back() {
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta 30 segundos do filme")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta pra tras no video")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, recua o filme")))
        // Acento: "vídeo" só bate depois do `norm`.
        assertEquals("video_back", DjCommander.action(DjCommander.norm("Virgin, volta o vídeo")))
    }

    @Test
    fun video_back_sem_citar_o_filme() {
        // "atrás" não é palavra de comando de música, então "manda pra trás" não precisa
        // dizer o nome do vídeo para não cair em prev pelo "volta" genérico.
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, manda pra tras")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, manda pra trás")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta pra tras")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta atras")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta para tras")))
        // Limite conhecido, e é o teste que trava ele: "volta 30 segundos" sem citar o que é
        // fica com a música, porque "volta" puro é trilha anterior. Só a palavra de
        // direção ("atrás") dispensa citar o filme; número de segundos não.
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta 30 segundos")))
        // Abrir a tela continua funcionando sem citar o que abrir: "volta pro filme" e
        // "volta pra trás" só se separam pela palavra de direção.
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, volta pro filme")))
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, volta ao video")))
    }

    @Test
    fun action_video_pause() {
        assertEquals("video_pause", DjCommander.action(DjCommander.norm("virgin, pausa o filme")))
        assertEquals("video_pause", DjCommander.action(DjCommander.norm("virgin, para o video")))
    }

    @Test
    fun action_queue_move() {
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, joga o video pro fim")))
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, manda o episodio pro fim da fila")))
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, bota essa musica por ultimo")))
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, coloca essa no final da fila")))
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, move to the end da fila")))
        // Rádio e stream também são reordenáveis: a fila é universal, e antes eles caíam
        // no caso "qualquer" — que movia o item que estava tocando, não o pedido.
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, joga a radio pro fim")))
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, manda o stream pro fim da fila")))
    }

    @Test
    fun action_queue_move_beats_video_pause_and_play() {
        // O "para" de "joga o vídeo **para** o fim" não é pausa: a reordenação vem antes.
        assertEquals("queue_move", DjCommander.action(DjCommander.norm("virgin, joga o video para o fim")))
        // Sem verbo de mover, o sinal de fim sozinho não é reordenação — cai no resto.
        assertNull(DjCommander.action(DjCommander.norm("virgin, pro fim")))
        // "volta pro filme" continua abrindo o vídeo, não virando reordenação.
        assertEquals("video_open", DjCommander.action(DjCommander.norm("virgin, volta pro filme")))
    }

    @Test
    fun queue_move_query_tipo() {
        val video = DjCommander.moveToEndQuery(DjCommander.norm("joga o video pro fim"))
        assertNotNull(video)
        assertEquals(Kinds.VIDEO, video!!.kind)
        val episodio = DjCommander.moveToEndQuery(DjCommander.norm("manda o episodio pro fim da fila"))
        assertEquals(Kinds.PODCAST, episodio!!.kind)
        val radio = DjCommander.moveToEndQuery(DjCommander.norm("joga a radio pro fim"))
        assertEquals(Kinds.RADIO, radio!!.kind)
        val estacao = DjCommander.moveToEndQuery(DjCommander.norm("manda a estacao pro final da fila"))
        assertEquals(Kinds.RADIO, estacao!!.kind)
        val stream = DjCommander.moveToEndQuery(DjCommander.norm("bota o stream no fim da fila"))
        assertEquals(Kinds.STREAM, stream!!.kind)
        val generico = DjCommander.moveToEndQuery(DjCommander.norm("coloca essa no final da fila"))
        assertNull(generico!!.kind)
        assertTrue(generico.any)
        assertNull(DjCommander.moveToEndQuery("fim do video"))
    }

    @Test
    fun action_queue_history() {
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, o que ja toceu de video hoje")))
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, quais podcasts tocaram hoje")))
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, o que ja passou hoje")))
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, o que tocou de musica")))
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, what played today")))
        // Rádio e stream entram no histórico por tipo como os outros.
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, o que ja toceu de radio hoje")))
        assertEquals("queue_history", DjCommander.action(DjCommander.norm("virgin, o que ja toceu de stream hoje")))
    }

    @Test
    fun history_query_tipo() {
        assertEquals("video", DjCommander.historyQuery(DjCommander.norm("o que ja toceu de video hoje")))
        assertEquals("video", DjCommander.historyQuery(DjCommander.norm("o que toceu de filme")))
        assertEquals("podcast", DjCommander.historyQuery(DjCommander.norm("quais podcasts tocaram hoje")))
        assertEquals("music", DjCommander.historyQuery(DjCommander.norm("o que toceu de musica")))
        assertEquals("radio", DjCommander.historyQuery(DjCommander.norm("o que toceu de radio")))
        assertEquals("stream", DjCommander.historyQuery(DjCommander.norm("o que toceu de stream")))
        assertEquals("all", DjCommander.historyQuery(DjCommander.norm("o que ja passou hoje")))
        assertNull(DjCommander.historyQuery(DjCommander.norm("toca uma musica")))
        assertNull(DjCommander.historyQuery(DjCommander.norm("virgin, o que voce acha disso")))
    }

    @Test
    fun history_query_dia_de_ontem() {
        // O sinal "o que tocou" serve aos dois dias: sem o dia, a Virgin responderia o
        // histórico de **hoje** para uma pergunta sobre ontem.
        assertEquals(-1, DjCommander.historyDayOffset(DjCommander.norm("o que tocou ontem")))
        assertEquals(-1, DjCommander.historyDayOffset(DjCommander.norm("what played yesterday")))
        assertEquals(-1, DjCommander.historyDayOffset(DjCommander.norm("que sonaron ayer")))
        assertEquals(0, DjCommander.historyDayOffset(DjCommander.norm("o que tocou hoje")))
        assertEquals(0, DjCommander.historyDayOffset(DjCommander.norm("quais podcasts tocaram")))
    }

    @Test
    fun history_query_nao_rouba_yesterday() {
        // "o que toquei"/"toquei ontem" é o yesterday, com "toquei" (1ª pessoa); o histórico
        // usa "tocou"/"tocar". Misturar faria "o que toquei ontem" cair no histórico de hoje.
        assertEquals("yesterday", DjCommander.action(DjCommander.norm("virgin, o que toquei ontem")))
        assertEquals("yesterday", DjCommander.action(DjCommander.norm("virgin, que toquei ontem")))
    }


    @Test
    fun action_download_episode() {
        // F4 · download por voz: verbo de baixar + alvo de episódio/podcast.
        assertEquals("download_episode", DjCommander.action(DjCommander.norm("virgin, baixa esse episodio pra ouvir no carro")))
        assertEquals("download_episode", DjCommander.action(DjCommander.norm("virgi, baixar o episodio novo")))
        assertEquals("download_episode", DjCommander.action(DjCommander.norm("virgin, baixa esse podcast")))
        assertEquals("download_episode", DjCommander.action(DjCommander.norm("virgi, baixe o episodio")))
    }

    @Test
    fun download_query_sem_episodio_nao_e_download() {
        // Verbo sozinho não basta: "baixa essa música X" não é este comando, e o alvo sem
        // verbo ("o episódio" com toca/abre) continua sendo play/vídeo.
        assertFalse(DjCommander.downloadQuery(DjCommander.norm("baixa essa musica")))
        assertFalse(DjCommander.downloadQuery(DjCommander.norm("episodio novo do carro")))
        // O bloco de vídeo continua em pé: "toca o episodio" sem nome vira video_play
        // (retoma), não download.
        assertEquals("video_play", DjCommander.action(DjCommander.norm("virgin, toca o episodio")))
    }

    @Test
    fun action_download_video() {
        assertEquals("download_video", DjCommander.action(DjCommander.norm("virgin, baixa esse video")))
        assertEquals("download_video", DjCommander.action(DjCommander.norm("virgi, baixa o filme")))
        assertEquals("download_video", DjCommander.action(DjCommander.norm("virgin, baixar o video")))
        assertEquals(
            "download_episode",
            DjCommander.action(DjCommander.norm("virgin, baixa esse episodio em video"))
        )
        assertFalse(DjCommander.downloadVideoQuery(DjCommander.norm("baixa essa musica")))
        assertFalse(DjCommander.downloadVideoQuery(DjCommander.norm("toca o filme")))
    }

    @Test
    fun action_clean_space() {
        // F4 · limpeza por voz: frases fixas, porque "limpa"/"apaga"/"memoria" sozinhos
        // pertencem a outros ramos (limpar meme, delete de música, pendrive).
        assertEquals("clean_space", DjCommander.action(DjCommander.norm("virgin, limpa o que ta ocupando espaco")))
        assertEquals("clean_space", DjCommander.action(DjCommander.norm("virgi, libera espaco")))
        assertEquals("clean_space", DjCommander.action(DjCommander.norm("virgin, limpa os downloads")))
        assertEquals("clean_space", DjCommander.action(DjCommander.norm("virgin, apaga os downloads")))
        assertEquals("clean_space", DjCommander.action(DjCommander.norm("virgi, clean up space")))
        // Nada de roubar: apagar a música continua sendo delete, a memória continua pendrive.
        assertEquals("delete", DjCommander.action(DjCommander.norm("virgin, apaga essa musica")))
        assertEquals("pendrive", DjCommander.action(DjCommander.norm("virgin, le memoria usb")))
    }

    @Test


    fun video_back_sem_video_cai_em_prev_no_handler() {
        // O parser devolve `video_back` para a palavra de direção sozinha, e quem desvia
        // para a faixa anterior é o handler (`virgVideoBack`), que é quem sabe o que está
        // tocando. Este teste trava essa divisão: o fallback está em
        // MainVirgin/DjSession, não no DjCommander.
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, volta atras da musica")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, para tras")))
        assertEquals("video_back", DjCommander.action(DjCommander.norm("virgin, deixa pra tras")))
    }

    @Test
    fun video_nao_rouba_comando_da_musica() {
        // O gate `videoWord` é o que impede "volta"/"pausa"/"continua" de virarem comando
        // de vídeo no meio de uma música — a Virgin falaria de vídeo sem existir vídeo.
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta")))
        assertEquals("prev", DjCommander.action(DjCommander.norm("virgin, volta a anterior")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, pausa")))
        assertEquals("play", DjCommander.action(DjCommander.norm("virgin, continua")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, volta pra musica")))
        assertEquals("resume", DjCommander.action(DjCommander.norm("virgin, retoma a musica")))
        // "pula" no vídeo continua sendo skip, não retrocesso: sem palavra de trás, é pulo.
        assertEquals("skip", DjCommander.action(DjCommander.norm("virgin, pula o filme")))
    }

    @Test
    fun ambient_volume_up() {
        assertEquals(true, DjCommander.ambientVolume(DjCommander.norm("virgin, chuva mais alta"))?.up)
        assertEquals(true, DjCommander.ambientVolume(DjCommander.norm("aumenta a chuva"))?.up)
        assertEquals(true, DjCommander.ambientVolume(DjCommander.norm("virgin, deixa o oceano mais alto"))?.up)
        assertEquals("ambient_vol", DjCommander.action(DjCommander.norm("virgin, chuva mais alta")))
    }

    @Test
    fun ambient_volume_down() {
        assertEquals(false, DjCommander.ambientVolume(DjCommander.norm("virgin, abaixa o oceano"))?.up)
        assertEquals(false, DjCommander.ambientVolume(DjCommander.norm("ambiente mais baixo"))?.up)
        assertEquals("ambient_vol", DjCommander.action(DjCommander.norm("virgin, fogueira mais baixa")))
    }

    @Test
    fun ambient_volume_not_triggered() {
        assertNull(DjCommander.ambientVolume(DjCommander.norm("virgin, aumenta o volume")))
        assertNull(DjCommander.ambientVolume(DjCommander.norm("virgin, toca chuva")))
        assertNull(DjCommander.ambientVolume(DjCommander.norm("virgin, tudo mais alto que isso")))
    }

    @Test
    fun dynq_genre_and_age() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("virgin, toca rock que nao toco ha 2 meses"))
        assertNotNull(q)
        assertEquals(listOf("rock"), q!!.genres)
        assertEquals(Integer.valueOf(60), q.maxAgeDays)
    }

    @Test
    fun dynq_default_age_when_nao_toco() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("toca sertanejo que nao toco"))
        assertNotNull(q)
        assertEquals(Integer.valueOf(30), q!!.maxAgeDays)
    }

    @Test
    fun dynq_plays_less_than() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("virgin, monta uma fila de pagode que toquei menos de 5 vezes"))
        assertNotNull(q)
        assertEquals(listOf("pagode"), q!!.genres)
        assertEquals(Integer.valueOf(5), q.playsLessThan)
    }

    @Test
    fun dynq_skips_less_than() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("toca as que pulei menos de 3 vezes"))
        assertNotNull(q)
        assertEquals(Integer.valueOf(3), q!!.skipsLessThan)
    }

    @Test
    fun dynq_favorites_only() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("minhas favoritas de samba"))
        assertNotNull(q)
        assertEquals(true, q!!.favoritesOnly)
        assertEquals(listOf("samba"), q.genres)
    }

    @Test
    fun dynq_single_genre_word() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("rock"))
        assertNotNull(q)
        assertEquals(listOf("rock"), q!!.genres)
    }

    @Test
    fun dynq_pop_rock_dedupes_pop() {
        val q = DjCommander.dynamicQuery(DjCommander.norm("toca pop rock"))
        assertNotNull(q)
        assertEquals(listOf("pop rock"), q!!.genres)
    }

    @Test
    fun dynq_not_triggered_without_intent() {
        assertNull(DjCommander.dynamicQuery(DjCommander.norm("virgin bomba rock na festa")))
        assertNull(DjCommander.dynamicQuery(DjCommander.norm("qual musica esta tocando")))
        assertNull(DjCommander.dynamicQuery(DjCommander.norm("curti essa")))
    }

    @Test
    fun dyng_action_beats_mix_and_skip() {
        assertEquals("dynq", DjCommander.action(DjCommander.norm("monta um mix de rock que nao ouco")))
        assertEquals("dynq", DjCommander.action(DjCommander.norm("toca as que pulei menos de 3 vezes")))
        assertEquals("mix", DjCommander.action(DjCommander.norm("virgin, um mix")))
    }

    @Test
    fun dynq_genre_match() {
        assertEquals(true, DjCommander.matchesGenre("Rock", "rock"))
        assertEquals(true, DjCommander.matchesGenre("Pop Rock", "rock"))
        assertEquals(true, DjCommander.matchesGenre("Hip-Hop", "hip hop"))
        assertEquals(false, DjCommander.matchesGenre(null, "rock"))
        assertEquals(false, DjCommander.matchesGenre("Jazz", "rock"))
    }

    @Test
    fun decade_two_digits() {
        assertEquals(Integer.valueOf(1980), DjCommander.decadeQuery(DjCommander.norm("virgin, toca anos 80")))
        assertEquals(Integer.valueOf(1990), DjCommander.decadeQuery(DjCommander.norm("decada de 90")))
        assertEquals(Integer.valueOf(1970), DjCommander.decadeQuery(DjCommander.norm("anos 70")))
        assertEquals(Integer.valueOf(1980), DjCommander.decadeQuery(DjCommander.norm("anos 80s")))
    }

    @Test
    fun decade_spoken_words() {
        assertEquals(Integer.valueOf(1980), DjCommander.decadeQuery(DjCommander.norm("virgin, toca anos oitenta")))
        assertEquals(Integer.valueOf(1990), DjCommander.decadeQuery(DjCommander.norm("toca decada de noventa")))
    }

    @Test
    fun decade_four_digits() {
        assertEquals(Integer.valueOf(2000), DjCommander.decadeQuery(DjCommander.norm("virgin, toca anos 2000")))
    }

    @Test
    fun decade_not_triggered_on_unrelated_dates() {
        assertNull(DjCommander.decadeQuery(DjCommander.norm("virgin, a musica daqueles anos")))
        assertNull(DjCommander.decadeQuery(DjCommander.norm("virgin, qual musica esta tocando")))
    }

    @Test
    fun decade_action() {
        assertEquals("decade", DjCommander.action(DjCommander.norm("virgin, toca anos 80")))
        assertEquals("decade", DjCommander.action(DjCommander.norm("virgin, toca decada de 90")))
    }

    @Test
    fun scene_query_maps_presets() {
        assertEquals(DjCommander.SCENE_MALHAR, DjCommander.sceneQuery(DjCommander.norm("virgin, toca pra malhar")))
        assertEquals(DjCommander.SCENE_MALHAR, DjCommander.sceneQuery(DjCommander.norm("ativa o modo treino")))
        assertEquals(DjCommander.SCENE_ESTUDAR, DjCommander.sceneQuery(DjCommander.norm("virgin, toca pra estudar")))
        assertEquals(DjCommander.SCENE_VIAJAR, DjCommander.sceneQuery(DjCommander.norm("radio de estrada para viajar")))
        assertEquals(DjCommander.SCENE_DIRIGIR, DjCommander.sceneQuery(DjCommander.norm("virgin, toca pra dirigir")))
        assertEquals(DjCommander.SCENE_DIRIGIR, DjCommander.sceneQuery(DjCommander.norm("modo drive")))
    }

    @Test
    fun scene_not_triggered_without_intent() {
        assertNull(DjCommander.sceneQuery(DjCommander.norm("vou malhar mais tarde")))
        assertNull(DjCommander.sceneQuery(DjCommander.norm("estudo muito")))
    }

    @Test
    fun scene_action_beats_play() {
        assertEquals("scene", DjCommander.action(DjCommander.norm("virgin, toca pra malhar")))
        assertEquals("scene", DjCommander.action(DjCommander.norm("virgin, toca pra estudar")))
        assertEquals("play", DjCommander.action(DjCommander.norm("virgin, toca")))
    }

    @Test
    fun weekly_summary_phrases() {
        assertEquals("weekly", DjCommander.action(DjCommander.norm("virgin, resumo da minha semana")))
        assertEquals("weekly", DjCommander.action(DjCommander.norm("virgin, o que ouvi essa semana")))
        assertEquals("weekly", DjCommander.action(DjCommander.norm("o que eu ouvi essa semana")))
        assertEquals("weekly", DjCommander.action(DjCommander.norm("como foi minha semana")))
    }

    @Test
    fun weekly_not_triggered_by_dynq_weeks() {
        assertEquals("dynq", DjCommander.action(DjCommander.norm("virgin, toca rock que nao toco ha 2 semanas")))
    }

    @Test
    fun alarm_query_digits() {
        val a = DjCommander.alarmQuery(DjCommander.norm("virgin, me acorda as 7h"))
        assertEquals(7, a!!.hour)
        assertEquals(0, a.minute)
        assertNull(a.ambient)
        val b = DjCommander.alarmQuery(DjCommander.norm("virgin, me acorda as 7:30 com chuva"))
        assertEquals(7, b!!.hour)
        assertEquals(30, b.minute)
        assertEquals("rain", b.ambient)
        val c = DjCommander.alarmQuery(DjCommander.norm("acorda as 9 horas da noite"))
        assertEquals(21, c!!.hour)
    }

    @Test
    fun alarm_query_spoken_words() {
        val a = DjCommander.alarmQuery(DjCommander.norm("virgin, acorda as sete e meia com trovoada"))
        assertEquals(7, a!!.hour)
        assertEquals(30, a.minute)
        assertEquals("storm", a.ambient)
    }

    @Test
    fun alarm_not_triggered_without_time() {
        assertNull(DjCommander.alarmQuery(DjCommander.norm("virgin, como foi a noite")))
        assertNull(DjCommander.alarmQuery(DjCommander.norm("que horas sao")))
    }

    @Test
    fun alarm_gentle_flag() {
        assertEquals(true, DjCommander.alarmQuery(DjCommander.norm("me acorda as 7h suave"))!!.gentle)
        assertEquals(
            true,
            DjCommander.alarmQuery(DjCommander.norm("despertador progressivo as 6h"))!!.gentle
        )
        assertEquals(
            false,
            DjCommander.alarmQuery(DjCommander.norm("me acorda as 7h de uma vez"))!!.gentle
        )
        assertNull(DjCommander.alarmQuery(DjCommander.norm("me acorda as 7h"))!!.gentle)
    }

    @Test
    fun alarm_action() {
        assertEquals("alarm", DjCommander.action(DjCommander.norm("virgin, me acorda as 6h")))
        assertEquals("alarm_cancel", DjCommander.action(DjCommander.norm("virgin, cancela o alarme")))
        assertEquals("alarm_cancel", DjCommander.action(DjCommander.norm("desliga o despertador")))
    }

    @Test
    fun sleep_timer_parsing() {
        assertEquals(20, DjCommander.sleepTimerQuery(DjCommander.norm("virgin, para em 20 min")))
        assertEquals(45, DjCommander.sleepTimerQuery(DjCommander.norm("para em 45 minutos")))
        assertEquals(120, DjCommander.sleepTimerQuery(DjCommander.norm("parar em 2 horas")))
        assertEquals(30, DjCommander.sleepTimerQuery(DjCommander.norm("pausa em meia hora")))
    }

    @Test
    fun sleep_timer_not_confused_with_pause() {
        assertEquals("sleeptimer", DjCommander.action(DjCommander.norm("virgin, para em 20 min")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, para a musica")))
        assertEquals("pause", DjCommander.action(DjCommander.norm("virgin, para")))
    }

    @Test
    fun playlist_create_action() {
        assertEquals(
            "playlist_new",
            DjCommander.action(DjCommander.norm("virgin, cria uma playlist chamada batidinhas"))
        )
        assertEquals(
            "playlist_new",
            DjCommander.action(DjCommander.norm("virgin, faz uma nova playlist pra carro"))
        )
        assertEquals(
            "playlist_new",
            DjCommander.action(DjCommander.norm("virgin, cria a playlist"))
        )
    }

    @Test
    fun playlist_create_extracts_name() {
        assertEquals(
            "batidinhas",
            DjCommander.playlistName(DjCommander.norm("cria uma playlist chamada batidinhas"))
        )
        assertEquals(
            "pra carro",
            DjCommander.playlistName(DjCommander.norm("faz uma nova playlist pra carro"))
        )
        assertEquals(
            "minha lista boa",
            DjCommander.playlistName(
                DjCommander.norm("cria a playlist de minha lista boa, por favor")
            )
        )
        assertEquals(
            "foco",
            DjCommander.playlistName(DjCommander.norm("create a playlist called foco"))
        )
    }

    @Test
    fun playlist_play_action() {
        assertEquals(
            "playlist_play",
            DjCommander.action(DjCommander.norm("virgin, toca a playlist batidinhas"))
        )
        assertEquals(
            "playlist_play",
            DjCommander.action(DjCommander.norm("virgin, abre minha playlist de foco"))
        )
        assertEquals(
            "batidinhas",
            DjCommander.playlistName(DjCommander.norm("toca a playlist batidinhas"))
        )
    }

    @Test
    fun playlist_play_not_confused_with_daily_set() {
        // "playlist do dia" e set diario desde sempre: nao pode virar playlist chamada "do dia".
        assertEquals(
            "daily_set",
            DjCommander.action(DjCommander.norm("virgin, toca a playlist do dia"))
        )
        assertEquals(
            "daily_set",
            DjCommander.action(DjCommander.norm("toca a playlist de hoy"))
        )
    }

    @Test
    fun playlist_create_not_stealing_dynamic_queue() {
        // "monta uma lista de rock" ja era fila dinamica antes de existir playlist por voz.
        assertEquals(
            "dynq",
            DjCommander.action(DjCommander.norm("virgin, monta uma lista de rock"))
        )
        assertEquals(
            "dynq",
            DjCommander.action(DjCommander.norm("toca rock que nao ouco ha 2 meses"))
        )
    }

    @Test
    fun playlist_commands_need_the_word_playlist() {
        assertNull(DjCommander.action(DjCommander.norm("virgin, cria uma colecao chamada batidinhas")))
        assertNull(DjCommander.playlistName(DjCommander.norm("virgin, cria uma colecao")))
        // Sem a palavra "playlist" continua sendo só um comando de tocar qualquer coisa.
        assertEquals("play", DjCommander.action(DjCommander.norm("virgin, toca batidinhas")))
    }

    @Test
    fun playlist_name_ignores_politeness_and_punctuation() {
        assertEquals(
            "festa",
            DjCommander.playlistName(DjCommander.norm("cria playlist festa, por favor."))
        )
        // O nome é lido ("dia"), mas o comando NÃO vira playlist: quem manda é o set diário.
        assertEquals("dia", DjCommander.playlistName(DjCommander.norm("toca a playlist do dia")))
        assertEquals("daily_set", DjCommander.action(DjCommander.norm("toca a playlist do dia")))
    }


    @Test
    fun playcount_query_recognizes_current_song_phrases() {
        assertTrue(DjCommander.playCountQuery(DjCommander.norm("virgin, quantas vezes toquei essa")))
        assertTrue(DjCommander.playCountQuery(DjCommander.norm("quantas vezes toquei essa musica")))
        assertTrue(DjCommander.playCountQuery(DjCommander.norm("how many times did i play this song")))
        assertFalse(DjCommander.playCountQuery(DjCommander.norm("virgin, quantas musicas tem na biblioteca")))
        assertFalse(DjCommander.playCountQuery(DjCommander.norm("virgin, quantas vezes")))
    }

    @Test
    fun playcount_action_beats_count() {
        assertEquals(
            "playcount",
            DjCommander.action(DjCommander.norm("virgin, quantas vezes toquei essa musica"))
        )
        assertEquals("count", DjCommander.action(DjCommander.norm("virgin, quantas musicas tem")))
    }

    @Test
    fun sleep_end_query_distinguishes_from_timer_and_pause() {
        assertTrue(DjCommander.sleepEndQuery(DjCommander.norm("virgin, para depois dessa")))
        assertTrue(DjCommander.sleepEndQuery(DjCommander.norm("para quando acabar essa")))
        assertTrue(DjCommander.sleepEndQuery(DjCommander.norm("stop after this song")))
        assertFalse(DjCommander.sleepEndQuery(DjCommander.norm("virgin, para em 20 minutos")))
        assertFalse(DjCommander.sleepEndQuery(DjCommander.norm("virgin, para a musica")))
    }

    @Test
    fun sleep_end_action_beats_pause() {
        assertEquals("sleep_end", DjCommander.action(DjCommander.norm("virgin, para depois dessa")))
        assertEquals("sleeptimer", DjCommander.action(DjCommander.norm("virgin, para em 20 minutos")))
    }

    @Test
    fun queue_save_needs_save_verb_and_queue_word() {
        assertTrue(DjCommander.queueSaveQuery(DjCommander.norm("virgin, salva essa fila como playlist viagem")))
        assertTrue(DjCommander.queueSaveQuery(DjCommander.norm("salva a fila como lista rock")))
        assertFalse(DjCommander.queueSaveQuery(DjCommander.norm("virgin, salva a musica")))
        assertFalse(DjCommander.queueSaveQuery(DjCommander.norm("virgin, toca a fila")))
    }

    @Test
    fun queue_save_name_extracts_after_marker() {
        assertEquals(
            "viagem",
            DjCommander.queueSaveName(DjCommander.norm("salva essa fila como playlist viagem"))
        )
        assertEquals(
            "rock viagem",
            DjCommander.queueSaveName(DjCommander.norm("salva a fila como playlist rock viagem"))
        )
        assertNull(DjCommander.queueSaveName(DjCommander.norm("salva a fila")))
    }

    @Test
    fun queue_save_action_is_distinct_from_playlist_create() {
        assertEquals(
            "queue_save",
            DjCommander.action(DjCommander.norm("virgin, salva essa fila como playlist viagem"))
        )
        assertEquals(
            "playlist_new",
            DjCommander.action(DjCommander.norm("virgin, cria uma playlist chamada viagem"))
        )
    }

    @Test
    fun dedicate_now_vs_next() {
        assertTrue(DjCommander.dedicateNow(DjCommander.norm("virgin, dedica essa pra ana")))
        assertTrue(DjCommander.dedicateNow(DjCommander.norm("dedica essa musica pra ana")))
        assertFalse(DjCommander.dedicateNow(DjCommander.norm("virgin, dedica a proxima pra ana")))
        assertEquals(
            "dedicate",
            DjCommander.action(DjCommander.norm("virgin, dedica essa pra ana"))
        )
    }

    @Test
    fun dedicate_next_is_not_hijacked_by_next_track() {
        // "dedica a próxima" contém "próxima": antes caía em "next" e trocava a música.
        assertEquals(
            "dedicate",
            DjCommander.action(DjCommander.norm("virgin, dedica a proxima pra ana"))
        )
        assertEquals(
            "dedicate",
            DjCommander.action(DjCommander.norm("dedico a proxima musica para maria"))
        )
        assertFalse(DjCommander.dedicateNow(DjCommander.norm("dedico a proxima musica para maria")))
    }

    @Test
    fun dedicatee_extrai_o_nome_do_destinatario() {
        assertEquals("ana", DjCommander.dedicatee(DjCommander.norm("dedica essa pra ana")))
        assertEquals("ana", DjCommander.dedicatee(DjCommander.norm("dedica a proxima pra ana")))
        assertEquals(
            "maria",
            DjCommander.dedicatee(DjCommander.norm("dedico a proxima musica para maria"))
        )
        assertEquals("ana", DjCommander.dedicatee(DjCommander.norm("dedica a ana")))
        assertEquals("ana", DjCommander.dedicatee(DjCommander.norm("dedicate this to ana")))
        // Referência à faixa, sem destinatário, não vira nome.
        assertNull(DjCommander.dedicatee(DjCommander.norm("dedica a proxima")))
        assertNull(DjCommander.dedicatee(DjCommander.norm("dedica essa")))
    }

    @Test
    fun relaunch_matches_stale_phrases() {
        assertEquals("relaunch", DjCommander.action(DjCommander.norm("virgi, relança antigas")))
        assertEquals("relaunch", DjCommander.action(DjCommander.norm("toca umas antigas")))
        assertEquals("relaunch", DjCommander.action(DjCommander.norm("toca as esquecidas")))
        assertEquals("relaunch", DjCommander.action(DjCommander.norm("toca as velhas")))
        assertTrue(DjCommander.relaunchQuery(DjCommander.norm("toca as que nao ouco ha muito tempo")))
    }

    @Test
    fun relaunch_does_not_steal_dynq_or_decade() {
        assertEquals("dynq", DjCommander.action(DjCommander.norm("toca rock que nao ouco ha 2 meses")))
        assertEquals("decade", DjCommander.action(DjCommander.norm("toca anos 80")))
        // "favoritas" tem regra de fila dinâmica própria: o relaunch genérico não rouba
        assertEquals("dynq", DjCommander.action(DjCommander.norm("toca minhas favoritas antigas")))
    }

    @Test
    fun year_matches_replay_phrases() {
        assertEquals("year", DjCommander.action(DjCommander.norm("virgi, resumo do ano")))
        assertEquals("year", DjCommander.action(DjCommander.norm("meu replay anual")))
        assertEquals("year", DjCommander.action(DjCommander.norm("o que eu ouvi esse ano")))
        assertEquals("year", DjCommander.action(DjCommander.norm("my year")))
        // não rouba a década
        assertEquals("decade", DjCommander.action(DjCommander.norm("toca anos 90")))
    }

    @Test
    fun weekend_matches_and_beats_weekly() {
        assertEquals("weekend", DjCommander.action(DjCommander.norm("resumo do fim de semana")))
        assertEquals("weekend", DjCommander.action(DjCommander.norm("como foi meu fim de semana")))
        assertEquals("weekend", DjCommander.action(DjCommander.norm("o que eu ouvi no sabado")))
        assertEquals("weekend", DjCommander.action(DjCommander.norm("weekend recap")))
        // "semana" sem "fim de semana" continua sendo o resumo semanal
        assertEquals("weekly", DjCommander.action(DjCommander.norm("resumo da semana")))
        assertEquals("weekly", DjCommander.action(DjCommander.norm("minha semana")))
    }

    @Test
    fun mood_state_matches_calm_and_up() {
        assertEquals("mood", DjCommander.action(DjCommander.norm("virgi, to nervoso")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("estou ansioso")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("me acalma")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("to pra baixo")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("estou triste")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("to sem energia")))
        assertEquals("calm", DjCommander.moodStateMatch(DjCommander.norm("estou nervoso")))
        assertEquals("up", DjCommander.moodStateMatch(DjCommander.norm("estou desanimado")))
        // "toca triste" (música chamada Triste) não é pedido de fila do humor
        assertNull(DjCommander.moodStateMatch(DjCommander.norm("toca triste")))
        // humor selvagem continua separado
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("bora bombar")))
    }

    @Test
    fun relax_e_dormir_sao_intencoes_diferentes() {
        assertEquals("relax", DjCommander.action(DjCommander.norm("virgi, relaxa um pouco")))
        assertEquals("relax", DjCommander.action(DjCommander.norm("quero relaxar")))
        assertEquals("relax", DjCommander.action(DjCommander.norm("modo chill")))
        assertEquals("sleep", DjCommander.action(DjCommander.norm("quero dormir")))
        assertEquals("sleep", DjCommander.action(DjCommander.norm("vou descansar")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("me acalma")))
    }

    @Test
    fun energia_mix_eh_intencao_propria() {
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("virgi, toca por energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("playlist de energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("curva de energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("mix por energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("fila de energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("warm up")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("pico e cool down")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("sequencia de energia")))
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("sequência de energia")))
        // "modo energia" agora vira curva de energia (energy_match pega antes de mood_wild)
        assertEquals("energy_mix", DjCommander.action(DjCommander.norm("modo energia")))
        // "energia total" ainda é mix selvagem
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("energia total")))
        // so "energia" nao dispara
        assertNull(DjCommander.action(DjCommander.norm("virgin, quero energia")))
    }

    @Test
    fun comandos_de_carro_viram_car_cmd() {
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("ativa o ar-condicionado")))
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("desliga o ar condicionado")))
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("aumente a temperatura do carro")))
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("aumente o volume do carro")))
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("modo dia")))
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("comandos de carro")))
        // sem acento: o dispatcher entrega texto normalizado, e o matcher dobra as duas formas
        assertEquals("car_cmd", DjCommander.action(DjCommander.norm("diminua o volume do veiculo")))
    }

    @Test
    fun playlist_com_nome_de_comando_de_carro_vence_o_carro() {
        // O nome da playlist pode ser qualquer palavra — "modo noite" não pode ser roubado
        // pelo comando de carro: playlistPlay é checado antes no when do action().
        assertEquals("playlist_play", DjCommander.action(DjCommander.norm("toca a playlist modo noite")))
    }

    @Test
    fun palavra_carro_sozinha_nao_rouba_a_musica() {
        // "carro" sem comando de carro explícito: o matcher exige contexto de carro, e a
        // frase continua sendo música.
        assertEquals("play", DjCommander.action(DjCommander.norm("toca uma musica no carro")))
    }

    @Test
    fun bombar_aceita_sinonimos_de_energia() {
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("bora dar um boost")))
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("modo hype")))
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("pump it up")))
        assertEquals("mood_wild", DjCommander.action(DjCommander.norm("energia total")))
        assertEquals("mood", DjCommander.action(DjCommander.norm("to sem energia")))
    }

    @Test
    fun radio_virgin_anuncia_a_hora_sem_perder_a_virada() {
        assertTrue(TamiRadioClock.shouldAnnounceHour(0, 0, 23))
        assertTrue(TamiRadioClock.shouldAnnounceHour(1, 1, 0))
        assertFalse(TamiRadioClock.shouldAnnounceHour(1, 2, 0))
        assertFalse(TamiRadioClock.shouldAnnounceHour(1, 0, 1))
    }

    @Test
    fun ambient_mix_starts_sound_without_touching_queue() {
        assertEquals("ambient_mix", DjCommander.action(DjCommander.norm("toca chuva com a musica")))
        assertEquals("ambient_mix", DjCommander.action(DjCommander.norm("coloca oceano junto com a musica")))
        assertNotNull(DjCommander.ambientMix(DjCommander.norm("chuva com a musica de fundo")))
        // volume continua sendo outro comando
        assertEquals("ambient_vol", DjCommander.action(DjCommander.norm("chuva mais alta")))
        // cena com chuva continua sendo cena, não mistura
        assertEquals("scene", DjCommander.action(DjCommander.norm("toca pra estudar com chuva")))
    }

    @Test
    fun request_matches_explicit_ask_verbs() {
        assertEquals("request", DjCommander.action(DjCommander.norm("pede a musica do radiohead")))
        assertEquals("request", DjCommander.action(DjCommander.norm("solicita essa faixa")))
        assertEquals("request", DjCommander.action(DjCommander.norm("pede pra tocar aquela musica")))
    }

    @Test
    fun request_extracts_song_name_after_verb_and_stopwords() {
        assertEquals(
            "radiohead creep",
            DjCommander.requestQuery(DjCommander.norm("viri pede a musica radiohead creep"))
        )
        assertEquals(
            "creep",
            DjCommander.requestQuery(DjCommander.norm("pede pra tocar creep"))
        )
    }

    @Test
    fun request_ignores_plain_play_and_noun_pedido() {
        // "toca X" continua sendo reprodução local, não pedido de sessão.
        assertNull(DjCommander.requestQuery(DjCommander.norm("toca creep")))
        assertNotEquals("request", DjCommander.action(DjCommander.norm("toca creep")))
        // "pedido" não é o verbo "pedi".
        assertNull(DjCommander.requestQuery(DjCommander.norm("qual foi o ultimo pedido")))
    }

    @Test
    fun request_without_song_name_returns_null() {
        assertNull(DjCommander.requestQuery(DjCommander.norm("pede uma musica")))
    }

    @Test
    fun session_parses_duration_mood_and_counts() {
        val phrase = "monta uma sessao de 40 minutos pra dormir: 2 musicas calmas e 1 podcast"
        val p = DjCommander.sessionQuery(DjCommander.norm(phrase))
        assertNotNull(p)
        assertEquals(40, p!!.durationMin)
        assertEquals("dormir", p.mood)
        assertEquals(2, p.songs)
        assertEquals(1, p.podcasts)
        assertEquals("session", DjCommander.action(DjCommander.norm(phrase)))
    }

    @Test
    fun session_hour_and_genre() {
        val p = DjCommander.sessionQuery(DjCommander.norm("sessao de uma hora de rock pra malhar"))
        assertNotNull(p)
        assertEquals(60, p!!.durationMin)
        assertEquals("rock", p.genre)
        assertEquals("malhar", p.mood)
        assertNull(p.songs)
        assertNull(p.podcasts)
    }

    @Test
    fun session_sem_duracao_usa_padrao_40() {
        val p = DjCommander.sessionQuery(DjCommander.norm("monta uma sessao pra dormir"))
        assertNotNull(p)
        assertEquals(40, p!!.durationMin)
        assertEquals("dormir", p.mood)
    }

    @Test
    fun sem_detalhe_nao_e_sessao() {
        assertNull(DjCommander.sessionQuery(DjCommander.norm("abre a sessao")))
    }
    @Test
    fun pergunta_sobre_episodio_extrai_o_tema() {
        val q = DjCommander.podcastAskQuery(
            DjCommander.norm("virgi, o que falaram sobre bitcoin nesse episodio?")
        )
        assertNotNull(q)
        assertEquals("bitcoin", q!!.question)
        assertEquals(
            "podcast_ask",
            DjCommander.action(DjCommander.norm("o que falaram sobre bitcoin nesse episodio"))
        )
    }

    @Test
    fun pergunta_sobre_podcast_sem_tema_nao_dispara() {
        assertNull(DjCommander.podcastAskQuery(DjCommander.norm("o que e isso")))
        assertNull(DjCommander.podcastAskQuery(DjCommander.norm("toca o podcast")))
    }

    @Test
    fun marcador_por_voz_marca_lista_e_apaga() {
        assertEquals("bookmark", DjCommander.action(DjCommander.norm("virgin, marca esse momento")))
        assertEquals("bookmark", DjCommander.action(DjCommander.norm("quais marcadores")))
        assertEquals("bookmark", DjCommander.action(DjCommander.norm("apaga o marcador")))
        assertEquals(
            "mark",
            DjCommander.bookmarkQuery(DjCommander.norm("salva o ponto"))?.mode
        )
        assertEquals(
            "mark",
            DjCommander.bookmarkQuery(DjCommander.norm("guarda esse instante"))?.mode
        )
        assertEquals(
            "list",
            DjCommander.bookmarkQuery(DjCommander.norm("mostra os marcadores"))?.mode
        )
        assertEquals(
            "remove",
            DjCommander.bookmarkQuery(DjCommander.norm("remove o marcador"))?.mode
        )
    }

    @Test
    fun marcador_nao_roba_os_outros_comandos() {
        // "salva a fila como playlist" continua sendo playlist — "salva" sozinho não é marcador.
        assertEquals(
            "queue_save",
            DjCommander.action(DjCommander.norm("salva a fila como playlist viagem"))
        )
        // "quais músicas tocaram" continua sendo histórico.
        assertEquals(
            "queue_history",
            DjCommander.action(DjCommander.norm("virgin, o que ja toceu de video hoje"))
        )
        // "apaga essa música" continua sendo o delete de música.
        assertEquals("delete", DjCommander.action(DjCommander.norm("apaga essa musica")))
        // "marcadores" sozinho não é comando: sem verbo, não há o que fazer.
        assertNull(DjCommander.bookmarkQuery(DjCommander.norm("marcadores")))
        assertNull(DjCommander.bookmarkQuery(DjCommander.norm("favorita essa")))
    }

    @Test
    fun marcador_pega_o_nome_falado_depois_de_como() {
        assertEquals(
            "bitcoin",
            DjCommander.bookmarkQuery(DjCommander.norm("marca esse momento como bitcoin"))?.title
        )
        assertNull(DjCommander.bookmarkQuery(DjCommander.norm("marca esse momento"))?.title)
    }

}
