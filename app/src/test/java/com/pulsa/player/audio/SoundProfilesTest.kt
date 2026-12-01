package com.pulsa.player.audio

import com.pulsa.player.core.Settings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundProfilesTest {

    @Test
    fun idaEVoltaPreservaOsPerfis() {
        val original = mapOf(
            SoundProfiles.Output.BLUETOOTH to SoundProfiles.Profile(
                quality = Settings.QUALITY_ROCK,
                equalizerOn = true,
                customEqOn = true,
                customEqBands = "1,2,3,4,5",
                audio8d = true,
                spatial3d = true,
                spatial3dDepth = 80,
                surround = true,
                surroundIntensity = 30,
                crossfade = Settings.CROSSFADE_MEDIUM
            ),
            SoundProfiles.Output.WIRED to SoundProfiles.Profile(
                quality = Settings.QUALITY_VOICES,
                crossfade = Settings.CROSSFADE_OFF
            )
        )

        val parsed = SoundProfiles.fromJson(SoundProfiles.toJson(original))

        assertEquals(original, parsed)
    }

    @Test
    fun jsonInvalidoViraMapaVazio() {
        assertTrue(SoundProfiles.fromJson("nao e json").isEmpty())
        assertTrue(SoundProfiles.fromJson(null).isEmpty())
    }

    @Test
    fun chaveDesconhecidaEhIgnorada() {
        val parsed = SoundProfiles.fromJson(
            """{"speaker":{},"dinossauro":{"quality":"rock"}}"""
        )

        assertEquals(setOf(SoundProfiles.Output.SPEAKER), parsed.keys)
    }

    @Test
    fun camposAusentesUsamOsPadroes() {
        val profile = SoundProfiles.fromJson("""{"bluetooth":{}}""")
            .getValue(SoundProfiles.Output.BLUETOOTH)

        assertEquals(SoundProfiles.Profile(), profile)
    }

    @Test
    fun valoresDeIntensidadeSaoLimitados() {
        val profile = SoundProfiles.fromJson(
            """{"usb":{"spatial_3d_depth":999,"surround_intensity":-10}}"""
        ).getValue(SoundProfiles.Output.USB)

        assertEquals(100, profile.spatial3dDepth)
        assertEquals(0, profile.surroundIntensity)
    }

    @Test
    fun chavesDeSaidaSaoEstaveis() {
        assertEquals(SoundProfiles.Output.BLUETOOTH, SoundProfiles.Output.fromKey("bluetooth"))
        assertEquals(SoundProfiles.Output.USB, SoundProfiles.Output.fromKey("usb"))
        assertNull(SoundProfiles.Output.fromKey("dinossauro"))
    }
}
