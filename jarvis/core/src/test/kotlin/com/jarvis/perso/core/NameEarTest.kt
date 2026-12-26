package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class NameEarTest {
    @Test fun `l'image d'un son est celle que le reseau connait`() {
        // Valeurs calculées par le modèle d'origine (melspectrogram, openWakeWord) pour ce même son.
        val sound = FloatArray(3200) { n -> (0.3 * sin(2 * PI * 440 * n / 16000) + 0.1 * sin(2 * PI * 1234 * n / 16000 * (1 + n / 16000.0))).toFloat() }
        val image = SoundImage().of(sound)
        assertEquals(17 * SoundImage.BANDS, image.size)
        val expected = mapOf(
            0 to mapOf(0 to 5.799f, 1 to 6.833f, 2 to 7.348f, 4 to 12.04f, 5 to 12.201f, 6 to 10.677f, 10 to 5.677f, 16 to 11.181f, 20 to 4.542f, 31 to 4.201f),
            16 to mapOf(0 to 5.782f, 5 to 12.201f, 12 to 4.82f, 18 to 6.114f, 19 to 9.598f, 20 to 11.131f, 21 to 10.577f, 23 to 4.875f, 31 to 4.201f),
        )
        for ((frame, bands) in expected) for ((band, value) in bands) assertEquals("tranche $frame, bande $band", value, image[frame * SoundImage.BANDS + band], 0.01f)
    }

    /** Un faux réseau, qui « reconnaît » un son aigu placé six dixièmes de seconde après le début de ce qu'il regarde. */
    private val whistle = NameNet { image, scores -> for (place in scores.indices) scores[place] = image[(place * 8 + 60) * SoundImage.BANDS + 22] - 8 }
    private fun sound(seconds: Double, at: Double) = FloatArray((16000 * seconds).toInt()) { n -> val t = n / 16000.0; ((if (t in at..at + 0.1) 0.3 else 0.001) * sin(2 * PI * 1900 * t)).toFloat() }

    @Test fun `le nom est trouve ou qu'il soit dans la phrase`() {
        val ear = NameEar(whistle)
        for (at in listOf(0.65, 1.4, 2.5, 3.1, 4.7, 7.3)) {
            val heard = ear.find(sound(8.0, at))!!
            assertTrue("à $at s : ${heard.score}", heard.score > 2)
            assertEquals("à $at s", at + 0.05 - 0.6 + 0.85, heard.end / 16000.0, 0.1)
        }
        assertNull(ear.find(sound(8.0, 20.0)))
    }

    @Test fun `ce qui lui ressemble est reecoute, et la moyenne decide`() {
        // Chaque fois, le même son un quart de pas plus loin : 20 ms.
        val seen = mutableListOf<FloatArray>()
        NameEar { image, scores -> seen += image.copyOf(); scores.fill(5f) }.find(sound(3.2, 1.4))
        val bands = SoundImage.BANDS
        for (shift in 1..3) assertTrue("décalage $shift", seen[shift].copyOf(200 * bands).contentEquals(seen[0].copyOfRange(shift * 2 * bands, (shift * 2 + 200) * bands)))
        // Un bruit n'y ressemble que vu sous un seul angle ; le nom, lui, y ressemble toujours.
        for ((others, sure) in listOf(-3f to false, 1f to false, 6f to true)) {
            var times = 0
            val heard = NameEar { _, scores -> scores.fill(-5f); scores[5] = if (times++ == 0) 7f else others; scores[6] = scores[5] }.find(FloatArray(16000 * 2))!!
            assertEquals("$others", sure, heard.score >= NameEar.SURE); assertEquals("une écoute, puis trois autres un peu décalées", 4, times)
        }
        // Rien n'y ressemble : une seule écoute suffit.
        var times = 0
        assertNull(NameEar { _, scores -> times++; scores.fill(0.5f) }.find(FloatArray(16000 * 2))); assertEquals(1, times)
    }

    @Test fun `rien n'est invente apres la fin du son, et un son trop court ne contient pas le nom`() {
        // Le réseau dit oui partout : la meilleure place reste dans le son.
        val heard = NameEar { _, scores -> for (i in scores.indices) scores[i] = i.toFloat() }.find(FloatArray(16000 * 2))!!
        assertTrue("note ${heard.score}, fin ${heard.end}", heard.end <= 32000 && heard.score in 9f..12f)
        for (size in 17_700..60_000 step 333) NameEar { _, scores -> for (i in scores.indices) scores[i] = 30f + i }.find(FloatArray(size))!!.let { assertTrue("${it.end} sur $size", it.end < size) }
        // Ce qui suit la fin est montré au réseau comme du silence.
        NameEar { image, _ -> assertEquals(image.min(), image.last(), 0f) }.find(sound(2.0, 0.5))
        assertNull(NameEar(whistle).find(FloatArray(8000)))
    }
}
