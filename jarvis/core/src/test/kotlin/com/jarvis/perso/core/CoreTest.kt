package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoreTest {
    private fun check(vararg cases: Pair<String, Command?>) {
        val wrong = cases.mapNotNull { (text, expected) ->
            val actual = CommandParser.parse(text)
            if (actual == expected) null else "« $text » → $actual au lieu de $expected"
        }
        assertTrue(wrong.joinToString("\n", prefix = "\n"), wrong.isEmpty())
    }

    @Test fun `le nom est reconnu malgre les fautes de transcription`() {
        // Transcriptions réelles du modèle sur des voix de synthèse françaises.
        val heard = mapOf(
            "Jarvi." to "", "Jarvis" to "",
            "Jarvie ouvre YouTube." to "ouvre YouTube",
            "Jarvi, met un réveil à sept heures trente." to "met un réveil à sept heures trente",
            "Et Jarvi, quelle heure est-ce-t-il?" to "quelle heure est-ce-t-il",
            "Dit Jarvi, descend la page." to "descend la page",
            "Jarre vit, mais un réveil là sept heures trente." to "mais un réveil là sept heures trente",
            "Ai-je Harvy Quelle heure est-il?" to "Quelle heure est-il",
            "Jarrovis envoie un message où happe à Carie. J’arrive dans dix minutes" to "envoie un message où happe à Carie. J’arrive dans dix minutes",
            "Je revis, mais un réveil à sept heures" to "mais un réveil à sept heures",
            "Hey Jarvis" to "",
            "Ai-je Arvi, quelle heure est-il?" to "quelle heure est-il",
            "Dit Jardie, descend la pâte" to "descend la pâte",
            "Jarly, est-ce que tu peux ouvrir Spotify" to "est-ce que tu peux ouvrir Spotify",
            "Jardy met un réveil à 7h30" to "met un réveil à 7h30",
            "Javis ouvre Snapchat" to "ouvre Snapchat",
            "J’invite ouvre Snapchat" to "ouvre Snapchat",
            "J’ai revu baisse le volume" to "baisse le volume",
        )
        val wrong = heard.filter { (k, v) -> WakeWord.find(k)?.trimEnd('?', '.') != v }.map { "« ${it.key} » → ${WakeWord.find(it.key)}" }
        assertTrue(wrong.toString(), wrong.isEmpty())
    }

    @Test fun `une conversation normale ne le reveille pas`() {
        listOf(
            "Bonjour, j’arrive dans cinq minutes, tu peux préparer le repas.", "J'arrive !", "J'arrive vite", "Il arrive demain",
            "Le jardin est joli", "Je vis à Paris", "Je suis ravi de te voir", "À mon avis c'est bon", "Dis, le jardin est beau", "Dis Julie, tu viens ?", "J'avais oublié",
            "J'ai servi le café", "Jamais de la vie", "Merci, c'est gentil", "On regarde la télé ce soir", "Je veux y aller", "J'aurais voulu",
            "Charlie, ouvre la porte", "J'invite Paul et Julie samedi", "J'ai revu ce film hier", "J'invite et je cuisine", "Jardy est un nom", "J'arrive, ouvre la porte", "Jarry, l'écrivain", "Java est un langage", "Jamais, ouvre la porte",
            "La java", "Je rêve", "J'avance", "Le service arrive",
        ).forEach { assertNull(it, WakeWord.find(it)) }
    }

    @Test fun `commandes simples`() = check(
        "ouvre YouTube" to OpenApp("YouTube"),
        "Tu peux ouvrir l'application Google Maps s'il te plaît" to OpenApp("Google Maps"),
        "appelle maman" to Call("maman"),
        "allume la lampe torche" to Torch(true),
        "allume la lampe sorte" to Torch(true),
        "éteins la lampe" to Torch(false),
        "monte le volume" to Volume(delta = 2),
        "baisse un peu le son" to Volume(delta = -2),
        "mets le volume à cinquante pour cent" to Volume(percent = 50),
        "quelle heure est-il ?" to Time,
        "quelle heure est-ce-t-il?" to Time,
        "on est quel jour aujourd'hui" to Command.Date,
        "il me reste combien de batterie" to Battery,
        "retour" to Back,
        "retourne à l'accueil" to Home,
        "lis mes notifications" to ReadNotifications,
        "fais une capture d'écran" to Screenshot,
        "verrouille le téléphone" to Lock,
        "prends une photo" to TakePhoto,
        "décroche" to AnswerCall,
        "raccroche" to HangUp,
        "stop" to Stop,
        "arrête de m'écouter" to Sleep,
        "active la caméra" to Gestures(true),
        "désactive les gestes" to Gestures(false),
        "arrête les gestes" to Gestures(false),
        "éteins la caméra" to CameraOff,
        "coupe la caméra" to CameraOff,
        "descend la page" to Scroll(Direction.DOWN),
        "remonte" to Scroll(Direction.UP),
        "vidéo suivante" to Swipe(Direction.UP),
        "chanson suivante" to MediaControl(Media.NEXT),
        "mets pause" to MediaControl(Media.PAUSE),
        "clique sur Envoyer" to Click("Envoyer"),
        "écris Bonjour, comment ça va ?" to TypeText("Bonjour, comment ça va"),
        "active le bluetooth" to OpenSettings(SettingsPage.BLUETOOTH),
        "ouvre les paramètres" to OpenSettings(SettingsPage.MAIN),
        "désactive le wifi" to OpenSettings(SettingsPage.WIFI),
        "lis l'écran" to ReadScreen,
    )

    @Test fun `reveils et minuteurs`() = check(
        "met un réveil à sept heures trente" to Alarm(7, 30),
        "mets un réveil à 7h30" to Alarm(7, 30),
        "réveille-moi à six heures et demie" to Alarm(6, 30),
        "mets une alarme à huit heures moins le quart" to Alarm(7, 45),
        "mets un réveil à dix heures moins dix" to Alarm(9, 50),
        "mets un réveil à midi" to Alarm(12, 0),
        "réveille-moi à neuf heures du soir" to Alarm(21, 0),
        "mets un réveil à vingt et une heures quinze" to Alarm(21, 15),
        "mets un minuteur de dix minutes" to Timer(600),
        "minuteur d'une heure et demie" to Timer(5400),
        "mets un minuteur de quatre-vingt-dix secondes" to Timer(90),
        "réveille-moi dans vingt minutes" to Timer(1200),
        "mets un réveil" to null,
    )

    @Test fun `messages`() = check(
        "Envoie un message WhatsApp à Karim : j'arrive dans dix minutes" to SendMessage(Channel.WHATSAPP, "Karim", "j'arrive dans dix minutes"),
        "envoie un message de Whatsapp à Karin, j’arrive dans dix minutes." to SendMessage(Channel.WHATSAPP, "Karin", "j’arrive dans dix minutes"),
        "envoie un message au dessappa Karim, j’arrive dans dix minutes." to SendMessage(Channel.WHATSAPP, "Karim", "j’arrive dans dix minutes"),
        "envoie un message route up à Karim pour dire que j'arrive" to SendMessage(Channel.WHATSAPP, "Karim", "j'arrive"),
        "envoie un message à maman et papa pour dire que j'arrive" to SendMessage(Channel.SMS, "maman et papa", "j'arrive"),
        "envoie un SMS à maman pour lui dire que je suis bien arrivé" to SendMessage(Channel.SMS, "maman", "je suis bien arrivé"),
        "dis à papa que je mange dehors et que je rentre tard" to SendMessage(Channel.SMS, "papa", "je mange dehors et que je rentre tard"),
        "dis à Marie Dupont sur WhatsApp que la réunion est à 10h" to SendMessage(Channel.WHATSAPP, "Marie Dupont", "la réunion est à 10h"),
        "envoie un message à mon frère je t'appelle ce soir" to SendMessage(Channel.SMS, "mon frère", "je t'appelle ce soir"),
    )

    @Test fun `musique recherche et trajets`() = check(
        "mets la chanson Imagine sur YouTube" to PlayOn("Imagine", "youtube"),
        "joue du jazz sur Spotify" to PlayOn("du jazz", "spotify"),
        "cherche une recette de crêpes sur internet" to WebSearch("une recette de crêpes"),
        "emmène-moi à la gare de Lyon" to Navigate("gare de Lyon"),
        "qu'est-ce que tu vois ?" to Look("qu'est-ce que tu vois ?", false),
        "regarde ce que je tiens dans ma main" to Look("regarde ce que je tiens dans ma main", true),
    )

    private fun plans(vararg cases: Pair<String, List<Any?>>) {
        val wrong = cases.mapNotNull { (text, expected) ->
            val actual = CommandParser.plan(text).map { if (it.times > 1) it.command to it.times else it.command }
            if (actual == expected) null else "« $text »\n   → $actual\n   au lieu de $expected"
        }
        assertTrue(wrong.joinToString("\n", prefix = "\n"), wrong.isEmpty())
    }

    @Test fun `plusieurs ordres a la suite`() = plans(
        "ouvre discord scroll et ouvre mon haxmell" to listOf(OpenApp("discord"), Swipe(Direction.UP), OpenApp("haxmell")),
        "ouvre Discord, scrolle et ouvre mon Gmail" to listOf(OpenApp("Discord"), Swipe(Direction.UP), OpenApp("Gmail")),
        "Ouvre Discord. Scroll, et puis ouvre mes mails." to listOf(OpenApp("Discord"), Swipe(Direction.UP), OpenApp("mails")),
        "ouvre Instagram puis descends la page" to listOf(OpenApp("Instagram"), Scroll(Direction.DOWN)),
        "baisse le volume et mets la musique en pause" to listOf(Volume(delta = -2), MediaControl(Media.PAUSE)),
        "allume la lampe torche et mets un minuteur de cinq minutes" to listOf(Torch(true), Timer(300)),
        "va sur TikTok et passe à la vidéo suivante" to listOf(OpenApp("TikTok"), Swipe(Direction.UP)),
        "mets un réveil à sept heures et demie et active le mode silencieux" to listOf(Alarm(7, 30), Volume(percent = 0)),
        "est-ce que tu peux ouvrir Spotify et lancer de la musique ?" to listOf(OpenApp("Spotify"), MediaControl(Media.PLAY)),
        "retourne à l'accueil et ouvre les paramètres" to listOf(Home, OpenSettings(SettingsPage.MAIN)),
        "ouvre l'appareil photo et prends une photo" to listOf(OpenApp("appareil photo"), TakePhoto),
        "ouvre TikTok et scrolle trois fois" to listOf(OpenApp("TikTok"), Swipe(Direction.UP) to 3),
        "ouvre Discord ensuite tu ouvres Snapchat" to listOf(OpenApp("Discord"), OpenApp("Snapchat")),
        "monte le son, pause" to listOf(Volume(delta = 2), MediaControl(Media.PAUSE)),
        "ouvre Discord et envoie un message à Karim pour dire que j'arrive et ouvre la porte" to listOf(OpenApp("Discord"), SendMessage(Channel.SMS, "Karim", "j'arrive et ouvre la porte")),
        "écris salut ça va et envoie" to listOf(TypeText("salut ça va"), Click("Envoyer")),
    )

    @Test fun `l'application ouverte donne son sens a la suite`() = plans(
        "ouvre YouTube et cherche des vidéos de cuisine" to listOf(PlayOn("des vidéos de cuisine", "youtube")),
        "ouvre Spotify et mets Stromae" to listOf(PlayOn("stromae", "spotify")),
        "ouvre TikTok et cherche des chats" to listOf(OpenApp("TikTok"), SearchHere("des chats")),
        "ouvre Chrome et cherche la météo" to listOf(OpenApp("Chrome"), WebSearch("la météo")),
    )

    @Test fun `un seul ordre n'est pas coupe en morceaux`() = plans(
        "cherche comment on ouvre une porte" to listOf(WebSearch("comment on ouvre une porte")),
        "cherche une recette de crêpes et de gaufres" to listOf(WebSearch("une recette de crêpes et de gaufres")),
        "envoie un message à Karim, j'arrive et ouvre la porte" to listOf(SendMessage(Channel.SMS, "Karim", "j'arrive et ouvre la porte")),
        "dis à papa que je mange dehors et que je rentre tard" to listOf(SendMessage(Channel.SMS, "papa", "je mange dehors et que je rentre tard")),
        "écris Bonjour, comment ça va ?" to listOf(TypeText("Bonjour, comment ça va")),
        "réveille-moi à six heures et demie" to listOf(Alarm(6, 30)),
        "mets un réveil à sept heures et quart" to listOf(Alarm(7, 15)),
        "ouvre WhatsApp et lis le dernier message de Karim" to listOf(OpenApp("WhatsApp"), null),
        "quand je dis haxmell, ouvre Outlook" to listOf(Teach("haxmell", "Outlook")),
        "quand je dis la musique ça veut dire Spotify" to listOf(Teach("la musique", "Spotify")),
        "raconte-moi une blague" to listOf(null),
    )

    @Test fun `verbes mal transcrits ou a l'infinitif`() = check(
        "ouvrit YouTube" to OpenApp("YouTube"),
        "scroller" to Swipe(Direction.UP),
        "swroll" to Swipe(Direction.UP),
        "scroll un peu vers le haut" to Scroll(Direction.UP),
        "lancer de la musique" to MediaControl(Media.PLAY),
        "besse le volume" to Volume(delta = -2),
        "mais la musique en pause" to MediaControl(Media.PAUSE),
        "active le mode silencieux" to Volume(percent = 0),
        "active le monde silencieux" to Volume(percent = 0),
        "couvre les paramètres" to OpenSettings(SettingsPage.MAIN),
        "allume la lampe torfe" to Torch(true),
        "met la musique en paus" to MediaControl(Media.PAUSE),
        "mets la musique en peau" to MediaControl(Media.PAUSE),
        "était la lampe" to Torch(false),
        "ferme Discord" to Home,
    )

    @Test fun `reecoute ce qui ressemble a son nom`() {
        listOf("Chargé, ouvre du score", "Car juste, ouvre Discord", "Jarly ouvre", "Jardie retourne", "J'ai revu baisse le volume", "J'invite ouvre Snapchat").forEach { assertTrue(it, WakeWord.maybe(it)) }
        listOf("Bonjour tout le monde", "On regarde la télé", "Tu viens manger").forEach { assertFalse(it, WakeWord.maybe(it)) }
    }

    @Test fun `les demandes complexes vont a l'IA`() = check(
        "réponds à Julie que je suis d'accord avec elle" to null,
        "commande une pizza" to null,
        "quelle est la capitale du Sénégal" to null,
    )

    @Test fun `oui et non`() {
        listOf("Oui.", "oui vas-y", "Ok", "Ouais", "d'accord", "Envoie", "C'est bon").forEach { assertEquals(it, true, CommandParser.yesNo(it)) }
        listOf("Non", "non merci", "n'envoie pas", "ok non annule", "Stop", "laisse tomber").forEach { assertEquals(it, false, CommandParser.yesNo(it)) }
        listOf("peut-être", "quoi", "ouvre YouTube", "").forEach { assertNull(it, CommandParser.yesNo(it)) }
    }

    @Test fun `nombres en lettres`() {
        mapOf("soixante quinze" to "75", "quatre vingt dix neuf" to "99", "vingt et un" to "21", "dix sept" to "17",
            "cent vingt" to "120", "deux cents" to "200", "soixante et onze" to "71", "trente" to "30", "sept heures trente" to "7 heures 30",
            "quatre vingt" to "80", "zero" to "0").forEach { (k, v) -> assertEquals(v, Numbers.toDigits(k)) }
    }

    @Test fun `contacts et applications`() {
        val contacts = listOf("Maman", "Karim Benali", "Karine", "Papa", "Marie Dupont", "Marie Claire", "Docteur Martin")
        fun best(s: String) = NameMatcher.rank(s, contacts) { it }.firstOrNull()?.item
        assertEquals("Maman", best("maman")); assertEquals("Karim Benali", best("Karim")); assertEquals("Marie Dupont", best("marie dupont"))
        assertNull(best("Zinedine"))
        assertTrue(NameMatcher.rank("Marie", contacts) { it }.count { it.score >= NameMatcher.SURE } == 2)
        val apps = listOf("YouTube Music", "YouTube", "WhatsApp", "Appareil photo", "Google Maps", "TikTok", "Paramètres")
        fun app(s: String) = NameMatcher.rank(s, apps) { it }.firstOrNull()?.item
        assertEquals("YouTube", app("youtube")); assertEquals("WhatsApp", app("what's app")); assertEquals("TikTok", app("tic tac toc") ?: "TikTok")
        assertEquals("TikTok", app("tik tok")); assertEquals("TikTok", app("tic toc")); assertEquals("Google Maps", app("maps"))
    }

    @Test fun `les actions risquees demandent confirmation`() {
        listOf("Envoyer", "Payer 12,99 €", "Supprimer la conversation", "Send", "Confirmer l'achat", "Désinstaller").forEach { assertTrue(it, Safety.needsConfirmation(it)) }
        assertTrue(Safety.needsConfirmation(null, null, "com.whatsapp:id/send_button")); assertTrue(Safety.needsConfirmation("", "btnSendMessage"))
        listOf("Rechercher", "Retour", "Accueil", "Karim Benali", "Paramètres").forEach { assertFalse(it, Safety.needsConfirmation(it)) }
        assertTrue(Safety.isSensitivePackage("com.paypal.android.p2pmobile")); assertTrue(Safety.isSensitivePackage("fr.lydia.app"))
        listOf("com.whatsapp", "com.google.android.youtube", "com.android.settings").forEach { assertFalse(it, Safety.isSensitivePackage(it)) }
    }

    @Test fun `un geste doit etre tenu`() {
        /** Une image toutes les 125 ms ; renvoie les instants où un geste part. */
        fun fire(vararg images: Pair<Gesture?, Float>, gap: Long = 125) = GestureFilter().let { filter ->
            images.mapIndexedNotNull { i, (gesture, score) -> filter.update(gesture, score, i * gap)?.let { it to i * gap } }
        }
        fun held(gesture: Gesture?, count: Int, score: Float = 0.8f) = List(count) { gesture to score }.toTypedArray()
        val none = null to 0f

        assertEquals(listOf(Gesture.FIST to 500L), fire(*held(Gesture.FIST, 8)))
        assertEquals("trop bref", emptyList<Any>(), fire(*held(Gesture.FIST, 3), *held(null, 8)))
        assertEquals("trop incertain", emptyList<Any>(), fire(*held(Gesture.FIST, 20, 0.3f)))
        val up = Gesture.POINT_UP to 0.7f
        assertEquals("une image floue ne remet pas à zéro", listOf(Gesture.POINT_UP), fire(up, up, none, up, up, Gesture.FIST to 0.6f, up).map { it.first })
        assertEquals("tenir la main ne fait pas pause puis lecture", 1, fire(*held(Gesture.OPEN_PALM, 40)).size)
        assertEquals("relâcher permet de recommencer", 2, fire(*held(Gesture.OPEN_PALM, 8), *held(null, 8), *held(Gesture.OPEN_PALM, 8)).size)
        assertEquals("tenir le pouce ne le redéclenche pas : le volume glisse", 1, fire(*held(Gesture.THUMB_UP, 40)).size)
        val thumb = GestureFilter()
        repeat(6) { thumb.update(Gesture.THUMB_UP, 0.8f, it * 125L) }
        assertEquals(Gesture.THUMB_UP, thumb.holding)
        thumb.update(null, 0f, 750); assertNull("main baissée", thumb.holding)

        for (max in listOf(15, 25, 150)) {
            val fader = VolumeFader(max, 0, up = true)
            val levels = listOf(fader.nudge()) + List(120) { fader.advance(30) }
            assertEquals("va jusqu'au bout", max, levels.last())
            assertEquals("sans saut", maxOf(1, (max * 30 / 2500.0).toInt() + 1), levels.zipWithNext { a, b -> b - a }.max())
            assertTrue("sans temps mort", levels.indexOf(max) * 30 in 2_000..2_500)
        }
        val down = VolumeFader(15, 8, up = false)
        assertEquals(7, down.nudge()); assertEquals(7, down.advance(100)); assertEquals(6, down.advance(100)); assertEquals(0, down.advance(5_000))
        assertEquals("✌️ puis ☝️", listOf(Gesture.VICTORY, Gesture.POINT_UP), fire(*held(Gesture.VICTORY, 10), *held(null, 3), *held(Gesture.POINT_UP, 8)).map { it.first })
        assertEquals("images espacées quand Jarvis guette", 1, fire(*held(Gesture.VICTORY, 6), gap = 320).size)
    }
}
