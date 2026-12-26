package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DialogueTest {
    private fun check(vararg cases: Pair<String, List<Command?>>) {
        val wrong = cases.mapNotNull { (text, expected) ->
            val actual = CommandParser.plan(text).map { it.command }
            if (actual == expected) null else "« $text »\n   → $actual\n   au lieu de $expected"
        }
        assertTrue(wrong.joinToString("\n", prefix = "\n"), wrong.isEmpty())
    }

    @Test fun rappels() = check(
        "rappelle-moi dans dix minutes de sortir le plat du four" to listOf(Remind("sortir le plat du four", Moment.In(600))),
        "rappelle-moi de sortir le plat du four dans dix minutes" to listOf(Remind("sortir le plat du four", Moment.In(600))),
        "rappelle-moi à dix-huit heures d'appeler maman" to listOf(Remind("appeler maman", Moment.At(18, 0))),
        "rappelle-moi d'appeler le médecin demain à neuf heures et demie" to listOf(Remind("appeler le médecin", Moment.At(9, 30, 1))),
        "rappelle-moi demain matin à 8h de prendre mes médicaments" to listOf(Remind("prendre mes médicaments", Moment.At(8, 0, 1, sure = true))),
        "mets un rappel ce soir à huit heures pour la réunion" to listOf(Remind("la réunion", Moment.At(20, 0, sure = true))),
        "rappelle-moi dans trois quarts d'heure de rentrer" to listOf(Remind("rentrer", Moment.In(2700))),
        "rappelle-moi dans une demi-heure" to listOf(Remind("", Moment.In(1800))),
        "rappelle-moi dans une heure et quart de rentrer" to listOf(Remind("rentrer", Moment.In(4500))),
        "rappelle-moi d'acheter du pain et d'appeler Karim à midi" to listOf(Remind("acheter du pain et d'appeler Karim", Moment.At(12, 0, sure = true))),
        "rappelle-moi d'acheter du pain" to listOf(Remind("acheter du pain", null)),
        "rappelle-moi de sortir le plat dans dix minutes et mets de la musique" to listOf(Remind("sortir le plat", Moment.In(600)), MediaControl(Media.PLAY)),
        "quels sont mes rappels" to listOf(ReadReminders),
        "annule mes rappels" to listOf(CancelReminders),
        "rappelle-moi le nom du président" to listOf(null),
        "réveille-moi dans vingt minutes" to listOf(Timer(1200)),
    )

    @Test fun memoire() = check(
        "retiens que je m'appelle Karim et que j'habite à Lyon" to listOf(Remember("je m'appelle Karim et que j'habite à Lyon")),
        "souviens-toi que ma sœur s'appelle Inès" to listOf(Remember("ma sœur s'appelle Inès")),
        "n'oublie pas que je suis végétarien" to listOf(Remember("je suis végétarien")),
        "qu'est-ce que tu sais sur moi ?" to listOf(Recall),
        "dis-moi ce que tu as retenu" to listOf(Recall),
        "oublie tout" to listOf(Forget(null)),
        "oublie ce que tu sais sur ma sœur" to listOf(Forget("ma sœur")),
        "oublie que je suis végétarien" to listOf(Forget("je suis végétarien")),
        "oublie ça" to listOf(Stop),
        "qu'est-ce que tu sais sur Napoléon" to listOf(null),
    )

    @Test fun routines() = check(
        "quand je dis bonne nuit, coupe le son et éteins la lampe" to listOf(Routine("bonne nuit", "coupe le son et éteins la lampe")),
        "quand je dis au boulot, ouvre Maps puis lance de la musique" to listOf(Routine("au boulot", "ouvre Maps puis lance de la musique")),
        "retiens que quand je dis je pars tu mets le volume à fond" to listOf(Routine("je pars", "mets le volume à fond")),
        "quand je dis SOS appelle maman" to listOf(Routine("SOS", "appelle maman")),
        "quand je dis bonne nuit volume à 0 et mets un minuteur de cinq minutes" to listOf(Routine("bonne nuit", "volume à 0 et mets un minuteur de cinq minutes")),
        "quand je dis réveil du matin volume à fond" to listOf(Routine("réveil du matin", "volume à fond")),
        "quand je dis bonne nuit lampe éteinte et coupe le son" to listOf(null),
        "si je te dis que j'ai faim, tu fais quoi ?" to listOf(null),
        "quand je dis haxmell, ouvre Outlook" to listOf(Teach("haxmell", "Outlook")),
        "quand je dis mes mails tu dois ouvrir Gmail" to listOf(Teach("mes mails", "Gmail")),
        "quand je dis la musique ça veut dire Spotify" to listOf(Teach("la musique", "Spotify")),
    )

    @Test fun `on peut lui couper la parole`() {
        val spoken = "Il est dix-neuf heures quarante-cinq et la batterie est presque vide."
        listOf("Stop", "Non stop", "Chut", "Jarvis stop", "Tais-toi", "C'est bon, arrête", "Jarvis, arrête").forEach { assertEquals(it, Echo.Cut.Hush, Echo.cut(it, spoken)) }
        assertEquals(Echo.Cut.Called("ouvre YouTube"), Echo.cut("Jarvis ouvre YouTube", spoken))
        assertEquals(Echo.Cut.Called(""), Echo.cut("Jarvis", spoken))
        assertEquals("sa voix puis la nôtre", Echo.Cut.Called("ouvre YouTube"), Echo.cut("la batterie est Jarvis ouvre YouTube", spoken))
        listOf("Il est dix-neuf heures", "quarante-cinq et la batterie", "la batterie est presque vide", "", "Oui d'accord").forEach { assertNull(it, Echo.cut(it, spoken)) }
        // Il dit lui-même « Jarvis » ou « stop » : ce n'est pas une interruption.
        assertNull(Echo.cut("Jarvis est prêt", "Jarvis est prêt, dis-moi ce que tu veux."))
        assertNull(Echo.cut("Stop", "Dis « stop » pour arrêter."))
        assertTrue(Echo.repeats("la batterie est presque vide", spoken))
        assertFalse(Echo.repeats("ouvre YouTube", spoken)); assertFalse(Echo.repeats("oui", "Veux-tu que j'envoie le message ?"))
    }

    @Test fun `la fin de phrase vient plus vite quand l'ordre est complet`() {
        listOf("Jarvis monte le son", "Jarvis quelle heure est-il", "Jarvis allume la lampe torche", "oui", "Jarvis pause", "Jarvis coupe le son", "mets un minuteur de dix minutes").forEach { assertEquals(it, Pause.SHORT_MS, Pause.after(it)) }
        listOf("Jarvis", "Jarvis ouvre Discord", "Jarvis raconte-moi une blague", "Jarvis envoie un message à Karim pour dire que j'arrive", "").forEach { assertEquals(it, Pause.NORMAL_MS, Pause.after(it)) }
        listOf("Jarvis ouvre Discord et", "Jarvis mets un réveil à", "Jarvis envoie un message à Karim pour dire que", "Jarvis euh", "Jarvis cherche la", "Jarvis éteins la lampe et", "Jarvis appelle son").forEach { assertEquals(it, Pause.LONG_MS, Pause.after(it)) }
    }

    @Test fun `apres une heure il attend la suite de la phrase`() {
        listOf(
            "Jarvis à 6h30", "Jarvis à 6 heures 30", "Jarvis à six heures trente", "Jarvis demain matin", "Jarvis demain matin à sept heures", "Jarvis dans dix minutes", "Jarvis quand il sera midi",
            "Jarvis à 6h30 va sur PlayStore", "Jarvis à six heures trente va sur le Play Store", "Jarvis à 6h30 va sur le Play Store et",
        ).forEach { assertEquals(it, Pause.LONG_MS, Pause.after(it)) }
        listOf("Jarvis va sur le Play Store", "Jarvis à 6h30 télécharge Solo Leveling", "Jarvis à 6h30 va sur PlayStore télécharge Solo Leveling Arise").forEach { assertEquals(it, Pause.NORMAL_MS, Pause.after(it)) }
        listOf("Jarvis à 6h30 coupe le son", "Jarvis mets un réveil à 6h30", "Jarvis réveille-moi demain à 7 heures").forEach { assertEquals(it, Pause.SHORT_MS, Pause.after(it)) }
    }

    @Test fun `le texte est prepare pour la voix`() {
        val cases = mapOf(
            "Il est 19h45." to "Il est 19 heures 45.", "Il est 7 h." to "Il est 7 heures.", "Rappel à 1 h 05" to "Rappel à 1 heure 05",
            "Batterie : 62 %" to "Batterie : 62 pour cent", "Il fera 3,5 °C le 1er janvier." to "Il fera 3,5 degrés le premier janvier.",
            "J'appelle le 0612345678 ?" to "J'appelle le 06, 12, 34, 56, 78 ?", "J'appelle le 06 12 34 56 78" to "J'appelle le 06, 12, 34, 56, 78",
            "**Super** 👍 :\n- un\n- deux" to "Super : un. deux", "Message : « J'arrive dans 10 min »" to "Message : J'arrive dans 10 minutes",
            "Va voir https://exemple.fr/a?b=1 !" to "Va voir un lien !", "C'est fait…" to "C'est fait…", "Karim & Inès" to "Karim et Inès",
        )
        val wrong = cases.filter { (k, v) -> Speech.readable(k) != v }.map { "« ${it.key} » → « ${Speech.readable(it.key)} » au lieu de « ${it.value} »" }
        assertTrue(wrong.joinToString("\n", prefix = "\n"), wrong.isEmpty())
    }

    @Test fun `il commence a parler sans attendre la fin du texte`() {
        val text = "Bien sûr, voici ce que j'ai trouvé. La tour Eiffel mesure trois cent trente mètres de haut, antennes comprises. Elle a été construite en mille huit cent quatre-vingt-neuf par l'entreprise de Gustave Eiffel, pour une exposition universelle. Veux-tu en savoir plus ?"
        val pieces = Speech.pieces(text)
        assertEquals("rien ne se perd", text, pieces.joinToString(" "))
        assertEquals("Bien sûr, voici ce que j'ai trouvé.", pieces.first())
        assertTrue(pieces.toString(), pieces.all { it.length <= 180 } && pieces.size >= 3)
        assertEquals(listOf("D'accord."), Speech.pieces("D'accord.")); assertEquals(emptyList<String>(), Speech.pieces("  "))
        val long = "mot ".repeat(200).trim()
        assertEquals(long, Speech.pieces(long).joinToString(" ")); assertTrue(Speech.pieces(long).all { it.length <= 180 })
        val block = "a".repeat(500)
        assertEquals(block, Speech.pieces(block).joinToString(""))
    }
}
