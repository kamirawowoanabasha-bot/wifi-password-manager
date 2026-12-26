package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import com.jarvis.perso.core.Market.Line
import com.jarvis.perso.core.Market.Page
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** « À 6 h 30, va sur le Play Store et télécharge Solo Leveling Arise. » */
class LaterTest {
    private fun check(vararg cases: Pair<String, List<Command?>>) {
        val wrong = cases.mapNotNull { (text, expected) -> CommandParser.plan(text).map { it.command }.takeIf { it != expected }?.let { "« $text »\n   attendu $expected\n   obtenu  $it" } }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }
    private fun later(at: Moment, orders: String) = listOf(Later(at, orders))
    private val morning = Moment.At(6, 30)
    private val solo = "va sur PlayStore télécharge solo leveling arise"

    // --- À quelle heure ---

    @Test fun `la phrase de l'utilisateur, dite de toutes les façons`() = check(
        "à 6h30 $solo" to later(morning, solo),
        "a 6h30 $solo" to later(morning, solo),
        "à 6 h 30, va sur le Play Store et télécharge Solo Leveling Arise" to later(morning, "va sur le Play Store et télécharge Solo Leveling Arise"),
        "à six heures trente va sur le play store et télécharge solo leveling arise" to later(morning, "va sur le play store et télécharge solo leveling arise"),
        "à six heures et demie, télécharge Solo Leveling" to later(morning, "télécharge Solo Leveling"),
        "à six heures et demies télécharge Soloveling" to later(morning, "télécharge Soloveling"),
        "je veux qu'à 6h30 tu ailles sur le Play Store et que tu télécharges Solo Leveling" to later(morning, "tu ailles sur le Play Store et que tu télécharges Solo Leveling"),
        "va sur le Play Store et télécharge Solo Leveling: Arise à 6h30" to later(morning, "va sur le Play Store et télécharge Solo Leveling: Arise"),
        "va sur le Play Store à 6h30 et télécharge Solo Leveling: Arise" to later(morning, "va sur le Play Store, télécharge Solo Leveling: Arise"),
        "quand il sera 6h30 télécharge solo leveling" to later(morning, "télécharge solo leveling"),
        "à 6:30 ouvre Discord" to later(morning, "ouvre Discord"),
        "à 6x heures trente, télécharge Solo Leveling" to later(morning, "télécharge Solo Leveling"),
    )

    @Test fun `un autre moment, un autre ordre`() = check(
        "demain matin à 7 heures ouvre YouTube et mets le son à 50" to later(Moment.At(7, 0, 1, sure = true), "ouvre YouTube et mets le son à 50"),
        "dans 10 minutes ouvre YouTube" to later(Moment.In(600), "ouvre YouTube"),
        "éteins la lampe dans une demi-heure" to later(Moment.In(1800), "éteins la lampe"),
        "ce soir à 20h ouvre Netflix" to later(Moment.At(20, 0, sure = true), "ouvre Netflix"),
        "à midi ouvre TikTok" to later(Moment.At(12, 0, sure = true), "ouvre TikTok"),
        "à 20 heures ouvre Netflix" to later(Moment.At(20, 0, sure = true), "ouvre Netflix"),
        "à minuit coupe le son" to later(Moment.At(0, 0, sure = true), "coupe le son"),
        "ouvre Spotify et à 7h monte le son" to listOf(OpenApp("Spotify"), Later(Moment.At(7, 0), "monte le son")),
    )

    @Test fun `une heure qui fait partie d'autre chose`() = check(
        "rappelle-moi à 6h30 de télécharger solo leveling" to listOf(Remind("télécharger solo leveling", morning)),
        "réveille-moi à 6h30" to listOf(Alarm(6, 30)),
        "mets un minuteur de 10 minutes" to listOf(Timer(600)),
        "envoie un message à Maman : je rentre à 18h" to listOf(SendMessage(Channel.SMS, "Maman", "je rentre à 18h")),
        "écris j'arrive à 18h" to listOf(TypeText("j'arrive à 18h")),
        "cherche les trains à 18h" to listOf(WebSearch("les trains à 18h")),
        "clique sur la séance à 18h30" to listOf(Click("séance à 18h30")),
        "retiens que j'ai rendez-vous à 18h" to listOf(Remember("j'ai rendez-vous à 18h")),
        "mets le volume à 6" to listOf(Volume(percent = 6)),
    )

    @Test fun `tous les jours, il ne sait pas faire, et il ne le fait pas une seule fois`() = check("tous les jours à 7h ouvre Spotify" to listOf(null), "ouvre Spotify tous les jours à 7h" to listOf(null))

    @Test fun `ce qui est prévu se demande et s'annule`() = check(
        "qu'est-ce que tu dois faire ?" to listOf(ReadReminders), "qu'est-ce que tu as de prévu" to listOf(ReadReminders),
        "annule ce que tu dois faire" to listOf(CancelLater()), "annule ce que tu dois faire à 6h30" to listOf(CancelLater(morning)), "annule le téléchargement de 6h30" to listOf(CancelLater(morning)),
        "annule" to listOf(Stop), "annule mes rappels" to listOf(CancelReminders),
    )

    // --- Télécharger ---

    @Test fun `télécharger une application, même en passant par le magasin`() = check(
        solo to listOf(Install("solo leveling arise")),
        "télécharge solo leveling arise" to listOf(Install("solo leveling arise")),
        "va sur playstore cherche solo leveling arise et télécharge-le" to listOf(Install("solo leveling arise")),
        "ouvre le Play Store, cherche solo leveling, clique sur solo leveling arise et installe" to listOf(Install("solo leveling arise")),
        "installe l'application Discord" to listOf(Install("Discord")),
        "télécharge le jeu Clash of Clans sur le Play Store" to listOf(Install("Clash of Clans")),
        "télécharge moi l'appli tiktok s'il te plaît" to listOf(Install("tiktok")),
    )

    @Test fun `ce qui n'est pas une application`() = check(
        "télécharge la vidéo" to listOf(null), "télécharge ma playlist Akimbo" to listOf(null), "installe-le" to listOf(Click("Installer")),
        "clique sur titres téléchargés" to listOf(Click("titres téléchargés")),
    )

    // --- Le nom, tel que l'oreille l'écrit ---

    private fun known(heard: String) = Market.known(heard)?.let { (app, score) -> if (score >= Market.SURE) app.title else "${app.title} ?" }

    @Test fun `un nom anglais mal écrit est reconnu à l'oreille`() {
        // Ce que la petite oreille a vraiment écrit, avec des voix de synthèse.
        for (heard in listOf("solo leveling arise", "Solo Leveling", "Solo lève l’inégarise", "Solo Lebling à Reize", "Solove Lingaris", "Solo Live Ling Garys", "Soloveling", "Solo Liveling")) assertEquals(heard, "Solo Leveling:Arise", known(heard))
        for (heard in listOf("Solo Linveline à Raïse", "Solo Lebring et Arayse", "Solo Leving", "Solo les vinaigres")) assertEquals(heard, "Solo Leveling:Arise ?", known(heard))
        assertEquals("Clash of Clans", known("Clash of Clowns"))
        assertEquals("Discord", known("discord"))
    }

    @Test fun `une autre application n'est jamais prise pour celle qu'on connaît`() {
        for (other in listOf("Snapseed", "Facebook Lite", "YouTube Music", "WhatsApp Business", "Candy Crush Soda Saga", "Clash of Kings", "Telegram X", "Google Maps Go", "Free Fire Max", "Messages", "Naruto", "Tic Tac Toe", "Discover", "Instant Gaming", "Uber Driver", "Solitaire", "Vintage"))
            assertTrue("$other → ${known(other)}", known(other)?.endsWith("?") != false)
    }

    // --- La page du magasin ---

    private fun page(vararg texts: String, pressed: Boolean = false, asks: Boolean = false, from: Int = 0) =
        Market.read(texts.map { Line(it.removePrefix("*").removePrefix("="), it.startsWith("*") || it.startsWith("="), chosen = it.startsWith("=")) }, pressed, asks, from)
    private fun check(expected: Page, at: Int, vararg texts: String, pressed: Boolean = false, asks: Boolean = false, from: Int = 0) = page(*texts, pressed = pressed, asks = asks, from = from).let { assertEquals(texts.toList().toString(), expected to at, it?.page to it?.at) }

    @Test fun `le bouton de cette application, et d'aucune autre`() {
        check(Page.READY, 2, "Solo Leveling:Arise", "Netmarble", "*Installer", "Sponsorisé · Suggestions pour vous", "Autre jeu", "*Installer")
        check(Page.OWNED, -1, "Solo Leveling:Arise", "*Désinstaller", "*Jouer", "Sponsorisé", "Autre jeu", "*Installer")
        check(Page.READY, 3, "*Installer", "Réclame", "Solo Leveling:Arise", "*Installer", from = 2)
        assertNull("Celui d'une autre application ne vaut rien", page("Solo Leveling:Arise", "Netmarble", "Sponsorisé", "Autre jeu", "*Installer"))
        assertNull(page("Solo Leveling:Arise", "Netmarble", "Applis similaires", "*Installer"))
        for (other in listOf("*Installer sur plus d'appareils", "*Installer les mises à jour", "Installer")) assertNull(other, page("Solo Leveling:Arise", other))
        check(Page.READY, 1, "Discord", "*Install")
    }

    @Test fun `un prix, une inscription, un refus`() {
        for (price in listOf("*4,99 €", "*Acheter 4,99 €", "*€4.99", "*12.00 MAD", "*US$2.99")) assertEquals(price, Page.PAID, page("Minuit Pile", price)?.page)
        assertEquals("4,99 €", page("Minuit Pile", "*Acheter 4,99 €")?.detail)
        assertNull("Les achats dans le jeu ne sont pas son prix", page("Solo Leveling:Arise", "Achats intégrés : 0,99 € à 99,99 €"))
        check(Page.SOON, -1, "Le Grand Voyage", "*S'inscrire à l'avance")
        check(Page.REFUSED, -1, "Vieux Jeu", "Votre appareil n'est pas compatible avec cette version.")
        check(Page.REFUSED, -1, "Élément introuvable.")
        check(Page.OFFLINE, -1, "Vous êtes hors connexion", "*Réessayer")
        check(Page.ACCOUNT, -1, "Google Play", "*Se connecter")
        assertNull(page("Solo Leveling:Arise", "Chargement…"))
    }

    @Test fun `le téléchargement a commencé`() {
        check(Page.COMING, -1, "Solo Leveling:Arise", "En attente…", "*Annuler", "Jouer", pressed = true)
        check(Page.COMING, -1, "Solo Leveling:Arise", "12 % de 1,24 Go", "*Annuler", "Ouvrir", pressed = true)
        check(Page.COMING, -1, "Discord", "Pending…", "*Cancel", pressed = true)
        check(Page.OWNED, -1, "Discord", "*Désinstaller", "*Ouvrir", pressed = true)
        // « Annuler », c'est aussi un des deux boutons d'une question.
        assertNull(page("Télécharger cette appli ?", "*Annuler", "*OK", pressed = true))
    }

    @Test fun `ses questions, sans jamais toucher au paiement`() {
        check(Page.ASIDE, 1, "Terminer la configuration de votre compte", "*Continuer", pressed = true)
        check(Page.ASIDE, 3, "Ajouter un mode de paiement", "*Ajouter une carte de crédit ou de débit", "*Continuer", "*Ignorer", pressed = true)
        val form = listOf(Line("Terminer la configuration de votre compte", false), Line("Numéro de téléphone", false, field = true), Line("Continuer", true))
        assertNull("Une page où il faut écrire n'est pas pour lui", Market.read(form, pressed = true))
        assertNull("Sans « Ignorer », il ne touche à rien", page("Ajouter un mode de paiement", "*Ajouter une carte de crédit ou de débit", "*Continuer", pressed = true, asks = true))
        check(Page.WIFI, 2, "Télécharger via les données mobiles ?", "*Télécharger maintenant", "*Attendre le Wi-Fi", pressed = true)
        check(Page.WIFI, 3, "Télécharger via les données mobiles ?", "*Télécharger maintenant", "=Attendre le Wi-Fi", "*OK", pressed = true)
        check(Page.FULL, -1, "Espace de stockage insuffisant", "*Libérer de l'espace", "*Annuler", pressed = true, asks = true)
        check(Page.SECRET, -1, "Demander l'autorisation à un parent", "*Demander", pressed = true, asks = true)
        check(Page.SECRET, -1, "Saisissez votre mot de passe", "*Valider", pressed = true, asks = true)
        check(Page.READY, 1, "Gardien des mots de passe", "*Installer", "Il retient ton mot de passe", pressed = true)
    }
}
