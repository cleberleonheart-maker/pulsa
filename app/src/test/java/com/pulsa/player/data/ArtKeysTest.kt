package com.pulsa.player.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class ArtKeysTest {

    @Test
    fun prefixosSeparamOMesmoId() {
        // Os ids de vídeo/faixa/álbum do MediaStore dividem o espaço de inteiros: o que
        // separa os namespaces é o prefixo — sem ele, a miniatura de um vídeo invadiria
        // a capa de um álbum (foi o bug do F2b, resolvido com o `v`).
        val stems = listOf(
            ArtKeys.albumFile(5), ArtKeys.video(5), ArtKeys.track(5), ArtKeys.manual(5)
        )
        assertEquals(4, stems.toSet().size)
    }

    @Test
    fun formatosExatos() {
        assertEquals("42", ArtKeys.albumFile(42))
        assertEquals("v42", ArtKeys.video(42))
        assertEquals("t42", ArtKeys.track(42))
        assertEquals("m42", ArtKeys.manual(42))
    }

    @Test
    fun artistaNormalizaONome() {
        assertEquals(ArtKeys.artist("  RocK "), ArtKeys.artist("rock"))
        assertNotEquals(ArtKeys.artist("rock"), ArtKeys.artist("pop"))
    }

    @Test
    fun manualNaoColideComEspacosExistentes() {
        val m = ArtKeys.manual(7)
        assertNotEquals(m, ArtKeys.albumFile(7))
        assertNotEquals(m, ArtKeys.video(7))
        assertNotEquals(m, ArtKeys.track(7))
    }
}
