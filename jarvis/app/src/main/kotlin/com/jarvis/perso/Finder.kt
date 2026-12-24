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
    /** Rouvre cette application à sa première page. */
    private val reopen: (String) -> Boolean = { false },
) {
    class Hit(val screen: Screen, val element: Element, val score: Double)
    private class Press(val label: String, val signature: Int)

    /** L'application que l'ordre précédent vient de lancer. */
    private var opening: String? = null
    /** Celle qu'elle doit recouvrir. */
    private var under: String? = null
    /** Ce que montrait l'écran au moment du dernier geste. Tant qu'il n'a pas changé, la page suivante n'est pas arrivée. */
    private var leaving: Set<String>? = null
    private var movedAt = 0L
    /** On arrive par une application ou un onglet, qui a pu se rouvrir là où on l'avait laissé. */
    private var doorway = false
    private var pressed: Press? = null

    /** Ces ordres ont déjà marché. S'il s'y perd, c'est que l'application s'est rouverte là où on l'avait laissée : il la reprend du début. */
    var known = false
    /** L'application lancée, et les noms touchés depuis. Null dès qu'un autre geste a été fait : tout reprendre pourrait le faire deux fois. */
    private class Road(val app: String) { val names = mutableListOf<Pair<String, Boolean>>() }
    private var road: Road? = null
    /** L'application se relance : son ancienne page reste parfois affichée un moment. */
    private var relaunched = false

    /** Un geste qu'il ne faudrait pas refaire. */
    fun stray() { road = null }

    private fun now() = PhoneControlService.now()

    /** L'application au premier plan, ou celle qui va y arriver. */
    fun front(): String? = opening ?: service().screen().packageName

    /** Une application vient d'être lancée. */
    fun launched(app: String?) { opening = app; under = PhoneControlService.instance?.front(); leaving = null; movedAt = now(); doorway = true; pressed = null; road = app?.let(::Road); relaunched = false }

    /** Un geste va changer la page. */
    fun moving(screen: Screen, doorway: Boolean = false) { road = null; leave(screen, doorway) }

    private fun leave(screen: Screen, doorway: Boolean) { leaving = screen.texts; movedAt = now(); this.doorway = doorway; relaunched = false }

    /** Attend que l'écran soit prêt, pour un ordre qui agit sur ce qui est affiché sans rien y chercher. */
    suspend fun settle() {
        val app = opening
        opening = null; leaving = null; doorway = false; pressed = null
        val control = PhoneControlService.instance ?: return delay(1_500)
        control.settled(app = app, capMs = if (app == null) 2_200 else 6_000)
    }

    // --- Regarder ---

    private fun ready(screen: Screen, reactMs: Long): Boolean {
        opening?.let { app ->
            // Certaines applications s'affichent sous un autre nom : passé un délai, ce qui est à l'écran suffit. Si c'est toujours l'ancienne, elle démarre encore.
            if (screen.packageName != app && now() - movedAt < (if (screen.packageName == under) 15_000 else 7_000)) return false
            opening = null
        }
        val before = leaving ?: return true
        if (!screen.differs(before) && now() - movedAt < (if (relaunched) 4_000 else reactMs)) return false
        leaving = null
        return true
    }

    /** Le temps passé à chercher. Quand le téléphone rame, un seul regard prend des secondes : elles ne comptent pas en entier, sinon il perdrait patience sans avoir rien vu. */
    private inner class Patience {
        var time = 0L
            private set
        private var clock = now()
        fun spend(most: Long = Long.MAX_VALUE): Long { val now = now(); time += minOf(now - clock, most); clock = now; return time }
    }

    /** Regarde l'écran plusieurs fois par seconde, jusqu'à ce que [look] trouve. Elle reçoit aussi depuis combien de temps plus rien ne bouge. [emptyMs] : ce qu'on laisse à une page vide pour se remplir. */
    private suspend fun <T : Any> watch(what: String, limitMs: Long, reactMs: Long = 1_000, emptyMs: Long = 8_000, look: suspend (Screen, Long) -> T?): T? {
        val patience = Patience()
        var mark = 0
        var still = 0L
        var arrived = -1L
        var told = false
        while (true) {
            val screen = service().screen()
            val time = patience.spend(SLOW_LOOK_MS)
            if (screen.signature != mark || screen.loading) { mark = screen.signature; still = time }
            if (ready(screen, reactMs)) {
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
    suspend fun first(what: String, limitMs: Long, match: (Element) -> Boolean): Hit? = watch(what, limitMs) { screen, _ ->
        screen.elements.firstOrNull { it.interactive && it.node.isEnabled && match(it) }?.let { Hit(screen, it, 1.0) }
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

    /** Ce qu'on cherche. Les notes sont gardées : les mêmes textes reviennent à chaque lecture. */
    private class Wanted(label: String, exact: Boolean = false) {
        private val names = if (exact) listOf(label) else Labels.namesFor(label)
        /** « Le son Bottega » se dit d'une ligne de liste : elle vaut la peine de défiler longtemps. */
        val listed = names.size > 1
        private val notes = HashMap<String, Double>()

        fun note(text: String): Double = notes.getOrPut(text) { names.withIndex().maxOf { (i, name) -> likeness(name, text) - i * 0.01 } }

        private fun likeness(name: String, text: String): Double {
            val wanted = normalize(name)
            if (wanted == normalize(text)) return 1.0
            val parts = text.split(" · ").filter { it.isNotBlank() }
            var best = 0.0
            for ((i, part) in parts.withIndex()) {
                val shown = normalize(part.take(120))
                // « Bottega » plutôt que « Bottega, remix de l'été ».
                val extra = (shown.count { it == ' ' } - wanted.count { it == ' ' }).coerceIn(0, 6)
                best = maxOf(best, (NameMatcher.likeness(name, part.take(120)) - extra * 0.01) * if (i == 0) 1.0 else 0.97)
            }
            if (parts.size > 1) best = maxOf(best, NameMatcher.likeness(name, text.take(120)) * 0.94)
            // « Plus d'options pour Bottega » n'est pas Bottega.
            val aside = ASIDE.find(normalize(text))?.value
            return if (aside != null && !wanted.startsWith(aside)) best - 0.2 else best
        }

        private fun noted(screen: Screen, player: Boolean): Sequence<Pair<Element, Double>> = screen.elements.asSequence()
            .filter { it.node.isEnabled && (it.kind != "champ" || it.node.isShowingHintText || it.node.text.isNullOrEmpty()) && screen.inPlayer(it) == player }
            .map { it to note(it.label) }
            .filter { it.second >= WEAK }

        private fun value(noted: Pair<Element, Double>) = noted.second + if (noted.first.interactive) 0.05 else 0.0

        fun best(screen: Screen, player: Boolean = false): Hit? = noted(screen, player).maxByOrNull(::value)?.let { (element, note) -> Hit(screen, element, note) }

        /** Tous ceux qui portent aussi bien ce nom, dans l'ordre de l'écran. */
        fun twins(screen: Screen): List<Element> {
            val all = noted(screen, player = false).toList()
            val top = all.maxOfOrNull(::value) ?: return emptyList()
            return if (all.maxOf { it.second } < NameMatcher.SURE) emptyList() else all.filter { value(it) > top - 0.001 }.map { it.first }
        }

        companion object { const val WEAK = 0.6 }
    }

    // --- Appuyer sur un nom ---

    /**
     * Appuie sur ce qui s'appelle [label]. [patient] : l'ordre en suit d'autres, la page peut encore charger.
     * [on] : l'état voulu, si c'est un interrupteur. [long] : en laissant le doigt posé. [approve] a le dernier mot avant d'appuyer.
     */
    suspend fun click(label: String, exact: Boolean = false, patient: Boolean = false, on: Boolean? = null, long: Boolean = false, approve: suspend (String) -> Boolean = { true }): String {
        val wanted = Wanted(label, exact)
        val limit = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 1_500L
        val cap = if (patient || wanted.listed) 25_000L else 8_000L
        /** La page déjà parcourue de haut en bas : on ne recommence que si une autre arrive. */
        var searched: Set<String>? = null
        var helped = 0
        var close: Hit? = null
        var hit: Hit? = null
        watch(label, limit) { screen, calm ->
            val best = wanted.best(screen)
            when {
                best != null && (best.score >= NameMatcher.SURE || best.score >= PROBABLE && calm >= 600) -> hit = best
                calm < (if (patient) 1_000 else 400) -> Unit
                patient && helped < 4 && help(screen) -> helped++
                // Tout a été essayé ici : inutile d'attendre davantage pour repartir du début.
                screen.scroller == null || searched?.let { !screen.differs(it) } == true -> if (calm >= 2_500 && known && road != null) return@watch Unit
                else -> {
                    if (best != null) close = best
                    hit = search(label, cap) { page -> wanted.best(page)?.let { best -> if (best.score > (close?.score ?: 0.0)) close = best; best.takeIf { it.score >= NameMatcher.SURE } } }
                    searched = service().screen().texts
                }
            }
            if (hit == null) null else Unit
        }
        // Rien de sûr, même en faisant défiler : le nom le plus proche, avec accord s'il est vraiment différent.
        if (hit == null) close?.takeIf { it.element.interactive && (it.score >= PROBABLE || !(known && road != null) && confirm("Je ne vois pas « $label ». Tu veux dire « ${it.element.short} » ?")) }?.let { near ->
            val name = Wanted(near.element.label, exact = true)
            hit = name.best(service().screen())?.takeIf { it.score >= 0.95 } ?: search(near.element.short, cap) { page -> name.best(page)?.takeIf { it.score >= 0.95 } }
        }
        // La barre de lecture ne vaut que s'il n'y a rien d'autre.
        val found = hit ?: wanted.best(service().screen(), player = true)?.takeIf { it.score >= NameMatcher.SURE }
            ?: if (restart(approve)) return click(label, exact, patient, on, long, approve)
            else throw NotPossible(if (searched != null) "Je ne vois pas « $label », même en faisant défiler." else "Je ne vois pas « $label » à l'écran.", aiMayHelp = true)
        val switch = if (on == null) null else found.screen.toggle(found.element.piece) ?: throw NotPossible("Je ne trouve pas l'interrupteur « $label ».", aiMayHelp = true)
        if (switch != null && switch.checked == on) return ""
        if (!approve(found.element.label)) throw NotPossible("D'accord, je n'appuie pas.")
        val way = road.takeIf { on == null && !long }
        if (!press(found.screen, switch ?: found.element.piece, found.element.label, long)) throw NotPossible("Je n'arrive pas à appuyer sur « $label ».", aiMayHelp = true)
        road = way?.apply { names += label to exact }
        return ""
    }

    /** Rouvre l'application et refait le même chemin, une seule fois. Faux si ce n'est pas possible. */
    private suspend fun restart(approve: suspend (String) -> Boolean): Boolean {
        val way = road ?: return false
        road = null
        if (!known) return false
        tell("Je ne m'y retrouve pas : je reprends depuis le début", true)
        val old = service().screen()
        if (!reopen(way.app)) return false
        opening = null; pressed = null
        leave(old, doorway = true)
        relaunched = true
        for ((label, exact) in way.names) click(label, exact, patient = true, approve = approve)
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

    private fun press(screen: Screen, piece: Node, label: String, long: Boolean = false): Boolean {
        moving(screen, doorway = screen.isTab(piece))
        if (long) return service().hold(piece)
        pressed = Press(label, screen.signature)
        return service().click(piece)
    }

    /** Ce qu'on cherche n'est pas là et plus rien ne bouge : ce que tenterait une personne. Vrai si quelque chose a été fait. */
    private fun help(screen: Screen): Boolean {
        val control = service()
        // L'appui précédent est tombé dans le vide : l'application n'était pas encore prête.
        pressed?.let { last ->
            pressed = null
            // Cette fois avec le doigt : certaines applications n'écoutent que lui.
            if (screen.signature == last.signature) Wanted(last.label, exact = true).best(screen)?.takeIf { it.score >= 0.95 }?.let { leave(screen, doorway); return if (screen.clear(it.element)) control.touch(it.element.box) else control.click(it.element) }
        }
        // Une publicité ou une question par-dessus : « Plus tard », « Non merci ».
        screen.elements.firstOrNull { it.interactive && DISMISS.matches(normalize(it.label)) }?.let { leave(screen, doorway); return control.click(it) }
        // L'application s'est rouverte là où on l'avait laissée : on revient en arrière.
        if (doorway && screen.elements.any { it.interactive && screen.isHigh(it.piece) && BACK.containsMatchIn(normalize(it.label)) }) {
            leave(screen, doorway = true)
            return control.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        return false
    }

    // --- Faire défiler ---

    /** Fait défiler pour trouver : jusqu'en bas, puis en remontant jusqu'en haut. */
    private suspend fun <T : Any> search(what: String, capMs: Long, look: (Screen) -> T?): T? {
        val patience = Patience()
        var screen = service().screen()
        if (screen.scroller == null) return null
        tell("Je fais défiler pour trouver « $what »…", false)
        for (down in listOf(true, false)) while (patience.spend(SLOW_TURN_MS) < capMs) {
            screen = advance(screen, down) ?: break
            look(screen)?.let { return it }
        }
        return null
    }

    /** La page suivante, une fois en place. Null au bout de la liste. */
    private suspend fun advance(screen: Screen, down: Boolean): Screen? {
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
            delay(TURN_MS)
            val next = control.screen()
            looks++
            if (next.texts == last.texts && next.texts != screen.texts) return next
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
        var climb = patient && (opening != null || leaving != null) && command.rank > 0
        var keys: List<String>? = null
        var since = 0L
        var helped = 0
        var lower = 0
        val choice = watch(name, limit, reactMs = 2_000) { screen, calm ->
            val list = Listing.find(screen.page, thing)
            if (list == null) {
                // La liste est peut-être plus bas, sous une grande image.
                if (calm >= 1_000 && !(patient && helped++ < 4 && help(screen)) && lower++ < 2) advance(screen, down = true)
                return@watch null
            }
            if (climb && calm >= 300) { climb = false; if (rise(screen)) return@watch null }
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
        val button = (Listing.target(row.piece) ?: row.piece) as Node
        if (choice.inside) { press(choice.screen, button, row.title); return pick(command.copy(of = null), patient = true, approve) }
        tell("${name.replaceFirstChar(Char::uppercase)} : ${row.title}", true)
        if (!approve(row.title)) throw NotPossible("D'accord, je n'appuie pas.")
        if (!press(choice.screen, button, row.title)) throw NotPossible("Je n'arrive pas à appuyer sur « ${row.title} ».", aiMayHelp = true)
        return ""
    }

    /** Remonte tout en haut. Faux si on y était déjà. */
    private suspend fun rise(from: Screen): Boolean {
        val end = now() + 8_000
        var screen = from
        while (now() < end) screen = advance(screen, down = false) ?: break
        return screen !== from
    }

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
        const val TURN_MS = 100L
        const val LAZY_MS = 900L
        const val OPENING_MS = 20_000L
        const val PATIENT_MS = 12_000L
        const val PROBABLE = 0.75
        val ASIDE = Regex("^(?:plus d options|autres options|options|menu|more|ajouter|aimer|j aime|like|telecharger|download|supprimer|retirer|partager|share|effacer|modifier|masquer|remove|add|lire|lecture|play|rechercher|recherche|search)\\b")
        val DISMISS = Regex("(?:plus tard|pas maintenant|non merci|ignorer|passer|fermer|fermer la (?:pub|publicite|fenetre)|close|dismiss|not now|skip|no thanks|maybe later)")
        val BACK = Regex("^(?:retour|revenir|precedent|navigate up|back|go back|reduire|remonter)\\b")
    }
}
