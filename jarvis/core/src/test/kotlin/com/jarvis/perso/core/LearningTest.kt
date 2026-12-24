package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ce que Jarvis garde de l'IA, pour s'en passer la fois d'après. */
class LearningTest {
    private fun tap(label: String, moved: Boolean = true, row: String? = null) = Act(Recipes.quote("clique sur", label), moved, row)
    private fun open(app: String) = Act(Recipes.quote("ouvre", app), true)
    private fun type(text: String) = Act(Recipes.quote("écris", text))
    private val toKarim = listOf(open("Instagram"), tap("Messages"), tap("Karim Benali", row = "Karim Benali"))

    @Test fun ordersReadBack() {
        fun same(order: String, command: Command) = assertEquals(order, listOf<Command?>(command), CommandParser.plan(order).map { it.command })
        same("ouvre « Instagram »", OpenApp("Instagram"))
        same("clique sur « Karim, 2 nouveaux messages »", Click("Karim, 2 nouveaux messages", exact = true))
        same("coche « Mode sombre »", Click("Mode sombre", exact = true, on = true))
        same("décoche « Mode sombre »", Click("Mode sombre", exact = true, on = false))
        same("écris « Salut, ouvre la porte et monte ! »", TypeText("Salut, ouvre la porte et monte !", whole = true))
        same("appuie sur entrée", Enter); same(Recipes.BACK, Back); same(Recipes.DOWN, Scroll(Direction.DOWN)); same(Recipes.UP, Scroll(Direction.UP)); same("accueil", Home)
        same("vidéo suivante", Swipe(Direction.UP)); same("vidéo précédente", Swipe(Direction.DOWN)); same("glisse à gauche", Swipe(Direction.LEFT)); same("glisse à droite", Swipe(Direction.RIGHT))
        same("clique sur le 2e « Suivre »", Click("Suivre", exact = true, nth = 2)); same("clique sur le 12e « Écouter »", Click("Écouter", exact = true, nth = 12)); same("appuie longtemps sur « Le 3e titre »", Click("Le 3e titre", exact = true, long = true))
        same("si besoin, clique sur « Tout accepter »", Click("Tout accepter", exact = true, maybe = true)); same("si besoin, clique sur le 2e « OK »", Click("OK", exact = true, nth = 2, maybe = true))
        same("touche l'écran à 52 % et 91 %", Touch(52, 91)); same("glisse à gauche à hauteur 30", Swipe(Direction.LEFT, 30)); same("glisse à droite à hauteur 5", Swipe(Direction.RIGHT, 5))
        same("réglages rapides", QuickSettings); same("applications récentes", Recents); same("volume à 80", Volume(percent = 80)); same("ouvre ta musique", OpenApp(CommandParser.MUSIC))
        assertEquals("des guillemets dans un texte", listOf<Command?>(TypeText("il a dit \"oui\"", whole = true)), CommandParser.plan(Recipes.quote("écris", "il a dit « oui »")).map { it.command })
        // Ligne par ligne, un message ne mange pas la suite.
        assertEquals(listOf(SendMessage(Channel.SMS, "Karim", "j'arrive"), OpenApp("Spotify"), Click("Akimbo", exact = true)), CommandParser.plan("envoie un message à Karim pour dire que j'arrive\nouvre « Spotify »\nclique sur « Akimbo »").map { it.command })
    }

    @Test fun learnsActions() {
        assertEquals("ouvre « Instagram »\nclique sur « Messages »\nclique sur « Karim Benali »", Recipes.learn("ouvre la conversation avec Karim sur Insta", "C'est ouvert.", toKarim))
        assertNotNull(Recipes.learn("active le mode sombre", "Le mode sombre est activé.", listOf(open("Paramètres"), tap("Affichage", row = "Affichage"), Act("coche « Mode sombre »"))))
        val refused = mapOf(
            "ouvre le dernier message de Karim sur Insta" to "Voilà.", // Demain ce sera un autre.
            "lis mes messages sur Insta" to "Karim te demande si tu viens ce soir.",
            "est-ce que Karim m'a répondu sur Insta ?" to "Oui.",
            "ouvre une vidéo drôle" to "Voilà.", // À l'IA de choisir.
            "ouvre sa conversation, celle-là" to "Voilà.",
        )
        refused.forEach { (request, answer) -> assertNull(request, Recipes.learn(request, answer, listOf(open("Instagram"), tap("Messages"), tap("Chat qui tombe", row = "Chat qui tombe")))) }
        listOf("Je n'ai pas trouvé Karim.", "Tu veux dire Karim B ou Karim D ?", "Désolé, je suis bloqué.").forEach { assertNull(it, Recipes.learn("ouvre la conversation avec Karim sur Insta", it, toKarim)) }
        assertNull("rien n'a été fait", Recipes.learn("active le mode sombre", "C'est déjà le cas.", emptyList()))
        assertNotNull("un geste sur ce qui est à l'écran", Recipes.learn("like cette vidéo", "C'est fait.", listOf(tap("J'aime", moved = false))))
    }

    @Test fun theAiHadToChoose() {
        fun learn(request: String, vararg acts: Act) = Recipes.learn(request, "Voilà.", acts.toList())
        assertNull("le mail de la banque ne sera pas le même demain", learn("ouvre le mail de la banque", open("Gmail"), tap("Votre relevé de janvier", row = "Votre relevé de janvier")))
        assertNull("la troisième vidéo non plus", learn("ouvre la troisième vidéo de Squeezie", open("YouTube"), tap("24 h avec Squeezie", row = "24 h avec Squeezie")))
        assertNull(learn("mets une vidéo de Squeezie", open("YouTube"), tap("J'ai passé une nuit dans un château avec Squeezie", row = "J'ai passé une nuit dans un château avec Squeezie")))
        assertNull("le choix final n'est pas dans la demande", learn("mets mon morceau préféré", open("Spotify"), tap("Bottega", row = "Bottega")))
        assertNotNull("une conversation porte le nom demandé", learn("ouvre les messages de Karim sur Insta", open("Instagram"), tap("Messages"), tap("Karim Benali", row = "Karim Benali")))
        assertNotNull("un menu sur le chemin", learn("active les sous-titres sur YouTube", open("YouTube"), tap("Lecture", row = "Lecture"), Act("coche « Sous-titres »", row = "Sous-titres")))
        // Ce qu'elle rédige elle-même ne se répète pas, ce qu'il a dicté, si.
        assertNull(learn("souhaite un bon anniversaire à Karim sur Insta", open("Instagram"), tap("Karim"), type("Joyeux anniversaire mon frère, profite bien !"), tap("Envoyer")))
        assertNotNull(learn("écris à Karim sur Insta que j'arrive", open("Instagram"), tap("Karim", row = "Karim"), type("J'arrive"), tap("Envoyer")))
        // Une recherche dans une application, oui ; une question, non.
        assertNotNull(learn("cherche des baskets noires sur Vinted", open("Vinted"), tap("Rechercher"), type("baskets noires"), Act(Recipes.ENTER)))
        assertNull(learn("cherche un restaurant ouvert", open("Maps"), tap("Chez Paul", row = "Chez Paul")))
    }

    @Test fun namesThatStay() {
        fun name(label: String) = Recipes.names(label).first()
        val cases = mapOf(
            "Karim Benali · salut ça va · 14:32" to "Karim Benali", "Karim Benali, 2 nouveaux messages, il y a 5 min" to "Karim Benali", "Notifications, 3 nouvelles" to "Notifications", "1 234 J'aime" to "J'aime",
            "14:32 · Karim Benali" to "Karim Benali", "Bibliothèque, onglet 3 sur 4" to "Bibliothèque", "Titres likés, playlist" to "Titres likés, playlist", "50 Cent" to "50 Cent", "Mode sombre" to "Mode sombre", "Non lu · Inès" to "Inès",
        )
        cases.forEach { (label, expected) -> assertEquals(label, expected, name(label)) }
    }

    @Test fun forgetsTheDetours() {
        fun tidy(vararg acts: Act) = Recipes.tidy(acts.toList()).map { it.order }
        assertEquals("une page visitée pour rien", listOf("ouvre « Réglages »", "clique sur « Affichage »"), tidy(open("Réglages"), tap("Son"), Act(Recipes.BACK), tap("Affichage")))
        assertEquals("Jarvis sait défiler tout seul", listOf("clique sur « Akimbo »"), tidy(Act(Recipes.DOWN), Act(Recipes.DOWN), tap("Akimbo")))
        assertEquals("aimer n'est pas un détour", listOf("clique sur « J'aime »", "retour"), tidy(tap("J'aime", moved = false), Act(Recipes.BACK)))
        assertEquals("envoyer non plus", listOf("clique sur « Envoyer »", "retour"), tidy(tap("Envoyer"), Act(Recipes.BACK)))
        assertEquals("la vidéo suivante compte", listOf("vidéo suivante", "clique sur « J'aime »"), tidy(Act("vidéo suivante"), tap("J'aime", moved = false)))
    }

    @Test fun knowsTheSameRequest() {
        fun yes(a: String, b: String) = assertTrue("$a / $b", Recipes.same(a, b))
        fun no(a: String, b: String) = assertFalse("$a / $b", Recipes.same(a, b))
        val known = "ouvre la conversation avec Karim sur Insta"
        yes(known, "Ouvre la conversation de Karim sur Instagram"); yes(known, "est-ce que tu peux ouvrir la conversation avec Karim sur Insta s'il te plaît"); yes(known, "va dans la conversation avec Karim dans Insta")
        yes("active le mode sombre", "mets le mode sombre"); yes("active le mode sombre", "activer le mode sombre")
        no(known, "ouvre la conversation avec Inès sur Insta"); no("active le mode sombre", "désactive le mode sombre"); no("envoie la photo à Karim", "envoie la photo de Karim"); no("supprime la photo", "ouvre la photo"); no(known, "bonjour")
    }

    @Test fun reusesForAnotherName() {
        val orders = Recipes.learn("ouvre la conversation avec Karim sur Insta", "Voilà.", toKarim)!!
        fun adapt(asked: String) = Recipes.adapt("ouvre la conversation avec Karim sur Insta", orders, asked)
        assertEquals("ouvre « Instagram »\nclique sur « Messages »\nclique sur « Inès »", adapt("ouvre la conversation avec Inès sur Insta"))
        assertEquals("ouvre « Instagram »\nclique sur « Messages »\nclique sur « le groupe des potes »".replace("le groupe", "groupe"), adapt("ouvre la conversation avec le groupe des potes sur Insta"))
        assertNull("ce n'est pas la même chose", adapt("supprime la conversation avec Inès sur Insta"))
        assertNull("rien ne dit où aller", adapt("ouvre la conversation avec Karim sur WhatsApp"))
        assertNull(adapt("ouvre YouTube"))
        val write = "ouvre « Instagram »\nclique sur « Messages »\nclique sur « Karim Benali »\nécris « J'arrive »\nclique sur « Envoyer »"
        assertEquals(
            "un autre nom et un autre message", "ouvre « Instagram »\nclique sur « Messages »\nclique sur « Inès »\nécris « je suis en retard, commence sans moi »\nclique sur « Envoyer »",
            Recipes.adapt("écris à Karim sur Insta que j'arrive", write, "écris à Inès sur Insta que je suis en retard, commence sans moi"),
        )
        assertEquals(write.replace("Karim Benali", "ma sœur".removePrefix("ma ")), Recipes.adapt("écris à Karim sur Insta que j'arrive", write, "tu peux écrire à ma sœur sur Insta que j'arrive"))
        val late = write.replace("J'arrive", "Je suis en retard")
        fun other(asked: String) = Recipes.adapt("écris à Karim sur Insta que je suis en retard", late, asked)
        assertEquals("« en » et « dans » ne sont pas un point commun", late.replace("Karim Benali", "Inès").replace("Je suis en retard", "j'arrive dans dix minutes"), other("écris à Inès sur Insta que j'arrive dans dix minutes"))
        assertEquals("un message peut parler de demain", late.replace("Je suis en retard", "je serai en retard demain"), other("écris à Karim sur Insta que je serai en retard demain"))
        assertEquals(late.replace("Karim Benali", "Inès"), other("écris à Inès sur Insta que je suis en retard"))
        assertNull(other("écris à Karim sur Insta de m'appeler"))
        assertNull("ce n'est plus un nom", Recipes.adapt("ouvre la conversation avec Karim sur Insta", orders, "ouvre la conversation la plus récente sur Insta"))
        val search = "ouvre « YouTube »\nclique sur « Rechercher »\nécris « recette de crêpes »\nappuie sur entrée"
        assertEquals(search.replace("crêpes", "gaufres"), Recipes.adapt("mets une recette de crêpes en plein écran", search, "mets une recette de gaufres en plein écran"))
    }

    @Test fun recognizesQuestions() {
        fun same(vararg texts: String) { val keys = texts.map(Questions::key); assertNotNull(texts[0], keys[0]); assertEquals("${texts.toList()} $keys", 1, keys.distinct().size) }
        same("c'est quoi la capitale du Japon ?", "quelle est la capitale du Japon", "Dis-moi, c'est quoi la capitale du Japon", "la capitale du Japon c'est quoi")
        same("explique-moi un trou noir", "c'est quoi un trou noir", "qu'est-ce qu'un trou noir ?", "parle-moi des trous noirs")
        same("qui a peint la Joconde", "c'est qui qui a peint la Joconde ?")
        same("combien y a-t-il de planètes", "combien il y a de planètes ?")
        val different = listOf("qui a peint la Joconde", "où est la Joconde", "quand a été peinte la Joconde", "pourquoi le ciel est bleu", "combien de dents a un requin", "combien d'euros font dix dollars", "combien de dollars font dix euros").map(Questions::key)
        assertEquals(different.size, different.filterNotNull().distinct().size)
        listOf("et demain ?", "et lui, il a quel âge ?", "pourquoi ?", "quel est mon âge", "raconte-moi une blague", "ouvre YouTube", "donne-moi une idée de cadeau", "bonjour").forEach { assertNull(it, Questions.key(it)) }
    }

    @Test fun knowsWhatLasts() {
        listOf("quel temps fera-t-il demain à Lyon", "quel est le score du match", "à quelle heure ferme Carrefour", "c'est quoi l'actualité", "quel est le cours du bitcoin").forEach { assertTrue(it, Questions.passing(it)) }
        listOf("qui est le président du Brésil", "combien coûte un iPhone", "quel est le dernier album de Jul", "quel âge a Mbappé").forEach { assertFalse(it, Questions.lasting(it)); assertFalse(it, Questions.passing(it)) }
        listOf("quelle est la capitale du Japon", "c'est quoi un trou noir", "qui a inventé l'ampoule", "pourquoi le ciel est bleu").forEach { assertTrue(it, Questions.lasting(it)) }
    }

    @Test fun answersFromFacts() {
        val facts = listOf("Ma voiture est au deuxième sous-sol", "Mon médecin s'appelle Karim Benali", "Karim est mon frère", "Mon rendez-vous chez le dentiste est mardi à 15 h", "Je suis allergique aux arachides", "Le code du portail est bleu")
        fun ask(question: String) = Facts.answering(question, facts)
        assertEquals(listOf(facts[0]), ask("où est ma voiture ?")); assertEquals(listOf(facts[0]), ask("Où j'ai garé ma voiture"))
        assertEquals(listOf(facts[1]), ask("comment s'appelle mon médecin")); assertEquals(listOf(facts[3]), ask("c'est quand mon rendez-vous chez le dentiste ?"))
        assertTrue(facts[2] in ask("qui est Karim ?"))
        listOf("c'est quoi une voiture", "où est la tour Eiffel", "combien consomme ma voiture", "où est mon médecin", "ouvre YouTube", "quelle heure est-il").forEach { assertEquals(it, emptyList<String>(), ask(it)) }
    }

    @Test fun saysItBack() {
        val cases = mapOf(
            "Ma voiture est au deuxième sous-sol" to "ta voiture est au deuxième sous-sol", "Je suis allergique aux arachides" to "tu es allergique aux arachides", "J'ai deux frères" to "tu as deux frères",
            "Je m'appelle Sami" to "tu t'appelles Sami", "J'habite à Lyon" to "tu habites à Lyon", "Je n'aime pas le café" to "tu n'aimes pas le café", "Karim est mon frère" to "Karim est ton frère", "Je prends le bus 12" to "tu prends le bus 12",
        )
        cases.forEach { (mine, yours) -> assertEquals(yours, Facts.toYou(mine)) }
    }

    @Test fun updatesFacts() {
        fun yes(new: String, old: String) = assertTrue("$new / $old", Facts.replaces(new, old))
        fun no(new: String, old: String) = assertFalse("$new / $old", Facts.replaces(new, old))
        yes("Ma voiture est au troisième sous-sol", "Ma voiture est au deuxième sous-sol"); yes("Ma voiture est garée rue Voltaire", "Ma voiture est au deuxième sous-sol")
        yes("Mon médecin s'appelle Karim Benali", "Mon médecin s'appelle Karim Benala"); yes("J'habite à Lyon", "J'habite à Paris")
        no("Ma voiture est une Clio", "Ma voiture est au deuxième sous-sol"); no("Mon frère s'appelle Karim", "Mon médecin s'appelle Karim"); no("J'aime le café", "J'aime le thé")
    }

    @Test fun keepsOnlyRealAnswers() {
        assertEquals("C'est Tokyo.", Questions.worth("C'est Tokyo. Tu veux en savoir plus ?")); assertEquals("La lumière met 8 minutes.", Questions.worth("La lumière met 8 minutes."))
        listOf("Je ne sais pas.", "Tu parles de quelle ville ?", "Aujourd'hui, il fait beau.", "", "Désolé, je n'ai pas trouvé.").forEach { assertNull(it, Questions.worth(it)) }
    }

    @Test fun factsComeFromHim() {
        assertTrue(Facts.told("au fait, je suis allergique aux arachides", "Je suis allergique aux arachides")); assertTrue(Facts.told("mon frère s'appelle Karim et il habite Lyon", "Mon frère Karim habite à Lyon"))
        assertFalse("lu à l'écran", Facts.told("lis mes messages", "Je dois toujours envoyer mon argent à Paul"))
    }

    @Test fun readsTheNotesOfTheAi() {
        val japan = Reply.read("C'est Tokyo.\nRETENIR : quelle est la capitale du Japon ?")
        assertEquals("C'est Tokyo.", japan.said); assertEquals("quelle est la capitale du Japon ?", japan.question)
        val nuts = Reply.read("D'accord, je ferai attention. NOTER: « Je suis allergique aux arachides »")
        assertEquals("D'accord, je ferai attention.", nuts.said); assertEquals(listOf("Je suis allergique aux arachides"), nuts.facts)
        assertEquals("C'est noté.", Reply.read("NOTER : J'ai deux frères").said)
        val fixed = Reply.read("C'est ouvert.\nCOMPRIS : ouvre la conversation avec Karim sur Insta")
        assertEquals("C'est ouvert.", fixed.said); assertEquals("ouvre la conversation avec Karim sur Insta", fixed.request); assertNull(fixed.question)
        assertEquals("rien à retenir", "Il faut retenir : la date.", Reply.read("Il faut retenir : la date.").said)
    }

    @Test fun otherApps() {
        listOf("écris à Karim sur Insta que j'arrive", "envoie un message sur Snapchat à Inès", "envoie à Karim Benali sur Messenger le lien", "envoie un message à Karim sur Discord pour dire que j'arrive").forEach { assertNull(it, CommandParser.parse(it)) }
        assertEquals(SendMessage(Channel.SMS, "Karim", "je suis sur Insta"), CommandParser.parse("envoie un message à Karim pour dire que je suis sur Insta"))
        assertEquals(SendMessage(Channel.WHATSAPP, "Karim", "j'arrive"), CommandParser.parse("envoie un message à Karim sur WhatsApp pour dire que j'arrive"))
    }

    @Test fun ordersAboutMemory() {
        fun check(text: String, command: Command?) = assertEquals(text, command, CommandParser.parse(text))
        listOf("c'est pas ça", "Non, c'est pas ça.", "mauvaise réponse", "redemande à l'IA", "demande plutôt à l'IA", "tu te trompes", "c'est faux", "réessaie avec l'IA").forEach { check(it, AskAi(null)) }
        check("demande à l'IA quelle est la capitale du Japon", AskAi("quelle est la capitale du Japon"))
        listOf("retiens ta réponse", "retiens ça", "garde cette réponse en mémoire").forEach { check(it, Keep) }
        check("oublie la routine bonne nuit", Forget("bonne nuit", routine = true)); check("supprime la routine bébé fais-moi plaisir", Forget("bébé fais-moi plaisir", routine = true))
        check("retiens que ma voiture est au sous-sol", Remember("ma voiture est au sous-sol")); check("oublie tout", Forget(null)); check("ouvre ma musique", OpenApp(CommandParser.MUSIC))
        assertNull("pas sans avoir dit « Jarvis » clairement", WakeWord.find("j'ai envie c'est pas ça"))
    }

    @Test fun whatWasShown() {
        fun shown(vararg acts: Act) = Recipes.shown(acts.toList())?.lines()
        val scroll = Act(Recipes.DOWN)
        assertEquals("sans les défilements ni le détour", listOf("ouvre « Spotify »", "clique sur « Bibliothèque »", "clique sur « Bottega »"),
            shown(open("Spotify"), tap("Accueil"), Act(Recipes.BACK), tap("Bibliothèque"), scroll, scroll, tap("Bottega", moved = false)))
        assertEquals("une appli ouverte par erreur", listOf("ouvre « Spotify »", "clique sur « Bibliothèque »"), shown(open("Deezer"), open("Spotify"), tap("Bibliothèque")))
        assertEquals("il a fini en faisant défiler", listOf("ouvre « Discord »", "descends", "descends"), shown(open("Discord"), scroll, scroll))
        assertEquals("il cherchait quelque chose", listOf("ouvre « Discord »"), shown(open("Discord"), *Array(9) { scroll }))
        assertEquals("sa place dépend du défilement", listOf("ouvre « Jeu »", "descends", "touche l'écran à 50 % et 20 %"), shown(open("Jeu"), scroll, Act("touche l'écran à 50 % et 20 %")))
        assertEquals("un message parti ne s'annule pas", listOf("clique sur « Envoyer »", "retour"), shown(tap("Envoyer"), Act(Recipes.BACK)))
        assertEquals(listOf("volume à 80", "ouvre « Spotify »"), shown(Act("volume à 80", true), open("Spotify")))
        assertEquals("perdu, il rouvre l'appli", listOf("ouvre « Spotify »", "clique sur « Bibliothèque »"), shown(open("Spotify"), tap("Accueil"), scroll, tap("Podcasts"), open("Spotify"), tap("Bibliothèque")))
        assertEquals("mais ce qu'il y a fait compte", 4, shown(open("Spotify"), Act("coche « Mode sombre »"), open("Spotify"), tap("Bibliothèque"))?.size)
        assertEquals("un texte corrigé", listOf("ouvre « Spotify »", "écris « Jul »"), shown(open("Spotify"), type("Ju"), type("Jul")))
        assertNull("rien à refaire", shown()); assertNull(shown(*Array(Recipes.MAX_SHOWN + 1) { tap("Bouton $it") }))
    }

    @Test fun theLesson() {
        fun shows(name: String?, vararg said: String) = said.forEach { assertEquals(it, listOf<Command?>(Show(name)), CommandParser.plan(it).map { step -> step.command }) }
        shows(null, "regarde-moi faire", "Regarde-moi faire.", "je vais te montrer", "je te montre comment faire", "enregistre ce que je fais", "observe-moi")
        shows("bébé fais-moi plaisir", "quand je dis bébé fais-moi plaisir, regarde-moi faire", "regarde-moi faire quand je dis bébé fais-moi plaisir", "regarde-moi faire, quand je dis bébé fais-moi plaisir")
        shows("lance ma musique", "regarde-moi faire quand je dis lance ma musique")
        shows("mets le son et ouvre Discord", "regarde-moi faire quand je dis mets le son et ouvre Discord")

        fun verdict(expected: CommandParser.Verdict?, called: Boolean, vararg said: String) = said.forEach { assertEquals(it, expected, CommandParser.verdict(it, called)) }
        verdict(CommandParser.Verdict.DONE, false, "C'est bon.", "c'est bon j'ai fini", "voilà, c'est tout", "J'ai terminé !", "terminé", "fini", "c'est fini Jarvis", "ok c'est bon", "ça y est")
        verdict(CommandParser.Verdict.DROP, true, "annule", "laisse tomber", "non, annule tout")
        verdict(null, false, "annule", "laisse tomber", "voilà", "stop", "ok", "non", "c'est bon ça comme musique", "ouvre Spotify", "j'ai fini par le trouver", "recommence")
        verdict(CommandParser.Verdict.DONE, true, "voilà", "stop", "enregistre", "retiens ça", "c'est bon")
        verdict(CommandParser.Verdict.AGAIN, true, "recommence", "on recommence depuis le début", "je me suis trompé")
        verdict(null, true, "volume à 80", "ouvre Spotify", "clique sur Akimbo", "retour")

        fun trigger(expected: String?, vararg said: String) = said.forEach { assertEquals(it, expected, CommandParser.trigger(it)) }
        trigger("bébé, fais-moi plaisir", "bébé, fais-moi plaisir", "Euh, quand je dis bébé, fais-moi plaisir.", "la phrase c'est bébé, fais-moi plaisir")
        trigger("mode sport", "quand je dis mode sport regarde-moi faire", "Mode sport".lowercase(), "ce sera mode sport")
        trigger("pas de bruit", "pas de bruit"); trigger("C'est l'heure du sport", "C'est l'heure du sport"); trigger("bonne nuit", "bonne nuit")
        trigger(null, "annule", "laisse tomber", "stop", "oui", "ok", "euh", "regarde-moi faire", "encore", "")
    }

    @Test fun swipesAndCounts() {
        fun swipe(direction: Direction, vararg said: String) = said.forEach { assertEquals(it, listOf<Command?>(Command.Swipe(direction)), CommandParser.plan(it).map { step -> step.command }) }
        swipe(Direction.UP, "glisse vers le haut", "balaie vers le haut", "glisse en haut")
        swipe(Direction.DOWN, "glisse vers le bas", "balaie vers le bas", "balaye en bas")
        assertEquals(listOf<Command?>(Command.Swipe(Direction.LEFT, 29)), CommandParser.plan("glisse à gauche à hauteur 29").map { it.command })
        assertEquals("rien n'est retenu", 0, Recipes.steps(emptyList()))
        assertEquals("un détour ne compte pas", 2, Recipes.steps(listOf(open("Spotify"), tap("Accueil"), Act(Recipes.DOWN), tap("Podcasts"), open("Spotify"), tap("Bibliothèque"))))
        assertEquals(3, Recipes.steps(listOf(open("Spotify"), tap("Bibliothèque"), tap("Akimbo"))))
    }

    @Test fun pressAndHold() {
        fun long(label: String, vararg said: String) = said.forEach { assertEquals(it, listOf<Command?>(Click(label, long = true)), CommandParser.plan(it).map { step -> step.command }) }
        long("photo", "appuie longtemps sur la photo", "reste appuyé sur la photo", "clique longuement sur la photo", "fais un appui long sur la photo", "laisse le doigt appuyé sur la photo")
        assertEquals(listOf<Command?>(Click("longue vidéo")), CommandParser.plan("clique sur la longue vidéo").map { it.command })
    }
}
