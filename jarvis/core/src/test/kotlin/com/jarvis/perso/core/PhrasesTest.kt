package com.jarvis.perso.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.IdentityHashMap

/** Quand une phrase est finie, et combien de temps il faut pour la comprendre. Le moteur et le détecteur de voix sont imités. */
class PhrasesTest {
    /** Une phrase comprise, et combien de silence il a fallu pour ça. */
    private class Said(val text: String, val after: Int, val frames: Int)

    private val said = mutableListOf<Said>()
    private val partials = mutableListOf<String>()
    private val words = IdentityHashMap<FloatArray, String>()
    private var silence = 0
    private var clock = 0L
    /** Ce que le téléphone met pour lire une tranche, en millisecondes. */
    private var cost = 100L
    /** À quel moment du silence le moteur s'est mis à écouter, ou à réécouter. */
    private val opened = mutableListOf<Int>()
    /** À quel moment du silence la fin de chaque phrase a été lue. */
    private val closed = mutableListOf<Int>()

    /** Lit quarante morceaux de son à la fois, comme le vrai. */
    private val scribe = object : Scribe {
        private val waiting = mutableListOf<FloatArray>()
        private val written = mutableListOf<String>()
        private var open = false
        override val text get() = written.joinToString(" ")
        override fun open() { drop(); open = true; opened += silence }
        override fun hear(samples: FloatArray): Int { check(open); waiting += samples; if (waiting.size < 40) return 0; read(); return 1 }
        override fun close(): String { check(open); read(); closed += silence; return text.also { drop() } }
        override fun drop() { waiting.clear(); written.clear(); open = false }
        private fun read() { waiting.mapNotNullTo(written) { words[it] }; waiting.clear(); clock += cost * 1_000_000 }
    }

    /** Oui après 150 ms de voix, non après 300 ms de silence. */
    private var speaking = false
    private var streak = 0
    private fun voice(samples: FloatArray): Boolean {
        val loud = samples[1] == VOICE
        streak = if (loud != speaking) streak + 1 else 0
        if (streak * 32 >= if (speaking) 300 else 150) { speaking = !speaking; streak = 0 }
        return speaking
    }

    private val phrases = Phrases(scribe, ::voice, { partials += it }, { text, audio -> said += Said(text, silence, audio.size / 512) }, mine = { WakeWord.find(it) != null }, nanos = { clock })

    private fun frame(level: Float) = FloatArray(512) { level }
    private fun quiet(ms: Int, level: Float = 0.001f) = repeat(ms / 32) { silence += 32; phrases.accept(frame(level)) }
    /** Un tiers de seconde par mot. Le dernier instant de chaque mot le rend lisible. */
    private fun talk(text: String) = text.split(' ').forEach { word -> repeat(10) { i -> silence = 0; phrases.accept(frame(VOICE).also { if (i == 9) words[it] = word }) } }
    private fun soon(ms: Int, phrase: Said) = assertTrue("« ${phrase.text} » après ${phrase.after} ms au lieu de $ms", phrase.after in ms - 32..ms + 40)

    @After fun forget() { Phrasebook.entries = emptyList() }

    @Test fun `un ordre complet part des que le silence suffit`() {
        quiet(1_000); talk("jarvis monte le son"); quiet(2_000)
        assertEquals("jarvis monte le son", said.single().text)
        soon(Pause.SHORT_MS, said.single())
        assertEquals("la fin est lue une seule fois, dès que la voix s'arrête", listOf(320), closed)
        assertEquals("jarvis monte le son", partials.last())
    }

    @Test fun `un ordre qui pourrait continuer attend plus, sans rien relire`() {
        quiet(1_000); talk("jarvis ouvre discord"); quiet(2_000)
        assertEquals("jarvis ouvre discord", said.single().text)
        soon(Pause.NORMAL_MS, said.single())
        assertEquals(listOf(320), closed); assertEquals(1, opened.size)
    }

    @Test fun `le nom d'une routine part encore plus vite, si c'est vraiment silencieux`() {
        Phrasebook.entries = listOf(Phrasebook.Entry("en bien bien"))
        quiet(1_000); talk("jarvis en bien bien"); quiet(2_000)
        soon(Pause.NOW_MS, said.single())
        // Le détecteur n'est pas encore sûr, mais on reparle déjà : couper maintenant avalerait la suite.
        talk("jarvis en bien bien"); quiet(320); quiet(1_500, level = VOICE * 0.6f)
        soon(Pause.SHORT_MS, said.last())
        assertEquals(2, said.size)
    }

    @Test fun `une phrase interrompue n'est pas coupee en deux`() {
        quiet(1_000); talk("jarvis ouvre discord"); quiet(600); talk("et monte le son"); quiet(2_000)
        assertEquals("jarvis ouvre discord et monte le son", said.single().text)
        assertEquals("tout le son est gardé, avec la demi-seconde d'avant", 15 + 30 + 18 + 40 + 27, said.single().frames)
        // Un mot qui en annonce d'autres : il attend plus longtemps.
        said.clear(); opened.clear(); talk("jarvis monte le son et"); quiet(1_300); talk("ouvre discord"); quiet(2_000)
        assertEquals("jarvis monte le son et ouvre discord", said.single().text)
        assertEquals("la suite va venir : il se remet à écouter pendant le silence, pas quand la voix reprend", listOf(0, 320), opened)
        // Deux hésitations dans la même phrase.
        said.clear(); talk("jarvis"); quiet(500); talk("ouvre"); quiet(500); talk("la bibliothèque de spotify"); quiet(2_000)
        assertEquals("jarvis ouvre la bibliothèque de spotify", said.single().text)
    }

    @Test fun `une conversation autour ne coute rien de plus`() {
        quiet(1_000); talk("on mange quoi ce soir maman"); quiet(2_000)
        assertEquals("on mange quoi ce soir maman", said.single().text)
        soon(Pause.NORMAL_MS, said.single())
        assertEquals("sa fin n'est lue qu'une fois la phrase finie", said.map { it.after }, closed); assertEquals(1, opened.size)
    }

    @Test fun `un telephone trop lent n'en fait pas plus`() {
        cost = 2_000
        quiet(1_000); talk("jarvis monte le son"); quiet(2_000)
        assertEquals("jarvis monte le son", said.single().text)
        assertEquals("pas de lecture en avance : il n'aurait pas fini à temps", said.map { it.after }, closed)
        // Il redevient rapide : il s'en aperçoit tout seul.
        cost = 50; said.clear(); closed.clear()
        repeat(4) { talk("jarvis monte le son"); quiet(2_000) }
        assertEquals(320, closed.last())
        // Assez rapide pour lire la fin d'une phrase, mais pas pour en relire une longue si la voix reprend.
        cost = 250; repeat(4) { talk("jarvis monte le son"); quiet(2_000) }
        assertEquals(320, closed.last()); said.clear(); closed.clear()
        talk("jarvis monte le son puis ouvre discord et ensuite baisse un peu la luminosité puis coupe le son"); quiet(2_000)
        assertEquals(said.map { it.after }, closed)
    }

    @Test fun `on peut tout oublier, et une phrase sans fin est coupee`() {
        quiet(1_000); talk("jarvis monte le"); phrases.reset(); quiet(2_000)
        assertTrue(said.isEmpty()); assertEquals("", phrases.partial)
        talk(List(90) { "bla" }.joinToString(" "))
        assertEquals(1, said.size); assertTrue(said.single().frames in 780..805)
    }

    private companion object { const val VOICE = 0.3f }
}
