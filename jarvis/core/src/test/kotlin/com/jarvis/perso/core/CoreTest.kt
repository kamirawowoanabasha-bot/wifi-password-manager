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
            // Entendu avec une vingtaine d'autres voix.
            "Gerbis." to "", "Gervice" to "", "Jervice." to "", "Jarbi" to "", "Et j’arbie" to "", "AyGervice" to "", "Aijaris." to "", "Dijarvis." to "", "Dit Gervy." to "",
            "Gerbis ouvre les paramètres" to "ouvre les paramètres", "Gerville ouvre les paramètres" to "ouvre les paramètres", "Gerdis, baisse le volume" to "baisse le volume",
            "Jabis ouvre Instagram" to "ouvre Instagram", "Jarbisme ouvre Instagram" to "ouvre Instagram", "Jariste allume la lampe" to "allume la lampe",
            "J’ai envie vidéo suivante" to "vidéo suivante", "J’ai envie, retourne en arrière" to "retourne en arrière", "J’avais raccroche" to "raccroche", "J’envie, rappelle-moi dans dix minutes de sortir" to "rappelle-moi dans dix minutes de sortir",
            "Service quelle heure est-il?" to "quelle heure est-il", "Jarry allume la lumière" to "allume la lumière", "Zarbie ouvre YouTube" to "ouvre YouTube", "Jarus ouvre YouTube" to "ouvre YouTube", "J’arry vidéo suivante" to "vidéo suivante", "Lardi, remonte la page" to "remonte la page", "L’arbie baisse le son" to "baisse le son",
            "Vervice monte le son" to "monte le son", "Harrive baisse le volume" to "baisse le volume", "J’envie fait une capture d’écran" to "fait une capture d’écran", "Jaru écrit à Thomas que je suis en retard" to "écrit à Thomas que je suis en retard", "Leur vie, quelle heure est-il?" to "quelle heure est-il", "Gervy s’ouvre Netflix" to "s’ouvre Netflix",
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
            "J'avais allumé la lumière du couloir", "J'avais fait une photo", "J'avais mis un réveil", "J'avais ouvert la fenêtre", "J'avais éteint la lumière", "J'ai envie de regarder un film", "J'ai envie d'ouvrir la fenêtre",
            "La vie ouvre des portes", "Je vis à Lyon depuis deux ans", "Service après-vente, bonjour", "Service !", "Jarre", "Gardien, ouvre la porte", "Garni", "J'arrive, baisse le son", "J'arrive, quelle heure est-il ?",
            "Harry, ouvre la porte", "Chérie, baisse le son", "Hervé, baisse la musique", "Gérard, ouvre la porte", "Jérémy, mets la musique", "Gervais, ouvre la porte", "Jerry, éteins la lumière", "Charly !", "Charlie !", "Jordi, appelle maman", "Jardin, lance la partie sans moi", "L'arbitre lance le match", "Je révise, baisse le son", "Je gérais", "Leur vie est belle", "Vers dix heures", "J'arrête, baisse le son", "J'avais écrit à Thomas que je suis en retard", "J'ai revu une vidéo suivante de près", "Verdict : il a perdu",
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
        "mets le son 30" to Volume(percent = 30), "volume quarante" to Volume(percent = 40), "baisse le son à 20" to Volume(percent = 20),
        "monte le son de vingt pour cent" to Volume(delta = 3), "baisse le volume de 10" to Volume(delta = -2), "monte le son de deux crans" to Volume(delta = 2),
        // Un numéro n'est pas toujours un volume.
        "clique sur la chanson 3" to Pick(3, Thing.SONG), "clique sur le son 3" to Pick(3, Thing.SONG), "joue la chanson deux" to Pick(2, Thing.SONG), "clique sur la vidéo 4" to Pick(4, Thing.VIDEO),
        "clique sur la saison 2" to Click("saison 2"), "clique sur l'épisode 11" to Click("épisode 11"),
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
        "va sur TikTok et passe à la vidéo suivante" to listOf(OpenApp("TikTok", inside = true), Swipe(Direction.UP)),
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
        assertTrue(WakeWord.perhaps("Aujourd'hui baisse la luminosité"))
        listOf("Bonjour tout le monde", "On regarde la télé ce soir", "Oui", "").forEach { assertFalse(it, WakeWord.perhaps(it)) }
    }

    @Test fun `rattrape ce que la petite oreille ecrit souvent de travers`() = check(
        "révèle-moi à Six heures quinze." to Alarm(6, 15),
        "mais un révèle à sept heures trente" to Alarm(7, 30),
        "Réveillez-moi à cinq heures et demie" to Alarm(5, 30),
        "s’ouvre YouTube" to OpenApp("YouTube"),
        "se retourne à l’accueil" to Home,
        "le tourne en arrière" to Back,
        "t’appelle Sophie." to Call("Sophie"),
        "a-t-elle Sophie" to Call("Sophie"),
        "disait à maman que je rentre dans une heure" to SendMessage(Channel.SMS, "maman", "je rentre dans une heure"),
        "m’impose" to MediaControl(Media.PAUSE), "mes pauses." to MediaControl(Media.PAUSE), "m’épouse" to MediaControl(Media.PAUSE),
        "ma musique en pause" to MediaControl(Media.PAUSE),
        "monte leçon" to Volume(delta = 2), "mente le son" to Volume(delta = 2),
        "comme il me reste deux batteries" to Battery,
        "sait ce que tu peux ouvrir Spotify" to OpenApp("Spotify"),
        "amène-moi Marseille" to Navigate("Marseille"), "semaine moins à la gare de Lyon" to Navigate("gare de Lyon"),
        "vie mes notifications" to ReadNotifications, "ligne et notification" to ReadNotifications,
        "des croches" to AnswerCall, "raccrochait" to HangUp,
        "baisse sa luminosité" to OpenSettings(SettingsPage.DISPLAY), "active le blues" to OpenSettings(SettingsPage.BLUETOOTH),
        "dans Snapchat" to OpenApp("Snapchat"), "ouvrement Gmail" to OpenApp("Gmail"),
        "fait une capture d’écrin" to Screenshot, "état à la lampe" to Torch(false),
        "baisse le sang" to Volume(delta = -2), "monte et le son" to Volume(delta = 2), "descend la tâche" to Scroll(Direction.DOWN), "va à l’accueillir" to Home, "va à l’accueil et" to Home,
        "où Facebook" to OpenApp("Facebook"), "ou télégram" to OpenApp("télégram"), "que prend la musique" to MediaControl(Media.PLAY),
        "est un minuteur de vingt minutes" to Timer(1200), "né du jazz sur YouTube" to PlayOn("du jazz", "youtube"), "mets un miniteur de trois minutes" to Timer(180),
        "réveille-moi à cette heure" to Alarm(7, 0), "chanson précédentes" to MediaControl(Media.PREVIOUS), "l’idée suivante" to Swipe(Direction.UP),
        "à peine Nicolas" to Call("Nicolas"), "face à la chanson suivante" to MediaControl(Media.NEXT), "plus forte" to Volume(delta = 2), "mets la musique en cause" to MediaControl(Media.PAUSE),
        "crotte" to Swipe(Direction.UP), "éteint la langue" to Torch(false), "semaine-moi Toulouse" to Navigate("Toulouse"), "verroule le téléphone" to Lock,
        "disent maman que je rentre dans une heure" to SendMessage(Channel.SMS, "maman", "je rentre dans une heure"),
        // Une vraie phrase reste une vraie phrase.
        "dans la rue" to null, "mes pauses sont trop courtes" to null, "raconte-moi une histoire" to null,
    )

    /** « Reprend », « reprends » et « reprenez » se prononcent presque pareil : l'oreille choisit au hasard. */
    @Test fun `un verbe est compris sous toutes ses orthographes`() {
        val same = mapOf(
            "reprends la musique" to "reprend reprenez reprendre", "conduis-moi à la pharmacie" to "conduit conduisez conduire", "mets un minuteur de trois minutes" to "met mettez mettre",
            "fais une capture d'écran" to "fait faites faire", "descends la page" to "descend descendez descendre", "remonte la page" to "remontes remontent remontez remonter",
            "éteins la lumière" to "éteint éteignez éteindre était étends", "réponds" to "répond répondez répondre", "retiens que le code est douze" to "retient retenez retenir",
            "reviens en arrière" to "revient revenez revenir", "remets la musique" to "remet remettez remettre", "lis mes notifications" to "lit lisez lire", "va à l'accueil" to "vas allez aller",
            "prends une photo" to "prend prenez prendre", "baisse le son" to "baisses baissent baissez baisser", "ouvre Discord" to "ouvres ouvrent ouvrez ouvrir", "lance Spotify" to "lances lancent lancez lancer",
            "appelle maman" to "appelles appellent appelez appeler", "envoie un message à Paul pour dire bonjour" to "envoies envoient envoyez envoyer", "rappelle-moi dans dix minutes de sortir" to "rappelles rappellent rappelez rappeler",
            "réveille-moi à sept heures" to "réveilles réveillent réveillez réveiller", "cherche un restaurant" to "cherches cherchent cherchez chercher", "coupe le son" to "coupes coupent coupez couper",
            "active les gestes" to "actives activent activez activer", "verrouille l'écran" to "verrouilles verrouillent verrouillez verrouiller", "raccroche" to "raccroches raccrochent raccrochez raccrocher",
            "décroche" to "décroches décrochent décrochez décrocher", "emmène-moi à la gare" to "emmènes emmènent emmenez emmener", "allume la lampe" to "allumes allument allumez allumer",
        )
        same.forEach { (order, others) ->
            val meant = CommandParser.parse(order); assertTrue(order, meant != null)
            others.split(' ').forEach { verb -> val said = order.replaceFirst(Regex("^[\\p{L}]+"), verb); assertEquals(said, meant, CommandParser.parse(said)) }
        }
        assertEquals(listOf(Screenshot, OpenApp("WhatsApp")), CommandParser.plan("fait une capture d'écran et ouvre WhatsApp").map { it.command })
        assertEquals(listOf(OpenApp("Spotify"), MediaControl(Media.PLAY)), CommandParser.plan("ouvre Spotify et reprend la musique").map { it.command })
    }

    @Test fun `Chrome mal ecrit reste un navigateur`() =
        assertEquals(listOf(OpenApp("Crohme"), WebSearch("la météo de demain")), CommandParser.plan("ouvre Crohme et cherche la météo de demain").map { it.command })

    @Test fun `une phrase mal comprise est relue`() {
        val tried = mutableListOf<Int>()
        fun listen(first: String, vararg next: String, tries: Int = 2, called: Boolean = false): String {
            tried.clear()
            return Hearing.clearest(listOf(first), tries, { Hearing.clarity(it, called) }) { time -> tried += time; next[tried.size - 1] }
        }
        assertEquals("Jarvis, quelle heure est-il", listen("Jarvis Keller est-il", "Jarvis, quelle heure est-il")); assertEquals(1, tried.size)
        assertEquals("Jarvis ouvre Discord", listen("Jarvis ouvre Discord")); assertEquals(0, tried.size)
        assertEquals("« Jarvis » tout seul n'attend pas", "Jarvis", listen("Jarvis")); assertEquals(0, tried.size)
        assertEquals("Jarvis, baisse le son", listen("J'arrive baisse le son", "J'arrive baissons", "Jarvis, baisse le son")); assertEquals(2, tried.size)
        assertEquals("rien de mieux : on garde la première", "Jarvis blablabla", listen("Jarvis blablabla", "Jarvis blabla", "Jarvis"))
        assertEquals("quelle heure est-il", listen("Keller est-il", "quelle heure est-il", called = true))
        assertEquals("J'arrive baisse le son", listen("J'arrive baisse le son", "J'arrive baisse le son", tries = 1)); assertEquals(1, tried.size)
        // Rien n'est clair : l'ordre qui sonne le plus comme l'une des lectures l'emporte, si la phrase est bien pour lui.
        assertEquals("Jarvis, monte le son", listen("Jarvis goutte le champ", "Jarvis tousse le son", "Jarvis mante le san"))
        assertEquals("une lecture sans son nom ne compte pas", "Jarvis, coupe le son", listen("Jarvis tousse le son", "coude le son", "blabla"))
        assertEquals("on regarde tousse le son", listen("on regarde tousse le son", "tousse le son", "mante le san"))
        assertEquals("quelque chose suit son nom, même si rien n'est écrit", "Jarvis monte le son", Hearing.clearest(listOf("Jarvis"), 1, { Hearing.clarity(it) }, more = true) { "Jarvis monte le son" })
        // Deux oreilles : la plus claire, et la première si elles se valent.
        fun both(vararg heard: String) = Hearing.clearest(heard.toList(), 0, { Hearing.clarity(it) }) { error("relecture") }
        assertEquals("Jarvis, ouvre Spotify", both("Jarvis, ouvre Spotify", "Jarvis ouvre spotif")); assertEquals("Jarvis monte le son", both("Jarvis blabla", "Jarvis monte le son"))
    }

    @Test fun `retient la facon dont cet utilisateur dit « Jarvis »`() {
        try {
            assertEquals("J’arrive" to "vidéo suivante.", WakeWord.split("J’arrive vidéo suivante."))
            assertEquals("Lundi" to "l’idée suivante.", WakeWord.split("Lundi, l’idée suivante."))
            assertEquals("Aujourd’hui" to "baisse le volume", WakeWord.split("Aujourd’hui baisse le volume"))
            // Rien à retenir : pas d'ordre, un ordre sans nom, un mot de liaison ou un nom trop court.
            listOf("On regarde la télé ce soir", "Tu peux baisser le son ?", "Attends, baisse le son", "Il baisse le son", "J'avais baissé le son", "ouvre YouTube").forEach { assertEquals(it, null, WakeWord.split(it)) }

            val learner = NameLearner()
            learner.ignored("J’arrive vidéo suivante", 0)
            assertEquals("un autre ordre", null, learner.understood("volume à fond", 5_000))
            assertEquals("J’arrive", learner.understood("vidéo suivante", 6_000))
            assertEquals("une seule fois", null, learner.understood("vidéo suivante", 7_000))
            learner.ignored("J’arrive vidéo suivante", 10_000)
            assertEquals("trop tard", null, learner.understood("vidéo suivante", 40_000))
            repeat(2) { n -> learner.ignored("Karim, baisse le son", 50_000L + n); assertEquals("un prénom sans rapport attend une deuxième fois", if (n == 0) null else "Karim", learner.understood("baisse le son", 51_000L + n)) }

            assertEquals(null, WakeWord.find("J’arrive vidéo suivante"))
            WakeWord.learned = setOf("J’arrive", "La rue")
            assertEquals("vidéo suivante", WakeWord.find("J’arrive vidéo suivante"))
            assertEquals("quelle heure est-il", WakeWord.find("La rue, quelle heure est-il?")?.trimEnd('?'))
            listOf("J'arrive", "J'arrive dans cinq minutes", "J'arrive, lance la partie sans moi", "J'arrive, j'ai fini", "La rue est belle", "Bon, j'arrive").forEach { assertEquals(it, null, WakeWord.find(it)) }
        } finally { WakeWord.learned = emptySet() }
    }

    @Test fun `la lecon distingue ce qui est compris, appris et rate`() {
        val clock = NameLearner.LESSON.first()
        assertTrue(NameLearner.LESSON.all { NameLearner.lesson(it, it) == NameLearner.Heard.Well })
        assertEquals(NameLearner.Heard.Well, NameLearner.lesson(clock, "Gervice quelle heure est-il?"))
        assertEquals(NameLearner.Heard.Learned("Lundi"), NameLearner.lesson(clock, "Lundi, quelle heure est-il?"))
        listOf("Jarvis", "Lundi, baisse le son", "On mange quoi ?", "quelle heure est-il", "").forEach { assertEquals(it, NameLearner.Heard.Badly, NameLearner.lesson(clock, it)) }
    }

    @Test fun `une question suffit quand une IA peut y repondre`() {
        assertTrue(Hearing.clarity("Jarvis, c'est quoi la capitale du Japon ?", ai = true) >= Hearing.CLEAR)
        assertTrue(Hearing.clarity("Jarvis, c'est quoi la capitale du Japon ?") < Hearing.CLEAR)
        assertEquals(0.0, Hearing.clarity("On regarde la télé"), 0.0)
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

    @Test fun `un autre numero, un autre nom`() {
        for (i in 1..12) for (j in 1..12) assertEquals("$i, $j", i == j, NameMatcher.likeness("épisode $i", "Épisode $j") >= NameMatcher.SURE)
        assertTrue(NameMatcher.likeness("saison 2", "Saison 2, 10 épisodes") >= NameMatcher.SURE); assertTrue(NameMatcher.likeness("20 48", "2048") >= 0.75)
        assertTrue("sans numéro, le premier venu", NameMatcher.likeness("épisode", "Épisode 3") >= NameMatcher.SURE)
    }

    @Test fun `les actions risquees demandent confirmation`() {
        listOf("Envoyer", "Payer 12,99 €", "Supprimer la conversation", "Send", "Confirmer l'achat", "Désinstaller").forEach { assertTrue(it, Safety.needsConfirmation(it)) }
        assertTrue(Safety.needsConfirmation(null, null, "com.whatsapp:id/send_button")); assertTrue(Safety.needsConfirmation("", "btnSendMessage"))
        listOf("Rechercher", "Retour", "Accueil", "Karim Benali", "Paramètres").forEach { assertFalse(it, Safety.needsConfirmation(it)) }
        assertTrue(Safety.isSensitivePackage("com.paypal.android.p2pmobile")); assertTrue(Safety.isSensitivePackage("fr.lydia.app"))
        listOf("com.whatsapp", "com.google.android.youtube", "com.android.settings").forEach { assertFalse(it, Safety.isSensitivePackage(it)) }
    }

    @Test fun `le volume glisse sans saut`() {
        for (max in listOf(15, 25, 150)) {
            val fader = VolumeFader(max, 0, up = true)
            val levels = listOf(fader.nudge()) + List(120) { fader.advance(30) }
            assertEquals("va jusqu'au bout", max, levels.last())
            assertEquals("sans saut", maxOf(1, (max * 30 / 2500.0).toInt() + 1), levels.zipWithNext { a, b -> b - a }.max())
            assertTrue("sans temps mort", levels.indexOf(max) * 30 in 2_000..2_500)
        }
        val down = VolumeFader(15, 8, up = false)
        assertEquals(7, down.nudge()); assertEquals(7, down.advance(100)); assertEquals(6, down.advance(100)); assertEquals(0, down.advance(5_000))
    }
}
