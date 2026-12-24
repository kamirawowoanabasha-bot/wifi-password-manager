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
) {
    class Hit(val screen: Screen, val element: Element, val score: Double)
    private class Press(val label: String, val signature: Int)

    /** L'application que l'ordre précédent vient de lancer. */
    private var opening: String? = null
    /** Ce que montrait l'écran au moment du dernier geste. Tant qu'il n'a pas changé, la page suivante n'est pas arrivée. */
    private var leaving: Set<String>? = null
    private var movedAt = 0L
    /** On arrive par une application ou un onglet, qui a pu se rouvrir là où on l'avait laissé. */
    private var doorway = false
    private var pressed: Press? = null

    private fun now() = PhoneControlService.now()

    /** L'application au premier plan, ou celle qui va y arriver. */
    fun front(): String? = opening ?: service().screen().packageName

    /** Une application vient d'être lancée. */
    fun launched(app: String?) { opening = app; leaving = null; movedAt = now(); doorway = true; pressed = null }

    /** Un geste va changer la page. */
    fun moving(screen: Screen, doorway: Boolean = false) { leaving = screen.texts; movedAt = now(); this.doorway = doorway }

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
            // Certaines applications s'affichent sous un autre nom : passé un délai, ce qui est à l'écran suffit.
            if (screen.packageName != app && now() - movedAt < 7_000) return false
            opening = null
        }
        val before = leaving ?: return true
        if (!screen.differs(before) && now() - movedAt < reactMs) return false
        leaving = null
        return true
    }

    /** Regarde l'écran plusieurs fois par seconde, jusqu'à ce que [look] trouve. Elle reçoit aussi depuis combien de temps plus rien ne bouge. */
    private suspend fun <T : Any> watch(what: String, limitMs: Long, reactMs: Long = 1_000, look: suspend (Screen, Long) -> T?): T? {
        val start = now()
        var mark = 0
        var still = start
        var arrived = 0L
        var told = false
        while (true) {
            val screen = service().screen()
            if (screen.signature != mark || screen.loading) { mark = screen.signature; still = now() }
            if (ready(screen, reactMs)) {
                if (arrived == 0L) arrived = now()
                // Une vidéo ou une animation bouge sans cesse : au bout de trois secondes, la page est quand même là.
                look(screen, maxOf(now() - still, now() - arrived - 3_000))?.let { return it }
            }
            val waited = now() - start
            if (waited >= limitMs) return null
            if (!told && waited >= 1_500) { told = true; tell("J'attends « $what »…", false) }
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
    suspend fun glimpse(label: String): Hit? {
        val wanted = Wanted(label)
        var hit: Hit? = null
        watch(label, if (opening != null) OPENING_MS else PATIENT_MS) { screen, calm ->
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

        fun best(screen: Screen, player: Boolean = false): Hit? = screen.elements.asSequence()
            .filter { it.node.isEnabled && (it.kind != "champ" || it.node.isShowingHintText || it.node.text.isNullOrEmpty()) && screen.inPlayer(it) == player }
            .map { it to note(it.label) }
            .filter { it.second >= WEAK }
            .maxByOrNull { (element, note) -> note + if (element.interactive) 0.05 else 0.0 }
            ?.let { (element, note) -> Hit(screen, element, note) }

        companion object { const val WEAK = 0.6 }
    }

    // --- Appuyer sur un nom ---

    /**
     * Appuie sur ce qui s'appelle [label]. [patient] : l'ordre en suit d'autres, la page peut encore charger.
     * [on] : l'état voulu, si c'est un interrupteur. [approve] a le dernier mot avant d'appuyer.
     */
    suspend fun click(label: String, exact: Boolean = false, patient: Boolean = false, on: Boolean? = null, approve: suspend (String) -> Boolean = { true }): String {
        val wanted = Wanted(label, exact)
        val limit = if (opening != null) OPENING_MS else if (patient) PATIENT_MS else 1_500L
        val cap = if (patient || wanted.listed) 25_000L else 8_000L
        /** La page déjà parcourue de haut en bas : on ne recommence que si une autre arrive. */
        var searched: Set<String>? = null
        var helped = 0
        var close: Hit? = null
        var hit = watch(label, limit) { screen, calm ->
            val hit = wanted.best(screen)
            when {
                hit != null && (hit.score >= NameMatcher.SURE || hit.score >= PROBABLE && calm >= 600) -> hit
                calm < (if (patient) 1_000 else 400) -> null
                patient && helped < 4 && help(screen) -> { helped++; null }
                screen.scroller == null || searched?.let { !screen.differs(it) } == true -> null
                else -> {
                    if (hit != null) close = hit
                    search(label, cap) { page -> wanted.best(page)?.let { best -> if (best.score > (close?.score ?: 0.0)) close = best; best.takeIf { it.score >= NameMatcher.SURE } } }
                        .also { searched = service().screen().texts }
                }
            }
        }
        // Rien de sûr, même en faisant défiler : le nom le plus proche, avec accord s'il est vraiment différent.
        if (hit == null) close?.takeIf { it.element.interactive && (it.score >= PROBABLE || confirm("Je ne vois pas « $label ». Tu veux dire « ${it.element.short} » ?")) }?.let { near ->
            val name = Wanted(near.element.label, exact = true)
            hit = name.best(service().screen())?.takeIf { it.score >= 0.95 } ?: search(near.element.short, cap) { page -> name.best(page)?.takeIf { it.score >= 0.95 } }
        }
        // La barre de lecture ne vaut que s'il n'y a rien d'autre.
        val found = hit ?: wanted.best(service().screen(), player = true)?.takeIf { it.score >= NameMatcher.SURE }
            ?: throw NotPossible(if (searched != null) "Je ne vois pas « $label », même en faisant défiler." else "Je ne vois pas « $label » à l'écran.", aiMayHelp = true)
        val switch = if (on == null) null else found.screen.toggle(found.element.piece) ?: throw NotPossible("Je ne trouve pas l'interrupteur « $label ».", aiMayHelp = true)
        if (switch != null && switch.checked == on) return ""
        if (!approve(found.element.label)) throw NotPossible("D'accord, je n'appuie pas.")
        if (!press(found.screen, switch ?: found.element.piece, found.element.label)) throw NotPossible("Je n'arrive pas à appuyer sur « $label ».", aiMayHelp = true)
        return ""
    }

    /** L'ordre qui referait plus tard cet appui sur [element], ou null si aucun nom ne le désigne à coup sûr. */
    fun order(screen: Screen, element: Element): Act? {
        fun finds(name: String) = Wanted(name, exact = true).best(screen)?.takeIf { it.score >= NameMatcher.SURE }?.element
        val row = screen.line(element)
        // Une ligne à interrupteur qui ouvre aussi une page : ce n'est l'interrupteur que si on touche l'interrupteur.
        val switch = screen.toggle(element.piece)?.takeIf { it.info == element.node || !it.clickable }
        val names = Recipes.names(element.label)
        if (switch == null) return names.firstOrNull { finds(it)?.box == element.box }?.let { Act(Recipes.quote("clique sur", it), row = row?.title) }
        val line = screen.elements.filter { it.kind != "case" && it.box.top < switch.box.bottom && it.box.bottom > switch.box.top }.flatMap { Recipes.names(it.label) }
        return (line + names).firstOrNull { name -> finds(name)?.let { screen.toggle(it.piece)?.info == switch.info } == true }
            ?.let { Act(Recipes.quote(if (switch.checked) "décoche" else "coche", it), row = row?.title) }
    }

    fun press(hit: Hit): Boolean = press(hit.screen, hit.element.piece, hit.element.label)

    private fun press(screen: Screen, piece: Node, label: String): Boolean {
        moving(screen, doorway = screen.isTab(piece))
        pressed = Press(label, screen.signature)
        return service().click(piece)
    }

    /** Ce qu'on cherche n'est pas là et plus rien ne bouge : ce que tenterait une personne. Vrai si quelque chose a été fait. */
    private fun help(screen: Screen): Boolean {
        val control = service()
        // L'appui précédent est tombé dans le vide : l'application n'était pas encore prête.
        pressed?.let { last ->
            pressed = null
            if (screen.signature == last.signature) Wanted(last.label, exact = true).best(screen)?.takeIf { it.score >= 0.95 }?.let { moving(screen, doorway); return control.click(it.element) }
        }
        // Une publicité ou une question par-dessus : « Plus tard », « Non merci ».
        screen.elements.firstOrNull { it.interactive && DISMISS.matches(normalize(it.label)) }?.let { moving(screen, doorway); return control.click(it) }
        // L'application s'est rouverte là où on l'avait laissée : on revient en arrière.
        if (doorway && screen.elements.any { it.interactive && screen.isHigh(it.piece) && BACK.containsMatchIn(normalize(it.label)) }) {
            moving(screen, doorway = true)
            return control.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        }
        return false
    }

    // --- Faire défiler ---

    /** Fait défiler pour trouver : jusqu'en bas, puis en remontant jusqu'en haut. */
    private suspend fun <T : Any> search(what: String, capMs: Long, look: (Screen) -> T?): T? {
        val end = now() + capMs
        var screen = service().screen()
        if (screen.scroller == null) return null
        tell("Je fais défiler pour trouver « $what »…", false)
        for (down in listOf(true, false)) while (now() < end) {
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
        while (now() - start < 1_800) {
            delay(TURN_MS)
            val next = control.screen()
            if (next.texts == last.texts && next.texts != screen.texts) return next
            if (now() - start > 800 && next.signature == screen.signature) return null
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
