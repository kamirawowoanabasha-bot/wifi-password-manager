package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.view.accessibility.AccessibilityNodeInfo
import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.Labels
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Ranks
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Row
import com.jarvis.perso.core.Tally
import com.jarvis.perso.core.Thing
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay

/**
 * Trouve à l'écran ce qu'un ordre demande, comme le ferait une personne : s'il le voit, il appuie aussitôt ;
 * sinon il laisse la page charger, puis il fait défiler. Il se souvient du geste précédent, pour ne pas confondre l'ancienne page et la nouvelle.
 */
class Finder(
    private val service: () -> PhoneControlService,
    /** Raconte ce qu'il fait. Le booléen dit si cela mérite de rester dans la discussion. */
    private val tell: (String, Boolean) -> Unit = { _, _ -> },
    private val confirm: suspend (String) -> Boolean = { false },
    private val paths: Paths,
    /** Rouvre cette application à sa première page. */
    private val reopen: (String) -> Boolean = { false },
) {
    class Hit(val screen: Screen, val element: Element, val score: Double)
    /** Un appui sur [piece]. [stays] : la dernière fois, la page n'a pas changé. [learn] : retient si elle change. [again] : il a pu tomber dans le vide, et serait alors à refaire. */
    private class Press(val piece: Node, val label: String, val signature: Int, val stays: Boolean, val learn: (Boolean) -> Unit) { var again = !stays }
    /** La page du dernier geste : ce qu'elle montrait, ses zones de texte, et celle où l'on écrivait. */
    private class Left(val texts: Set<String>, val fields: Set<String>, val typing: String?)

    /** L'application que l'ordre précédent vient de lancer. */
    private var opening: String? = null
    /** Celle qu'elle doit recouvrir. */
    private var under: String? = null
    /** Null dès que l'écran a changé. */
    private var left: Left? = null
    /** Le dernier geste vient d'être fait : la page suivante n'est peut-être pas encore arrivée. */
    var leaving = false
        private set
    private var movedAt = 0L
    /** Le temps que prend ce geste : une page qui glisse n'est pas tout de suite prête pour le geste suivant. */
    private var takes = 0L
    /** On arrive par une application ou un onglet, qui a pu se rouvrir là où on l'avait laissé. */
    private var doorway = false
    private var pressed: Press? = null

    /** Ces ordres ont déjà marché. S'il s'y perd, c'est que l'application s'est rouverte là où on l'avait laissée : il la reprend du début. */
    var known = false
    /** L'application lancée, et les noms touchés depuis. Null dès qu'un autre geste a été fait : tout reprendre pourrait le faire deux fois. */
    private class Road(val app: String) { val names = mutableListOf<Pair<String, Boolean>>() }
    private var road: Road? = null
    /** L'application vient d'être ouverte, et rien n'y a encore été touché. */
    val atStart: Boolean get() = road?.names?.isEmpty() == true
    /** La page n'est plus celle du dernier geste. */
    val turned: Boolean get() = left == null
    /** Le nom de ce qu'il vient de toucher. */
    val justPressed: String? get() = pressed?.takeIf { now() - movedAt < RECENT_MS }?.let { Recipes.names(it.label).firstOrNull() }
    /** Combien de temps attendre ce qui doit apparaître : une application qui s'ouvre, une page qui charge, ou [short] si tout est déjà là. */
    fun patience(patient: Boolean, short: Long): Long = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else short
    /** L'application se relance : son ancienne page reste parfois affichée un moment. */
    private var relaunched = false

    /** Un geste qu'il ne faudrait pas refaire. */
    fun stray() { road = null }

    /** L'utilisateur donne un nouvel ordre : l'appui d'avant a eu tout son temps, il n'est plus à refaire. */
    fun begin() { pressed?.again = false }

    private fun now() = PhoneControlService.now()

    /** L'application au premier plan, ou celle qui va y arriver. */
    fun front(): String? = opening ?: service().front()

    /** Une application vient d'être lancée. [under] : celle qu'elle doit recouvrir. */
    fun launched(app: String?, under: String? = PhoneControlService.instance?.front()) {
        opening = app; this.under = under
        arrived(); movedAt = now(); takes = 0; doorway = true; pressed = null; road = app?.let(::Road); relaunched = false
    }

    /** On est sur une nouvelle page. */
    private fun arrived() { left = null; leaving = false }

    /** D'autres gestes que les siens viennent d'être faits, et sont finis. */
    fun elsewhere() { opening = null; pressed = null; road = null; doorway = false; takes = 0; movedAt = now(); arrived() }

    /** Un geste va changer la page. [takes] : le temps qu'il lui faut pour glisser. */
    fun moving(screen: Screen, doorway: Boolean = false, takes: Long = 0) { road = null; pressed = null; leave(screen, doorway); this.takes = takes }

    private fun leave(screen: Screen, doorway: Boolean) {
        left = Left(screen.texts, screen.elements.filter(Element::field).mapTo(HashSet()) { it.key }, screen.focused?.key)
        leaving = true
        movedAt = now(); takes = 0; this.doorway = doorway; relaunched = false
    }

    /** L'application lancée est devant. Certaines s'affichent sous un autre nom : passé un délai, ce qui est à l'écran suffit. Si c'est toujours l'ancienne, elle démarre encore. */
    private fun inFront(screen: Screen): Boolean = opening.let { app -> app == null || screen.packageName == app || now() - movedAt >= if (screen.packageName == under) 15_000 else 7_000 }

    /**
     * Attend que la page soit là, pour un ordre qui agit sur ce qui est affiché sans rien y chercher.
     * Une vidéo bouge sans cesse : il suffit que ce soit la même page depuis un instant. [leaving] : on va aussitôt ailleurs, elle n'a pas besoin d'être complète.
     */
    suspend fun settle(leaving: Boolean = false) {
        val control = PhoneControlService.instance ?: return delay(1_500)
        val launched = opening != null
        val cap = if (launched) OPENING_MS else 4_000L
        val start = now()
        var last: Screen? = null
        var same = start
        var here = -1L
        while (true) {
            val screen = control.screen()
            val time = now()
            if (last == null || screen.packageName != last.packageName || screen.differs(last.texts)) same = time
            last = screen
            if (inFront(screen)) {
                if (here < 0) here = time
                val since = time - movedAt
                val moved = left?.let { screen.differs(it.texts) } != false
                val loaded = leaving || !screen.loading || time - here >= if (launched) 3_000 else 1_500
                // Un geste qui n'a rien changé est fini lui aussi.
                val over = since >= when { moved -> takes; pressed == null -> takes + REACT_MS; pressed?.stays == true -> REACT_MS; else -> 1_000 }
                if (loaded && over && (takes > 0 && moved || time - same >= STILL_MS) && (!launched || leaving || time - here >= 500)) { if (left != null && !doorway) pressed?.learn(!moved); break }
            }
            if (time - start >= cap) break
            delay(LOOK_MS)
        }
        opening = null; arrived(); doorway = false; pressed = null
    }

    /** Une autre application va s'ouvrir : celle-ci finit de démarrer, ou au moins de réagir au dernier geste, avant de laisser sa place. */
    suspend fun yield() { if (opening != null) settle(leaving = true) else delay((REACT_MS - (now() - movedAt)).coerceIn(0, REACT_MS)) }

    // --- Regarder ---

    /** [reacted] : ce qui montre que l'application a réagi, même si la page est presque la même. [trust] : croire que la page ne changera pas, si c'était le cas la dernière fois. */
    private fun ready(screen: Screen, reactMs: Long, trust: Boolean, reacted: (Screen) -> Boolean): Boolean {
        if (!inFront(screen)) return false
        opening = null
        val before = left ?: return true
        when {
            screen.differs(before.texts) -> { arrived(); pressed?.learn(false) }
            !leaving -> Unit
            now() - movedAt >= (if (relaunched) 4_000 else reactMs) -> if (!doorway) pressed?.learn(true)
            !reacted(screen) && !(trust && done(screen)) -> return false
        }
        leaving = false
        return true
    }

    /** La page ne changera pas : la dernière fois elle n'avait pas bougé, ou l'interrupteur touché vient de basculer sous nos yeux. */
    private fun done(screen: Screen): Boolean {
        val last = pressed ?: return false
        if (doorway) return false
        val piece = last.piece
        if (piece.checkable && SWITCH.containsMatchIn(piece.type)) return screen.elements.any { it.box == piece.box && it.piece.type == piece.type && it.piece.checked != piece.checked }
        return last.stays && now() - movedAt >= REACT_MS
    }

    /** Le temps passé à chercher. Quand le téléphone rame, un seul regard prend des secondes : elles ne comptent pas en entier, sinon il perdrait patience sans avoir rien vu. */
    private inner class Patience {
        var time = 0L
            private set
        private var clock = now()
        fun spend(most: Long = Long.MAX_VALUE): Long { val now = now(); time += minOf(now - clock, most); clock = now; return time }
    }

    /** Regarde l'écran plusieurs fois par seconde, jusqu'à ce que [look] trouve. Elle reçoit aussi depuis combien de temps plus rien ne bouge. [emptyMs] : ce qu'on laisse à une page vide pour se remplir. */
    internal suspend fun <T : Any> watch(
        what: String, limitMs: Long, reactMs: Long = 1_000, emptyMs: Long = 8_000, trust: Boolean = true, reacted: (Screen) -> Boolean = { false }, look: suspend (Screen, Long) -> T?,
    ): T? {
        val patience = Patience()
        var mark = 0
        var still = 0L
        var arrived = -1L
        var told = false
        while (true) {
            val screen = service().screen()
            val time = patience.spend(SLOW_LOOK_MS)
            if (screen.signature != mark || screen.loading) { mark = screen.signature; still = time }
            if (ready(screen, reactMs, trust, reacted)) {
                if (arrived < 0) arrived = time
                // Une vidéo ou une animation bouge sans cesse : au bout de trois secondes, la page est quand même là. Une page vide, elle, attend sans doute le réseau.
                look(screen, maxOf(time - still, time - arrived - if (screen.blank) emptyMs else 3_000))?.let { return it }
                // Défiler, ou poser une question, prend du temps pour de vrai.
                patience.spend()
            }
            if (patience.time >= limitMs) return null
            if (!told && patience.time >= 1_500) { told = true; tell("J'attends « $what »…", false) }
            delay(LOOK_MS)
        }
    }

    /** Le premier élément qui convient, dès qu'il apparaît. */
    suspend fun first(what: String, limitMs: Long, match: Screen.(Element) -> Boolean): Hit? = watch(what, if (opening != null) OPENING_MS else limitMs) { screen, _ ->
        screen.elements.firstOrNull { it.interactive && it.node.isEnabled && screen.match(it) }?.let { Hit(screen, it, 1.0) }
    }

    /**
     * La zone où écrire : celle qui vient de s'activer, sinon celle de la page une fois en place. S'il n'y en a pas, touche d'abord ce qui l'ouvre, comme « Ajouter un commentaire ».
     * [door] : à quoi le reconnaître. Null s'il n'y a nulle part où écrire.
     */
    suspend fun field(patient: Boolean, door: Regex? = DOOR): Element? {
        var field: Element? = null
        var way: Hit? = null
        var helped = 0
        fun fresh(screen: Screen) = screen.focused != null && screen.focused?.key != left?.typing
        watch("la zone de texte", if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 1_500, reacted = ::fresh) { screen, calm ->
            // Sur la page d'avant, une zone de texte attend peut-être encore que la suivante arrive.
            val stale = left != null && calm < 3_000
            val fields = screen.elements.filter { it.field && it.node.isEnabled }
            field = screen.focused?.takeIf { fresh(screen) || !stale } ?: if (calm < 200 || screen.focused != null) null else fields.firstOrNull { !it.node.isPassword && !(stale && it.key in left?.fields.orEmpty()) }
            if (field == null && calm >= 700) when {
                patient && calm >= 1_000 && helped < 2 && nudge(screen) -> helped++
                fields.isEmpty() && !stale && door != null -> way = screen.elements.filter { it.interactive && it.node.isEnabled && it.label != pressed?.label && door.containsMatchIn(normalize(it.label)) }.maxByOrNull { it.box.width }?.let { Hit(screen, it, 1.0) }
            }
            // Rien ne viendra plus.
            if (field != null || way != null || calm >= 4_000) Unit else null
        }
        val opened = way ?: return field
        press(opened)
        return field(patient = true, door = null)
    }

    /** Ce bouton, s'il est déjà sous les yeux. */
    fun spot(label: String, min: Double = NameMatcher.SURE): Hit? = Wanted(label).best(service().screen())?.takeIf { it.score >= min }

    /** Ce bouton, le temps que la page finisse de charger, sans la faire défiler. */
    suspend fun glimpse(label: String, exact: Boolean = false): Hit? {
        val wanted = Wanted(label, exact)
        var hit: Hit? = null
        watch(label, if (opening != null) OPENING_MS else PATIENT_MS, emptyMs = 3_000) { screen, calm ->
            hit = wanted.best(screen)?.takeIf { it.score >= NameMatcher.SURE }
            if (hit != null || calm >= 1_000 && screen.elements.size > 4) Unit else null
        }
        return hit
    }

    // --- Appuyer sur un nom ---

    /** Ce qu'une recherche à l'écran a donné. [close] : le nom le plus proche. [turns] : combien de pages il a fallu tourner. [scrolled] : tout a été parcouru. */
    private class Found(val hit: Hit?, val close: Hit?, val turns: Int, val scrolled: Boolean)

    /**
     * Cherche [wanted] : s'il est là, aussitôt ; sinon il laisse la page charger, puis la fait défiler de [most] pages au plus.
     * [brief] : n'attend pas un nom qui n'est pas là. [glance] : un seul regard. [alikeMs] : le calme qu'il faut avant de se contenter d'un nom qui sonne pareil, ou [NEVER].
     */
    private suspend fun find(wanted: Wanted, what: String, patient: Boolean, most: Int = MANY, brief: Boolean = false, glance: Boolean = false, alikeMs: Long = 0): Found {
        val limit = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 1_500L
        val cap = if (brief) 10_000L else if (patient || wanted.listed) 25_000L else 8_000L
        val last = wanted.path?.turns ?: 0
        /** La dernière fois, il était plus bas : inutile d'attendre pour y aller. */
        var quick = last in 1..most
        /** La page déjà parcourue de haut en bas : on ne recommence que si une autre arrive. */
        var searched: Set<String>? = null
        /** La pause ou le cœur de la barre du son en cours n'est pas dans la liste : inutile de la parcourir. */
        val button = Labels.isButton(what)
        var helped = 0
        var turns = 0
        var close: Hit? = null
        var hit: Hit? = null
        fun sure(best: Hit, alike: Boolean) = best.score >= NameMatcher.SURE && (alike || wanted.exact(best.element.label))
        fun keep(best: Hit?) { if (best != null && best.score > (close?.score ?: 0.0)) close = best }
        suspend fun scroll(screen: Screen, most: Int, back: Boolean) {
            val (found, turned) = search(screen, what, cap, most, back) { page -> wanted.best(page).also(::keep)?.takeIf { sure(it, alike = alikeMs != NEVER) } }
            hit = found; turns = turned
        }
        watch(what, limit) { screen, calm ->
            val best = wanted.best(screen)
            when {
                best != null && (sure(best, alike = calm >= alikeMs) || !brief && best.score >= PROBABLE && calm >= 600) -> hit = best
                glance -> return@watch Unit
                button && calm >= 400 && wanted.best(screen, player = true)?.takeIf { it.score >= NameMatcher.SURE }?.also { hit = it } != null -> Unit
                quick && calm >= 300 && !screen.loading && screen.scroller != null -> { quick = false; scroll(screen, last + 1, back = false) }
                calm < (if (patient) 1_000 else 400) -> Unit
                patient && helped < 4 && help(screen) -> helped++
                // Tout a été essayé ici : inutile d'attendre davantage pour aller voir ailleurs, ou repartir du début.
                screen.scroller == null || most == 0 || searched?.let { !screen.differs(it) } == true -> { keep(best); if (brief || calm >= 2_500 && known && road != null) return@watch Unit }
                else -> {
                    keep(best)
                    scroll(screen, most, back = most == MANY)
                    searched = service().screen().texts
                }
            }
            if (hit == null) null else Unit
        }
        return Found(hit, close, turns, searched != null)
    }

    /**
     * Appuie sur ce qui s'appelle [label]. [patient] : l'ordre en suit d'autres, la page peut encore charger.
     * [on] : l'état voulu, si c'est un interrupteur. [long] : en laissant le doigt posé. [approve] a le dernier mot avant d'appuyer.
     */
    suspend fun click(label: String, exact: Boolean = false, patient: Boolean = false, on: Boolean? = null, long: Boolean = false, approve: suspend (String) -> Boolean = { true }): String {
        val wanted = Wanted(label, exact, paths.of(front(), label))
        val found = find(wanted, label, patient)
        var hit = found.hit
        // Rien de sûr, même en faisant défiler : le nom le plus proche, avec accord s'il est vraiment différent.
        if (hit == null) found.close?.takeIf { it.element.interactive && (it.score >= PROBABLE || !(known && road != null) && confirm("Je ne vois pas « $label ». Tu veux dire « ${it.element.short} » ?")) }?.let { hit = back(it) }
        // La barre de lecture ne vaut que s'il n'y a rien d'autre.
        val best = hit ?: wanted.best(service().screen(), player = true)?.takeIf { it.score >= NameMatcher.SURE }
            ?: if (restart(approve)) return click(label, exact, patient, on, long, approve)
            else throw NotPossible(if (found.scrolled) "Je ne vois pas « $label », même en faisant défiler." else "Je ne vois pas « $label » à l'écran.", aiMayHelp = true)
        val switch = if (on == null) null else best.screen.toggle(best.element.piece) ?: throw NotPossible("Je ne trouve pas l'interrupteur « $label ».", aiMayHelp = true)
        if (switch != null && switch.checked == on) return ""
        val way = road.takeIf { on == null && !long }
        take(best, label, switch, long, approve)
        paths.found(best.screen.packageName, label, best.element.label, found.turns)
        road = way?.apply { names += label to exact }
        return ""
    }

    /** Fait défiler jusqu'à voir [label], sans appuyer dessus. */
    suspend fun reveal(label: String, patient: Boolean): String {
        val found = find(Wanted(label), label, patient)
        var hit = found.hit ?: found.close?.takeIf { it.score >= PROBABLE }?.let { back(it) }
            ?: throw NotPossible(if (found.scrolled) "Je ne vois pas « $label », même en faisant défiler." else "Je ne vois pas « $label » à l'écran.", aiMayHelp = true)
        // Derrière la barre du bas, on ne le voit pas encore. Une page entière le ferait repartir par le haut.
        repeat(3) { if (hit.screen.covered(hit.element.piece)) hit = lift(hit.screen)?.let { same(hit, it) } ?: return "" }
        return ""
    }

    /** Remonte la liste d'un tiers d'écran, du doigt. Null si elle n'a pas bougé. */
    private suspend fun lift(screen: Screen): Screen? {
        val box = screen.scroller?.box ?: return null
        val (from, to) = screen.height * 0.65f to screen.height * 0.35f
        if (from >= box.bottom || to <= box.top || !service().pull((box.left + box.right) / 2f, from, to)) return null
        delay(GLIDE_MS)
        return service().screen().takeIf { it.signature != screen.signature }
    }

    /** Fait défiler jusqu'au bout. Faux si rien n'a bougé. */
    suspend fun toEnd(down: Boolean, from: Screen = service().screen(), capMs: Long = 20_000): Boolean {
        val end = now() + capMs
        var screen = from
        while (now() < end) screen = advance(screen, down) ?: break
        return screen !== from
    }

    /** Revient à [hit], vu un peu plus tôt en faisant défiler. */
    private suspend fun back(hit: Hit): Hit? = service().screen().let { page -> same(hit, page) ?: search(page, hit.element.short, 25_000) { now -> same(hit, now) }.first }

    /** Le même bouton, s'il est toujours là. */
    fun same(hit: Hit, page: Screen = service().screen()): Hit? = Wanted(hit.element.label, exact = true).best(page)?.takeIf { it.score >= 0.95 }

    private suspend fun take(hit: Hit, label: String, switch: Node? = null, long: Boolean = false, approve: suspend (String) -> Boolean) {
        if (!approve(hit.element.label)) throw NotPossible("D'accord, je n'appuie pas.")
        if (!press(hit.screen, switch ?: hit.element.piece, hit.element.label, long, label)) throw NotPossible("Je n'arrive pas à appuyer sur « $label ».", aiMayHelp = true)
    }

    /**
     * Comme [click], mais sans insister : faux si ce nom n'est pas là. [turns] : de combien de pages faire défiler. [by] : par où l'on est passé pour arriver ici.
     * [alikeMs] : le calme qu'il faut avant de se contenter d'un nom qui sonne pareil.
     */
    suspend fun seek(label: String, exact: Boolean, turns: Int, by: Paths.By, alikeMs: Long, approve: suspend (String) -> Boolean): Boolean {
        val app = front()
        val found = find(Wanted(label, exact, paths.of(app, label)), label, patient = true, most = turns, brief = true, alikeMs = alikeMs)
        closest = found.close
        val hit = found.hit ?: return false
        take(hit, label, approve = approve)
        paths.found(app, label, hit.element.label, found.turns, by)
        return true
    }

    /** Comme [click], mais seulement si ce nom est déjà sous les yeux. */
    suspend fun glance(label: String, exact: Boolean, approve: suspend (String) -> Boolean): Boolean {
        take(find(Wanted(label, exact, paths.of(front(), label)), label, patient = true, brief = true, glance = true, alikeMs = NEVER).hit ?: return false, label, approve = approve)
        return true
    }

    /** Ce que [seek] a vu de plus proche, sans oser appuyer. */
    var closest: Hit? = null
        private set

    /** Rouvre l'application et refait le même chemin, une seule fois. Faux si ce n'est pas possible. */
    private suspend fun restart(approve: suspend (String) -> Boolean): Boolean {
        val way = road ?: return false
        road = null
        if (!known) return false
        tell("Je ne m'y retrouve pas : je reprends depuis le début", true)
        if (!reset(way.app)) return false
        for ((label, exact) in way.names) click(label, exact, patient = true, approve = approve)
        return true
    }

    /** Rouvre [app] à sa première page. */
    fun reset(app: String): Boolean {
        val old = service().screen()
        if (!reopen(app)) return false
        opening = null; pressed = null
        leave(old, doorway = true)
        relaunched = true
        return true
    }

    /** Une question que l'application ne pose pas à chaque fois : répond [label] si elle est là. */
    suspend fun maybe(label: String, approve: suspend (String) -> Boolean): String {
        val way = road
        val hit = glimpse(label, exact = true) ?: return ""
        if (approve(hit.element.label)) press(hit)
        road = way
        return ""
    }

    /** Appuie sur le énième bouton qui s'appelle [label]. Sans faire défiler : on ne saurait plus lesquels ont déjà été comptés. */
    suspend fun click(label: String, nth: Int, patient: Boolean, approve: suspend (String) -> Boolean): String {
        val wanted = Wanted(label, exact = true)
        val limit = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 1_500L
        val hit = watch(label, limit) { screen, calm -> if (calm < 200) null else wanted.twins(screen).getOrNull(nth - 1)?.let { Hit(screen, it, 1.0) } }
            ?: throw NotPossible("Je ne vois pas le ${nth}e « $label » à l'écran.", aiMayHelp = true)
        if (!approve(hit.element.label)) throw NotPossible("D'accord, je n'appuie pas.")
        if (!press(hit)) throw NotPossible("Je n'arrive pas à appuyer sur « $label ».", aiMayHelp = true)
        return ""
    }

    /** L'ordre qui referait plus tard cet appui sur [element], ou null si aucun nom ne le désigne à coup sûr. [many] : on peut dire « le 2e », parmi plusieurs du même nom. */
    fun order(screen: Screen, element: Element, many: Boolean = false): Act? {
        fun finds(name: String) = Wanted(name, exact = true).best(screen)?.takeIf { it.score >= NameMatcher.SURE }?.element
        val row = screen.line(element)
        // Une ligne à interrupteur qui ouvre aussi une page : ce n'est l'interrupteur que si on touche l'interrupteur.
        val switch = screen.toggle(element.piece)?.takeIf { it.info == element.node || !it.clickable }
        val names = Recipes.names(element.label)
        if (switch == null) {
            names.firstOrNull { finds(it)?.box == element.box }?.let { return Act(Recipes.quote("clique sur", it), row = row?.title) }
            return if (many) names.firstNotNullOfOrNull { name -> Wanted(name, exact = true).twins(screen).indexOfFirst { it.box == element.box }.takeIf { it > 0 }?.let { Act(Recipes.quote("clique sur le ${it + 1}e", name), row = row?.title) } } else null
        }
        val line = screen.elements.filter { it.kind != "case" && it.box.top < switch.box.bottom && it.box.bottom > switch.box.top }.flatMap { Recipes.names(it.label) }
        return (line + names).firstOrNull { name -> finds(name)?.let { screen.toggle(it.piece)?.info == switch.info } == true }
            ?.let { Act(Recipes.quote(if (switch.checked) "décoche" else "coche", it), row = row?.title) }
    }

    fun press(hit: Hit): Boolean = press(hit.screen, hit.element.piece, hit.element.label)

    /** Appuie sur [hit], trouvé en cherchant l'endroit qui s'appelle [name]. */
    fun enter(hit: Hit, name: String): Boolean {
        val way = road
        return press(hit).also { road = way?.apply { names += name to false } }
    }

    /** [asked] : le nom demandé, qui retient ce que fait ce bouton. */
    private fun press(screen: Screen, piece: Node, label: String, long: Boolean = false, asked: String = label): Boolean {
        // Caché derrière la barre du bas, et sourd aux demandes d'Android : un doigt toucherait la barre.
        if (screen.covered(piece) && !screen.answers(piece)) return false
        moving(screen, doorway = screen.isTab(piece))
        // Il touche exprès cette zone de texte : c'est bien là qu'il veut écrire.
        if (piece.info.isEditable) left = left?.let { Left(it.texts, it.fields - keyOf(piece.info), null) }
        if (long) return service().hold(piece)
        val app = screen.packageName
        pressed = Press(piece, label, screen.signature, paths.of(app, asked)?.stays == true) { stays -> paths.learn(app, asked, stays) }
        return service().click(piece)
    }

    /** Ce qu'on cherche n'est pas là et plus rien ne bouge : ce que tenterait une personne. Vrai si quelque chose a été fait. */
    private fun help(screen: Screen): Boolean {
        if (nudge(screen)) return true
        // L'application s'est rouverte là où on l'avait laissée : on revient en arrière.
        if (doorway && screen.elements.any { it.interactive && screen.isHigh(it.piece) && BACK.containsMatchIn(normalize(it.label)) }) {
            leave(screen, doorway = true)
            return service().performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        return false
    }

    /** Refait un appui perdu, ou ferme ce qui recouvre la page. [sure] : on sait déjà qu'il s'est perdu, même si la liste a un peu glissé depuis. */
    internal fun nudge(screen: Screen, sure: Boolean = false): Boolean {
        val control = service()
        // L'appui précédent est tombé dans le vide : l'application n'était pas encore prête.
        pressed?.takeIf { it.again }?.let { last ->
            last.again = false
            // Cette fois avec le doigt : certaines applications n'écoutent que lui.
            if (sure || screen.signature == last.signature) Wanted(last.label, exact = true).best(screen)?.takeIf { it.score >= 0.95 }?.let { leave(screen, doorway); return if (screen.clear(it.element)) control.touch(it.element.box) else control.click(it.element) }
        }
        // Une publicité ou une question par-dessus : « Plus tard », « Non merci ».
        screen.elements.firstOrNull { it.interactive && DISMISS.matches(normalize(it.label)) }?.let { leave(screen, doorway); return control.click(it) }
        return false
    }

    // --- Faire défiler ---

    /** Fait défiler pour trouver : jusqu'en bas, puis, si [back], en remontant jusqu'en haut. [most] : pas plus de pages que ça. Renvoie aussi combien de pages plus bas c'était. */
    private suspend fun search(from: Screen, what: String, capMs: Long, most: Int = MANY, back: Boolean = true, look: (Screen) -> Hit?): Pair<Hit?, Int> {
        val patience = Patience()
        var screen = from
        if (screen.scroller == null) return null to 0
        tell("Je fais défiler pour trouver « $what »…", false)
        var turns = 0
        for (down in if (back) listOf(true, false) else listOf(true)) while (patience.spend(SLOW_TURN_MS) < capMs && (!down || turns < most)) {
            screen = advance(screen, down) ?: break
            if (down) turns++
            look(screen)?.let { hit ->
                if (hit.element.piece.clickable) return hit to if (down) turns else 0
                // Il faudra le toucher du doigt : la liste finit d'abord de glisser.
                delay(REACT_MS)
                service().screen().let(look)?.let { return it to if (down) turns else 0 }
            }
        }
        return null to 0
    }

    /** La page suivante. Null au bout de la liste. */
    internal suspend fun advance(screen: Screen, down: Boolean): Screen? {
        val control = service()
        val list = screen.scroller ?: return null
        val moved = control.turn(list, down) || when {
            // Tirer vers le bas une liste déjà en haut la rechargerait.
            !list.canTurn() -> down && control.drag(list, down = true)
            !down -> false
            // Une longue liste charge parfois sa suite quand on arrive au bout.
            else -> { delay(LAZY_MS); control.screen().scroller?.let { control.turn(it, down = true) } == true }
        }
        if (!moved) return null
        val start = now()
        var last = screen
        // Au moins trois regards, même quand le téléphone rame : la liste n'a peut-être pas encore bougé.
        var looks = 0
        while (looks < 3 || now() - start < 1_800) {
            // Au bout de ce temps elle a presque fini de ralentir, et la page d'après partira de là : aucune ligne n'est sautée.
            delay(if (looks == 0) GLIDE_MS else TURN_MS)
            val next = control.screen()
            looks++
            if (next.texts != screen.texts) return next
            if (looks >= 3 && now() - start > 800 && next.signature == screen.signature) return null
            last = next
        }
        return last.takeIf { it.signature != screen.signature }
    }

    private fun Node.canTurn() = info.actionList.any { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD || it.id == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD }

    // --- Appuyer sur un numéro ---

    /** La ligne choisie, ou rien si la liste n'en a que [total]. [inside] : c'est dans cette ligne qu'il faut aller compter. */
    private class Choice(val screen: Screen, val row: Row?, val total: Int = 0, val inside: Boolean = false)

    /** Appuie sur la énième ligne de la liste à l'écran, en la faisant défiler s'il le faut. */
    suspend fun pick(command: Command.Pick, patient: Boolean = false, approve: suspend (String) -> Boolean = { true }): String {
        val thing = command.thing
        val of = command.of
        val name = Ranks.describe(command.rank, thing)
        val limit = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 2_500L
        // Une page qu'on vient d'ouvrir a pu rester au milieu : on compte depuis le haut. Sinon, depuis ce que l'utilisateur voit.
        var climb = patient && (opening != null || leaving) && command.rank > 0
        var keys: List<String>? = null
        var since = 0L
        var helped = 0
        var lower = 0
        val choice = watch(name, limit, reactMs = 2_000, trust = false) { screen, calm ->
            val list = Listing.find(screen.page, thing)
            if (list == null) {
                // La liste est peut-être plus bas, sous une grande image.
                if (calm >= 1_000 && !(patient && helped++ < 4 && help(screen)) && lower++ < 2) advance(screen, down = true)
                return@watch null
            }
            if (climb && calm >= 300) { climb = false; if (toEnd(down = false, screen, 8_000)) return@watch null }
            val rows = list.countable
            rows.map { it.key }.let { if (it != keys) { keys = it; since = now() } }
            val steady = now() - since
            // Le plus récent est en haut, sauf dans une conversation ouverte.
            val newest = thing?.newestFirst == true && !(thing == Thing.MESSAGE && screen.isChat)
            val rank = if (command.rank < 0 && newest) -command.rank else command.rank
            val good = if (of == null) rows else rows.filter { it.mentions(of) }
            // « Le troisième son d'Akimbo », quand Akimbo est une ligne de la liste : c'est dedans qu'il faut compter.
            val door = if (of != null && (!newest || thing == Thing.VIDEO)) rows.firstOrNull { it.isNamed(of) } else null
            when {
                door != null && (good.size == 1 || rank !in 1..good.size) -> if (steady < (if (patient) 300 else 0)) null else Choice(screen, door, inside = true)
                rank > 0 && good.size >= rank -> if (steady < (if (patient) 300 else 0)) null else Choice(screen, good[rank - 1])
                steady < (if (patient) 900 else 300) -> null
                else -> count(screen, list, rank, thing, of, name)
            }
        }
        val row = choice?.row ?: throw NotPossible(
            when (choice?.total) { null -> "Je ne vois pas de liste où compter ici."; 0 -> "Je ne trouve rien qui corresponde ici."; 1 -> "Je n'en vois qu'un ici."; else -> "Je n'en vois que ${choice.total} ici." }, aiMayHelp = true,
        )
        if (!choice.inside) {
            tell("${name.replaceFirstChar(Char::uppercase)} : ${row.title}", true)
            if (!approve(row.title)) throw NotPossible("D'accord, je n'appuie pas.")
        }
        var screen = choice.screen
        var button = row.button
        // Cachée derrière la barre du bas, et sourde aux demandes d'Android : elle monte d'abord sous les yeux.
        repeat(3) {
            if (!screen.covered(button) || screen.answers(button)) return@repeat
            val next = lift(screen) ?: return@repeat
            Listing.find(next.page, thing)?.rows?.lastOrNull { it.key == row.key }?.let { screen = next; button = it.button }
        }
        val sent = press(screen, button, row.title)
        if (choice.inside) return pick(command.copy(of = null), patient = true, approve)
        if (!sent) throw NotPossible("Je n'arrive pas à appuyer sur « ${row.title} ».", aiMayHelp = true)
        return ""
    }
    private val Row.button get() = (Listing.target(piece) ?: piece) as Node

    /** Compte en faisant défiler. */
    private suspend fun count(first: Screen, start: Listing, rank: Int, thing: Thing?, of: String?, name: String): Choice {
        val end = now() + 30_000
        val tally = Tally()
        var screen = first
        var list = start
        var rows = start.countable
        if (start.scroller != null) tell("Je fais défiler pour trouver le $name…", false)
        while (true) {
            val from = tally.add(rows) { of == null || it.mentions(of) }
            val good = tally.seen.indices.filter { tally.seen[it].mentions }
            if (rank > 0 && good.size >= rank) return Choice(screen, rows[good[rank - 1] - from])
            val next = if (list.closed || now() >= end) null else advance(screen, down = true)
            val more = next?.let { Listing.find(it.page, thing) }
            if (next != null && more != null) { screen = next; list = more; rows = more.rows; continue }
            // Au bout de la liste.
            val target = if (rank < 0) good.getOrNull(good.size + rank) else null
            if (target == null) return Choice(screen, null, good.size)
            if (next == null && target >= from) return Choice(screen, rows[target - from])
            // Il est un peu plus haut : on remonte jusqu'à lui.
            screen = next ?: screen
            repeat(6) {
                screen = advance(screen, down = false) ?: return Choice(screen, null, good.size)
                Listing.find(screen.page, thing)?.rows?.lastOrNull { it.key == tally.seen[target].key }?.let { return Choice(screen, it) }
            }
            return Choice(screen, null, good.size)
        }
    }

    private companion object {
        const val LOOK_MS = 120L
        const val SLOW_LOOK_MS = 500L
        const val SLOW_TURN_MS = 2_000L
        const val GLIDE_MS = 300L
        const val TURN_MS = 100L
        /** Le temps qu'une application met à réagir à un appui. */
        const val REACT_MS = 300L
        const val STILL_MS = 250L
        const val MANY = Int.MAX_VALUE
        const val NEVER = Long.MAX_VALUE
        const val LAZY_MS = 900L
        const val OPENING_MS = 20_000L
        const val PATIENT_MS = 12_000L
        const val PROBABLE = 0.75
        const val RECENT_MS = 15_000L
        /** Ce qui ne fait que basculer. Un filtre se coche aussi, mais il change la liste. */
        val SWITCH = Regex("Switch|CheckBox|ToggleButton")
        val DISMISS = Regex("(?:plus tard|pas maintenant|non merci|ignorer|passer|fermer|fermer la (?:pub|publicite|fenetre)|close|dismiss|not now|skip|no thanks|maybe later)")
        val BACK = Regex("^(?:retour|revenir|precedent|navigate up|back|go back|reduire|remonter)\\b")
        /** Ce qui ouvre une zone de texte sans en être une. */
        val DOOR = Regex("\\b(?:(?:ajoute[rz]?|ecri(?:re|vez|s)|laisse[rz]?|envoye[rz]?|add|write|send) (?:un |une |ton |ta |votre |a |your )?(?:commentaire|message|reponse|comment|reply)|(?:votre|ton|your) (?:message|commentaire|comment)|quoi de neuf|exprimez vous|what s (?:new|happening|on your mind))\\b")
    }
}
