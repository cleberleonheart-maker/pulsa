package com.pulsa.player.audio

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioFingerprintTest {

    @Test
    fun pcmVazioDevolveFingerprintVazio() {
        val fp = AudioFingerprint.fingerprint(ShortArray(0), 44100, 180_000L)
        assertEquals(0, fp.samples.size)
        assertEquals(180_000L, fp.durationMs)
    }

    @Test
    fun pcmIgualTemSimilaridadeAlta() {
        val pcm = ShortArray(44_100) { (Math.sin(it * 0.1) * 10000).toInt().toShort() }
        val a = AudioFingerprint.fingerprint(pcm, 44100, 180_000L)
        val b = AudioFingerprint.fingerprint(pcm.copyOf(), 44100, 180_000L)
        assertTrue(AudioFingerprint.similarity(a, b) >= AudioFingerprint.SIMILARITY_THRESHOLD)
    }

    @Test
    fun pcmDiferenteTemSimilaridadeBaixa() {
        val pcmA = ShortArray(44_100) { (Math.sin(it * 0.1) * 10000).toInt().toShort() }
        val pcmB = ShortArray(44_100) { (Math.cos(it * 0.1) * 10000).toInt().toShort() }
        val a = AudioFingerprint.fingerprint(pcmA, 44100, 180_000L)
        val b = AudioFingerprint.fingerprint(pcmB, 44100, 180_000L)
        assertTrue(AudioFingerprint.similarity(a, b) < AudioFingerprint.SIMILARITY_THRESHOLD)
    }

    @Test
    fun duracaoMuitoDiferenteDevolveZero() {
        val pcm = ShortArray(44_100) { (Math.sin(it * 0.1) * 10000).toInt().toShort() }
        val a = AudioFingerprint.fingerprint(pcm, 44100, 180_000L) // 3 min
        val b = AudioFingerprint.fingerprint(pcm, 44100, 600_000L) // 10 min
        assertEquals(0f, AudioFingerprint.similarity(a, b), 0.001f)
    }

    @Test
    fun fingerprintVazioNaoCasaComNada() {
        val vazio = AudioFingerprint.Fingerprint(FloatArray(0), 180_000L)
        val pcm = ShortArray(44_100) { (Math.sin(it * 0.1) * 10000).toInt().toShort() }
        val cheio = AudioFingerprint.fingerprint(pcm, 44100, 180_000L)
        assertEquals(0f, AudioFingerprint.similarity(vazio, cheio), 0.001f)
        assertEquals(0f, AudioFingerprint.similarity(cheio, vazio), 0.001f)
    }

    @Test
    fun isSameSegueLimiar() {
        val pcm = ShortArray(44_100) { (Math.sin(it * 0.1) * 10000).toInt().toShort() }
        val a = AudioFingerprint.fingerprint(pcm, 44100, 180_000L)
        val b = AudioFingerprint.fingerprint(pcm.copyOf(), 44100, 180_000L)
        assertTrue(AudioFingerprint.isSame(a, b))
    }
}
