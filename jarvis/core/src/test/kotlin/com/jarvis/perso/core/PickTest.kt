package com.jarvis.perso.core

import com.jarvis.perso.core.Command.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** « Le troisième son », « va dans la bibliothèque » : ce que l'utilisateur demande sans IA. */
class PickTest {
    private fun plan(text: String) = CommandParser.plan(text).map { it.command }

    private fun check(vararg cases: Pair<String, List<Command?>>) {
        val wrong = cases.mapNotNull { (text, expected) -> plan(text).takeIf { it != expected }?.let { "« $text »\n   attendu $expected\n   obtenu  $it" } }
        assertTrue(wrong.joinToString("\n", "\n"), wrong.isEmpty())
    }

    @Test fun ranks() {
        val cases = mapOf(
            "le troisieme son" to "le #3 son", "le vingt et unieme son" to "le #21 son", "l avant dernier son" to "l #-2 son", "la 3e video" to "la #3 video", "le 1er" to "le #1",
            "la 2 eme chanson" to "la #2 chanson", "le quatre vingt dixieme" to "le #90", "le dix septieme" to "le #17", "la seconde" to "la #2", "le tout dernier" to "le tout #-1",
        )
        cases.forEach { (said, expected) -> assertEquals(said, expected, Ranks.toDigits(said)) }
    }

    @Test fun picks() = check(
        "clique sur le troisième son" to listOf(Pick(3, Thing.SONG)),
        "va sur le deuxième son" to listOf(Pick(2, Thing.SONG)),
        "ouvre le premier son" to listOf(Pick(1, Thing.SONG)),
        "mets le dernier son" to listOf(Pick(-1, Thing.SONG)),
        "le quatrième son" to listOf(Pick(4, Thing.SONG)),
        "clique sur l'avant-dernière vidéo" to listOf(Pick(-2, Thing.VIDEO)),
        "ouvre le dernier mail" to listOf(Pick(-1, Thing.MAIL)),
        "clique sur le troisième" to listOf(Pick(3)),
        "lance le son numéro 3" to listOf(Pick(3, Thing.SONG)),
        "clique sur le deuxième son en partant du bas" to listOf(Pick(-2, Thing.SONG)),
    )

    @Test fun withAPath() = check(
        "ouvre le deuxième son de ma bibliothèque Spotify" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Pick(2, Thing.SONG)),
        "rentre sur Spotify et va dans la bibliothèque, clique sur le quatrième son" to listOf(OpenApp("Spotify", inside = true), OpenApp("bibliothèque", inside = true), Pick(4, Thing.SONG)),
        "ouvre Spotify et mets le troisième son de ma playlist Akimbo" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo"), Pick(3, Thing.SONG)),
        "mets le troisième son de ma playlist Akimbo sur Spotify" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo"), Pick(3, Thing.SONG)),
        "mets la première vidéo de Squeezie sur YouTube" to listOf(PlayOn("Squeezie", "youtube"), Pick(1, Thing.VIDEO)),
    )

    @Test fun onlyTheRowsThatMention() = check(
        "clique sur le deuxième son de Jul" to listOf(Pick(2, Thing.SONG, of = "Jul")),
        "ouvre le dernier message de Karim" to listOf(Pick(-1, Thing.MESSAGE, of = "Karim")),
        "ouvre le dernier mail d'Amazon" to listOf(Pick(-1, Thing.MAIL, of = "Amazon")),
        "mets le dernier son de Jul" to listOf(null),
        "mets le dernier son de Jul sur Spotify" to listOf(PlayOn("Jul", "spotify")),
    )

    @Test fun playlists() = check(
        "mets ma playlist Akimbo" to listOf(OpenApp(CommandParser.MUSIC), Click("bibliothèque"), Click("Akimbo"), Pick(1, Thing.SONG)),
        "ouvre ma playlist Akimbo sur Spotify" to listOf(OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo")),
        "mets mes titres likés" to listOf(OpenApp(CommandParser.MUSIC), Click("bibliothèque"), Click("titres likés"), Pick(1, Thing.SONG)),
        "clique sur la playlist Akimbo" to listOf(Click("playlist Akimbo")),
        "mets la playlist rap français sur Spotify" to listOf(PlayOn("la playlist rap français", "spotify")),
        "mets le son Bottega" to listOf(PlayOn("Bottega", "")),
        "ouvre Spotify et mets le son Bottega" to listOf(PlayOn("Bottega", "spotify")),
    )

    @Test fun insideTheApp() = check(
        "va dans la bibliothèque" to listOf(OpenApp("bibliothèque", inside = true)),
        "rentre dans la bibliothèque" to listOf(OpenApp("bibliothèque", inside = true)),
        "rentre sur Spotify, va dans la bibliothèque, clique sur Akimbo et clique sur le troisième son" to
            listOf(OpenApp("Spotify", inside = true), OpenApp("bibliothèque", inside = true), Click("Akimbo"), Pick(3, Thing.SONG)),
        "va dans les paramètres" to listOf(OpenSettings(SettingsPage.MAIN)),
    )

    @Test fun unchanged() = check(
        "mets le son à 80" to listOf(Volume(percent = 80)),
        "monte le son" to listOf(Volume(delta = 2)),
        "mets le son plus fort" to listOf(Volume(delta = 2)),
        "va à la bibliothèque" to listOf(Navigate("bibliothèque", here = true)),
        "emmène-moi à la bibliothèque" to listOf(Navigate("bibliothèque")),
        "ouvre Spotify et va à la bibliothèque" to listOf(OpenApp("Spotify"), Click("bibliothèque")),
    )

    @Test fun exactLabels() = check(
        "ouvre « Spotify », clique sur « Titres likés, 3 et plus », écris « salut et ouvre la porte »" to
            listOf(OpenApp("Spotify"), Click("Titres likés, 3 et plus", exact = true), TypeText("salut et ouvre la porte", whole = true)),
        "appuie sur entrée" to listOf(Enter),
    )

    @Test fun showing() = check(
        "regarde-moi faire" to listOf(Show(null)),
        "je vais te montrer" to listOf(Show(null)),
        "quand je dis bébé fais-moi plaisir, regarde-moi faire" to listOf(Show("bébé fais-moi plaisir")),
    )

    @Test fun hisRoutine() {
        assertEquals(
            listOf(Volume(percent = 80), OpenApp("Spotify"), Click("bibliothèque"), Click("Akimbo"), Click("son Bottega")),
            plan("mets le volume à 80, ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega"),
        )
        assertEquals(listOf("son Bottega", "Bottega"), Labels.namesFor("son Bottega"))
        assertEquals(listOf("Akimbo"), Labels.namesFor("Akimbo"))
        assertTrue("J'aime" in Labels.namesFor("cœur") && "Plus d'options" in Labels.namesFor("trois petits points"))
    }

    @Test fun notAnOrder() {
        listOf("c'est la première fois", "le troisième", "le dernier", "en premier lieu").forEach { assertNull(it, CommandParser.parse(it)) }
    }
}
