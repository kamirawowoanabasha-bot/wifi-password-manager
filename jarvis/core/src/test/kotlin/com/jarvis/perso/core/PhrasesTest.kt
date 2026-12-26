package com.jarvis.perso.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.IdentityHashMap

/** Quand une phrase est finie, et combien de temps il faut pour la comprendre. Le moteur et le détecteur de voix sont imités. */
class PhrasesTest {
    /** Une phrase comprise, et combien de silence il a fallu pour ça. */
    private class Said(val phrase: Phrase, val after: Int) { val text = phrase.text; val order = phrase.order; val frames = phrase.audio.size / 512 }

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
        private val written = mutableListOf<Pair<String, Float>>()
        private var frames = 0
        private var open = false
        override val script get() = Script(written.joinToString(" ") { it.first }, written.toList())
        override fun open() { drop(); open = true; opened += silence }
        override fun hear(samples: FloatArray): Int { check(open); waiting += samples; if (waiting.size < 40) return 0; read(); return 1 }
        override fun close(): Script { check(open); read(); closed += silence; return script.also { drop() } }
        override fun drop() { waiting.clear(); written.clear(); frames = 0; open = false }
        private fun read() { waiting.forEach { frames++; words[it]?.let { word -> written += word to (frames - 10) * 0.032f } }; waiting.clear(); clock += cost * 1_000_000 }
    }

    /** Oui après 150 ms de voix, non après 300 ms de silence. */
    private var speaking = false
    private var streak = 0
    private fun voice(samples: FloatArray): Boolean {
        val loud = samples[1] in setOf(VOICE, LOWER, OTHERS, SOFT)
        streak = if (loud != speaking) streak + 1 else 0
        if (streak * 32 >= if (speaking) 300 else 150) { speaking = !speaking; streak = 0 }
        return speaking
    }

    /** Reconnaît son nom à l'oreille : le dernier instant du mot porte la note dans le son lui-même. Il lui faut un nom entier, et un peu de suite. */
    private var searches = 0
    private fun name(sound: FloatArray): NameEar.Heard? {
        searches++
        val ends = (WORD..sound.size - AFTER).filter { sound[it] < 0 }
        return ends.minByOrNull { sound[it] }?.let { NameEar.Heard(-sound[it] * CALLED, it - 2 + 512) } ?: NameEar.Heard(-3f, 0)
    }

    /** Il a dit « Jarvis » tout court : l'ordre suit. */
    private var waiting = false

    private val phrases = Phrases(scribe, ::voice, { partials += it }, { said += Said(it, silence) }, mine = { waiting || WakeWord.find(it) != null }, name = ::name, nanos = { clock })

    private fun frame(level: Float) = FloatArray(512) { level }
    private fun quiet(ms: Int, level: Float = 0.001f) = repeat(ms / 32) { silence += 32; phrases.accept(frame(level)) }
    /** Un tiers de seconde par mot. Le dernier instant de chaque mot le rend lisible. */
    private fun talk(text: String, level: Float = VOICE) = text.split(' ').forEach { word -> repeat(10) { i -> silence = 0; phrases.accept(frame(level).also { if (i == 9) words[it] = word }) } }
    /** La télé, ou des gens autour : le détecteur de voix les entend, bien moins fort que lui. [silence] : depuis que lui s'est tu. */
    private fun others(text: String, overlap: Boolean = false) = (if (overlap) text.split(' ') else listOf("") + text.split(' ')).forEach { word -> repeat(10) { i -> silence += 32; phrases.accept(frame(OTHERS).also { if (i == 9 && word.isNotEmpty()) words[it] = word }) } }
    /** Un mot que la petite oreille écrit [written], et que l'autre prend pour « Jarvis » avec cette note. */
    private fun call(written: String, score: Float) = repeat(10) { i -> silence = 0; phrases.accept(frame(VOICE).also { if (i == 9) { if (written.isNotEmpty()) words[it] = written; it[2] = -score / CALLED } }) }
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

    @Test fun `son nom mal ecrit est reconnu a l'oreille, et l'ordre part aussi vite`() {
        quiet(1_000); call("charles", 5f); talk("monte le son"); quiet(2_000)
        assertEquals("Jarvis, monte le son", said.single().text)
        soon(Pause.SHORT_MS, said.single())
        assertEquals("l'ordre commence juste après le nom", (15 + 10) * 512, said.single().order)
        assertTrue("tout le son est gardé", said.single().frames > 55)
        assertTrue("$partials", partials.none { "charles" in it } && partials.last() == "Jarvis, monte le son")
    }

    @Test fun `il repond meme si rien n'est ecrit`() {
        quiet(1_000); call("", 5f); quiet(2_000)
        assertEquals("Jarvis", said.single().text); assertTrue(said.single().phrase.alone)
        assertEquals(listOf("Jarvis"), partials)
        // De loin, seul l'ordre est illisible : il vaut la peine d'être relu.
        said.clear(); call("", 5f); repeat(20) { silence = 0; phrases.accept(frame(VOICE)) }; quiet(2_000)
        with(said.single().phrase) {
            assertEquals("Jarvis", text); assertFalse(alone)
            assertEquals("Jarvis, monte le son", named("monte le son")); assertEquals("un mot sorti du bruit n'est pas un ordre", "", named("euh"))
        }
    }

    @Test fun `un son qui ressemble a son nom ne compte que devant un ordre clair`() {
        quiet(1_000); call("charles", 2f); talk("monte le son"); quiet(2_000)
        assertEquals("Jarvis, monte le son", said.last().text)
        assertTrue(said.last().order > 0 && said.last().phrase.sure)
        for (rest in listOf("est parti hier", "lance la partie sans moi", "")) {
            said.clear(); call("charles", 2f); if (rest.isNotEmpty()) talk(rest); quiet(2_000)
            assertEquals("charles $rest".trim(), said.single().text); assertFalse(said.single().phrase.sure)
            // Une relecture peut encore trouver l'ordre.
            assertEquals("Jarvis, ouvre youtube", said.single().phrase.named("ouvre youtube")); assertEquals("", said.single().phrase.named("il est parti hier"))
        }
        said.clear(); call("charles", 1f); talk("monte le son"); quiet(2_000)
        assertEquals("une note trop basse ne compte jamais", "charles monte le son", said.single().text); assertEquals(0, said.single().order)
    }

    @Test fun `quelqu'un dit j'arrive`() {
        // L'oreille s'y trompe parfois. Ce qui est écrit tranche, sauf si elle est vraiment sûre, ou qu'un ordre clair suit.
        for ((score, rest, expected) in listOf(Triple(5f, "", "j'arrive"), Triple(5f, "dans cinq minutes", "j'arrive dans cinq minutes"), Triple(8f, "", "Jarvis"), Triple(5f, "monte le son", "Jarvis, monte le son"), Triple(2f, "monte le son", "Jarvis, monte le son"))) {
            said.clear(); quiet(1_000); call("j'arrive", score); if (rest.isNotEmpty()) talk(rest); quiet(2_000)
            assertEquals("note $score", expected, said.single().text)
        }
        // « J'arrive maman ! », puis c'est bien à Jarvis qu'on parle.
        said.clear(); call("j'arrive", 5f); talk("maman il me reste deux petites choses à finir"); call("charles", 4.8f); talk("on fait quoi"); quiet(2_000)
        assertEquals("Jarvis, on fait quoi", said.single().text)
    }

    @Test fun `quand la tele parle, seul ce qui suit son nom compte`() {
        for (words in 4..12) {
            said.clear(); quiet(1_000); talk(List(words) { "bla" }.joinToString(" ")); call("j'avise", 5f); talk("ouvre youtube"); quiet(2_000)
            assertEquals("après $words mots", "Jarvis, ouvre youtube", said.single().text)
            assertEquals((15 + words * 10 + 10) * 512, said.single().order)
        }
    }

    @Test fun `rien n'est cherche quand le nom est deja ecrit`() {
        quiet(1_000); talk("jarvis ouvre discord et monte le son"); quiet(2_000)
        assertEquals(0, searches); assertEquals(0, said.single().order)
        // Une conversation : une recherche par tranche, et une quand la voix s'arrête.
        talk("on mange quoi ce soir maman"); quiet(2_000)
        assertTrue("$searches recherches", searches in 1..5)
        assertEquals("on mange quoi ce soir maman", said.last().text)
    }

    @Test fun `la voix reprend apres son nom reconnu a l'oreille`() {
        quiet(1_000); call("charles", 5f); quiet(500); talk("ouvre discord"); quiet(600); talk("et monte le son"); quiet(2_000)
        assertEquals("Jarvis, ouvre discord et monte le son", said.single().text)
        // La phrase d'après repart de zéro.
        talk("on mange quoi"); quiet(2_000)
        assertEquals("on mange quoi", said.last().text); assertEquals(0, said.last().order)
    }

    @Test fun `ce qui suit le nom est relu de plusieurs facons`() {
        val order = 16_000
        val script = Script("charles on tolérance", listOf("charles" to 0.4f, "on" to 1.02f, "tolérance" to 1.2f))
        val sound = FloatArray(48_000)
        val read = mutableListOf<Pair<Int, Float>>()
        fun again(times: Int, phrase: Phrase, script: Script) = phrase.again(times) { audio, shift -> read += audio.size to shift; script }
        assertEquals("on tolérance", Phrase.cut(script, order))
        // La fin du nom n'est connue qu'à peu près : le bon endroit est celui qui donne un ordre clair.
        assertEquals("monte le son", Phrase.cut(Script("vis monte le son", listOf("vis" to 0.95f, "monte" to 1.1f, "le" to 1.3f, "son" to 1.4f)), order))
        assertEquals("monte le son", Phrase.cut(Script("charles monte le son", listOf("charles" to 0.4f, "monte" to 0.8f, "le" to 1.3f, "son" to 1.4f)), order))
        assertEquals("", Phrase.cut(script, 40_000))

        val sure = Phrase("Jarvis, on tolérance", sound, order)
        // D'abord tout le son, décalé : l'ordre y est coupé au même endroit. Puis l'ordre seul, en gardant la fin du nom.
        assertEquals("Jarvis, monte le son", again(0, sure, Script("charles monte le son", listOf("charles" to 0.56f, "monte" to 1.2f, "le" to 1.4f, "son" to 1.5f))))
        assertEquals("Jarvis, monte le son", again(1, sure, Script("monte le son", listOf("monte" to 0.4f))))
        assertEquals(listOf(48_000 to 0.16f, 35_200 to 0.32f), read)
        // En dernier, encore un autre décalage : la coupure se déplace avec lui.
        assertEquals("Jarvis, monte le son", again(2, sure, Script("charles tolérance monte le son", listOf("charles" to 0.9f, "tolérance" to 1.2f, "monte" to 1.55f, "le" to 1.7f, "son" to 1.8f))))
        // Son nom est écrit, ou personne ne l'a dit : toute la phrase est relue.
        read.clear(); val plain = Phrase("jarvis keller est-il", sound)
        assertEquals("jarvis quelle heure est-il", again(0, plain, Script("jarvis quelle heure est-il"))); again(1, plain, Script(""))
        assertEquals(listOf(48_000 to 0.8f, 48_000 to 0.32f), read)
        // L'autre oreille n'écoute que l'ordre, sauf si le nom n'est pas sûr.
        assertEquals(listOf(35_200, 48_000, 48_000), listOf(sure, Phrase("charles", sound, order, sure = false), plain).map { it.sound().size })
    }

    @Test fun `des gens parlent autour, et l'ordre part quand meme`() {
        others("on mange quoi ce soir maman"); call("charles", 5f); talk("monte le son"); others("il reste des pâtes dans le frigo je crois bien")
        assertEquals("sans leurs mots", "Jarvis, monte le son", said.first().text)
        assertTrue("après ${said.first().after} ms", said.first().after in 550..900)
        assertTrue("ni leurs voix, pour une autre oreille", said.first().phrase.audio.size - said.first().order < (30 + 12) * 512)
        // Son nom est écrit : c'est pareil.
        quiet(1_000); said.clear()
        others("on mange quoi ce soir maman"); quiet(1_500); said.clear(); talk("jarvis ouvre youtube"); others("il reste des pâtes dans le frigo je crois bien")
        assertEquals("jarvis ouvre youtube", said.first().text)
        assertTrue("après ${said.first().after} ms", said.first().after in 550..1_300)
    }

    @Test fun `une autre voix, d'abord presque aussi forte, ne le retarde pas`() {
        others("on mange quoi ce soir maman"); call("charles", 5f); talk("monte le son")
        quiet(480, level = LOWER); others("il reste des pâtes dans le frigo", overlap = true)
        assertEquals("Jarvis, monte le son", said.first().text); assertTrue("après ${said.first().after} ms", said.first().after in 550..830)
    }

    @Test fun `il parle un peu moins fort a la fin, et ce n'est pas fini`() {
        quiet(1_000); call("charles", 5f); talk("ouvre discord"); talk("et monte le son puis mets les paroles", LOWER); quiet(2_000)
        assertEquals("Jarvis, ouvre discord et monte le son puis mets les paroles", said.single().text)
        said.clear(); others("on mange quoi ce soir maman"); call("charles", 5f); talk("ouvre discord"); talk("et monte le son", LOWER); others("il reste des pâtes dans le frigo je crois bien")
        assertEquals("Jarvis, ouvre discord et monte le son", said.first().text)
    }

    @Test fun `de deux sons qui ressemblent a son nom, le plus ressemblant l'emporte`() {
        quiet(1_000); call("charles", 4f); talk("monte le son et ouvre"); call("discord", 2f); quiet(2_000)
        assertEquals("Jarvis, monte le son et ouvre discord", said.single().text)
    }

    @Test fun `il hesite pendant que les autres parlent`() {
        others("on mange quoi ce soir maman"); call("charles", 5f); talk("ouvre discord et"); others("euh oui"); talk("monte le son"); others("il reste des pâtes dans le frigo je crois bien")
        assertTrue(said.first().text, said.first().text.startsWith("Jarvis, ouvre discord et") && said.first().text.endsWith("monte le son"))
    }

    @Test fun `il l'appelle, puis donne son ordre alors que les autres parlent toujours`() {
        others("on mange quoi ce soir maman"); call("charles", 5f); others("il reste des pâtes dans le frigo", overlap = true)
        assertEquals("Jarvis", said.single().text); assertTrue("il répond tout de suite, sans rien relire", said.single().phrase.alone); said.clear()
        // Leurs mots ne sont pas un ordre : rien ne part tant que lui ne parle pas.
        waiting = true
        others("dans le"); assertTrue(said.isEmpty() && !phrases.busy)
        talk("monte le son"); others("frigo je crois bien ou alors une pizza")
        assertEquals("monte le son", said.first().text.removePrefix("le ").removePrefix("dans le "))
        // On ne l'attend plus : n'importe qui peut de nouveau parler.
        waiting = false; quiet(1_500); said.clear(); others("on mange quoi ce soir"); quiet(1_500)
        assertEquals("on mange quoi ce soir", said.single().text)
    }

    @Test fun `un ordre dit tout bas apres son nom compte aussi`() {
        quiet(3_000); call("charles", 5f); quiet(1_500); waiting = true; said.clear()
        talk("monte le son", SOFT); quiet(2_000)
        assertEquals("monte le son", said.single().text)
    }

    @Test fun `les bouts de mots redeviennent des mots`() {
        val script = Script.of("J’arrive monte", arrayOf(" J", "’", "arri", "ve", "▁", "mon", "te"), floatArrayOf(0.4f, 0.5f, 0.6f, 0.7f, 1f, 1.1f, 1.2f))
        assertEquals("J’arrive monte", script.after(0f)); assertEquals("monte", script.after(0.6f)); assertEquals("", script.after(1.05f))
        assertEquals("J’arrive monte", script.text)
        assertEquals("son nom n'est pas toujours au début", 1.4f, Script("ah oui jarvis monte le son", listOf("ah" to 0.8f, "oui" to 1.1f, "jarvis" to 1.4f, "monte" to 1.9f, "le" to 2.1f, "son" to 2.2f)).called()); assertEquals(null, script.called())
        assertEquals("", Script.of("", arrayOf(), floatArrayOf()).after(0f))
    }

    private companion object {
        const val VOICE = 0.3f
        /** Presque deux fois moins fort : c'est toujours lui. */
        const val LOWER = 0.17f
        /** Douze décibels moins fort, puis une voix basse dans une pièce calme. */
        const val OTHERS = 0.075f
        const val SOFT = 0.03f
        /** Un échantillon négatif porte la note du nom, divisée par cette valeur. */
        const val CALLED = 100f
        /** Ce que dure le nom, et ce qu'il faut entendre après lui. */
        const val WORD = 10 * 512
        const val AFTER = 7 * 512
    }
}
