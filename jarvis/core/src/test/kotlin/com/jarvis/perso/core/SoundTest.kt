package com.jarvis.perso.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class SoundTest {
    private fun tone(peak: Double, size: Int = 512) = ShortArray(size) { (peak * 32767 * sin(2 * PI * 440 * it / 16_000)).toInt().toShort() }

    @Test fun `une voix faible est remontee et une voix forte n'est pas abimee`() {
        val weak = Gain().apply(tone(0.01)).maxOf(::abs)
        assertEquals("voix lointaine", 0.35f, weak, 0.02f)
        val loud = Gain().apply(tone(0.9)).maxOf(::abs)
        assertEquals("voix forte intacte", 0.9f, loud, 0.02f)
        assertEquals("silence", 0f, Gain().apply(ShortArray(512)).maxOf(::abs), 0f)
        // Combien de fois, au juste : c'est ce qui permet de savoir qui parle vraiment fort.
        val gain = Gain()
        for (peak in listOf(0.01, 0.3)) assertEquals(gain.apply(tone(peak)).maxOf(::abs) / peak.toFloat(), gain.gain, 0.3f)
    }

    @Test fun `apres un bruit fort l'oreille se retend`() {
        val gain = Gain()
        gain.apply(tone(0.9))
        assertTrue("d'abord prudente", gain.apply(tone(0.01)).maxOf(::abs) < 0.05f)
        repeat(10_000 / 32) { gain.apply(tone(0.01)) }
        assertTrue("dix secondes plus tard", gain.apply(tone(0.01)).maxOf(::abs) > 0.2f)
    }

    @Test fun `ses propres signaux sonores ne le rendent pas sourd`() {
        val gain = Gain()
        repeat(30) { gain.apply(tone(0.02)) }
        repeat(15) { assertTrue("jamais de saturation", gain.apply(tone(0.9), learn = false).all { abs(it) <= 1f }) }
        assertTrue("on lui répond juste après, tout bas", gain.apply(tone(0.02)).maxOf(::abs) > 0.3f)
    }

    @Test fun `le volume affiche suit la voix`() {
        val gain = Gain()
        gain.apply(ShortArray(512)); assertEquals(0f, gain.level, 0f)
        gain.apply(tone(0.4)); assertTrue(gain.level > 0.6f)
        val envelope = Envelope(40)
        envelope.add(FloatArray(8_000), 16_000); envelope.add(tone(0.5, 8_000).toFloats(), 16_000)
        assertEquals(0f, envelope.at(100)!!, 0f); assertTrue(envelope.at(700)!! > 0.6f); assertNull(envelope.at(1_100))
    }

    @Test fun `le son passe d'un format a l'autre sans perte`() {
        val samples = shortArrayOf(0, 1, -1, 255, 256, -256, Short.MAX_VALUE, Short.MIN_VALUE)
        assertArrayEquals(samples, samples.toBytes().toShorts())
        assertArrayEquals(byteArrayOf(0, 1), shortArrayOf(256).toBytes())
    }
}
