package com.jarvis.perso.core

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Un ordre mal entendu redevient celui qui sonne pareil ; une phrase ordinaire, jamais. */
class NearestTest {
    @After fun forget() { Nearest.apps = emptyList() }

    private fun mended(text: String) = Nearest.mend(text)?.first

    @Test fun `un ordre mal ecrit retrouve celui qui sonne pareil`() {
        for ((heard, meant) in listOf(
            "Jarvis, toute le son" to "coupe le son",
            "Jarvis, sur Telegram" to "ouvre Telegram",
            "Jarvis, pour Instagram." to "ouvre Instagram",
            "Jarvis, Jean son précédente" to "chanson précédente",
            "Jarvis, d’être la luminosité" to "baisse la luminosité",
            "Jarvis, qu’elle résine" to "quelle heure est-il",
            "Jarvis, mante le san" to "monte le son",
        )) assertEquals("Jarvis, $meant", mended(heard)?.trimEnd('.'))
    }

    @Test fun `des ordres dits de loin que l'oreille ecrit de travers`() {
        for ((heard, meant) in listOf("ouvre le son enfant" to "ouvre le son en grand", "monte le son à fond" to "volume à fond", "réveille-moi six vers quinze" to "réveille-moi à six heures quinze", "Is, ouvre YouTube" to "ouvre YouTube", "Samuel" to "annule", "Spoil" to "scrolle", "ouvre spotifier la sept heures" to "ouvre Spotify à sept heures"))
            assertEquals(heard, CommandParser.parse(meant)!!, CommandParser.parse(heard))
    }

    @Test fun `seul l'ordre incompris change`() {
        assertEquals("Jarvis, ouvre Facebook et descends la page", mended("Jarvis, sur Facebook et descends la page"))
        assertEquals("Jarvis, ouvre YouTube et va dans la bibliothèque", mended("Jarvis, ouvre YouTube et là dans la bibliothèque"))
        assertEquals("la note du moins sûr des deux", Nearest.find("mante le san")!!.second, Nearest.mend("Jarvis, mante le san et verrou les crans")!!.second, 0.0)
        assertNull("tout est compris : rien à réparer", mended("Jarvis, ouvre Facebook et descends la page"))
        assertNull("un seul morceau sans rapport suffit", mended("Jarvis, sur Facebook et raconte-moi ta vie depuis le début"))
        assertEquals("sans son nom non plus, si on lui parle déjà", "coupe le son", mended("toute le son"))
    }

    @Test fun `une phrase ordinaire ne devient jamais un ordre`() {
        for (text in listOf(
            "raconte-moi une blague", "c'est quoi la capitale du Japon", "tu t'appelles comment", "on mange quoi ce soir", "il est pas là", "la réunion est à quelle heure", "merci beaucoup", "je parlais pas à toi",
            "éteins la télé", "désinstalle Instagram", "efface ce message", "mets la table", "le chat dort sur le canapé", "tout", "oui", "euh", "",
        )) assertNull("« $text » → ${mended("Jarvis, $text")}", mended("Jarvis, $text"))
    }

    @Test fun `dans le doute, rien`() {
        assertNull("la première, ou la dernière ?", Nearest.find("clique sur la vidéo")); assertNull("le quatrième, ou le cinquième ?", Nearest.find("clique sur le lième son"))
        assertNull("si peu de sons ressemblent vite à autre chose", Nearest.find("ce croque"))
        assertTrue("le « s » de « Jarvis » glisse sur le premier mot", Nearest.find("s'coupe le son")!!.second > 0.95)
    }

    @Test fun `les applications du telephone comptent aussi`() {
        assertNull(mended("Jarvis, sur Blablacar"))
        Nearest.apps = listOf("BlaBlaCar", "Doctolib")
        assertEquals("Jarvis, ouvre BlaBlaCar", mended("Jarvis, sur Blablacar")); assertEquals("Jarvis, ouvre Doctolib", mended("Jarvis, sur docteur lib"))
    }

    @Test fun `chaque ordre de la liste veut dire quelque chose, sans rien envoyer ni effacer`() {
        for (order in Nearest.orders) {
            val command = CommandParser.plan(order).single().command
            assertNotNull(order, command)
            assertTrue(order, command !is Command.SendMessage && command !is Command.Call && command !is Command.Install && command !is Command.AskAi)
            assertEquals("lui-même", order, Nearest.find(order)?.first)
        }
    }

    @Test fun `les lettres deviennent des sons`() {
        for ((a, b) in listOf("chanson" to "chant son", "éteint" to "éteins", "vidéo" to "vidéau", "Jarvis monte le son" to "jarvis montent le sont", "fait" to "fais"))
            assertEquals("$a / $b", Nearest.sound(a), Nearest.sound(b))
        assertTrue(Nearest.sound("coupe le son") != Nearest.sound("monte le son"))
    }
}
