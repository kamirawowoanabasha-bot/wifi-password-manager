package com.jarvis.perso.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Repère les listes à l'écran et compte leurs lignes, sur des écrans imités. */
class ListingTest {
    private data class P(
        override val type: String, override val box: Box, override val label: String = "", override val id: String? = null, override val clickable: Boolean = false,
        override val scrollable: Boolean = false, override val heading: Boolean = false, override val position: Int? = null, override val inside: List<Piece> = emptyList(), override val visible: Boolean = true,
    ) : Piece

    private val w = 1080
    private val h = 2340

    /** Une page de liste, comme Android la montre : seules les lignes à l'écran existent, coupées aux bords. */
    private class Item(val height: Int, val make: (Box) -> Piece)

    private fun text(box: Box, label: String, id: String? = null) = P("android.widget.TextView", box, label, id)

    private fun track(title: String, artist: String, badge: String? = null, numbered: Int? = null) = Item(180) { box ->
        P("android.view.ViewGroup", box, id = "row", clickable = true, position = numbered, inside = listOfNotNull(
            badge?.let { text(Box(150, box.top, 200, box.bottom), it, "badge") }, text(Box(200, box.top, 800, box.bottom), title, "title"), text(Box(200, box.top, 800, box.bottom), artist, "subtitle"),
            P("android.widget.ImageButton", Box(950, box.top, w, box.bottom), "Plus d'options pour $title", "more", clickable = true),
        ))
    }

    private fun page(items: List<Item>, scroll: Int, top: Int = 200, bottom: Int = 1950, extra: List<Piece> = emptyList()): Piece {
        var y = top - scroll
        val shown = items.mapNotNull { item ->
            val box = Box(0, maxOf(y, top), w, minOf(y + item.height, bottom)); y += item.height
            if (box.height <= 0) null else item.make(box)
        }
        return P("android.widget.FrameLayout", Box(0, 0, w, h), inside = listOf(P("androidx.recyclerview.widget.RecyclerView", Box(0, top, w, bottom), scrollable = true, inside = shown)) + extra)
    }

    private val player = P("android.widget.LinearLayout", Box(0, 1950, w, 2110), id = "now_playing_bar", clickable = true, inside = listOf(text(Box(150, 1960, 700, 2100), "Bottega"), P("android.widget.ImageButton", Box(900, 1960, 1060, 2100), "Pause", clickable = true)))
    private val tabs = P("android.widget.LinearLayout", Box(0, 2110, w, h), inside = listOf("Accueil", "Rechercher", "Bibliothèque").mapIndexed { i, label -> P("android.view.ViewGroup", Box(i * 360, 2110, (i + 1) * 360, h), label, clickable = true) })

    private val songs = listOf("Jefe" to "Ninho", "Bande organisée" to "Jul", "Bottega" to "Werenoi", "Laboratoire" to "Werenoi", "Tikita" to "Jul", "Paris" to "Gazo", "Location" to "Gazo", "Alpha" to "Tiakola", "Meuda" to "Tiakola", "Gasolina" to "Daddy Yankee", "Pyramide" to "Werenoi", "Saiyan" to "Heuss", "Petrouchka" to "Soso", "Ma jolie" to "Jul")
    private val playlist = listOf(
        Item(900) { box -> P("android.view.ViewGroup", box, inside = listOf(text(box, "Akimbo", "header_title"), P("android.widget.ImageButton", Box(900, box.top, w, box.bottom), "Lecture", clickable = true))) },
        Item(180) { box -> P("android.view.ViewGroup", box, id = "row", clickable = true, inside = listOf(text(Box(200, box.top, 800, box.bottom), "Ajouter à cette playlist", "title"))) },
    ) + songs.map { (title, artist) -> track(title, artist, if (title == "Bottega") "Explicite" else null) } + listOf(
        Item(200) { box -> P("android.view.ViewGroup", box, inside = listOf(text(box, "Titres recommandés"))) },
        track("Djomb", "Bosh"), track("Woin Woin", "Sasso"), track("Ohlala", "Bigflo"),
    )

    /** Compte en faisant défiler d'un peu moins d'une page à chaque fois, comme sur le téléphone. */
    private fun titles(items: List<Item>, step: Int, thing: Thing? = Thing.SONG): List<String> {
        val tally = Tally()
        val most = maxOf(0, items.sumOf { it.height } - 1750)
        var scroll = 0
        while (true) {
            val list = Listing.find(listOf(page(items, scroll, extra = listOf(player, tabs))), thing)
            if (list != null) tally.add(if (tally.seen.isEmpty()) list.countable else list.rows)
            if (scroll == most || list?.closed == true) break
            scroll = minOf(most, scroll + step)
        }
        return tally.seen.map { it.title }
    }

    @Test fun aPlaylistIsReadFromTheTop() {
        val list = Listing.find(listOf(page(playlist, 0, extra = listOf(player, tabs))), Thing.SONG)!!
        assertEquals("sans la ligne « Ajouter à cette playlist »", listOf("Jefe", "Bande organisée", "Bottega", "Laboratoire"), list.rows.map { it.title })
        assertTrue(list.rows[2].mentions("bottega") && list.rows[2].isNamed("Botega"))
        assertNotNull(list.scroller)
    }

    @Test fun countsEverySongOnceWhileScrolling() {
        val expected = songs.map { it.first }
        // Une page pile, un peu plus courte, ou bien plus courte : les lignes coupées en deux ne comptent qu'une fois.
        for (step in listOf(1750, 1700, 1610, 1444, 1000, 533)) assertEquals("défilement de $step", expected, titles(playlist, step))
    }

    @Test fun usesTheNumbersOfTheApp() {
        val same = List(30) { track("Piste", "Inconnu", numbered = it + 1) }
        for (step in listOf(1750, 1600, 900)) assertEquals(30, titles(same, step).size)
        // Sans numéro, des lignes toutes pareilles se comptent à leur découpe.
        assertEquals(35, titles(List(35) { Item(200) { box -> P("android.widget.ImageView", box, clickable = true) } }, 1750, null).size)
    }

    @Test fun theTopRowMostlyHiddenIsNotTheFirst() {
        val scrolled = { offset: Int -> Listing.find(listOf(page(playlist, 900 + 180 + offset)), Thing.SONG)!!.countable.first().title }
        assertEquals("Jefe", scrolled(40))
        assertEquals("Bande organisée", scrolled(150))
    }

    @Test fun theLibraryKnowsWhatItsRowsAre() {
        val library = listOf(track("Titres likés", "Playlist · 230 titres"), track("Jul", "Artiste"), track("Akimbo", "Playlist · Moi"), track("Jefe", "Album · Ninho"), Item(180) { box -> P("android.view.ViewGroup", box, id = "row", clickable = true, inside = listOf(text(box, "Ajouter des artistes", "title"))) })
        fun rows(thing: Thing?) = Listing.find(listOf(page(library, 0, extra = listOf(player, tabs))), thing)!!.rows.map { it.title }
        assertEquals("« le deuxième son de ma bibliothèque » compte ce qu'on voit", listOf("Titres likés", "Jul", "Akimbo", "Jefe"), rows(Thing.SONG))
        assertEquals(listOf("Titres likés", "Akimbo"), rows(Thing.PLAYLIST))
        assertEquals(listOf("Jul"), rows(Thing.ARTIST))
        assertEquals(listOf("Titres likés", "Jul", "Akimbo", "Jefe"), rows(null))
    }

    @Test fun textInOneBlock() {
        val merged = List(12) { i -> Item(170) { box -> P("android.view.View", box, "Titre $i, Artiste $i", clickable = true) } }
        assertEquals((0..11).map { "Titre $it, Artiste $it" }, titles(merged, 1700))
    }

    @Test fun aGridIsReadLineByLine() {
        fun cell(i: Int, box: Box) = P("android.widget.ImageView", box, "Photo $i", clickable = true)
        val direct = P("androidx.recyclerview.widget.RecyclerView", Box(0, 200, w, 1950), scrollable = true, inside = (0..11).map { i -> cell(i, Box(i % 3 * 360, 200 + i / 3 * 360, i % 3 * 360 + 360, 560 + i / 3 * 360)) })
        assertEquals((0..11).map { "Photo $it" }, Listing.find(listOf(direct), Thing.PHOTO)!!.rows.map { it.title })
        val lines = P("androidx.recyclerview.widget.RecyclerView", Box(0, 200, w, 1950), scrollable = true, inside = (0..3).map { line ->
            P("android.widget.LinearLayout", Box(0, 200 + line * 360, w, 560 + line * 360), inside = (0..2).map { cell(line * 3 + it, Box(it * 360, 200 + line * 360, it * 360 + 360, 560 + line * 360)) })
        })
        assertEquals((0..11).map { "Photo $it" }, Listing.find(listOf(lines), Thing.PHOTO)!!.rows.map { it.title })
    }

    @Test fun videosWithoutAdsNorShorts() {
        fun video(title: String, sponsored: Boolean = false, height: Int = 800) = Item(height) { box -> P("android.view.ViewGroup", box, "$title - 12 minutes - ${if (sponsored) "Annonce" else "Chaîne - 1,2 M de vues"}", clickable = true, inside = if (sponsored) listOf(text(box, "Sponsorisé")) else emptyList()) }
        val shorts = Item(700) { box -> P("android.view.ViewGroup", box, inside = listOf(P("androidx.recyclerview.widget.RecyclerView", box, inside = (0..2).map { P("android.view.ViewGroup", Box(it * 360, box.top, it * 360 + 360, box.bottom), "Short $it - 2 M de vues", clickable = true) }))) }
        val results = listOf(video("Pub", sponsored = true), video("Un"), shorts, video("Deux"), video("Trois", height = 900))
        assertEquals(listOf("Un - 12 minutes - Chaîne - 1,2 M de vues", "Deux - 12 minutes - Chaîne - 1,2 M de vues", "Trois - 12 minutes - Chaîne - 1,2 M de vues"), titles(results, 1200, Thing.VIDEO))
    }

    @Test fun webResultsAreTheTitledLinks() {
        fun link(top: Int, title: String, site: String) = P("android.view.View", Box(40, top, 1040, top + 200), clickable = true, inside = listOf(P("android.view.View", Box(40, top, 1040, top + 80), title, heading = true), text(Box(40, top + 80, 1040, top + 200), site)))
        val web = P("android.webkit.WebView", Box(0, 200, w, 2200), scrollable = true, inside = listOf(
            P("android.view.View", Box(0, 200, w, 300), "Images", clickable = true), link(400, "Les meilleurs casques", "lesnumeriques.com"), text(Box(40, 620, 1040, 760), "Un long extrait"), link(900, "Casque : le comparatif", "quechoisir.org"), link(1400, "Top 10", "clubic.com"),
        ))
        assertEquals(listOf("Les meilleurs casques", "Casque : le comparatif", "Top 10"), Listing.find(listOf(web), Thing.RESULT)!!.rows.map { it.title })
    }

    @Test fun messagesOfAllSizes() {
        val chat = listOf(120, 400, 130, 700, 120).mapIndexed { i, height -> Item(height) { box -> P("android.view.ViewGroup", box, id = "main_layout", clickable = true, inside = listOf(text(box, "Message $i", "text"), text(box, "12:0$i", "date"))) } }
        assertEquals((0..4).map { "Message $it" }, Listing.find(listOf(page(chat, 0)), Thing.MESSAGE)!!.rows.map { it.title })
    }

    @Test fun tabsAreSideBySide() {
        val list = Listing.find(listOf(page(playlist, 0, extra = listOf(player, tabs))), Thing.TAB)!!
        assertEquals(listOf("Accueil", "Rechercher", "Bibliothèque"), list.rows.map { it.title })
        assertFalse(list.closed)
    }

    @Test fun nothingToCount() {
        assertEquals(null, Listing.find(listOf(P("android.widget.FrameLayout", Box(0, 0, w, h), inside = listOf(text(Box(0, 0, w, 200), "Bonjour")))), Thing.SONG))
        assertEquals("une page qui charge : les onglets du bas ne sont pas une liste", null, Listing.find(listOf(P("android.widget.FrameLayout", Box(0, 0, w, h), inside = listOf(player, tabs))), Thing.SONG))
    }
}
