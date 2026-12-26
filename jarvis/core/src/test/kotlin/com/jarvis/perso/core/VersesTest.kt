package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Retrouver une phrase dans des paroles. Celles-ci sont inventées. */
class VersesTest {
    private val lines = listOf(
        "Je marche seul dans la ville endormie", "Les lumières brillent au loin", "J'suis pas rentré, j'ai perdu l'heure", "Bébé, fais-moi plaisir", "Laisse-moi le temps de revenir", "♪",
        "On ira voir la mer demain", "Et compter les bateaux", "Bébé, fais-moi confiance", "Bébé, fais-moi plaisir", "Oh oh oh", "Demain",
    )

    private fun at(wanted: String) = Verses.find(wanted, lines)?.at

    @Test fun `dite telle quelle, en partie, ou mal entendue`() {
        assertEquals("la première fois qu'elle passe", 3, at("bébé fais-moi plaisir"))
        assertEquals(3, at("fais moi plaisir")); assertEquals(3, at("bébé fais moi plaisirs")); assertEquals(3, at("baby fais-moi plaisir"))
        assertEquals("pas celle qui commence pareil", 8, at("bébé fais-moi confiance"))
        assertEquals(2, at("je suis pas rentré j'ai perdu l'heure")); assertEquals(2, at("j'ai perdu leur"))
        assertEquals(1, at("les lumières brille au loin")); assertEquals(0, at("je marche seule dans la ville"))
        assertEquals(6, at("voir la mer"))
    }

    @Test fun `a cheval sur deux lignes, c'est la premiere`() {
        assertEquals(6, at("on ira voir la mer demain et compter les bateaux"))
        assertEquals(3, at("fais-moi plaisir laisse-moi le temps"))
        assertEquals("la suite de la phrase ne la déplace pas", 7, at("compter les bateaux"))
    }

    @Test fun `rien qui y ressemble`() {
        for (said in listOf("le chat dort sur le canapé", "tu peux pas comprendre", "la voiture est garée", "bateau volant", "non", "")) assertNull(said, at(said))
    }

    @Test fun `un seul mot doit etre exact`() {
        assertEquals("la ligne entière, plutôt qu'un mot d'une autre", 11, at("demain")); assertEquals(4, at("revenir")); assertNull(at("devenir")); assertNull(at("mairie"))
        assertEquals("même tout petit", 10, at("oh")); assertNull(at("ah")); assertNull(at("ma"))
    }

    @Test fun `sure ou seulement possible`() {
        assertTrue(Verses.find("bébé fais-moi plaisir", lines)!!.score >= Verses.SURE)
        assertTrue(Verses.find("bébé fais-moi désir", lines)!!.score.let { it >= Verses.POSSIBLE })
    }
}
