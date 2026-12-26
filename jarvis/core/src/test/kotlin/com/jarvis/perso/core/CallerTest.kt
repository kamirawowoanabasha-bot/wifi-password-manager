package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Qui parle, et quand il a fini, rien qu'au volume : la télé ou des gens continuent de parler autour. */
class CallerTest {
    private var turn = 0

    /** [slices] tranches de 32 ms. Une voix monte et descend à chaque syllabe. [gain] : l'amplification appliquée avant d'arriver là. */
    private fun Caller.voice(slices: Int, level: Float, gain: Float = 1f) = repeat(slices) {
        val syllable = floatArrayOf(1.3f, 1.1f, 0.9f, 0.5f, 0.8f, 1.2f)[turn++ % 6]
        hear(FloatArray(512) { i -> if (i % 2 == 0) level * syllable * gain else -level * syllable * gain }, gain)
    }

    /** Du bruit, puis « Jarvis » dit plus fort que lui. */
    private fun called(voice: Float = 0.3f, noise: Float = 0.08f, gain: Float = 1f) = Caller().apply { voice(90, noise, gain); voice(20, voice, gain); called(0) }

    @Test fun `on sait qu'il s'est tu meme si d'autres parlent encore`() {
        val caller = called()
        caller.voice(40, 0.3f); assertEquals("il parle encore", 0, caller.quietFor(50))
        caller.voice(18, 0.08f); assertTrue("${caller.quietFor(68)}", caller.quietFor(68) in 16..20)
        caller.voice(18, 0.08f); assertTrue("${caller.quietFor(86)}", caller.quietFor(86) in 34..38)
    }

    @Test fun `il reprend apres une hesitation`() {
        val caller = called()
        caller.voice(30, 0.3f); caller.voice(16, 0.08f); assertTrue(caller.quietFor(56) > 10)
        caller.voice(12, 0.3f); assertEquals("sa voix est revenue", 0, caller.quietFor(68, Caller.BACK))
        caller.voice(20, 0.08f); assertTrue("compté depuis la dernière fois qu'il a parlé : ${caller.quietFor(88)}", caller.quietFor(88) in 16..24)
    }

    @Test fun `une voix qui faiblit un peu n'est pas un silence`() {
        val caller = called()
        caller.voice(30, 0.3f); caller.voice(20, 0.22f)
        assertEquals(0, caller.quietFor(60))
    }

    @Test fun `l'amplification du micro ne change rien`() {
        for (gain in listOf(1f, 6f, 40f)) {
            turn = 0
            val caller = called(0.01f, 0.0025f, gain)
            caller.voice(30, 0.01f, gain); caller.voice(20, 0.0025f, gain / 2)
            assertTrue("gain $gain : ${caller.quietFor(60)}", caller.quietFor(60) in 18..22); assertTrue("gain $gain", caller.silent)
            // L'amplification change en route : ce n'est pas lui qui parle moins fort.
            val louder = called(0.01f, 0.0025f, gain)
            louder.voice(30, 0.01f, gain); louder.voice(20, 0.01f, gain / 4)
            assertEquals("gain $gain", 0, louder.quietFor(60))
        }
    }

    @Test fun `apres son nom, le bruit d'avant n'est pas lui`() {
        val caller = called()
        assertFalse(caller.silent)
        caller.voice(20, 0.08f); assertTrue("il n'y a plus que le bruit d'avant", caller.silent)
        caller.voice(16, 0.25f); assertFalse("il se remet à parler", caller.silent)
        // Dans une pièce calme, il peut dire son nom fort, puis son ordre tout bas.
        val calm = called(0.3f, 0.001f)
        calm.voice(20, 0.03f); assertFalse(calm.silent)
        // La télé est aussi forte que lui : c'est peut-être lui.
        val loud = called(0.3f, 0.2f)
        loud.voice(20, 0.2f); assertFalse(loud.silent)
    }

    @Test fun `tant que personne n'a appele, rien n'est compare`() {
        val caller = Caller()
        caller.voice(60, 0.1f); assertFalse(caller.known); assertFalse(caller.silent)
        caller.called(5); assertTrue(caller.known)
        caller.forget(); assertFalse(caller.known); assertFalse(caller.silent)
        assertEquals("rien à comparer", 0, Caller().quietFor(30))
    }
}
