package com.pulsa.player.core

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * As strings novas precisam existir em todas as traduções.
 *
 * O aviso de servidor em claro (`server_http_warning`) é o texto que explica que o token e
 * a biblioteca passam sem criptografia. Se ele faltar num idioma, o `getString` devolve o
 * id da resource — e o usuário lê "server_http_warning" no lugar da explicação.
 *
 * A regra das traduções mora nos XML de `res/values*`, então o teste lê os XML.
 */
class StringsTraduzidasTest {

    private val tradicoes = listOf("values", "values-pt-rPT", "values-en", "values-es")

    @Test
    fun oAvisoDeServidorEmClaroExisteEmTodasAsTraducoes() {
        for (locale in tradicoes) {
            val xml = leStrings(locale)
            assertTrue(
                "faltou a string server_http_warning em $locale",
                xml.contains("name=\"server_http_warning\"")
            )
        }
    }

    @Test
    fun oAvisoDeServidorEmClaroFalaDaCriptografia() {
        val xml = leStrings("values")
        val linha = xml.lines().firstOrNull { it.contains("name=\"server_http_warning\"") }
        assertTrue("a string server_http_warning não encontrada", linha != null)
        assertTrue(
            "o aviso precisa falar em claro/criptografia: $linha",
            linha!!.contains("claro") || linha.contains("criptograf")
        )
        assertTrue(
            "o aviso precisa sugerir https: $linha",
            linha.contains("https://")
        )
    }

    @Test
    fun oTokenDasRotasProtegidasExisteEmTodasAsTraducoes() {
        // O token das rotas protegidas (/session e /cmd) e a mensagem de recusa são o que
        // transforma "falhou em silêncio" em "o servidor recusou o token, cole-o aqui".
        val chaves = listOf(
            "server_protected_token_hint",
            "server_protected_token_subtitle",
            "mirror_token_rejected"
        )
        for (locale in tradicoes) {
            val xml = leStrings(locale)
            for (chave in chaves) {
                assertTrue("faltou a string $chave em $locale", xml.contains("name=\"$chave\""))
            }
        }
    }

    @Test
    fun aRecusaDoTokenDizOndeResolver() {
        val xml = leStrings("values")
        val linha = xml.lines().firstOrNull { it.contains("name=\"mirror_token_rejected\"") }
        assertTrue("a string mirror_token_rejected não encontrada", linha != null)
        assertTrue("a mensagem precisa apontar as Configurações: $linha", linha!!.contains("Configurações"))
        assertTrue("a mensagem precisa citar o token: $linha", linha.contains("token"))
    }

    @Test
    fun nenhumaTraducaoFicaOrfa() {
        // Os locales são *overlay*: só trazem as chaves que diferem do pt-BR. A regra é
        // unilateral — toda chave traduzida precisa existir na base, senão a tradução é
        // morta (e o `getString` do id nunca aparece).
        val base = chaves(leStrings("values"))
        for (locale in tradicoes.drop(1)) {
            val outras = chaves(leStrings(locale))
            val orfas = outras - base
            assertTrue(
                "$locale tem ${orfas.size} chave(s) que não existem no pt-BR: ${orfas.take(5)}",
                orfas.isEmpty()
            )
        }
    }

    @Test
    fun blocoDoRewindExisteEmTodasAsTraducoes() {
        val base = chaves(leStrings("values")).filter { it.startsWith("rw_") }
        assertTrue("a base não tem strings do Rewind", base.isNotEmpty())
        for (locale in tradicoes.drop(1)) {
            val faltando = base - chaves(leStrings(locale))
            assertTrue(
                "$locale está sem ${faltando.size} string(s) do Rewind: ${faltando.take(5)}",
                faltando.isEmpty()
            )
        }
    }

    @Test
    fun ajudaDeVozDosQuatroFluxosExisteEmTodasAsTraducoes() {
        val novas = listOf("dj_commands_mood_wild", "dj_commands_relax", "v_rec_offline")
        for (locale in tradicoes) {
            val faltando = novas - chaves(leStrings(locale))
            assertTrue(
                "$locale está sem ${faltando.size} string(s) nova(s): $faltando",
                faltando.isEmpty()
            )
        }
    }

    @Test
    fun palavraDeAtivacaoExisteEmTodasAsTraducoes() {
        // A wake word personalizada é opt-in e mexe com microfone: se o texto que
        // explica a gravação faltar num idioma, a pessoa lê o id do recurso justo na
        // tela que pede a permissão mais sensível do app.
        val novas = listOf(
            "wake_word_row", "wake_word_desc", "wake_word_none", "wake_word_saved",
            "wake_word_record", "wake_word_delete", "wake_word_dialog_msg",
            "wake_word_recording", "wake_word_recorded", "wake_word_deleted",
            "wake_word_fail", "wake_word_no_mic", "hotword_notif_word"
        )
        for (locale in tradicoes) {
            val xml = leStrings(locale)
            val faltando = novas - chaves(xml)
            assertTrue(
                "$locale está sem ${faltando.size} string(s) da palavra de ativação: $faltando",
                faltando.isEmpty()
            )
        }
    }

    @Test
    fun interruptorDeDiagnosticoExisteEmTodasAsTraducoes() {
        // O interruptor de telemetria é a escolha de privacidade da pessoa: se o texto
        // faltar num idioma, o `getString` devolve o id e ela lê "telemetry_switch" em vez
        // da explicação do que está desligando.
        val novas = listOf("telemetry_diagnostic", "telemetry_diagnostic_hint")
        for (locale in tradicoes) {
            val faltando = novas - chaves(leStrings(locale))
            assertTrue(
                "$locale está sem ${faltando.size} string(s) do interruptor: $faltando",
                faltando.isEmpty()
            )
        }
    }

    @Test
    fun favoritasDoMesExisteNasTraducoes() {
        // O nome da playlist de sistema "Favoritas do mês": sem a chave, o `getString` devolve
        // o id do recurso e a playlist nasce chamada "month_favs_playlist" — e é esse nome que
        // o sync casa depois, então a playlist viraria órfã do próprio preenchimento. O pt-PT
        // entra mesmo com a frase idêntica à do pt-BR: o lint (`MissingTranslation`) exige a
        // chave no overlay, e as quatro playlists anteriores que não entraram estão na baseline.
        val novas = listOf("month_favs_playlist")
        for (locale in tradicoes) {
            val xml = leStrings(locale)
            val faltando = novas - chaves(xml)
            assertTrue(
                "$locale está sem ${faltando.size} string(s) nova(s): $faltando",
                faltando.isEmpty()
            )
        }
    }

    @Test
    fun traducaoPortuguesaCobreOsQuatroFluxos() {
        val fluxo = listOf(
            "btn_party", "btn_relax", "v_relax_msg", "v_sleep_sub",
            "v_rec", "v_rec_thinking", "v_rec_fail", "v_radio",
            "tami_radio_title", "tami_radio_status_off", "radio_title_format",
            "radio_need_format"
        )
        val faltando = fluxo - chaves(leStrings("values-pt-rPT"))
        assertTrue(
            "values-pt-rPT está sem ${faltando.size} string(s) dos fluxos: $faltando",
            faltando.isEmpty()
        )
    }

    @Test
    fun renomearArquivoExisteEmTodasAsTraducoes() {
        // As mensagens do renomear são o que separa "renamei", "o sistema não deixou" e "já
        // tem esse nome": se alguma faltar num idioma, a pessoa lê o id do recurso justo na
        // tela que ela usou para tentar renomear.
        val novas = listOf(
            "edit_rename", "edit_rename_done", "edit_rename_denied",
            "edit_rename_not_local", "edit_rename_empty", "edit_rename_same",
            "edit_rename_ghost"
        )
        for (locale in tradicoes) {
            val faltando = novas - chaves(leStrings(locale))
            assertTrue(
                "$locale está sem ${faltando.size} string(s) do renomear: $faltando",
                faltando.isEmpty()
            )
        }
    }

    private fun chaves(xml: String): Set<String> =
        Regex("name=\"([^\"]+)\"").findAll(xml).map { it.groupValues[1] }.toSet()

    private fun leStrings(locale: String): String {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            for (relativo in listOf(
                "app/src/main/res/$locale/strings.xml",
                "src/main/res/$locale/strings.xml"
            )) {
                val arquivo = File(dir, relativo)
                if (arquivo.exists()) return arquivo.readText()
            }
            dir = dir.parentFile
        }
        throw AssertionError("não achei res/$locale/strings.xml a partir de ${File("").absolutePath}")
    }
}
