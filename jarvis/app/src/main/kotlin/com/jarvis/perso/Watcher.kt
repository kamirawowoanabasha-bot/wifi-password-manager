package com.jarvis.perso

import android.app.KeyguardManager
import android.graphics.PointF
import android.media.AudioManager
import android.util.Log
import android.view.accessibility.AccessibilityWindowInfo
import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Safety
import com.jarvis.perso.core.Step
import com.jarvis.perso.core.dependsOnScreen
import com.jarvis.perso.core.normalize
import com.jarvis.perso.core.repeats
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil

/**
 * « Regarde-moi faire » : l'utilisateur montre une fois ; Jarvis note chaque geste comme un ordre simple, et le fait aussitôt à sa place dans l'application.
 * Beaucoup d'applications ne disent pas sur quoi on appuie. Une vitre transparente est la seule façon de le savoir dans toutes.
 */
class Watcher(
    private val control: PhoneControlService,
    private val actions: PhoneActions,
    private val scope: CoroutineScope,
    /** Combien d'étapes sont retenues, et ce qu'il y a à dire de la dernière. */
    private val tell: (steps: Int, text: String) -> Unit,
    /** La leçon doit s'arrêter là. */
    private val end: (End) -> Unit,
) : Fingers {
    /** [QUIET] : plus rien ne se passe. [SECRET] : un mot de passe ou un numéro de carte. [BANK] : une application d'argent ou de mots de passe. */
    enum class End { QUIET, SECRET, BANK }

    private val acts = mutableListOf<Act>()
    private var job: Job? = null
    private var over = false
    private val startedAt = now()
    /** Dernier signe de vie de l'utilisateur. */
    private var busyAt = startedAt

    /** Des boutons sans nom, retenus par leur place. */
    var nameless = 0
        private set

    private fun now() = PhoneControlService.now()

    fun start() {
        actions.fresh = true
        job = scope.launch {
            while (true) {
                try { tick() } catch (e: CancellationException) { throw e } catch (e: Exception) { Log.w(TAG, "Lecture manquée", e) }
                delay(TICK_MS)
            }
        }
    }

    fun stop() {
        over = true
        job?.cancel()
        actions.fresh = false
        control.pane(null)
    }

    private fun quit(why: End) { if (!over) { over = true; end(why) } }

    // --- Ce qui se passe entre deux gestes ---

    /** Quand relire la page. Un téléphone lent a besoin de souffler entre deux lectures. */
    private var readAt = 0L

    private fun tick() {
        val time = now()
        if (over) return
        if (time - busyAt > QUIET_MS || time - startedAt > LONGEST_MS || PhoneControlService.instance !== control || control.getSystemService(KeyguardManager::class.java).isKeyguardLocked) return quit(End.QUIET)
        // Dans l'application Jarvis, il n'y a rien à montrer.
        if (MainActivity.visible) { if (control.pane != null) control.pane(null); return }
        if (control.pane == null) control.pane(this)
        control.fitPane()
        hear()
        val screen = if (time < readAt) null else control.screen().also { readAt = now() + maxOf(READ_MS, (now() - time) * 4) }
        listen(screen)
        if (screen != null) arrive(screen, sure = false)
    }

    private val audio = control.getSystemService(AudioManager::class.java)
    private var sound = level()
    private var soundAt = 0L
    private fun level() = ceil(audio.getStreamVolume(AudioManager.STREAM_MUSIC) * 100.0 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).toInt()

    /** Les touches de volume : la vitre ne les voit pas, mais le son a changé. */
    private fun hear() {
        val heard = level()
        if (heard != sound) { sound = heard; soundAt = now(); busyAt = soundAt; return }
        if (soundAt == 0L || now() - soundAt < 900) return
        soundAt = 0
        if (acts.lastOrNull()?.order?.startsWith(VOLUME) == true) acts.removeLast()
        note(Act("$VOLUME $heard"))
    }

    /** Une page où un geste retenu a eu lieu, et le rang de ce geste. [label] : tout ce que dit le bouton touché. */
    private class Visit(val app: String?, val texts: Set<String>, val at: Int, val label: String? = null)
    private val visits = mutableListOf<Visit>()

    private var seen: Screen? = null
    /** La dernière page calme. */
    private var page: Set<String>? = null
    /** Un doigt vient de toucher l'écran : si la page change, c'est à cause de lui. */
    private var touched = false
    private var touchedAt = 0L
    /** Le rang du geste retenu qui peut encore changer la page. */
    private var moving = -1
    /** Le dernier appui retenu, et la page où il a eu lieu : ce qui s'ouvre dit parfois mieux que le bouton ce que l'on voulait. */
    private var entered: Pair<Int, Screen>? = null

    /** L'application où mènent les gestes retenus. */
    private var where: String? = null
    private var front: String? = null
    /** Tant que l'utilisateur n'est pas parti de lui-même, un changement d'application vient du dernier geste. */
    private var trace = false

    /** Suit les changements de page. [sure] : c'est la page que l'utilisateur regarde au moment où il touche, calme ou non. */
    private fun arrive(screen: Screen, sure: Boolean) {
        val earlier = seen
        seen = screen
        reads += Read(now(), screen.texts)
        if (reads.size > 5) reads.removeFirst()
        val app = screen.packageName
        if (app != null && app != front) {
            front = app
            if (app == SYSTEM || app == control.packageName || actions.isHome(app)) trace = false else if (trace) where = app
        }
        if (!sure && (earlier == null || earlier.signature != screen.signature || screen.loading)) return
        val before = page ?: return run { page = screen.texts }
        enter(screen)
        if (!screen.differs(before)) {
            // Son dernier appui n'a pas changé la page : si elle change plus tard, ce sera pour une autre raison.
            if (touched && now() - touchedAt > REACT_MS) { touched = false; moving = -1 }
            return
        }
        page = screen.texts
        last = null
        entered?.let { (at, from) -> actions.opened(from, screen)?.let { if (acts.getOrNull(at) != null) acts[at] = Act(it, moved = true); entered = null; report(it) } }
        if (touched) {
            touched = false
            acts.getOrNull(moving)?.let { acts[moving] = Act(it.order, moved = true, row = it.row) }
            moving = -1
            return
        }
        // La page a changé sans qu'il touche la vitre, et on la connaît : il est revenu en arrière.
        val known = visits.lastOrNull { it.app == app && !screen.differs(it.texts) } ?: return
        val pages = (known.at until acts.size).count { acts[it].moved }
        if (pages == 0) return
        repeat(pages) { acts += Act(Recipes.BACK) }
        visits.removeAll { it.at >= known.at }
        report(Recipes.BACK)
    }

    private fun touch(act: Int) { touched = true; touchedAt = now(); moving = act; if (act < 0) entered = null }

    // --- Ce qu'il écrit ---

    /** Les dernières pages lues, avec l'heure. */
    private class Read(val at: Long, val texts: Set<String>)
    private val reads = ArrayDeque<Read>()

    /** [first] : ce qu'il y avait avant. [text] : le dernier texte écrit. [empty] : le champ est vide en ce moment. */
    private class Typing(val key: String, val first: String) { var text = first; var empty = first.isEmpty() }
    private var typing: Typing? = null

    /** Le clavier vient de se fermer sur [text] : si la page change, c'est qu'il a validé. */
    private class Sent(val texts: Set<String>, val text: String, val until: Long)
    private var sent: Sent? = null

    /** Suit ce qui s'écrit, sans jamais lire un mot de passe. [screen] : l'écran, quand il vient d'être lu. */
    private fun listen(screen: Screen? = null) {
        val open = control.keyboard() != null
        val known = typing
        if (!open && known == null) return
        val field = control.focusedField()
        if (field?.isPassword == true) return quit(End.SECRET)
        val key = field?.let(::keyOf)
        val text = field?.let(control::fieldText).orEmpty()
        when {
            known == null -> if (key != null) typing = Typing(key, text)
            key == null -> Unit
            key != known.key -> {
                written()
                // La touche « Suivant » du clavier : ce champ n'a pas été touché, il faudra le retrouver.
                (screen ?: control.screen()).let { page -> page.focused?.let { actions.order(page, it, many = true) } }?.let(::note)
                typing = Typing(key, text)
            }
            text.isNotEmpty() -> if (text != known.text || known.empty) {
                known.text = text; known.empty = false
                busyAt = now()
                if (text.count(Char::isDigit) >= CARD_DIGITS) return quit(End.SECRET)
            }
            else -> {
                known.empty = true
                // Le texte est parti d'un coup et le voilà dans la page : un message envoyé avec le clavier.
                val message = known.text.trim().take(60)
                if (message.length > 1 && screen != null && screen.elements.any { !it.field && message in it.label }) {
                    known.empty = false
                    written(); note(Act(Recipes.ENTER, moved = true)); typing = Typing(key, "")
                }
            }
        }
        // Le clavier s'est fermé.
        if (known != null && typing === known && !open) {
            val before = (reads.lastOrNull { now() - it.at >= CLOSING_MS } ?: reads.firstOrNull())?.texts
            val said = known.text.trim()
            if (written() && before != null) sent = Sent(before, said, now() + 4_000)
        }
    }

    /** Valide ce qui vient d'être écrit, si la page d'avant a disparu. Un clavier qui se ferme, lui, ne fait que découvrir la suite. */
    private fun enter(screen: Screen) {
        val last = sent ?: return
        if (now() > last.until) { sent = null; return }
        if (last.texts.count { it !in screen.texts } < maxOf(2, last.texts.size * 3 / 10)) return
        sent = null
        // La dernière lettre a pu être tapée juste avant la touche Entrée.
        val whole = screen.elements.firstOrNull { it.field && !it.node.isPassword }?.let { control.fieldText(it.node).trim() }
        if (whole != null && whole.length - last.text.length in 1..6 && whole.startsWith(last.text, ignoreCase = true))
            acts.indexOfLast { it.order == Recipes.quote(WRITE, last.text) }.takeIf { it >= 0 }?.let { acts[it] = Act(Recipes.quote(WRITE, whole)) }
        note(Act(Recipes.ENTER, moved = true))
        touched = false; moving = -1
        page = screen.texts
    }

    /** Note le texte écrit depuis la dernière fois. Faux s'il n'y en a pas. */
    private fun written(): Boolean {
        val done = typing ?: return false
        typing = null
        val text = done.text.trim()
        if (done.empty || text.isEmpty() || text == done.first.trim()) return false
        note(Act(Recipes.quote(WRITE, text)))
        return true
    }

    // --- Les gestes ---

    /** Un appui déjà fait, au cas où l'application n'aurait pas réagi. */
    private class Tap(val place: Any, val detail: List<String>, val at: Long)
    private var last: Tap? = null

    /** Une lecture ratée ne doit pas arrêter Jarvis, ni laisser un geste sans effet. */
    private fun safely(block: () -> Unit) = try { block() } catch (e: Exception) { Log.w(TAG, "Geste mal suivi", e); Unit }

    override fun down() = safely {
        busyAt = now()
        val screen = control.screen()
        listen(screen)
        written()
        arrive(screen, sure = true)
        sent = null
    }

    override fun many() = tell(count, "Un seul doigt à la fois.")

    override fun tap(x: Float, y: Float, long: Boolean) = safely { if (!over) seen?.let { tap(it, x, y, long) } }

    private fun finger(x: Float, y: Float, long: Boolean) = if (long) control.finger(x, y, PhoneControlService.HOLD_MS) else control.finger(x, y)

    private fun tap(screen: Screen, x: Float, y: Float, long: Boolean) {
        touch(-1)
        val (window, app) = place(screen, x, y) ?: run { trace = false; if (!over) finger(x, y, long); return }
        if (actions.isHome(app)) return icon(screen, window, x, y, long)
        val piece = screen.under(x.toInt(), y.toInt(), window)
        val element = piece?.let(screen::element)
        if (element?.node?.isPassword == true) return quit(End.SECRET)

        // Rien n'a bougé depuis le même appui : l'application n'écoute que les vrais doigts.
        val tap = Tap(piece?.box ?: (x.toInt() / 40 to y.toInt() / 40), screen.detail, now())
        if (!long && last?.let { it.place == tap.place && tap.at - it.at < 10_000 && it.detail == tap.detail } == true) { last = null; touch(acts.lastIndex); finger(x, y, false); return }
        last = tap

        reach(app)
        val size = control.resources.displayMetrics
        val field = element?.field == true
        // Dans un texte ou une grande image, l'endroit exact compte plus que le nom.
        val wide = piece == null || piece.box.area * 100 > size.widthPixels.toLong() * size.heightPixels * WIDE || element?.interactive == false && element.label.length > 80
        // Une carte de paroles est grande, mais on sait la retrouver.
        val act = if (element == null) null else (if (long) null else actions.sound(screen, element)) ?: if (wide) null else order(screen, element, long)
        visits += Visit(app, screen.texts, acts.size, element?.label)
        when {
            act != null -> note(if (element != null && aside(window, element, screen)) Act("$MAYBE ${act.order}", row = act.row) else act)
            // Le seul champ de la page se retrouve sans son nom, qui est maintenant ce qui y est écrit.
            field && screen.elements.count { it.field } == 1 -> Unit
            long -> tell(count, "Cet appui long, je ne saurai pas le refaire.")
            else -> {
                nameless++
                note(Act("touche l'écran à ${(x * 100 / size.widthPixels).toInt()} % et ${(y * 100 / size.heightPixels).toInt()} %"), if (wide) "je retiens cet endroit" else "ce bouton n'a pas de nom : je retiens sa place")
            }
        }
        touch(if (act != null || !field && !long) acts.lastIndex else -1)
        if (moving >= 0 && !long) entered = moving to screen
        when {
            long -> if (piece != null) control.hold(piece) else finger(x, y, true)
            // Seul un vrai doigt ouvre toujours le clavier.
            wide || field || !piece.clickable && element?.interactive != true -> finger(x, y, false)
            else -> control.click(piece)
        }
    }

    /** L'ordre qui refera cet appui, ou null si rien ne le désigne. */
    private fun order(screen: Screen, element: Element, long: Boolean): Act? {
        if (screen.inPlayer(element)) return if (long) null else normalize(element.label).let { label -> PLAYER.firstOrNull { (words, _) -> words.matches(label) } }?.let { Act(it.second) }
        val act = actions.order(screen, element, many = true) ?: return null
        if (!long) return act
        return if (act.order.startsWith("clique sur «")) Act(act.order.replaceFirst("clique", "appuie longtemps"), row = act.row) else null
    }

    /** Une question que l'application ne posera pas à chaque fois : « Plus tard », « Tout accepter », ou « OK » dans une petite fenêtre. */
    private fun aside(window: Node, element: Element, screen: Screen): Boolean {
        val label = normalize(element.label)
        val small = screen.roots.size > 1 && window.box.area * 100 < control.resources.displayMetrics.let { it.widthPixels.toLong() * it.heightPixels } * 70
        return ASIDE.matches(label) || small && ANSWER.matches(label)
    }

    /** L'écran d'accueil : une icône ouvre une application, la barre de recherche se retrouve, le reste (dossiers, pages, widgets) n'est pas une étape. */
    private fun icon(screen: Screen, window: Node, x: Float, y: Float, long: Boolean) {
        if (!long && actions.isBar(screen, x.toInt(), y.toInt())) {
            note(Act(BAR, moved = true))
            finger(x, y, false)
            return
        }
        val app = if (long) null else screen.under(x.toInt(), y.toInt(), window)?.let(screen::element)?.let { actions.appCalled(it.label) }
        if (app == null || app.second == control.packageName) { trace = false; finger(x, y, long); return }
        if (Safety.isSensitivePackage(app.second)) return quit(End.BANK)
        note(Act(Recipes.quote("ouvre", app.first), moved = true))
        where = app.second
        scope.launch { try { actions.run(Command.OpenApp(app.first)) } catch (e: NotPossible) { tell(count, e.message.orEmpty()) } }
    }

    override fun drag(path: List<PointF>, ms: Long, still: Boolean) = safely { if (!over) seen?.let { drag(it, path, ms, still) } }

    private fun drag(screen: Screen, path: List<PointF>, ms: Long, still: Boolean) {
        touch(-1)
        val (from, to) = path.first() to path.last()
        val (window, app) = place(screen, from.x, from.y) ?: run { if (!over) scope.launch { control.replay(path, ms, still) }; return }
        scope.launch { control.replay(path, ms, still) }
        if (actions.isHome(app) || app == SYSTEM) return
        val size = control.resources.displayMetrics
        val (dx, dy) = to.x - from.x to to.y - from.y
        val order = if (abs(dx) > abs(dy)) {
            if (abs(dx) * 6 < size.widthPixels) return
            if (screen.under(from.x.toInt(), from.y.toInt(), window)?.type?.contains("SeekBar") == true) return tell(count, "Un curseur, je ne saurai pas le refaire. Pour le son, dis « Jarvis, volume à 80 ».")
            "glisse à ${if (dx < 0) "gauche" else "droite"} à hauteur ${(from.y * 100 / size.heightPixels).toInt()}"
        } else {
            if (abs(dy) * 20 < size.heightPixels) return
            val list = screen.scrollerAt(from.x.toInt(), from.y.toInt())
            when {
                list != null && !pages(list) -> if (dy < 0) Recipes.DOWN else Recipes.UP
                list != null -> if (dy < 0) "vidéo suivante" else "vidéo précédente"
                else -> if (dy < 0) "glisse vers le haut" else "glisse vers le bas"
            }
        }
        reach(app)
        visits += Visit(app, screen.texts, acts.size)
        note(Act(order))
    }

    /** Une vidéo ou une photo par page : c'est la suivante qu'il veut, pas un défilement. */
    private fun pages(list: Node): Boolean = "Pager" in list.type || "Scroll" !in list.type && "Web" !in list.type &&
        list.inside.filter { it.visible && !it.box.empty }.let { shown -> shown.size in 1..2 && shown.any { it.box.height * 10 >= list.box.height * 9 && it.box.width * 10 >= list.box.width * 9 } }

    // --- Où l'on est ---

    /** La fenêtre touchée et son application. Null si ce geste ne regarde pas la leçon : une notification, un appel, une autorisation d'Android, ou Jarvis lui-même. */
    private fun place(screen: Screen, x: Float, y: Float): Pair<Node, String>? {
        val under = control.touched(x.toInt(), y.toInt())
        if (under != null && under.type != AccessibilityWindowInfo.TYPE_APPLICATION && screen.packageName != SYSTEM) return null
        val window = screen.roots.firstOrNull { under != null && it.info.windowId == under.id } ?: screen.page.firstOrNull() ?: return null
        val app = window.info.packageName?.toString() ?: screen.packageName ?: return null
        if (Safety.isSensitivePackage(app)) { quit(End.BANK); return null }
        return if (app == control.packageName || "permissioncontroller" in app || "packageinstaller" in app) null else window to app
    }

    /** Il est arrivé dans [app] autrement que par les gestes retenus : il faudra l'ouvrir. */
    private fun reach(app: String) {
        if (app == where) return
        actions.opener(app)?.let { note(Act(it, moved = true)) }
        where = app
    }

    // --- Ce qui est retenu ---

    private val count get() = Recipes.steps(acts)

    private fun note(act: Act) = note(act, act.order)
    private fun note(act: Act, said: String) { acts += act; trace = true; report(said) }
    private fun report(text: String) = tell(count, text)

    /** Un ordre dit à voix haute pendant la leçon, et réussi, en fait partie. [from] : l'application où il a été dit, si c'est elle qu'il touche. */
    fun said(step: Step, from: String?) {
        busyAt = now()
        val command = step.command?.takeIf { it.repeats } ?: return
        written()
        if (from != null && command.dependsOnScreen && !actions.isHome(from) && from != SYSTEM && from != control.packageName) reach(from)
        note(Act(step.text, moved = true))
        if (command is Command.Volume) { sound = level(); soundAt = 0 }
        control.front()?.takeIf { it != SYSTEM && it != control.packageName && !actions.isHome(it) }?.let { where = it }
        touch(-1)
    }

    /** Il s'est trompé : on oublie tout et on reprend. */
    fun again() {
        acts.clear(); visits.clear(); reads.clear()
        typing = null; sent = null; last = null; page = null; seen = null; where = null; front = null
        trace = false; touched = false; moving = -1; nameless = 0
        sound = level(); soundAt = 0
        busyAt = now()
    }

    /** Les ordres qui referont ce qu'il a montré, ou null s'il n'a rien montré. */
    fun orders(): String? {
        safely {
            val screen = control.screen()
            listen(screen); written()
            arrive(screen, sure = true)
            val app = control.front()
            if (app != null && app != SYSTEM && app != control.packageName && !actions.isHome(app) && !Safety.isSensitivePackage(app)) reach(app)
        }
        return Recipes.shown(acts)?.also { remember() }
    }

    /** Retient où étaient les boutons et ce qu'ils font : dès la première fois, il ira droit au but. */
    private fun remember() {
        for (visit in visits) {
            val name = CLICK.matchEntire(acts.getOrNull(visit.at)?.order ?: continue)?.groupValues?.get(1) ?: continue
            val turns = acts.take(visit.at).takeLastWhile { it.order == Recipes.DOWN }.size
            actions.paths.shown(visit.app, name, visit.label ?: name, turns, stays = !acts[visit.at].moved && visit.at < acts.lastIndex)
        }
    }

    private companion object {
        const val TAG = "Jarvis"
        const val TICK_MS = 120L
        const val READ_MS = 480L
        const val QUIET_MS = 60_000L
        const val LONGEST_MS = 600_000L
        /** Le temps qu'une page met au plus à réagir à un appui. */
        const val REACT_MS = 3_000L
        const val CLOSING_MS = 400L
        /** Au-delà de cette part de l'écran, en pour cent, l'endroit touché compte plus que le nom. */
        const val WIDE = 35
        const val CARD_DIGITS = 12
        const val SYSTEM = "com.android.systemui"
        const val WRITE = "écris"
        const val BAR = "va sur la barre de recherche du téléphone"
        const val VOLUME = "volume à"
        const val MAYBE = "si besoin,"
        val CLICK = Regex("clique sur « (.+) »")
        val ASIDE = Regex(
            "(?:plus tard|pas maintenant|non merci|ignorer|passer(?: (?:l annonce|l annonces|la pub|la publicite|les annonces))?|fermer(?: (?:la pub|la publicite|la fenetre|l annonce))?|close|dismiss|not now|skip(?: ads?)?|no thanks|maybe later|" +
                "tout (?:accepter|refuser)|j accepte|accepter (?:et (?:continuer|fermer)|tout|les cookies)|refuser (?:tout|les cookies)|continuer sans accepter)",
        )
        val ANSWER = Regex("(?:ok|compris|j ai compris|c est compris|d accord|autoriser(?: .{0,40})?|ne pas autoriser|refuser|continuer|got it)")
        /** Dans la petite barre de lecture, les touches de musique valent mieux que l'écran. */
        val PLAYER = listOf(
            Regex("(?:mettre )?(?:la lecture |la musique )?(?:en )?pause(?: .{0,40})?|arreter la lecture") to "pause",
            Regex("(?:lecture|lire|play|reprendre)(?: .{0,40})?") to "lecture",
            Regex("(?:titre |piste |chanson |morceau )?suivante?|next(?: .{0,20})?|passer(?: au (?:titre )?suivant)?") to "chanson suivante",
            Regex("(?:titre |piste |chanson |morceau )?precedente?|previous(?: .{0,20})?") to "chanson précédente",
        )
    }
}
