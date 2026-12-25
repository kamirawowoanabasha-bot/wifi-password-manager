package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** « Rentre dans le son », « mets les paroles », et une routine dictée d'un trait. */
class PlayingTest {
    private fun plan(text: String) = CommandParser.plan(text).map { it.command }

    private fun check(vararg cases: Pair<String, List<Command?>>) {
        val wrong = cases.mapNotNull { (text, expected) -> plan(text).takeIf { it != expected }?.let { "« $text »\n   attendu $expected\n   obtenu  $it" } }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    private fun all(expected: Command, vararg texts: String) = check(*texts.map { it to listOf(expected) }.toTypedArray())

    private val akimbo = listOf(Click("Spotify"), Click("bibliothèque"), Click("Akimbo"))

    // --- La routine de l'utilisateur ---

    @Test fun `la routine dictee d'un trait`() {
        for (text in listOf(
            "lorsque je dis bébé fais-moi plaisir, clique sur Spotify, sur bibliothèque, sur ma playlist qui s'appelle Akimbo, ensuite sur le son Bottega, ensuite rentre dans le son",
            "quand je dis bébé, fais-moi plaisir, clique sur Spotify, sur bibliothèque, sur ma playlist qui s'appelle Akimbo. Ensuite sur le son Bottega. Ensuite tu rentres dans le son là où il y a les paroles, etc.",
            // La petite oreille n'écrit ni virgule ni point.
            "quand je dis bébé fais moi plaisir clique sur Spotify sur bibliothèque sur ma playlist qui s'appelle Akimbo ensuite sur le son Bottega ensuite tu rentres dans le son",
            "quand je dis bébé fais moi plaisir tu cliques sur Spotify clique sur bibliothèque clique sur ma playlist Akimbo clique sur le son Bottega rentre dans le son",
        )) {
            val routine = plan(text).single() as Routine
            assertEquals(text, "bebe fais moi plaisir", normalize(routine.name))
            assertEquals(text, akimbo + Click("son Bottega") + OpenPlayer(), plan(routine.orders))
        }
    }

    @Test fun `un ordre incompris ne change pas le nom de la routine`() {
        val routine = plan("quand je dis bébé, fais-moi plaisir, clique sur Spotify, puis fais un truc bizarre, puis rentre dans le son").single() as Routine
        assertEquals("bébé, fais-moi plaisir", routine.name)
        assertEquals(listOf(Click("Spotify"), null, OpenPlayer()), plan(routine.orders))
    }

    @Test fun `sans repeter le verbe`() = check(
        "clique sur Spotify, bibliothèque, ma playlist Akimbo, le son Bottega, paroles" to akimbo + Click("son Bottega") + Lyrics(),
        "clique sur Spotify, sur bibliothèque, sur Akimbo, sur Bottega" to akimbo + Click("Bottega"),
        "va dans Spotify, dans ma bibliothèque, dans ma playlist Akimbo, dans le son Bottega" to listOf(OpenApp("Spotify", inside = true), Click("ma bibliothèque"), Click("Akimbo"), Click("son Bottega")),
        "ouvre Spotify dans ma bibliothèque" to listOf(OpenApp("Spotify"), Click("ma bibliothèque")),
        "ouvre Insta, sur messages, ensuite sur Karim" to listOf(OpenApp("Insta"), Click("messages"), Click("Karim")),
        "rentre dans le son, ensuite sur paroles, ensuite sur la parole on se voit demain" to listOf(OpenPlayer(), Lyrics(or = Click("paroles")), Lyrics("on se voit demain")),
        // Ici, « sur » dit où, et non la suite.
        "ouvre ma playlist Akimbo dans ma bibliothèque sur Spotify" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo")),
        "baisse le son, sur Spotify" to listOf(null),
        "ouvre la conversation de Karim, sur WhatsApp" to listOf(null),
        "va sur mon profil sur TikTok" to listOf(OpenApp("profil sur TikTok", inside = true)),
        "clique sur Karim sur WhatsApp" to listOf(Click("Karim sur WhatsApp")),
        "ouvre Spotify et le son à fond" to listOf(OpenApp("Spotify"), Volume(percent = 100)),
        "cherche des vidéos de chats, sur YouTube" to listOf(PlayOn("chats", "youtube")),
    )

    @Test fun `un son de sa playlist, dit d'un coup`() {
        val mine = listOf(OpenApp(CommandParser.MUSIC), Click("bibliothèque"), Click("Akimbo"))
        val there = listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo"), Click("son Bottega"))
        check(
            "mets le son Bottega de ma playlist Akimbo" to mine + Click("son Bottega"), "lance Bottega dans ma playlist Akimbo" to mine + Click("son Bottega"), "clique sur le son Bottega de ma playlist Akimbo sur Spotify" to there,
            "joue Bottega qui est dans ma playlist qui s'appelle Akimbo, sur Spotify, et rentre dans le son" to there + OpenPlayer(), "écoute Bottega dans mes titres likés" to listOf(OpenApp(CommandParser.MUSIC), Click("bibliothèque"), Click("titres likés"), Click("son Bottega")),
            "lance le son Bottega de ma playlist Akimbo sur Spotify et mets les paroles" to there + Lyrics(), "mets un son de ma playlist Akimbo" to mine + Pick(1, Thing.SONG),
            // Ni la playlist, ni un ajout.
            "mets le son Bottega de Ninho" to listOf(PlayOn("Bottega de Ninho", "")), "mets Bottega dans ma playlist Akimbo" to listOf(null), "mets le troisième son de ma playlist Akimbo" to mine + Pick(3, Thing.SONG),
            "ouvre Spotify dans ma playlist Akimbo" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo")),
        )
    }

    @Test fun `qui s'appelle`() {
        check(
            "clique sur la playlist qui s'appelle Akimbo" to listOf(Click("playlist Akimbo")),
            "clique sur ma playlist, qui s'appelle Akimbo" to listOf(OpenApp(CommandParser.MUSIC), Click("bibliothèque"), Click("Akimbo")),
            "ouvre la vidéo intitulée Les chats" to listOf(OpenApp("vidéo Les chats")),
            "clique sur l'album du nom de Destin" to listOf(Click("album Destin")),
            "mets un son qui s'appelle Bottega" to listOf(PlayOn("Bottega", "")),
            // Là, il y a vraiment quelqu'un à appeler, ou un message à garder tel quel.
            "ouvre Spotify et appelle maman" to listOf(OpenApp("Spotify"), Call("maman")),
            "envoie un message à Karim pour dire que mon chien qui s'appelle Rex est malade" to listOf(SendMessage(Channel.SMS, "Karim", "mon chien qui s'appelle Rex est malade")),
            "retiens que mon groupe qui s'appelle Akimbo joue samedi" to listOf(Remember("mon groupe qui s'appelle Akimbo joue samedi")),
        )
        assertTrue("jamais un appel", plan("clique sur ma playlist qui s'appelle Akimbo").none { it is Call })
    }

    // --- Le son en cours ---

    @Test fun `le son en grand`() = all(
        OpenPlayer(), "rentre dans le son", "rentre sur le son", "entre dans le son", "rentrer dans le son", "tu rentres dans le son", "rentre dans la chanson", "va dans le son", "rentre dans le sang", "ouvre le son", "ouvre le son en grand",
        "mets le son en grand", "mets la musique en plein écran", "agrandis le son", "affiche le son en cours", "ouvre le lecteur", "rentre dans la musique qui passe", "va dans la page du son", "rentre dans le son là où il y a les paroles",
        "rentre dans le son en bas", "ouvre la barre de lecture", "va sur la chanson qui passe sur Spotify",
    )

    @Test fun `en le touchant, ce peut etre un bouton d'une autre application`() = check(
        "clique sur le son" to listOf(OpenPlayer(or = Click("son"))),
        "clique sur le son en bas" to listOf(OpenPlayer(or = Click("son en bas"))),
        "clique sur le son en cours" to listOf(OpenPlayer(or = Click("son en cours"))),
        "clique en bas" to listOf(OpenPlayer(or = Click("en bas"))),
        "clique sur en bas" to listOf(OpenPlayer(or = Click("en bas"))),
        "appuie tout en bas de l'écran" to listOf(OpenPlayer(or = Click("tout en bas de l'écran"))),
        "clique sur la barre du bas" to listOf(OpenPlayer(or = Click("barre du bas"))),
        "clique sur la barre verte en bas" to listOf(OpenPlayer(or = Click("barre verte en bas"))),
        "clique sur ce qui est en bas" to listOf(OpenPlayer(or = Click("qui est en bas"))),
        "clique sur la musique" to listOf(OpenPlayer(or = Click("musique"))),
        "va dans la musique" to listOf(OpenPlayer(or = OpenApp(CommandParser.MUSIC, inside = true))),
    )

    @Test fun `ce qui n'est pas le son en cours`() = check(
        "clique sur titre" to listOf(Click("titre")), "clique sur les titres" to listOf(Click("titres")), "clique sur les sons" to listOf(Click("sons")), "clique en bas à droite" to listOf(Click("en bas à droite")),
        "clique sur la barre du haut" to listOf(Click("barre du haut")), "clique sur le truc" to listOf(Click("truc")), "clique sur la barre de recherche en bas" to listOf(SearchBar()), "clique sur le son Bottega" to listOf(Click("son Bottega")),
        "ouvre la musique" to listOf(OpenApp(CommandParser.MUSIC)), "mets la musique" to listOf(MediaControl(Media.PLAY)), "va en bas" to listOf(Scroll(Direction.DOWN)), "mets le son Bottega" to listOf(PlayOn("Bottega", "")),
        "monte le son" to listOf(Volume(2)), "baisse le son" to listOf(Volume(-2)), "coupe le son" to listOf(Volume(percent = 0)), "mets le son à fond" to listOf(Volume(percent = 100)), "mets le son à 50" to listOf(Volume(percent = 50)),
        "mets le son plus fort" to listOf(Volume(2)), "son suivant" to listOf(MediaControl(Media.NEXT)), "mets la musique en pause" to listOf(MediaControl(Media.PAUSE)),
    )

    @Test fun `rentre dedans, juste apres un son`() = check(
        "clique sur le son Bottega et rentre dedans" to listOf(Click("son Bottega"), OpenPlayer(song = "Bottega")),
        "clique sur Bottega, rentre dedans" to listOf(Click("Bottega"), OpenPlayer(song = "Bottega")),
        "clique sur le troisième son et rentre dedans" to listOf(Pick(3, Thing.SONG), OpenPlayer()),
        "mets le son Bottega et rentre dedans" to listOf(PlayOn("Bottega", ""), OpenPlayer()),
        "rentre dans le son Bottega" to listOf(Click("son Bottega"), OpenPlayer(song = "Bottega")),
        // Appuyer une deuxième fois sur la ligne ferait repartir le son du début.
        "clique sur le son Bottega, clique sur Bottega" to listOf(Click("son Bottega"), OpenPlayer(song = "Bottega")),
        "clique sur le son Bottega puis rentre dans Bottega" to listOf(Click("son Bottega"), OpenPlayer(song = "Bottega")),
        "ouvre Spotify, clique sur Bottega, clique sur Bottega" to listOf(OpenApp("Spotify"), Click("Bottega"), OpenPlayer(song = "Bottega")),
        // Ailleurs que dans la musique, on y est déjà, ou il faut vraiment appuyer deux fois.
        "ouvre Insta, clique sur messages, rentre dedans" to listOf(OpenApp("Insta"), Click("messages")),
        "ouvre Insta, clique sur Karim, clique sur Karim" to listOf(OpenApp("Insta"), Click("Karim"), Click("Karim")),
        "clique sur suivant, clique sur suivant" to listOf(Click("suivant"), Click("suivant")),
        "clique sur la playlist Akimbo et rentre dedans" to listOf(Click("playlist Akimbo")),
        // « Va dans la bibliothèque » est déjà un appui dessus, et n'ouvre pas une autre application.
        "ouvre Spotify, va dans la bibliothèque, clique sur ma playlist Akimbo, puis sur le son Bottega, puis rentre dedans" to
            listOf(OpenApp("Spotify"), OpenApp("bibliothèque", inside = true), Click("Akimbo"), Click("son Bottega"), OpenPlayer(song = "Bottega")),
        "ouvre Spotify, va dans ma bibliothèque, clique sur Akimbo, clique sur Bottega et rentre dedans" to
            listOf(OpenApp("Spotify"), OpenApp("bibliothèque", inside = true), Click("Akimbo"), Click("Bottega"), OpenPlayer(song = "Bottega")),
        "ouvre Insta, va dans les messages, clique sur Karim et rentre dedans" to listOf(OpenApp("Insta"), OpenApp("messages", inside = true), Click("Karim")),
    )

    @Test fun `dit en plusieurs fois`() {
        check(
            "ensuite tu rentres dans le son" to listOf(OpenPlayer()), "puis rentre dans le son" to listOf(OpenPlayer()), "et après tu rentres dans le son" to listOf(OpenPlayer()),
            "ensuite tu mets les paroles" to listOf(Lyrics()), "après, mets les paroles" to listOf(Lyrics()), "et ensuite clique sur Bottega" to listOf(Click("Bottega")),
            "ensuite tu rentres dans le son et tu mets les paroles" to listOf(OpenPlayer(), Lyrics()),
        )
        // Raconter n'est pas demander.
        for (asked in listOf("tu mets quoi", "tu ouvres quoi", "ensuite tu fais quoi", "tu montes quand", "tu lances quel son", "après demain à 8 heures")) assertTrue(asked, plan(asked).all { it == null })
    }

    @Test fun `en sortir, c'est revenir a la page d'avant`() {
        all(Back, "sors du son", "quitte le son", "sors des paroles", "ferme les paroles", "quitte les paroles", "enlève les paroles", "sors du lecteur", "ferme le lecteur", "ferme la page du son")
        check("enlève le son" to listOf(Volume(percent = 0)), "ferme la musique" to listOf(Home), "ferme Spotify" to listOf(Home))
    }

    // --- Les paroles ---

    @Test fun `les paroles du son en cours`() {
        all(
            Lyrics(), "mets les paroles", "affiche les paroles", "montre-moi les paroles", "ouvre les paroles", "rentre sur parole", "rentre dans les paroles", "va sur les paroles", "va aux paroles", "paroles", "les paroles", "mets les paroles du son",
            "affiche les paroles de la chanson", "mets les paroles en grand", "va là où il y a les paroles", "mets le son avec les paroles", "rentre dans le son pour voir les paroles", "descends jusqu'aux paroles", "descends jusqu'à voir paroles et clique dessus",
        )
        all(Lyrics(or = Click("paroles")), "clique sur parole", "clique sur paroles", "appuie sur les paroles", "clique sur le bouton paroles", "clique sur les paroles en bas")
        check(
            "cherche les paroles de Bottega" to listOf(WebSearch("les paroles de Bottega")), "mets les paroles de Bottega" to listOf(null), "mets le son Paroles" to listOf(PlayOn("Paroles", "")),
            "clique sur le son Paroles" to listOf(Click("son Paroles")), "donne la parole à Karim" to listOf(null),
        )
    }

    @Test fun `une parole precise`() {
        val line = "bébé fais-moi plaisir"
        all(
            Lyrics(line), "clique sur la parole $line", "appuie sur la parole où il dit $line", "clique sur les paroles $line", "défile jusqu'à la parole $line", "défile jusqu'à qu'il voit la parole $line",
            "défile jusqu'à ce que tu voies la parole $line et clique dessus", "cherche la parole $line et clique dessus", "cherche $line dans les paroles", "va à la parole $line", "va au moment où il dit $line", "va là où il dit $line",
            "mets le son quand il dit $line", "mets le son à la parole $line", "mets la musique quand Ninho dit $line", "va à la phrase où il dit $line", "appuie sur la parole « $line »",
            "appuie sur $line dans les paroles", "clique sur la phrase $line dans les paroles", "descends jusqu'à $line dans les paroles", "va à $line dans les paroles", "clique sur la ligne où il dit $line", "lance le son à partir de $line",
        )
        // « La phrase » peut aussi être dans une conversation.
        check(
            "clique sur la phrase $line" to listOf(Lyrics(line, or = Click(line))),
            "clique sur la ligne $line" to listOf(Lyrics(line, or = Click(line))),
            // Là, on ne parle pas d'une chanson.
            "clique sur la ligne 2" to listOf(Click("ligne 2")), "clique sur la ligne du dessous" to listOf(Click("ligne du dessous")),
            "lance le son à partir du début" to listOf(PlayOn("à partir du début", "")), "mets la musique à partir de ma playlist" to listOf(PlayOn("à partir de ma playlist", "")),
            "descends jusqu'à la phrase $line" to listOf(Lyrics(line, or = ScrollTo(line))),
            "descends jusqu'à la phrase $line et clique dessus" to listOf(Lyrics(line, or = Click(line))),
        )
    }

    @Test fun `une fois dans les paroles, ce qu'on cherche est une phrase de la chanson`() {
        val line = "bébé fais-moi plaisir"
        check(
            "mets les paroles, défile jusqu'à $line et clique dessus" to listOf(Lyrics(), Lyrics(line)),
            "rentre sur parole, défile jusqu'à que tu vois $line, clique dessus" to listOf(Lyrics(), Lyrics(line)),
            "mets les paroles, dès que tu vois $line, clique dessus" to listOf(Lyrics(), Lyrics(line)),
            "mets les paroles et clique sur $line" to listOf(Lyrics(), Lyrics(line)),
            "mets les paroles, descends, clique sur $line" to listOf(Lyrics(), Scroll(Direction.DOWN), Lyrics(line)),
            "mets les paroles et cherche la phrase $line" to listOf(Lyrics(), Lyrics(line)),
            "mets les paroles et va à $line" to listOf(Lyrics(), Lyrics(line)),
            "mets les paroles, et clique sur la ligne $line" to listOf(Lyrics(), Lyrics(line, or = Click(line))),
            // Des boutons restent des boutons.
            "mets les paroles puis clique sur partager" to listOf(Lyrics(), Click("partager")),
            "mets les paroles puis clique sur retour" to listOf(Lyrics(), Click("retour")),
            "mets les paroles puis clique sur le son Bottega" to listOf(Lyrics(), Click("son Bottega")),
        )
    }

    // --- Ce que la petite oreille en écrit ---

    @Test fun `tel que la petite oreille l'ecrit`() {
        all(OpenPlayer(), "se rend dans le son", "rend dans le son", "tu rentres en leçon", "entre dans le sonde", "ouvre le son engrant", "ouvre le son dans grand", "ouvre le son d’un grand", "ouvre le son nom grand")
        all(Lyrics(), "main les paroles", "mais les paroles", "aimer les paroles", "se rende dans les paroles", "à ventre dans les paroles")
        all(OpenPlayer(or = Click("barre en bas")), "clic sur la barre en bas", "clique sur la barre en basse", "pique sur la barre en bas")
        check(
            "appuie sur la parole le dernier train et passé" to listOf(Lyrics("le dernier train et passé")), "puis sur la parole le dernier train est passé" to listOf(Lyrics("le dernier train est passé")),
            "appuie sur la parole le dernier train est passé et baisse le son" to listOf(Lyrics("le dernier train est passé"), Volume(-2)),
            "défie jusqu'à la parole reste encore un peu" to listOf(Lyrics("reste encore un peu")),
            "clique sur Spotfeuille, sur bibliothèque, sur ma playlistackimbo" to listOf(Click("Spotify"), Click("bibliothèque"), Click("ackimbo")),
            "clique sur Spotifel sur bibliothèque sur ma playlist à Kimbo" to listOf(Click("Spotify"), Click("bibliothèque"), Click("à Kimbo")),
        )
        for (heard in listOf("nez les paroles", "naît les paroles", "aimer les paroles", "et aimer les paroles", "humain les paroles", "email et paroles", "gameil et paroles", "ML parole", "et min les paroles", "et met les paroles"))
            check("clique sur le son Bot ga puis rentre dans le son $heard" to listOf(Click("son Bot ga"), OpenPlayer(), Lyrics()), "clique sur le son Bot ga $heard" to listOf(Click("son Bot ga"), Lyrics()))
        val routine = plan("quand je dis bébé fais-moi plaisir ou respotifie va dans la bibliothèque et clique sur ma playlist à Kimbo").single() as Routine
        assertEquals("bébé fais-moi plaisir", routine.name)
        assertEquals(listOf(OpenApp("Spotify"), OpenApp("bibliothèque", inside = true), Click("à Kimbo")), plan(routine.orders))
        assertEquals("bébé fais-moi plaisir", (plan("quand je dis bébé fais-moi plaisir ou ouvre Spotify et clique sur bibliothèque").single() as Routine).name)
        for (name in listOf("J'avi", "J'invi", "J'en ravi")) assertEquals(name, "clique sur la barre en bas", WakeWord.find("$name clique sur la barre en bas"))
    }

    @Test fun `un message ou un nom garde ses mots`() {
        for (said in listOf("j'aime les paroles", "le son est bien mais les paroles, bof", "je me rends dans la maison", "c'est un défi jusqu'à lundi", "ça pique sur la langue"))
            check("envoie un message à Karim $said" to listOf(SendMessage(Channel.SMS, "Karim", said)))
        check(
            "ouvre portefeuille" to listOf(OpenApp("portefeuille")), "ouvre Sportif" to listOf(OpenApp("Sportif")), "ouvre mes playlists" to listOf(OpenApp("playlists")),
            "mets la chanson J'aime les paroles sur Spotify" to listOf(PlayOn("J'aime les paroles", "spotify")), "clique sur le son Leçon de vie" to listOf(Click("son Leçon de vie")),
        )
    }

    // --- Défiler jusqu'à quelque chose ---

    @Test fun `descendre jusqu'a ce qu'on voie`() = check(
        "descends jusqu'à Bottega" to listOf(ScrollTo("Bottega")), "défile jusqu'à ce que tu voies Karim" to listOf(ScrollTo("Karim")), "défile jusqu'à « Karim »" to listOf(ScrollTo("Karim")),
        "descends jusqu'à voir Bottega et clique dessus" to listOf(Click("Bottega")), "dès que tu vois Bottega, clique dessus" to listOf(Click("Bottega")), "descends jusqu'à Bottega, clique sur Bottega" to listOf(Click("Bottega")),
        "descends tout en bas" to listOf(Scroll(Direction.DOWN, end = true)), "descends jusqu'en bas" to listOf(Scroll(Direction.DOWN, end = true)), "descends jusqu'à la fin" to listOf(Scroll(Direction.DOWN, end = true)),
        "descends jusqu'au dernier message" to listOf(Scroll(Direction.DOWN, end = true)), "remonte tout en haut" to listOf(Scroll(Direction.UP, end = true)), "remonte jusqu'au premier message" to listOf(Scroll(Direction.UP, end = true)), "va tout en haut" to listOf(Scroll(Direction.UP, end = true)), "défile jusqu'au début" to listOf(Scroll(Direction.UP, end = true)),
        "descends en bas" to listOf(Scroll(Direction.DOWN)), "va jusqu'à la gare" to listOf(Navigate("gare", here = true)), "quand tu vois Karim dis-lui bonjour" to listOf(null),
    )

    @Test fun `cliquer sur une application, puis y chercher`() = check(
        "clique sur Spotify et cherche Bottega" to listOf(PlayOn("Bottega", "spotify")),
        "clique sur TikTok et cherche des chats" to listOf(Click("TikTok"), SearchHere("des chats")),
    )

    @Test fun `ces ordres attendent eux-memes ce qu'il leur faut`() {
        for (command in listOf(OpenPlayer(), Lyrics(), Lyrics("on se voit demain"), ScrollTo("Bottega"))) {
            assertTrue("$command", command.waits && command.dependsOnScreen && command.repeats && !command.needsCalm && !command.leads && !command.standsAlone)
        }
        assertNull(CommandParser.parse("rentre dedans"))
    }
}
