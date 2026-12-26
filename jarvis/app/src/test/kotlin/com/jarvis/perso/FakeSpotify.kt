package com.jarvis.perso

import android.graphics.Rect
import android.os.SystemClock
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.core.Direction

/** Un Spotify imité, comme sur Android 16 : la liste passe derrière la barre du son en cours, et derrière les onglets. Titres et paroles sont inventés. */
class FakeSpotify(private val phone: FakePhone, private val pkg: String = "com.spotify.music") {
    /** Des noms qui ressemblent à ce qu'on lui demande, pour qu'il se trompe s'il cherche dans la liste. */
    private val decoys = listOf("Le son des étoiles", "Tout en bas", "Tikita", "Lecteur", "Mauvais son", "Alpha", "Paroles et musique", "Pyramide", "La barre", "Petrouchka")
    val songs = List(40) { i -> if (i == 23) "Bottega" else "${decoys[i % 10]} ${i + 1}" }
    val verses = listOf(
        "La nuit tombe sur la ville", "Et les lumières s'allument", "Je t'attends devant la gare", "Le dernier train est passé", "Bébé, fais-moi plaisir", "Reste encore un peu ce soir", "Oh oh oh",
        "On a marché jusqu'au port", "Compté les bateaux qui rentrent", "Tu m'as dit que tout ira mieux", "Quand l'été reviendra", "J'ai gardé ta vieille veste", "Et la photo dans la poche", "Bébé, fais-moi confiance", "Reste encore un peu ce soir",
        "Le café ferme à minuit", "On danse au milieu des chaises", "Personne ne nous regarde", "La radio joue notre chanson", "Et le temps s'est arrêté", "Demain je prendrai la route", "Avec trois fois rien en poche", "Tu liras cette lettre un jour", "Si le vent veut bien l'apporter",
        "La maison au bout du chemin", "A gardé ses volets bleus", "Je reviendrai la repeindre", "Quand j'aurai fini de courir", "Et si tu passes par là", "Laisse une bougie allumée", "Le matin sent le pain chaud", "Et les draps qui sèchent dehors", "C'est tout ce que je voulais", "Rien de plus qu'un dimanche",
    )

    /** Ce que joue le téléphone, ce qu'on a lancé, et les paroles sur lesquelles on a appuyé. */
    var playing: String? = null
    val played = mutableListOf<String>()
    val sung = mutableListOf<String>()

    // --- Ce qui change d'une version à l'autre ---

    enum class Bar { PLAIN, DEAF, TITLE, SWIPE }
    var bar = Bar.PLAIN
    var barId: String? = "now_playing_bar_layout"
    /** Tout côte à côte, les touches dans leur propre rangée, une pause dont l'application ne dit pas le nom, le titre dit par la barre elle-même, ou un cœur en plein milieu. */
    enum class Shape { SIMPLE, NESTED, UNNAMED, MERGED, HEART }
    var shape = Shape.SIMPLE
    /** La barre et les onglets sont dans le même bloc. */
    var oneBlock = false
    /** Le temps qu'un son met à arriver dans la barre. */
    var starting = 700L
    /** Ses premiers appuis sur un son tombent dans le vide. */
    var lost = 0
    /** Les sons de la liste n'écoutent que les vrais doigts. */
    var deaf = false
    /**
     * Ce qui ouvre les paroles : une carte plus bas, la même avec son titre posé au-dessus, un aperçu sous la pochette, une touche, des onglets tout en bas comme sur YouTube Music,
     * ou une simple ligne qui change avec le son.
     */
    enum class Door { CARD, TITLE, PREVIEW, KEY, TABS, LINE, NONE }
    var door = Door.CARD
    var doorDeaf = false
    /** Les paroles arrivent après le son. */
    var late = 0L
    /** L'application dit que ses lignes se touchent, ne le dit pas, ou les dessine sans rien en dire. */
    enum class Lines { TOLD, DEAF, DRAWN }
    var lines = Lines.TOLD
    /** Sous les paroles, il n'y a qu'une pause : ni titre, ni ligne du temps. */
    var bare = false
    /** Les touches du son sont dans une même rangée. [NAMED] : avec un petit texte. [ALONE] : et l'application ne parle pas de la ligne du temps. */
    enum class Row { NONE, NAMED, ALONE }
    var row = Row.NONE
    /** Les paroles reviennent toutes seules à la phrase chantée, tant qu'un doigt ne les fait pas glisser. */
    var follows = false
    /** Les paroles remplissent l'écran, et passent derrière les touches du bas. */
    var behind = false

    init { phone.install("Spotify", pkg) { val old = phone.left[pkg]; if (phone.fresh || old == null) phone.later(2_000) { home() } else if (phone.page.pkg != pkg) phone.later(400) { phone.show(old) } } }

    private fun text(label: String, box: Rect) = Key(label, box, clickable = false, kind = "android.widget.TextView")

    private fun bar(): Key {
        val open = { if (bar != Bar.SWIPE) phone.later(400) { player() } }
        fun title(label: String, top: Int) = if (bar == Bar.TITLE && top < 1990) Key(label, Rect(180, top, 740, top + 55), kind = "android.widget.TextView", press = open) else text(label, Rect(180, top, 740, top + 55))
        return Key(if (shape == Shape.MERGED) "Lecture en cours : ${playing.orEmpty()}, Ninho" else "", Rect(20, 1930, 1060, 2070), barId, "android.view.ViewGroup", clickable = bar != Bar.TITLE, deaf = bar == Bar.DEAF || bar == Bar.SWIPE, shown = { playing != null }, gap = 40, press = open, inside = listOf(
            title(playing.orEmpty(), 1945), title("Ninho", 2000),
        ).filter { shape != Shape.MERGED } + listOf(Key("Ajouter aux titres likés", if (shape == Shape.HEART) Rect(330, 1940, 450, 2060) else Rect(780, 1940, 900, 2060)), Key(if (shape == Shape.UNNAMED) "" else "Mettre en pause", Rect(910, 1940, 1040, 2060))).let { if (shape == Shape.NESTED) listOf(Key("", Rect(180, 1938, 1050, 2062), kind = "android.view.ViewGroup", clickable = false, inside = it)) else it })
    }
    private fun tabs(): List<Key> = listOf<Pair<String, () -> Unit>>("Accueil" to ::home, "Rechercher" to ::home, "Bibliothèque" to ::library).mapIndexed { i, (label, open) -> Key(label, Rect(i * 360, 2090, i * 360 + 360, 2290), kind = "android.view.ViewGroup") { phone.later(300, open) } }

    /** La liste descend jusqu'en bas de l'écran : la barre et les onglets sont posés dessus. */
    private fun page(name: String, lines: List<Line>): Page {
        val low = listOf(bar()) + tabs()
        return Page(pkg, name, lines, if (oneBlock) listOf(Key("", Rect(0, 1920, 1080, 2300), kind = "android.view.ViewGroup", clickable = false, inside = low)) else low, top = 200, bottom = 2340) { if (bar == Bar.SWIPE && it == Direction.UP && playing != null && phone.slides.size > calm) player() }
    }
    /** Les doigts déjà passés quand la page est arrivée : faire défiler la liste n'ouvre pas la barre. */
    private var calm = 0

    fun home(): Unit = phone.show(page("accueil Spotify", List(5) { Line("Mix $it", height = 700, clickable = false) }))
    fun library(): Unit = phone.show(page("bibliothèque", listOf(Line("Titres likés", "Playlist · 230 titres")) + List(14) { Line("Playlist numéro $it", "Playlist · Moi") } + Line("Akimbo", "Playlist · Moi") { phone.later(900) { playlist() } } + List(6) { Line("Album $it", "Album") }))
    fun playlist(): Unit = phone.show(page("Akimbo", listOf(Line("Akimbo", "40 titres", height = 900, clickable = false, id = null)) + songs.map { title -> Line(title, "Ninho", menu = true, deaf = deaf) { play(title) } }))

    private fun play(title: String) {
        if (lost > 0) { lost--; return }
        played += title
        phone.later(starting) { playing = title; phone.page.takeIf { it.pkg == pkg }?.let { old -> val at = old.offset; if (old.name == "Akimbo") { playlist(); phone.page.offset = at; phone.draw() } } }
    }

    // --- Le son en grand ---

    /** [since] : quand il s'est ouvert. */
    fun player(since: Long = SystemClock.uptimeMillis()) {
        fun top() = phone.page.offset < 300
        fun ready() = SystemClock.uptimeMillis() - since >= late
        fun control(label: String, x: Int) = Key(label, Rect(x, 1760, x + 160, 1920), shown = ::top)
        val card = when {
            !ready() -> emptyList()
            door == Door.CARD -> listOf(Line("Paroles", *verses.take(4).toTypedArray(), height = 900, id = null, deaf = doorDeaf) { lyrics() })
            door == Door.TITLE -> listOf(Line("Paroles", height = 120, clickable = false, id = null)) + verses.take(9).map { Line(it, height = 130, id = null, deaf = doorDeaf) { lyrics() } }
            else -> emptyList()
        }
        val about = if (door == Door.TITLE) listOf(Line("À propos de l'artiste", height = 800, id = null), Line("Crédits", height = 600, id = null)) else listOf(Line("À propos de l'artiste", "Ninho", "4 210 334 auditeurs", height = 800, id = null), Line("Crédits", "Ninho", "Interprète", height = 600, id = null))
        val lines = listOf(Line("", height = 2140, clickable = false, id = null)) + card + about
        val at = verses[seconds() % verses.size]
        val keys = listOfNotNull(
            Key("Fermer le lecteur", Rect(20, 80, 150, 200)), text("Akimbo", Rect(300, 100, 780, 180)), Key("Plus d'options pour ${playing.orEmpty()}", Rect(930, 80, 1060, 200)),
            Key(playing.orEmpty(), Rect(60, 1480, 800, 1550), clickable = false, kind = "android.widget.TextView", shown = ::top), Key("Ninho", Rect(60, 1560, 800, 1610), clickable = false, kind = "android.widget.TextView", shown = ::top),
            Key("", Rect(60, 1650, 1020, 1710), kind = "android.widget.SeekBar", clickable = false, shown = ::top).takeIf { row != Row.ALONE },
            *listOf(control("Lecture aléatoire", 60), control("Titre précédent", 260), control("Mettre en pause", 460), control("Titre suivant", 660), control("Répéter", 860)).let { if (row != Row.NONE) listOf(row(1750, it).let { all -> Key("", all.box, kind = all.kind, clickable = false, inside = all.inside, shown = ::top) }) else it }.toTypedArray(),
            // Une fois la page descendue, une pause reste en haut.
            Key("Mettre en pause", Rect(790, 80, 910, 200), shown = { !top() }).takeIf { door == Door.TITLE },
            Key("Paroles", Rect(640, 1960, 900, 2060), shown = { top() && ready() }, deaf = doorDeaf) { lyrics() }.takeIf { door == Door.KEY },
            Key("Envoyer à un ami", Rect(900, 1160, 1020, 1240), id = "lyrics_share_button", shown = { top() && ready() }) { phone.show(Page(pkg, "partage", keys = listOf(Key("Copier le lien", Rect(60, 1800, 1020, 1900))))) }.takeIf { door == Door.PREVIEW },
            *(if (door == Door.TABS) listOf("À suivre", "Paroles", "Similaires").mapIndexed { i, label -> Key(label, Rect(i * 360, 2090, i * 360 + 360, 2200), kind = "android.view.ViewGroup", deaf = doorDeaf) { if (i == 1 && ready()) lyrics() } } else emptyList()).toTypedArray(),
            Key("", Rect(60, 1250, 1020, 1420), id = if (door == Door.PREVIEW) "lyrics_preview" else null, kind = "android.view.ViewGroup", deaf = doorDeaf, shown = { top() && ready() }, inside = listOf(text(at, Rect(80, 1260, 1000, 1330)))) { lyrics() }.takeIf { door == Door.PREVIEW || door == Door.LINE },
        )
        val old = phone.page.takeIf { it.name == "lecteur" }?.offset
        phone.show(Page(pkg, "lecteur", lines, keys, top = 200, bottom = 2340, offset = old ?: 0))
        phone.page.let { shown -> if (door == Door.LINE || !ready()) phone.later(if (ready()) 1_500 else late) { if (phone.page === shown) player(since) } }
    }
    private fun row(top: Int, keys: List<Key>) = Key("", Rect(40, top, 1040, top + 190), kind = "android.view.ViewGroup", clickable = false, inside = keys + listOfNotNull(text("Enceinte du salon", Rect(50, top + 150, 400, top + 185)).takeIf { row == Row.NAMED }))
    private fun seconds() = (SystemClock.uptimeMillis() / 1_500).toInt()

    fun lyrics() = phone.later(400) {
        phone.show(Page(pkg, "paroles", verses.map { Line(it, height = 170, id = null, deaf = lines != Lines.TOLD) { sung += it } }, if (bare) listOf(Key("Fermer", Rect(20, 80, 150, 200)), Key("Mettre en pause", Rect(460, 2060, 620, 2200)).let { if (row != Row.NONE) row(2050, listOf(it)) else it }) else listOf(
            Key("Fermer", Rect(20, 80, 150, 200)), text(playing.orEmpty(), Rect(300, 80, 780, 140)), text("Ninho", Rect(300, 145, 780, 195)),
            Key("", if (behind) Rect(60, 1890, 1020, 1960) else Rect(60, 1960, 1020, 2010), kind = "android.widget.SeekBar", clickable = false), text("1:02", Rect(60, 2020, 200, 2060)), Key("Mettre en pause", Rect(460, 2060, 620, 2200)),
        ), top = 260, bottom = if (behind) 2340 else 1900, drawn = lines == Lines.DRAWN, pulled = { if (lines != Lines.DRAWN) phone.later(300) { player() } }) { follows = false; phone.page.held = false })
        if (follows) { phone.page.held = true; follow(phone.page, 6) }
    }
    private fun follow(page: Page, at: Int) { if (follows && phone.page === page) { page.offset = ((at - 3) * 170).coerceIn(0, page.most); phone.draw(); phone.later(400) { follow(page, at) } } }

    /** Le son [title] passe, et on est sur sa playlist. */
    fun onPlaylist(title: String = "Bottega", offset: Int = 700) { playing = title; playlist(); phone.page.offset = offset; phone.draw(); settle() }
    fun onPlayer() { playing = "Bottega"; player(); settle() }
    fun onLyrics(offset: Int = 0) { playing = "Bottega"; player(); phone.run(100); lyrics(); phone.run(500); phone.page.offset = offset; phone.draw(); settle() }
    private fun settle() { phone.bottomKeys = 135; phone.run(500); phone.pressed.clear(); played.clear(); sung.clear(); calm = phone.slides.size }
}
