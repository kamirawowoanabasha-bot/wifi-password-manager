package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** « Va sur la barre de recherche, écris Spotify, rentre et choisis l'album… » */
class SearchBarTest {
    private val bar = SearchBar()
    private val phone = SearchBar(phone = true)
    private val album = Click("album Destin")

    private fun check(vararg cases: Pair<String, List<Command?>>) = compare(cases.toList()) { CommandParser.plan(it) }
    private fun compare(cases: List<Pair<String, List<Command?>>>, plan: (String) -> List<Step>) {
        val wrong = cases.mapNotNull { (text, expected) -> plan(text).map { it.command }.takeIf { it != expected }?.let { "« $text »\n   attendu $expected\n   obtenu  $it" } }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun `la barre de recherche, sous tous ses noms`() {
        listOf(
            "va sur la barre de recherche", "clique sur la barre de recherche", "appuie sur la barre de recherche", "touche la barre de recherche", "tape sur la barre de recherche", "ouvre la barre de recherche",
            "pars sur la barre de recherche", "il part sur la barre recherchée", "va dans la barre recherche", "rentre dans la barre de recherche", "clique sur la zone de recherche", "va sur la recherche", "va dans rechercher",
            "clique sur la loupe", "mets-toi sur la barre de recherche", "sélectionne la barre de recherche", "va à la barre de recherche", "la barre de recherche", "va sur la barre tout en bas recherchée", "va sur la barre de recherche en bas",
        ).forEach { assertEquals(it, listOf(bar), CommandParser.plan(it).map { step -> step.command }) }
        listOf(
            "va sur la barre de recherche de l'écran d'accueil", "clique sur la barre de recherche du téléphone", "va sur la barre de recherche de mon téléphone", "va sur la barre de recherche en bas de mon écran d'accueil",
            "va sur la barre de recherche qui est en bas de l'écran d'accueil", "va sur la barre Google", "clique sur la barre de recherche Google", "va sur la barre de recherche de l'écran d'accueil numéro 2",
        ).forEach { assertEquals(it, listOf(phone), CommandParser.plan(it).map { step -> step.command }) }
    }

    @Test fun `ce qui s'y ecrit s'arrete a l'ordre suivant`() = check(
        "va sur la barre de recherche, écris Spotify, rentre et choisis l'album Destin" to listOf(bar, TypeText("Spotify"), Enter, album),
        "va dans la barre de recherche, écris Spotify, rentre dedans et clique sur l'album Destin" to listOf(bar, TypeText("Spotify"), Click("Spotify"), album),
        "clique sur la barre de recherche, écris Spotify, entre et sélectionne l'album Destin" to listOf(bar, TypeText("Spotify"), Enter, album),
        "appuie sur la barre de recherche et écris Spotify et rentre dans Spotify et choisis l'album Destin" to listOf(bar, TypeText("Spotify"), OpenApp("Spotify", inside = true), album),
        "va sur la barre recherche, tape Spotify, rentre dessus, choisis l'album Destin" to listOf(bar, TypeText("Spotify"), Click("Spotify"), album),
        "va sur la barre recherchée, écrit Spotify, rentre et clique sur Destin" to listOf(bar, TypeText("Spotify"), Enter, Click("Destin")),
        "va dans rechercher, écris Spotify, valide, ouvre Spotify, clique sur l'album Destin" to listOf(bar, TypeText("Spotify"), Enter, OpenApp("Spotify"), album),
        "va sur la recherche, écris Spotify, appuie sur entrée, clique sur Spotify, clique sur l'album Destin" to listOf(bar, TypeText("Spotify"), Enter, Click("Spotify"), album),
        "va sur la barre de recherche, écris recette de crêpes et de gaufres, valide" to listOf(bar, TypeText("recette de crêpes et de gaufres"), Enter),
        "va sur la barre de recherche, écris Spotify, clique dessus" to listOf(bar, TypeText("Spotify"), Click("Spotify")),
        "écris Spotify dans la barre de recherche, rentre" to listOf(bar, TypeText("Spotify"), Enter),
        "tape Spotify dans la barre de recherche et ouvre-le" to listOf(bar, TypeText("Spotify"), Click("Spotify")),
        "écris dans la barre de recherche Spotify et valide" to listOf(bar, TypeText("Spotify"), Enter),
        "cherche Spotify dans la barre de recherche" to listOf(SearchHere("Spotify")),
        "cherche Spotify dans la barre de recherche du téléphone" to listOf(SearchHere("Spotify", phone = true)),
    )

    /** La petite oreille n'écrit pas de virgules. */
    @Test fun `sans aucune virgule`() = check(
        "va sur la barre de recherche écris spotify rentre et choisis l'album destin" to listOf(bar, TypeText("spotify"), Enter, Click("album destin")),
        "va sur la barre de recherche écrit spotify entre et choisis l'album destin" to listOf(bar, TypeText("spotify"), Enter, Click("album destin")),
        "pars sur la barre de recherche écris spotify rentre dedans choisis l'album destin" to listOf(bar, TypeText("spotify"), Click("spotify"), Click("album destin")),
        "vas sur la barre de recherche tu écris spotify tu rentres et tu choisis l'album destin" to listOf(bar, TypeText("spotify"), Enter, Click("album destin")),
        "clique sur la loupe écris nike valide clique sur le premier résultat" to listOf(bar, TypeText("nike"), Enter, Pick(1, Thing.RESULT)),
        "ouvre vinted va sur la barre de recherche écris baskets noires et valide" to listOf(OpenApp("vinted"), bar, TypeText("baskets noires"), Enter),
    )

    @Test fun `un message, lui, peut contenir des ordres`() = check(
        "écris je rentre et je mets la table" to listOf(TypeText("je rentre et je mets la table")),
        "écris il fait froid, rentre vite" to listOf(TypeText("il fait froid, rentre vite")),
        "écris viens vite, ouvre la porte et envoie" to listOf(TypeText("viens vite, ouvre la porte"), Click("Envoyer")),
        "écris salut, coupe le son" to listOf(TypeText("salut, coupe le son")),
        "écris bonjour tout le monde, appuie sur entrée" to listOf(TypeText("bonjour tout le monde"), Enter),
        "écris je suis en route puis clique sur envoyer et retourne à l'accueil" to listOf(TypeText("je suis en route"), Click("envoyer"), Home),
        "écris tu rentres quand" to listOf(TypeText("tu rentres quand")),
        "écris je suis entre deux trains" to listOf(TypeText("je suis entre deux trains")),
        "écris je t'envoie" to listOf(TypeText("je t'envoie")),
        "écris je t'envoie ça ce soir et envoie" to listOf(TypeText("je t'envoie ça ce soir"), Click("Envoyer")),
        "écris va sur le site et clique sur le lien bleu" to listOf(TypeText("va sur le site et clique sur le lien bleu")),
        "écris je travaille dans la recherche" to listOf(TypeText("je travaille dans la recherche")),
        "écris le mot bonjour" to listOf(TypeText("bonjour")),
    )

    @Test fun `une recherche peut contenir des verbes`() = check(
        "va sur la barre de recherche, écris comment on ouvre une porte, valide" to listOf(bar, TypeText("comment on ouvre une porte"), Enter),
        "va sur la barre de recherche écris comment on ouvre une porte" to listOf(bar, TypeText("comment on ouvre une porte")),
        "va sur la barre de recherche écris voyage entre paris et lyon valide" to listOf(bar, TypeText("voyage entre paris et lyon"), Enter),
        "va sur la barre de recherche, écris le roi lion" to listOf(bar, TypeText("le roi lion")),
        "va sur la barre de recherche et cherche des baskets" to listOf(SearchHere("des baskets")),
        "va sur la barre de recherche du téléphone et cherche des baskets" to listOf(SearchHere("des baskets", phone = true)),
        "va sur la barre de recherche, écris le film que tu choisis, valide" to listOf(bar, TypeText("le film que tu choisis"), Enter),
        "ouvre Vinted, clique sur rechercher, écris baskets, valide, clique sur le premier résultat" to listOf(OpenApp("Vinted"), Click("rechercher"), TypeText("baskets"), Enter, Pick(1, Thing.RESULT)),
        "ouvre Vinted, clique sur la loupe, écris baskets et envoie" to listOf(OpenApp("Vinted"), bar, TypeText("baskets"), Enter),
        "ouvre Snapchat, clique sur Karim, écris coucou et valide" to listOf(OpenApp("Snapchat"), Click("Karim"), TypeText("coucou"), Click("Envoyer")),
    )

    /** Ce que l'on dit des autres n'est pas un ordre. */
    @Test fun `il ouvre n'est un ordre que dans une suite d'ordres`() = check(
        "une seconde, il ouvre la porte" to listOf(null),
        "va sur la barre de recherche, il écrit Spotify, il rentre et il choisit l'album Destin" to listOf(bar, TypeText("Spotify"), Enter, album),
        "ouvre YouTube puis qui cherche des chats" to listOf(OpenApp("YouTube puis qui"), SearchHere("des chats")),
    )

    @Test fun `rentre tout seul ne veut rien dire`() {
        listOf("rentre", "entre", "rentre dedans", "ouvre-le").forEach { assertNull(it, CommandParser.plan(it).single().command) }
        check(
            "ouvre Spotify, rentre dedans et clique sur l'album Destin" to listOf(OpenApp("Spotify"), album),
            "appuie sur entrée" to listOf(Enter), "lance la recherche" to listOf(Enter), "recherche une pizzeria" to listOf(WebSearch("une pizzeria")),
            "ouvre TikTok et cherche des chats" to listOf(OpenApp("TikTok"), SearchHere("des chats")),
        )
    }

    @Test fun `une routine dictee qui passe par la barre`() {
        val name = "en bien bien"
        for (said in listOf(
            "quand je dis en bien bien, va sur la barre de recherche, écris Spotify, rentre et choisis l'album Destin",
            "lorsque je dis en bien bien, il part sur la barre recherchée, écrit Spotify, rentre et choisit l'album Destin",
            "quand je dis en bien bien, tu pars sur la barre de recherche, tu écris Spotify, tu rentres et tu choisis l'album Destin",
            "quand je dis en bien bien tu vas sur la barre de recherche tu écris Spotify tu rentres et tu choisis l'album Destin",
            "lorsque je dis en bien bien pars sur la barre de recherche écris Spotify rentre et choisis l'album Destin",
        )) {
            val routine = CommandParser.plan(said).single().command as Routine
            assertEquals(said, name, routine.name)
            assertEquals(said, listOf(bar, TypeText("Spotify"), Enter, album), CommandParser.plan(routine.orders).map { it.command })
        }
    }

    // --- Pour ouvrir une application, autant l'ouvrir ---

    private val apps = listOf("Spotify", "Google", "Messages", "TikTok", "Play Store")
    private fun direct(steps: List<Step>, start: Boolean = true) = Detours.direct(steps, start) { name -> NameMatcher.rank(name, apps, NameMatcher.SURE) { it }.firstOrNull()?.item }

    @Test fun `chercher une application sur l'accueil, c'est l'ouvrir`() {
        val open = OpenApp("Spotify")
        compare(
            listOf(
                "va sur la barre de recherche, écris Spotify, rentre et choisis l'album Destin" to listOf(open, album),
                "va sur la barre de recherche, écris Spotify, rentre dedans et clique sur l'album Destin" to listOf(open, album),
                "va sur la barre de recherche, écris Spotify, valide, clique sur Spotify, clique sur l'album Destin" to listOf(open, album),
                "va sur la barre de recherche, écris Spotify, valide, ouvre Spotify, clique sur l'album Destin" to listOf(open, album),
                "va sur la barre de recherche, écris Spotify, choisis l'album Destin" to listOf(open, album),
                "mets le volume à 80, va à l'accueil, va sur la barre de recherche, écris Spotify, rentre" to listOf(Volume(percent = 80), open),
                "ouvre TikTok, retourne à l'accueil, va sur la barre de recherche, écris Spotify, rentre" to listOf(OpenApp("TikTok"), open),
                "ouvre TikTok, va sur la barre de recherche du téléphone, écris Spotify, rentre" to listOf(OpenApp("TikTok"), open),
                "cherche Spotify, rentre dedans et choisis l'album Destin" to listOf(open, album),
                "cherche Spotify dans la barre de recherche, rentre dedans et choisis l'album Destin" to listOf(open, album),
            ),
        ) { direct(CommandParser.plan(it)) }
    }

    /** Une leçon donnée avec la 2.2 : l'appui sur la barre n'y est pas. */
    @Test fun `une ancienne lecon se refait telle quelle`() {
        val destin = Click("Destin", exact = true)
        fun lines(vararg orders: String) = CommandParser.plan(orders.joinToString("\n"))
        for (steps in listOf(
            lines("écris « Spotify »", "clique sur « Spotify »", "clique sur « Destin »"),
            lines("écris « Spo »", "clique sur « Spotify »", "clique sur « Destin »"),
            lines("écris « Spotify »", "appuie sur entrée", "clique sur « Spotify »", "clique sur « Destin »"),
            lines("écris « Spotify »", "appuie sur entrée", "clique sur « Destin »"),
            lines("écris « Spotify »", "ouvre « Google »", "clique sur « Spotify »", "clique sur « Destin »"),
            lines("écris « Spotify »", "ouvre « Spotify »", "clique sur « Destin »"),
            lines("écris « Spotify »", "clique sur « Destin »"),
        )) assertEquals(steps.map { it.text }.toString(), listOf(OpenApp("Spotify"), destin), direct(steps).map { it.command })
    }

    @Test fun `le reste ne change pas`() {
        val same = listOf(
            "ouvre TikTok, va sur la barre de recherche, écris Spotify, valide", "ouvre Play Store, clique sur la loupe, écris Spotify, valide", "écris Spotify", "écris Spotify et envoie",
            "ouvre Spotify et clique sur bibliothèque", "écris je rentre et envoie", "cherche Spotify",
        )
        for (text in same) CommandParser.plan(text).let { assertEquals(text, it, direct(it)) }
        // Dans la boutique d'applications, chercher Spotify n'est pas l'ouvrir.
        CommandParser.plan("va sur la barre de recherche, écris Spotify, valide").let { assertEquals(it, direct(it, start = false)) }
        // Il veut seulement l'écrire : on s'arrête là.
        assertEquals(listOf(phone, TypeText("Spotify")), direct(CommandParser.plan("va sur la barre de recherche et écris Spotify")).map { it.command })
        // « Recette de crêpes » n'est pas une application : c'est bien la barre du téléphone qu'il faut.
        assertEquals(listOf(phone, TypeText("recette de crêpes"), Enter), direct(CommandParser.plan("va sur la barre de recherche, écris recette de crêpes, valide")).map { it.command })
        assertEquals(listOf(Home, phone, TypeText("Karim"), Click("Messages")), direct(CommandParser.plan("va à l'accueil, va sur la barre de recherche, écris Karim, clique sur Messages")).map { it.command })
    }
}
