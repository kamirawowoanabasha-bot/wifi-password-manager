package com.jarvis.perso

import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Box
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Verses
import com.jarvis.perso.core.normalize
import com.jarvis.perso.core.similarity
import kotlinx.coroutines.delay
import kotlin.math.abs

/**
 * Le son en cours : l'ouvrir en grand, montrer ses paroles, appuyer sur l'une d'elles.
 * Il ne touche que ce qui est vraiment devant, puis regarde si la page a changé : la liste passe derrière la barre du bas, et répondrait à sa place.
 */
class Player(private val service: () -> PhoneControlService, private val finder: Finder, private val tell: (String, Boolean) -> Unit) {
    private fun now() = PhoneControlService.now()
    private val Box.middle get() = (top + bottom) / 2
    /** Un doigt n'appuie ni sur l'heure, tout en haut, ni sur les touches du téléphone, tout en bas. */
    private fun Screen.reaches(box: Box) = !box.empty && box.middle * 100 >= height * 8 && box.middle < bottom
    private val Screen.bottom get() = floor ?: (height * 88 / 100)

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
                wanted != null && !finder.turned && calm >= 1_500 && finder.nudge(screen, sure = bar != null) -> return@watch null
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
        val y = bar.box.top + bar.box.height * 0.4f
        return listOf(0.35f, 0.2f, 0.5f, 0.1f, 0.65f).map { bar.box.left + bar.box.width * it to y }.firstOrNull { (x, y) ->
            val top = screen.under(x.toInt(), y.toInt(), bar)
            top == null || !top.clickable || top.box.width * 10 >= bar.box.width * 4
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
    private fun remember(screen: Screen) { opened = screen; openedAt = now() }
    private fun fresh(screen: Screen) = opened?.packageName == screen.packageName && now() - openedAt < 600_000

    /** Les paroles sont devant nous, en grand. */
    fun sung(screen: Screen): Boolean = verses(screen) != null || fresh(screen) && screen.playerBar == null && opened?.let { screen.differs(it.texts) } == false

    /** Montre les paroles du son en cours. */
    suspend fun lyrics(patient: Boolean) {
        var screen = finder.watch("le son en cours", finder.patience(patient, 3_000), reacted = { it.playing || it.playerBar != null }) { screen, calm ->
            screen.takeIf { sung(it) || it.playing || it.playerBar != null || door(it) != null || calm >= 1_500 }
        } ?: service().screen()
        if (sung(screen)) return
        if (screen.playerBar != null) { open(null, patient); screen = service().screen() }
        // Elles sont peut-être déjà là, sans que l'application le dise.
        else if (screen.audible && door(screen) == null && look(screen).let { it.drawn && it.verses.size >= 5 }) return remember(screen)
        val pressed = unroll(screen) ?: throw NotPossible("Je ne vois pas les paroles de ce son : l'application ne les a pas toujours.", aiMayHelp = true)
        if (!pressed) throw NotPossible("J'appuie sur « Paroles », mais elles ne s'ouvrent pas.", aiMayHelp = true)
        remember(service().screen())
    }

    /** Fait défiler la page du son jusqu'à ce qui ouvre ses paroles, et appuie dessus. Null si elles n'y sont pas, faux si elles ne s'ouvrent pas. */
    private suspend fun unroll(first: Screen): Boolean? {
        val start = now()
        var screen = first
        // Elles arrivent parfois un peu après le son : il refait un tour.
        while (true) {
            for (down in listOf(true, false)) for (turn in 0..MAX_TURNS) {
                if (door(screen) != null) return push(::door)
                val moved = slide(screen, down)
                screen = service().screen()
                if (!moved) break
            }
            // Ni bouton, ni carte : la ligne qui a changé toute seule pendant ce temps est la phrase chantée.
            alive(first, screen)?.let { line -> return push { page -> page.elements.firstOrNull { it.box.left == line.box.left && it.kind == line.kind && abs(it.box.top - line.box.top) * 50 < page.height } } }
            if (now() - start > 9_000) return null
            delay(800)
            screen = service().screen()
        }
    }

    /** Ce qui a changé tout seul sur la page du son, alors que le son est resté le même. */
    private fun alive(before: Screen, after: Screen): Element? {
        fun Screen.middle() = elements.filter { it.label.count(Char::isLetter) > 3 && it.box.top * 100 in height * 20..height * 75 && !BUTTON.matches(normalize(it.label)) }
        val old = before.middle()
        val changed = after.middle().filter { now -> old.any { it.kind == now.kind && it.box.left == now.box.left && it.box.top == now.box.top && it.label != now.label } }
        return changed.firstOrNull()?.takeIf { before.playing && after.playing && changed.size <= 2 && after.middle().size > changed.size }
    }

    /** Appuie sur ce qui ouvre les paroles, trouvé par [find] : comme Android le permet, puis du doigt sur le titre, puis sur la carte entière. */
    private suspend fun push(find: (Screen) -> Element?): Boolean {
        var way = 0
        var slides = 0
        while (way < 3) {
            val (screen, door) = still({ it.second.box }) { service().screen().let { page -> find(page)?.let { page to it } } } ?: return sung(service().screen())
            val control = service()
            val card = screen.button(door.piece)
            // Son titre est parfois posé au-dessus de la carte, et non dedans : elle est alors juste en dessous.
            val below = if (card == null && named(door)) Box(door.box.left, door.box.bottom, door.box.right, door.box.bottom + screen.height * 12 / 100) else null
            val box = if (way == 1) door.box else card?.box ?: below
            // Un doigt a besoin de place : ni tout au bord, ni sous une barre.
            if (way > 0 && box != null && (!screen.reaches(box) || screen.covered(door.piece) || box === below && box.middle * 100 > screen.height * 60)) {
                if (slides++ >= 3 || !slide(screen, down = box.middle * 2 > screen.height, finger = true, part = 0.25f)) way++
                continue
            }
            val sent = when {
                box == null || box === below && !free(screen, box) -> null
                way == 0 -> card?.let { finder.moving(screen); control.push(it) }
                else -> { finder.moving(screen); control.touch(box) }
            } ?: false
            way++
            if (sent && becomes(screen) { now -> verses(now) != null || now.differs(screen.texts) && find(now)?.let { abs(it.box.top - door.box.top) * 5 > screen.height } != false }) { finder.elsewhere(); return true }
        }
        return false
    }

    /** Là, un doigt ne toucherait ni « Partager », ni la ligne du temps. */
    private fun free(screen: Screen, box: Box): Boolean {
        val x = (box.left + box.right) / 2
        val said = screen.page.firstNotNullOfOrNull { screen.under(x, box.middle, it) }?.let { normalize(screen.element(it)?.label ?: it.label) }.orEmpty()
        return !screen.slider(x, box.middle) && !BUTTON.matches(said) && !BESIDE.containsMatchIn(said)
    }

    /** Attend que [find] trouve deux fois de suite au même endroit : un doigt posé sur une page qui glisse tomberait à côté. */
    private suspend fun <T : Any> still(box: (T) -> Box, find: suspend () -> T?): T? {
        var last = find()
        repeat(12) {
            delay(LOOK_MS)
            val next = find()
            if (next != null && last?.let { abs(box(it).top - box(next).top) <= 6 } == true) return next
            last = next
        }
        return last
    }

    /** Ce qui ouvre les paroles : un bouton, une carte ou son titre. */
    fun door(screen: Screen): Element? = screen.elements.filter { !screen.inPlayer(it) && it.node.isEnabled && !it.field && (named(it) || marked(it)) }.maxWithOrNull(compareBy({ named(it) }, { it.interactive }, { -it.box.top }))
    private fun named(element: Element) = DOOR.matches(normalize(element.label.substringBefore(" · ").take(60)))
    private fun marked(element: Element) = element.viewId?.substringAfter('/')?.lowercase()?.let { "lyric" in it && !BESIDE.containsMatchIn(it) } == true && !BESIDE.containsMatchIn(normalize(element.label.take(40)))

    /** Le bloc qui contient les lignes des paroles affichées en grand. Null sur une autre page, ou devant un simple aperçu. */
    private fun verses(screen: Screen): Node? {
        if (screen.playerBar != null || !screen.audible && !fresh(screen) && screen.elements.none(::marked)) return null
        // Un aperçu est annoncé par « Paroles », au milieu de la page du son, et défile avec elle. Tout en haut et sans bouger, ce serait le titre de la page ; et un onglet déjà choisi montre les siennes.
        if (screen.elements.any { named(it) && !it.node.isSelected && (it.box.top * 100 > screen.height * 20 || screen.rolls(it.piece)) }) return null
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

    /** Une ligne à l'écran. [piece] : null si l'application ne la dit pas, et qu'on l'a lue sur l'image. */
    private class Verse(val text: String, val box: Box, val piece: Node? = null)

    /** Les lignes qu'on a sous les yeux, de haut en bas. [drawn] : lues sur l'image. */
    private class Shown(val screen: Screen, val verses: List<Verse>, val drawn: Boolean = false)

    private suspend fun look(screen: Screen = service().screen()): Shown {
        val block = verses(screen)?.flat()?.toHashSet()
        val told = screen.elements.filter { if (block != null) it.piece in block else !it.field && !screen.inPlayer(it) }
            .filterNot { it.label.none(Char::isLetter) || it.interactive && BUTTON.matches(normalize(it.label)) }.sortedWith(compareBy({ it.box.top }, { it.box.left })).map { Verse(it.label, it.box, it.piece) }
        if (block != null || told.count { it.box.middle * 100 in screen.height * 22..screen.height * 80 } >= 3) return Shown(screen, told)
        // Rien au milieu de la page : l'application dessine peut-être ses paroles sans les dire à Android. On les lit sur l'image.
        val control = service()
        val bubble = control.bubble
        val drawn = Reader.read(control).filter { print ->
            print.text.any(Char::isLetter) && print.box.middle * 100 in screen.height * 10..screen.height * 85 && bubble?.let { print.box.middle in it.top..it.bottom } != true && told.none { NameMatcher.likeness(print.text, it.text.take(120)) >= 0.85 }
        }
        return if (drawn.size < 2) Shown(screen, told) else Shown(screen, drawn.sortedBy { it.box.top }.map { Verse(it.text, it.box) }, drawn = true)
    }

    private fun Shown.find(text: String): Pair<Verse, Double>? = Verses.find(text, verses.map { it.text })?.let { verses[it.at] to it.score }

    /** Fait défiler les paroles jusqu'à la phrase [text], puis appuie dessus si [press]. [here] : seulement si elle est déjà sous les yeux. Faux si elle n'y est pas. */
    suspend fun line(text: String, press: Boolean = true, here: Boolean = false): Boolean {
        if (here) return look().find(text)?.let { touch(it.first) } == true
        var best: Pair<Verse, Double>? = null
        val sure = through(text) { shown -> shown.find(text)?.also { if (it.second > (best?.second ?: 0.0)) best = it }?.takeIf { it.second >= Verses.SURE } }
        // Rien de sûr : on revient à celle qui ressemblait le plus.
        val found = sure?.first ?: best?.let { (near) -> back(near) } ?: return false
        return !press || touch(found)
    }

    /** Appuie sur cette ligne, une fois bien visible et immobile : les paroles avancent toutes seules avec le son. */
    private suspend fun touch(verse: Verse): Boolean {
        var place = verse.box
        repeat(4) {
            val (shown, line) = still({ it.second.box }) { look().let { shown -> shown.verses.filter { it.text.sameAs(verse) }.minByOrNull { abs(it.box.top - place.top) }?.let { shown to it } } } ?: run { back(verse)?.let { place = it.box }; return@repeat }
            val screen = shown.screen
            place = line.box
            val button = line.piece?.let(screen::button)?.takeIf { it.box.height * 2 <= line.box.height * 5 }
            // Un doigt a besoin de place : ni sous une barre, ni tout au bord.
            val hidden = line.piece?.let(screen::covered) ?: !free(screen, line.box)
            if (button == null && (!screen.reaches(line.box) || hidden)) { slide(screen, down = line.box.middle * 2 > screen.height, finger = true, part = 0.25f); return@repeat }
            tell("J'appuie sur « ${line.text.take(60)} »", true)
            finder.moving(screen)
            return button?.let(service()::push) == true || service().touch(line.box)
        }
        return false
    }

    /** Lue sur une image, une ligne n'est jamais tout à fait la même deux fois. */
    private fun String.sameAs(verse: Verse) = this == verse.text || verse.piece == null && similarity(normalize(this), normalize(verse.text)) >= 0.85

    /** Les paroles ont avancé pendant ce temps : on y retourne. */
    private suspend fun back(verse: Verse): Verse? = through(verse.text) { shown -> shown.verses.firstOrNull { it.text.sameAs(verse) } }

    /** Fait défiler jusqu'à ce que [find] trouve : d'abord vers le bas, puis en remontant. */
    private suspend fun <T : Any> through(what: String, find: (Shown) -> T?): T? {
        var shown = look()
        find(shown)?.let { return it }
        tell("Je fais défiler les paroles jusqu'à « $what »…", false)
        val start = now()
        var finger = false
        for (down in listOf(true, false)) {
            val seen = mutableListOf<Verse>()
            var stale = 0
            while (now() - start < LONGEST_MS) {
                seen += shown.verses
                val list = shown.screen.scroller
                // Au bout de la liste, un doigt fermerait la page.
                if (finger && list?.turns(down) == false) break
                if (!slide(shown.screen, down, finger || shown.drawn) && !shown.drawn) {
                    // L'application a peut-être remis aussitôt ses lignes en place : un vrai doigt l'en empêche.
                    if (finger || list == null) break
                    finger = true
                    continue
                }
                shown = look()
                find(shown)?.let { return it }
                // Toujours les mêmes lignes : on est au bout, ou l'application revient seule à la phrase chantée. Un vrai doigt l'en empêche.
                if (shown.verses.any { now -> seen.none { now.text.sameAs(it) } }) stale = 0
                else if (++stale >= 3) { if (finger || shown.drawn) break; finger = true; stale = 0 }
            }
        }
        return null
    }

    /** Cette liste peut encore avancer, ou reculer. */
    private fun Node.turns(down: Boolean) = info.actionList.any { it.id == if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }

    /** Fait avancer la page d'un cran. [finger] : en la tirant du doigt, d'une [part] de sa hauteur. Faux si elle n'a pas bougé. */
    private suspend fun slide(screen: Screen, down: Boolean, finger: Boolean = false, part: Float = 0.45f): Boolean {
        if (screen.scroller != null && !finger) return finder.advance(screen, down) != null
        val list = screen.scroller ?: verses(screen)
        // Hors des paroles et sans liste, tirer la page du son vers le bas la fermerait.
        val area = (list ?: screen.page.maxByOrNull { it.box.area }.takeIf { down || sung(screen) } ?: return false).box
        val inside = list?.flat()?.toHashSet() ?: emptySet()
        val x = area.left + area.width * 0.5f
        // Ni sur la ligne du temps, ni sur une touche posée par-dessus.
        val low = listOf(0.8f, 0.7f, 0.6f, 0.5f).map { area.top + area.height * it }.firstOrNull { y ->
            val top = screen.page.firstNotNullOfOrNull { screen.under(x.toInt(), y.toInt(), it) }
            y * 100 < screen.height * 88 && !screen.slider(x.toInt(), y.toInt()) && (top == null || top in inside || !top.clickable)
        } ?: return false
        val high = maxOf(low - area.height * part, area.top + area.height * 0.08f, screen.height * 0.1f)
        if (!service().pull(x, if (down) low else high, if (down) high else low)) return false
        delay(LOOK_MS)
        return service().screen().signature != screen.signature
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

    /** L'ordre qui refera le passage d'une page à l'autre, quel que soit l'endroit touché : du son en grand à ses paroles. */
    fun opened(before: Screen, after: Screen): String? =
        Recipes.LYRICS.takeIf { before.packageName == after.packageName && before.playerBar == null && (before.playing || door(before) != null) && verses(before) == null && verses(after) != null }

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
