package com.jarvis.perso.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Reconnaître le nom d'une routine comme la petite oreille l'écrit : tout ceci vient de vraies transcriptions de seize voix de synthèse. */
class PhrasebookTest {
    private val names = listOf("en bien bien", "bonne nuit", "je rentre à la maison", "mode discret", "c'est parti", "ambiance musique", "au boulot", "mode vidéo")

    @Before fun learn() { Phrasebook.entries = names.map { Phrasebook.Entry(it) } }
    @After fun forget() { Phrasebook.entries = emptyList() }

    /** La routine reconnue dans une phrase entière, « Jarvis » compris. */
    private fun heard(text: String) = WakeWord.find(text)?.let(Phrasebook::find)?.name

    @Test fun `une routine est reconnue meme mal ecrite`() {
        val cases = mapOf(
            "Jarvis en bien bien" to "en bien bien", "Gervi sent bien." to "en bien bien", "Jarvi en bien." to "en bien bien", "Gervisse en bien" to "en bien bien",
            "Gervice est parti." to "c'est parti", "Gerbis c’est parti." to "c'est parti", "Jarvi mode discret." to "mode discret", "Jarvie, monde discret." to "mode discret", "Javis monde vidéo." to "mode vidéo",
            "Jarvis, je rentre par la maison." to "je rentre à la maison", "Jarvi au boulot" to "au boulot", "Jarvis, bonnes nuits" to "bonne nuit",
            // Son « Jarvis » est méconnaissable, mais suivi d'une de ses phrases.
            "Je revis, ambiance musique" to "ambiance musique", "J’envie, en bien" to "en bien bien", "J’invis mode vidéo" to "mode vidéo", "Gerbie c’est parti." to "c'est parti",
        )
        val wrong = cases.filter { (text, name) -> heard(text) != name }.map { "« ${it.key} » → ${heard(it.key)} au lieu de « ${it.value} »" }
        assertTrue(wrong.joinToString("\n", prefix = "\n"), wrong.isEmpty())
        Phrasebook.entries = emptyList()
        assertNull("sans routine, ce n'est pas pour lui", WakeWord.find("J’envie, en bien"))
    }

    @Test fun `d'autres phrases ne lancent rien`() {
        for (text in listOf("c'est bien", "très bien", "merci bien", "ça va bien", "un bien", "bien", "bonne année", "bonne idée", "bonsoir", "mode avion", "je rentre du travail", "c'est fini", "c'est pas ça", "au lit", "à la maison", "musique", "en arrière", "monte la vidéo", ""))
            assertNull(text, Phrasebook.find(text))
        for (text in listOf("Charlie, bonne nuit", "La vie, c'est parti", "Allez, au boulot", "On rentre, mode discret", "J'arrive, c'est parti", "Maman bonne nuit")) assertNull(text, WakeWord.find(text))
        // Un ordre clair reste un ordre, même s'il ressemble à une routine.
        Phrasebook.entries = listOf(Phrasebook.Entry("montre le son"), Phrasebook.Entry("ouvre Spotifaille"))
        assertNull(Phrasebook.near("quelle heure est-il"))
        assertFalse(Phrasebook.find("monte le son")?.name == "ouvre Spotifaille")
        assertNull(Phrasebook.find("ouvre Spotify et baisse le son"))
        Phrasebook.entries = listOf(Phrasebook.Entry("allumez les lampes"))
        assertNull(Phrasebook.find("allume la lampe")); assertEquals("allumez les lampes", Phrasebook.find("allumer les lampes")?.name)
    }

    @Test fun `dans le doute, il propose la plus proche`() {
        assertEquals("en bien bien", Phrasebook.near("un bien")?.name)
        assertEquals("au boulot", Phrasebook.near("ce boulot")?.name)
        assertEquals("mode vidéo", Phrasebook.near("monte vidéo")?.name)
        for (text in listOf("très bien", "ça va bien", "bonne année", "mode avion", "raconte une blague", "au revoir")) assertNull(text, Phrasebook.near(text))
        Phrasebook.entries = listOf(Phrasebook.Entry("mode vidéo un"), Phrasebook.Entry("mode vidéo deux"))
        assertNull("deux noms se ressemblent : il ne choisit pas seul", Phrasebook.find("mode vidéo"))
        Phrasebook.entries = listOf(Phrasebook.Entry("mode vidéo dix"), Phrasebook.Entry("mode vidéo six"))
        assertNull(Phrasebook.near("mode vidéo"))
    }

    @Test fun `deux noms qui s'entendent pareil, mais les chiffres comptent`() {
        assertTrue(Phrasebook.same("en bien", "en bien bien")); assertTrue(Phrasebook.same("Bonnes nuits", "bonne nuit"))
        assertFalse(Phrasebook.same("série 1", "série 11")); assertFalse(Phrasebook.same("mode vidéo", "mode discret")); assertFalse("trop court pour en être sûr", Phrasebook.same("go", "go go"))
        Phrasebook.entries = listOf(Phrasebook.Entry("ma longue série 1"))
        assertNull(Phrasebook.find("ma longue série 2")); assertNull(Phrasebook.near("ma longue série 2")); assertEquals("ma longue série 1", Phrasebook.find("mes longues séries 1")?.name)
    }

    @Test fun `ce que l'oreille a deja ecrit suffit`() {
        Phrasebook.entries = listOf(Phrasebook.Entry("en bien bien", heard = setOf("ton pain"), calls = setOf("j avais un bien")), Phrasebook.Entry("bonne nuit"))
        assertEquals("en bien bien", heard("Jarvis, ton pain."))
        assertEquals("en bien bien", heard("J’avais un bien."))
        assertNull(heard("J’avais un bien immobilier.")); assertNull("sans « Jarvis », ce n'est pas pour lui", WakeWord.find("ton pain"))
        assertTrue(Phrasebook.plausible("en bien bien", "sent bien")); assertTrue(Phrasebook.plausible("jarvis en bien bien", "j ai ravisant bien"))
        assertFalse(Phrasebook.plausible("en bien bien", "quelle heure est-il")); assertFalse(Phrasebook.plausible("bonne nuit", "lis mes messages"))
    }

    @Test fun `le nom d'une routine n'attend pas la suite`() {
        for (text in listOf("Jarvis, bonne nuit", "Gervi sent bien.", "bonne nuit")) assertEquals(text, Pause.NOW_MS, Pause.after(text))
        assertEquals(Pause.LONG_MS, Pause.after("Jarvis, bonne nuit et")); assertEquals(Pause.NORMAL_MS, Pause.after("Jarvis"))
        Phrasebook.entries += Phrasebook.Entry("bonne nuit les enfants")
        assertEquals("une autre commence pareil", Pause.NORMAL_MS, Pause.after("Jarvis, bonne nuit"))
        assertEquals(Pause.NOW_MS, Pause.after("Jarvis, bonne nuit les enfants"))
        // Son nom s'arrête sur un mot qui, d'habitude, en annonce d'autres.
        assertEquals(Pause.LONG_MS, Pause.after("Jarvis, je suis là")); Phrasebook.entries += Phrasebook.Entry("je suis là"); assertEquals(Pause.NOW_MS, Pause.after("Jarvis, je suis là"))
    }

    @Test fun `une phrase claire n'est pas reecoutee`() {
        for (text in listOf("Gervi sent bien.", "Jarvis, monte le son", "Jarvis, pause", "Jarvis, vidéo suivante", "Jarvis, éteins la lampe")) assertTrue(text, Hearing.sure(text))
        for (text in listOf("Jarvis", "bonne nuit", "Jarvis, ouvre Spotify", "Jarvis, mets le volume à trente", "Jarvis, réveille-moi à sept heures", "Jarvis, appelle maman", "Jarvis, un bien", "Jarvis, raconte une blague", "Jarvis, raccroche"))
            assertFalse(text, Hearing.sure(text))
        assertTrue(Hearing.sure("bonne nuit", called = true))
        assertEquals(Hearing.CLEAR, Hearing.clarity("Gervi sent bien."), 0.0)
    }

    @Test fun `son nom mal ecrit avant une routine est retenu aussi`() {
        val learner = NameLearner()
        learner.ignored("Charlie, au boulot", 0)
        assertNull("il a dit autre chose", learner.understood("en bien bien", 5_000))
        learner.ignored("Charlie, bonne nuit", 0)
        assertEquals("Charlie", learner.understood("bonne nuit", 5_000))
    }
}
