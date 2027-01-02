package com.pulsa.player.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FileNamerTest {

    @Test
    fun propostaPadraoArtistaTitulo() {
        assertEquals(
            "Pink Floyd - Comfortably Numb.mp3",
            FileNamer.proposedName("Comfortably Numb", "Pink Floyd", "mp3")
        )
    }

    @Test
    fun propostaDegradaParaQuemExiste() {
        assertEquals("Song Title.mp3", FileNamer.proposedName("Song Title", "", "mp3"))
        assertEquals("Song Title.flac", FileNamer.proposedName("Song Title", "   ", "flac"))
        assertEquals("Artist.mp3", FileNamer.proposedName("", "Artist", "mp3"))
    }

    @Test
    fun semBaseNaoHaProposta() {
        assertNull(FileNamer.proposedName("", "  ", "mp3"))
        // Tudo que existsse era inválido: a sanitização lava e não sobra nada.
        assertNull(FileNamer.proposedName("///", "***", "mp3"))
    }

    @Test
    fun invalidosEControleDesaparecemSemVirarEspaco() {
        assertEquals("ACDC - Hits", FileNamer.sanitize("AC/DC:*?\u0000 - Hits"))
        assertEquals("AB", FileNamer.sanitize("A\u0001B"))
    }

    @Test
    fun espacosDobradosColapsamEBordasCaiam() {
        assertEquals("A B", FileNamer.sanitize("   A   B   "))
        assertEquals("Fim", FileNamer.sanitize("Fim..."))
    }

    @Test
    fun nomeDoUsuarioMantemAExtensaoOriginal() {
        assertEquals("Nova.mp3", FileNamer.finalName("  Nova  ", "mp3"))
        // A extensão que o usuário escreveu não manda: a do arquivo é a que o scanner conhece.
        assertEquals("Nova.mp3", FileNamer.finalName("Nova.txt", "mp3"))
        assertEquals("Nova.mp3", FileNamer.finalName("Nova", "mp3"))
    }

    @Test
    fun nomeVazioDoUsuarioNaoViraArquivo() {
        assertNull(FileNamer.finalName("   ", "mp3"))
        assertNull(FileNamer.finalName("///", "mp3"))
    }

    @Test
    fun tetoDeNomeCortaABaseEEtendeAPontuacao() {
        val longTitle = "a".repeat(200)
        val name = FileNamer.proposedName(longTitle, "X", "mp3")!!
        assertTrue(name.length <= FileNamer.MAX_NAME)
        assertTrue(name.endsWith(".mp3"))
    }

    @Test
    fun extensaoAnomalaCedeAoTeto() {
        // Uma extensão de 115 caracteres não pode transformar o nome num cisco.
        val name = FileNamer.proposedName("Título", "Artista", "x".repeat(115))!!
        assertTrue(name.contains("Título"))
        assertTrue(name.endsWith(".${"x".repeat(115)}"))
    }

    @Test
    fun extensaoSaiDoUltimoSegmento() {
        assertEquals("mp3", FileNamer.extensionOf("/sdcard/M.V/a.mp3"))
        // A caixa é preservada: a sugestão não pode trocar a extensão do arquivo.
        assertEquals("FLAC", FileNamer.extensionOf("/sdcard/a.FLAC"))
        assertEquals("", FileNamer.extensionOf("/sdcard/noext"))
        assertEquals("", FileNamer.extensionOf(""))
    }

    @Test
    fun soCaminhoLocalComExtensaoEhRenomeavel() {
        assertTrue(FileNamer.isLocalFilePath("/sdcard/Music/a.mp3"))
        assertFalse(FileNamer.isLocalFilePath("stream:https://x/y.mp3"))
        assertFalse(FileNamer.isLocalFilePath("video:12"))
        assertFalse(FileNamer.isLocalFilePath("podcast:34"))
        assertFalse(FileNamer.isLocalFilePath("/sdcard/noext"))
        assertFalse(FileNamer.isLocalFilePath(""))
    }

    @Test
    fun nomeIgualAoAtualNaoEhRenomeacao() {
        // É o caso do MP3 do WhatsApp sem tag de artista: a sugestão é o nome que o
        // arquivo já tem, e prometer "renomeado" aí é mentir para um arquivo parado.
        assertTrue(
            FileNamer.isSameName(
                "/storage/emulated/0/Music/Downloads/vampire bat.mp3",
                "vampire bat.mp3"
            )
        )
        assertFalse(
            FileNamer.isSameName(
                "/storage/emulated/0/Music/Downloads/vampire bat.mp3",
                "Vampire Bat - Autor.mp3"
            )
        )
        // A caixa conta: o arquivo não é o mesmo, e o scanner também não trata como o mesmo.
        assertFalse(
            FileNamer.isSameName(
                "/storage/emulated/0/Music/Downloads/a.mp3",
                "A.mp3"
            )
        )
    }

    @Test
    fun caminhoDepoisDoRenomearFicaNoMesmoDiretorio() {
        // É o caminho que o rescan recebe e a conferência no disco procura: o velho já não
        // existe, e o renomear do MediaStore troca o nome dentro do próprio diretório.
        assertEquals(
            "/storage/emulated/0/Music/Downloads/b.mp3",
            FileNamer.pathAfterRename("/storage/emulated/0/Music/Downloads/a.mp3", "b.mp3")
        )
        assertEquals("/a/b.mp3", FileNamer.pathAfterRename("/a/a.mp3", "b.mp3"))
        // Sem diretório no caminho, o nome inteiro é o caminho.
        assertEquals("b.mp3", FileNamer.pathAfterRename("a.mp3", "b.mp3"))
    }

    @Test
    fun tituloQueEENomeDoArquivoEPorqueRenomearPodeReescrever() {
        // Sem tag de título o MediaStore guarda o nome sem extensão: é esse caso que o
        // renomear reescreve, senão a lista continua mostrando o nome velho.
        assertTrue(FileNamer.tituloDerivaDoNome("It's Raining Tacos", "It's Raining Tacos"))
        assertTrue(FileNamer.tituloDerivaDoNome(null, "a"))
        assertTrue(FileNamer.tituloDerivaDoNome("", "a"))
        // Título que veio de tag é da música: rescan é que mexe nele.
        assertFalse(FileNamer.tituloDerivaDoNome("Comfortably Numb", "faixa-01"))
        assertEquals("It's Raining Tacos", FileNamer.stemOf("/a/b/It's Raining Tacos.mp3"))
        assertEquals("sem extensão", FileNamer.stemOf("/a/b/sem extensão"))
    }
}
