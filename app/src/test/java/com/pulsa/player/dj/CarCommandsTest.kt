package com.pulsa.player.dj

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CarCommandsTest {

    @Test
    fun reconheceArCondicionadoLigado() {
        val m = CarCommands.match("ativa o ar-condicionado")
        assertEquals(CarCommands.Command.AC_ON, m?.command)
        assertEquals("Ar-condicionado ligado.", m?.spokenResponse)
    }

    @Test
    fun reconheceArCondicionadoDesligado() {
        val m = CarCommands.match("desliga o ar condicionado")
        assertEquals(CarCommands.Command.AC_OFF, m?.command)
    }

    @Test
    fun reconheceTemperaturaAumentada() {
        val m = CarCommands.match("aumente a temperatura do carro")
        assertEquals(CarCommands.Command.AC_TEMP_UP, m?.command)
    }

    @Test
    fun reconheceTemperaturaDiminuida() {
        val m = CarCommands.match("diminua a temperatura")
        assertEquals(CarCommands.Command.AC_TEMP_DOWN, m?.command)
    }

    @Test
    fun reconheceVolumeCarroAumentado() {
        val m = CarCommands.match("aumente o volume do carro")
        assertEquals(CarCommands.Command.VOLUME_UP, m?.command)
    }

    @Test
    fun reconheceVolumeCarroDiminuido() {
        val m = CarCommands.match("diminua o volume do veículo")
        assertEquals(CarCommands.Command.VOLUME_DOWN, m?.command)
    }

    @Test
    fun reconheceModoDia() {
        val m = CarCommands.match("modo dia")
        assertEquals(CarCommands.Command.MODE_DAY, m?.command)
    }

    @Test
    fun reconheceModoNoite() {
        val m = CarCommands.match("modo noite")
        assertEquals(CarCommands.Command.MODE_NIGHT, m?.command)
    }

    @Test
    fun reconheceAjuda() {
        val m = CarCommands.match("comandos de carro")
        assertEquals(CarCommands.Command.HELP, m?.command)
    }

    @Test
    fun textoSemContextoCarroRetornaNull() {
        assertNull(CarCommands.match("toca essa música"))
        assertNull(CarCommands.match("virgi, pausa"))
        assertNull(CarCommands.match("qual é a próxima"))
    }

    @Test
    fun textoVazioRetornaNull() {
        assertNull(CarCommands.match(""))
        assertNull(CarCommands.match("   "))
    }

    @Test
    fun aceitaTextoSemAcentoNosDoisSentidos() {
        // O dispatcher entrega texto normalizado (DjCommander.norm tira o acento) e o
        // reconhecedor devolve às vezes com acento — o fold dobra as duas formas no mesmo
        // canal, então "veículo" e "veiculo" casam com a mesma palavra-chave.
        assertEquals(CarCommands.Command.VOLUME_UP, CarCommands.match("aumente o volume do veiculo")?.command)
        assertEquals(CarCommands.Command.VOLUME_DOWN, CarCommands.match("diminua o volume do veículo")?.command)
    }

    @Test
    fun aceitaTextoNormalizadoDoDispatcher() {
        // O caminho real da integração: texto cru → DjCommander.norm → match.
        val cru = "Desliga o ar condicionado, por favor"
        val m = CarCommands.match(DjCommander.norm(cru))
        assertEquals(CarCommands.Command.AC_OFF, m?.command)
    }
}
