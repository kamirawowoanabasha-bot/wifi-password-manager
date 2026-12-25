package com.jarvis.perso

import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Verses
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Le son en cours : l'ouvrir en grand, montrer ses paroles, appuyer sur l'une d'elles.
 * Il ne touche que ce qui est vraiment devant, puis regarde si la page a changé : la liste passe derrière la barre du bas, et répondrait à sa place.
 */
class Player(private val service: () -> PhoneControlService, private val finder: Finder, private val tell: (String, Boolean) -> Unit) {
    private fun now() = PhoneControlService.now()

    // --- Le son en grand ---

    /** Ouvre en grand le son en cours. [song] : seulement si c'est celui-là ; sinon l'ordre d'avant a ouvert une page, et on y est déjà. */
    suspend fun open(song: String?, patient: Boolean) {
        // Le son qu'il vient de lancer met un instant à arriver dans la barre.
        val wanted = song ?: finder.justPressed
        var there = false
        var seen: Screen? = null
        finder.watch("le son en cours", finder.patience(patient, 3_000), reacted = { it.playing || it.playerBar != null }) { screen, calm ->
            val bar = screen.playerBar
            seen = screen
            when {
                screen.playing -> there = true
                // S'il a changé de page, ce n'était pas un son : c'est celui de la barre qu'il veut.
                bar != null && (wanted == null || song == null && finder.turned || shows(bar, wanted)) -> Unit
                song != null && finder.turned && calm >= 400 -> there = true
                // L'appui sur le son est peut-être tombé dans le vide.
                wanted != null && !finder.turned && calm >= 1_500 && finder.nudge(screen) -> return@watch null
                bar == null || calm < 2_500 -> return@watch null
            }
            Unit
        }
        val screen = seen
        if (there) return
        if (screen?.playerBar == null) throw NotPossible("Je ne vois pas de son en cours. Lance d'abord un son, puis redis-le-moi.", aiMayHelp = true)
        if (!enter(screen)) throw NotPossible("J'appuie sur la barre du son, mais il ne s'ouvre pas.", aiMayHelp = true)
    }

    private fun shows(bar: Node, title: String) = Listing.texts(bar).any { NameMatcher.likeness(title, it.take(120)) >= 0.75 }

    /** C'est [title] que l'on entend en ce moment. */
    fun plays(screen: Screen, title: String): Boolean = screen.playerBar?.let { bar ->
        Listing.texts(bar).any { normalize(it) == normalize(title) } && bar.flat().any { it.clickable && PAUSE.containsMatchIn(normalize(it.label)) }
    } == true

    /** Appuie sur la barre, d'abord comme Android le permet, puis du doigt, puis en la tirant vers le haut. Faux si rien ne s'ouvre. */
    private suspend fun enter(first: Screen): Boolean {
        var screen = first
        for (way in 0..2) {
            if (screen.playing) return true
            val bar = screen.playerBar ?: return false
            val control = service()
            val sent = when (way) {
                0 -> screen.opener(bar)?.let { finder.moving(screen); control.push(it) }
                1 -> free(screen, bar)?.let { (x, y) -> finder.moving(screen); control.finger(x, y) }
                else -> { finder.moving(screen); control.pull(bar.box.left + bar.box.width * 0.35f, bar.box.top + bar.box.height * 0.4f, screen.height * 0.3f) }
            } ?: false
            if (sent && becomes(screen) { it.playing || it.playerBar == null && it.differs(screen.texts) }) { finder.elsewhere(); return true }
            screen = service().screen()
        }
        return false
    }

    /** Où poser un doigt sur la barre : sur le titre, et non sur le cœur ou la pause. Ni trop bas : là, c'est parfois la liste qui répond. */
    private fun free(screen: Screen, bar: Node): Pair<Float, Float>? {
        val inside = bar.flat()
        val y = bar.box.top + bar.box.height * 0.4f
        return listOf(0.35f, 0.2f, 0.5f, 0.1f, 0.65f).map { bar.box.left + bar.box.width * it to y }.firstOrNull { (x, y) ->
            val top = screen.page.firstNotNullOfOrNull { screen.under(x.toInt(), y.toInt(), it) }
            top == null || top !in inside || !top.clickable || top.box.width * 10 >= bar.box.width * 4
        }
    }

    /** Attend l'effet d'un appui. Faux si rien ne vient. */
    private suspend fun becomes(before: Screen, done: (Screen) -> Boolean): Boolean {
        val start = now()
        var looks = 0
        while (true) {
            delay(LOOK_MS)
            val screen = service().screen()
            if (done(screen)) return true
            // Au moins quatre regards, même quand le téléphone rame. Et si quelque chose bouge, la page est peut-être en train d'arriver.
            if (++looks >= 4 && now() - start >= if (screen.signature == before.signature) 1_500 else 3_500) return false
        }
    }

    // --- Les paroles ---

    /** La page des paroles, telle qu'elle vient de s'ouvrir. */
    private var opened: Screen? = null
    private var openedAt = 0L
    private fun fresh(screen: Screen) = opened?.packageName == screen.packageName && now() - openedAt < 600_000

    /** Les paroles sont devant nous, en grand. */
    fun sung(screen: Screen): Boolean = verses(screen) != null || fresh(screen) && screen.playerBar == null && opened?.let { screen.differs(it.texts) } == false

    /** Montre les paroles du son en cours. */
    suspend fun lyrics(patient: Boolean) {
        val screen = finder.watch("le son en cours", finder.patience(patient, 3_000), reacted = { it.playing || it.playerBar != null }) { screen, calm ->
            screen.takeIf { sung(it) || it.playing || it.playerBar != null || door(it) != null || calm >= 1_500 }
        } ?: service().screen()
        if (sung(screen)) return
        if (screen.playerBar != null) open(null, patient)
        val pressed = unroll(service().screen()) ?: throw NotPossible("Je ne vois pas les paroles de ce son : l'application ne les a pas toujours.", aiMayHelp = true)
        if (!pressed) throw NotPossible("J'appuie sur « Paroles », mais elles ne s'ouvrent pas.", aiMayHelp = true)
        opened = service().screen(); openedAt = now()
    }

    /** Fait défiler la page du son jusqu'à ce qui ouvre ses paroles, et appuie dessus. Null si elles n'y sont pas, faux si elles ne s'ouvrent pas. */
    private suspend fun unroll(first: Screen): Boolean? {
        var screen = first
        val start = now()
        for (down in listOf(true, false)) {
            var turns = 0
            while (true) {
                if (door(screen) != null) return push()
                if (turns++ >= MAX_TURNS || now() - start > 25_000) break
                screen = roll(screen, down, finger = false) ?: break
            }
            // Elles arrivent parfois un peu après le son.
            if (down) { delay(1_200); screen = service().screen() }
        }
        return null
    }

    /** Appuie sur ce qui ouvre les paroles : comme Android le permet, puis du doigt sur le titre, puis sur les lignes de l'aperçu. */
    private suspend fun push(): Boolean {
        for (way in 0..2) {
            val (screen, door) = still(service().screen(), ::door) ?: return sung(service().screen())
            val control = service()
            val sent = when (way) {
                0 -> screen.button(door.piece)?.let { finder.moving(screen); control.push(it) }
                1 -> if (screen.covered(door.piece)) null else { finder.moving(screen); control.touch(door.box) }
                else -> screen.button(door.piece)?.let { finder.moving(screen); control.touch(it.box) }
            } ?: false
            if (sent && becomes(screen) { now -> verses(now) != null || now.differs(screen.texts) && door(now)?.let { abs(it.box.top - door.box.top) * 5 > screen.height } != false }) { finder.elsewhere(); return true }
        }
        return false
    }

    /** Attend que [find] trouve deux fois de suite au même endroit : un doigt posé sur une page qui glisse tomberait à côté. */
    private suspend fun still(first: Screen, find: (Screen) -> Element?): Pair<Screen, Element>? {
        var screen = first
        var at = find(screen)
        repeat(12) {
            delay(LOOK_MS)
            val next = service().screen()
            val found = find(next)
            if (found != null && found.box == at?.box) return next to found
            screen = next; at = found
        }
        return at?.let { screen to it }
    }

    /** Ce qui ouvre les paroles : un bouton, une carte ou son titre. */
    fun door(screen: Screen): Element? = screen.elements.filter { !screen.inPlayer(it) && it.node.isEnabled && !it.field && (named(it) || marked(it)) }.maxWithOrNull(compareBy({ named(it) }, { it.interactive }, { -it.box.top }))
    private fun named(element: Element) = DOOR.matches(normalize(element.label.substringBefore(" · ").take(60)))
    private fun marked(element: Element) = element.viewId?.substringAfter('/')?.lowercase()?.let { "lyric" in it && !BESIDE.containsMatchIn(it) } == true && !BESIDE.containsMatchIn(normalize(element.label.take(40)))

    /** Le bloc qui contient les lignes des paroles affichées en grand. Null sur une autre page, ou devant un simple aperçu. */
    private fun verses(screen: Screen): Node? {
        if (screen.playerBar != null || !screen.playing && !fresh(screen) && screen.elements.none(::marked)) return null
        // Un aperçu est annoncé par « Paroles », au milieu de la page du son. En haut, ce serait le titre de la page.
        if (screen.elements.any { named(it) && !screen.inPlayer(it) && it.box.top * 100 > screen.height * 20 }) return null
        var best: Node? = null
        fun walk(node: Node) {
            if (!node.visible || node.box.height * 100 < screen.height * 42) return
            if (sings(screen, node)) best = node
            node.inside.forEach(::walk)
        }
        screen.page.forEach(::walk)
        return best
    }

    /** Rien que des lignes de texte, l'une sous l'autre. Un son d'une liste, lui, en a deux : son titre et son artiste. */
    private fun sings(screen: Screen, block: Node): Boolean {
        val inside = block.flat().toHashSet()
        val shown = screen.elements.filter { it.piece in inside && it.label.isNotEmpty() }
        val lines = shown.filterNot { it.interactive && (BUTTON.matches(normalize(it.label)) || named(it)) }
        return lines.size >= 4 && shown.size - lines.size <= 3 && inside.none { "SeekBar" in it.type } && lines.none { " · " in it.label } && lines.map { it.box.top }.distinct().size * 10 >= lines.size * 9
    }

    // --- Une phrase précise ---

    private class Verse(val screen: Screen, val element: Element, val score: Double)

    /** Les lignes affichées, dans l'ordre. */
    private fun lines(screen: Screen): List<Element> {
        val block = verses(screen)?.flat()?.toHashSet()
        return screen.elements.filter { if (block != null) it.piece in block else !it.field && !screen.inPlayer(it) }.filterNot { it.interactive && BUTTON.matches(normalize(it.label)) }.sortedWith(compareBy({ it.box.top }, { it.box.left }))
    }

    private fun look(screen: Screen, text: String): Verse? = lines(screen).let { lines -> Verses.find(text, lines.map(Element::label))?.let { Verse(screen, lines[it.at], it.score) } }

    /** Fait défiler les paroles jusqu'à la phrase [text], puis appuie dessus si [press]. [here] : seulement si elle est déjà sous les yeux. Faux si elle n'y est pas. */
    suspend fun line(text: String, press: Boolean = true, here: Boolean = false): Boolean {
        if (here) return look(service().screen(), text)?.let { touch(it) } == true
        var best: Verse? = null
        val sure = through(text) { screen -> look(screen, text)?.also { if (it.score > (best?.score ?: 0.0)) best = it }?.takeIf { it.score >= Verses.SURE } }
        // Rien de sûr : on revient à celle qui ressemblait le plus.
        val found = sure ?: best?.let { near -> through(text) { screen -> lines(screen).firstOrNull { it.label == near.element.label }?.let { Verse(screen, it, near.score) } } } ?: return false
        return !press || touch(found)
    }

    /** Appuie sur cette ligne, une fois bien visible et immobile : les paroles avancent toutes seules avec le son. */
    private suspend fun touch(verse: Verse): Boolean {
        val label = verse.element.label
        repeat(4) {
            val (screen, line) = still(service().screen()) { page -> lines(page).filter { it.label == label }.minByOrNull { abs(it.box.top - verse.element.box.top) } } ?: return@repeat back(verse)
            val button = screen.button(line.piece)?.takeIf { it.box.height * 2 <= line.box.height * 5 }
            val middle = (line.box.top + line.box.bottom) / 2
            // Un doigt a besoin de place : ni sous une barre, ni tout au bord.
            if (button == null && (screen.covered(line.piece) || middle * 100 !in screen.height * 10..screen.height * 88)) { roll(screen, down = middle * 2 > screen.height, finger = true, part = 0.25f); return@repeat }
            tell("J'appuie sur « ${label.take(60)} »", true)
            finder.moving(screen)
            return if (button != null) service().push(button) || service().touch(line.box) else service().touch(line.box)
        }
        return false
    }

    /** Les paroles ont avancé pendant ce temps : on y retourne. */
    private suspend fun back(verse: Verse) { through(verse.element.label) { screen -> lines(screen).firstOrNull { it.label == verse.element.label }?.let { Verse(screen, it, 1.0) } } }

    /** Fait défiler jusqu'à ce que [look] trouve : d'abord vers le bas, puis en remontant. */
    private suspend fun through(what: String, look: (Screen) -> Verse?): Verse? {
        var screen = service().screen()
        look(screen)?.let { return it }
        tell("Je fais défiler les paroles jusqu'à « $what »…", false)
        val start = now()
        var finger = false
        for (down in listOf(true, false)) {
            val seen = HashSet<String>()
            var stale = 0
            var turns = 0
            while (now() - start < LONGEST_MS) {
                lines(screen).mapTo(seen) { it.label }
                val next = roll(screen, down, finger)
                if (next == null) { if (finger || turns > 0) break else { finger = true; continue } }
                turns++
                screen = next
                look(screen)?.let { return it }
                // Toujours les mêmes lignes : l'application revient seule à la phrase chantée. Un vrai doigt l'en empêche.
                if (lines(screen).any { it.label !in seen }) stale = 0 else if (++stale >= 3) { if (finger) break; finger = true; stale = 0 }
            }
        }
        return null
    }

    /** La page suivante, ou la précédente. [finger] : en la tirant du doigt, d'une [part] de sa hauteur. Null si elle n'a pas bougé. */
    private suspend fun roll(screen: Screen, down: Boolean, finger: Boolean, part: Float = 0.45f): Screen? {
        if (screen.scroller != null && !finger) return finder.advance(screen, down)
        val list = screen.scroller ?: verses(screen)
        // Sans liste, tirer la page du son vers le bas la fermerait.
        val area = (list ?: screen.page.maxByOrNull { it.box.area }.takeIf { down } ?: return null).box
        val inside = list?.flat()?.toHashSet() ?: emptySet()
        val x = area.left + area.width * 0.5f
        // Ni sur la ligne du temps, ni sur une touche posée par-dessus.
        val low = listOf(0.8f, 0.7f, 0.6f, 0.5f).map { area.top + area.height * it }.firstOrNull { y ->
            val top = screen.page.firstNotNullOfOrNull { screen.under(x.toInt(), y.toInt(), it) }
            top == null || "SeekBar" !in top.type && (top in inside || !top.clickable)
        } ?: return null
        val high = maxOf(low - area.height * part, area.top + area.height * 0.08f)
        if (!(if (down) service().pull(x, low, high) else service().pull(x, high, low))) return null
        delay(LOOK_MS)
        return service().screen().takeIf { it.texts != screen.texts || it.signature != screen.signature }
    }

    // --- Ce qu'on lui montre ---

    /** L'ordre qui refera cet appui, s'il concerne le son en cours. */
    fun order(screen: Screen, element: Element): Act? {
        val bar = screen.playerBar
        if (bar != null) return if (element.piece in bar.flat() && (element.piece === screen.opener(bar) || !element.interactive)) Act(Recipes.SONG) else null
        val door = door(screen)
        val block = verses(screen)
        return when {
            block != null && element.piece in block.flat() && !(element.interactive && BUTTON.matches(normalize(element.label))) -> Act(Recipes.quote(Recipes.LINE, element.label.take(80)))
            door != null && block == null && (element === door || element.piece === screen.button(door.piece)) -> Act(Recipes.LYRICS)
            else -> null
        }
    }

    private companion object {
        const val LOOK_MS = 120L
        const val MAX_TURNS = 7
        /** De quoi parcourir une longue chanson, dans les deux sens. */
        const val LONGEST_MS = 60_000L
        val PAUSE = Regex("^(?:mettre (?:la lecture |la musique )?en )?pause\\b|^arreter la lecture\\b")
        val DOOR = Regex(
            "(?:(?:afficher?|affichez|voir|ouvrir|ouvre|montrer|agrandir|developper|deplier|lire|apercu|extrait|show|view|open|see|expand|full ?screen|preview) (?:(?:de|des|du|les|la|the|of|all|more) )*)?(?:paroles|lyrics)" +
                "(?: (?:(?:du|de la|de cette|de ce) (?:titre|son|morceau|chanson|piste)|apercu|preview|(?:en )?plein ecran|full ?screen|completes?|synchronisees?|en direct|bouton|onglet.{0,20}|\\d+ sur \\d+))?",
        )
        /** Autour des paroles, ce qui ne les ouvre pas. */
        val BESIDE = Regex("shar|partag|report|signal|translat|tradu|romaniz|close|collapse|ferme|reduire|setting|option|menu|font|credit|provider|premium|feedback")
        /** Les touches posées près des lignes. */
        val BUTTON = Regex(
            "(?:partager|share|traduire|traduction|afficher la traduction|translate|signaler|report|fermer|close|reduire|retour|back|plus d options|options|menu|pause|lecture|lire|play|mettre en pause|suivante?|precedente?|next|previous|" +
                "(?:titre|piste|chanson|morceau) (?:suivante?|precedente?)|synchroniser|sync|parametres|settings|enregistrer|ajouter|aimer|j aime)(?: .{0,30})?",
        )
    }
}
