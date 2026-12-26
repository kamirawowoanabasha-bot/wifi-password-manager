package com.jarvis.perso

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import androidx.core.content.edit
import com.jarvis.perso.core.Box
import com.jarvis.perso.core.Market
import com.jarvis.perso.core.Market.Page
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay

/**
 * Le Play Store : trouve une application et lance son téléchargement.
 * Il n'appuie que sur « Installer » : jamais sur un prix, ni sur un moyen de paiement, et il ne répond pas à la place de l'utilisateur quand on demande un mot de passe.
 */
class Store(
    private val context: Context,
    private val service: () -> PhoneControlService,
    private val finder: Finder,
    private val tell: (String, Boolean) -> Unit,
    private val confirm: suspend (String) -> Boolean,
    /** Le nom de cette application si elle est déjà sur le téléphone. */
    private val owned: (String) -> String?,
    private val launch: (Intent) -> Unit,
) {
    private val prefs = context.getSharedPreferences("magasin", Context.MODE_PRIVATE)
    private fun now() = PhoneControlService.now()

    /** Il fait ce qui était prévu, et il n'y a peut-être personne pour lui répondre. */
    var alone = false
    /** Personne n'attend devant l'écran : mieux vaut un peu tard que pas du tout. */
    private val patience get() = if (alone) 4 else 1

    // --- Quelle application ? ---

    /** Ce nom, tel qu'il a été entendu, désigne cette application : il l'a déjà vérifié. L'identifiant est vide si on ne le connaît pas. */
    private fun verified(name: String): Market.App? = prefs.getString(normalize(name), null)?.split('\n')?.let { Market.App(it[0], it.getOrElse(1) { "" }) }
    private fun keep(name: String, app: Market.App) { if (normalize(name).isNotEmpty()) prefs.edit { putString(normalize(name), "${app.title}\n${app.id}") } }

    /** L'application que désigne [name], si elle est connue. Mal entendu, un nom se vérifie. */
    private suspend fun resolve(name: String): Market.App? {
        verified(name)?.let { return it }
        val (app, score) = Market.known(name) ?: return null
        if (score < Market.SURE && !confirm("Tu parles bien de « ${app.title} » ?")) return null
        keep(name, app)
        return app
    }

    /** Son vrai nom, si Jarvis la connaît. */
    suspend fun identify(name: String): String = resolve(name)?.title ?: name

    private fun installed(app: Market.App?, name: String): String? =
        if (app != null && app.id.isNotEmpty() && runCatching { context.packageManager.getPackageInfo(app.id, 0) }.isSuccess) app.title else owned(app?.title ?: name)

    /** Télécharge [name], et renvoie ce qu'il faut dire. */
    suspend fun install(name: String): String {
        val app = resolve(name)
        var tries = 0
        while (true) {
            installed(app, name)?.let { return "$it est déjà sur ton téléphone." }
            connected(app?.title ?: name)
            try { return page(app, name) { title, wanted -> press(title, wanted, wait(title, wanted)) }.also { finder.elsewhere() } } catch (e: NotYet) {
                // À l'heure dite, personne n'est là pour le redemander : la box se rallume peut-être, ou le Play Store se met à jour.
                if (!alone || !e.soon || ++tries >= TRIES) throw e
                tell("${e.message} Je réessaie dans une minute", true)
                delay(RETRY_MS)
            }
        }
    }

    /**
     * Va voir dès maintenant l'application qu'il faudra télécharger plus tard : un nom mal compris, un prix ou un téléphone trop ancien, mieux vaut le savoir avant.
     * Renvoie son vrai nom. [NotYet] s'il n'a pas pu vérifier, [NotPossible] si elle ne pourra pas se télécharger.
     */
    suspend fun rehearse(name: String): String {
        val app = resolve(name)
        installed(app, name)?.let { throw NotPossible("$it est déjà sur ton téléphone : je n'ai rien à télécharger.") }
        connected(app?.title ?: name)
        return page(app, name) { title, wanted ->
            val sight = wait(title, wanted).sight
            when (sight?.page) {
                Page.READY -> title
                Page.OWNED -> throw NotPossible("$title est déjà sur ton téléphone : je n'ai rien à télécharger.")
                Page.COMING -> throw NotPossible("$title est déjà en train de se télécharger.")
                else -> refuse(sight, title)
            }
        }.also { finder.elsewhere() }
    }

    /** Au réveil du téléphone, le Wi-Fi met parfois quelques secondes à revenir. Et si la box s'éteint la nuit, elle ne se rallume peut-être qu'à cette heure-là. */
    private suspend fun connected(title: String) {
        val network = context.getSystemService(ConnectivityManager::class.java)
        val start = now()
        var said = false
        while (network.getNetworkCapabilities(network.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true) {
            if (now() - start > if (alone) NETWORK_MS else 3_000) throw NotYet("Je n'ai pas Internet : je ne peux pas télécharger $title pour l'instant.")
            if (!said && now() - start > 3_000) { said = true; tell("J'attends Internet pour télécharger $title", true) }
            delay(500)
        }
    }

    /** Ouvre la page de l'application, puis fait [there]. */
    private suspend fun page(app: Market.App?, name: String, there: suspend (String, Wanted) -> String): String {
        if (app != null && app.id.isNotEmpty()) {
            tell("J'ouvre ${app.title} sur le Play Store", true)
            open("market://details?id=${app.id}")
            try { return there(app.title, Wanted(app.title, exact = true)) } catch (_: Gone) { /* Elle a changé d'adresse : on la cherche par son nom. */ }
        }
        val title = search(app?.title ?: name)
        return try { there(title, Wanted(title, exact = true)) } catch (e: Gone) { throw NotPossible(e.why) }
    }

    private fun open(address: String) = try {
        // Sans la page où on l'avait laissé : elle a peut-être un bouton « Installer », pour une autre application.
        launch(Intent(Intent.ACTION_VIEW, Uri.parse(address)).setPackage(PLAY).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK))
    } catch (_: ActivityNotFoundException) {
        throw NotPossible("Je ne trouve pas le Play Store sur ton téléphone.")
    }

    // --- Chercher ---

    /** Cherche [name], ouvre la page de celle qui porte ce nom, et renvoie son vrai titre. */
    private suspend fun search(name: String): String {
        tell("Je cherche « $name » sur le Play Store", true)
        open("market://search?q=${Uri.encode(name)}&c=apps")
        val wanted = Wanted(name, exact = true)
        var near = emptyList<Pair<Element, Double>>()
        val screen = finder.watch("les résultats du Play Store", SEARCH_MS * patience, reactMs = REACT_MS, emptyMs = EMPTY_MS * patience, trust = false) { screen, calm ->
            if (screen.packageName != PLAY) return@watch null
            // Tout en haut, la barre de recherche montre ce qu'il vient d'écrire.
            near = screen.elements.filter { !it.field && !bar(it, screen) && it.box.bottom * 100 <= screen.height * 97 }
                .map { it to wanted.note(titleOf(it)) }.filter { it.second >= NEAR }.sortedByDescending { it.second }
            if (near.isEmpty() && calm >= SETTLED_MS) Market.read(lines(ordered(screen)), pressed = false)?.takeIf { it.page in TROUBLE }?.let { refuse(it, name) }
            screen.takeIf { (near.firstOrNull()?.second ?: 0.0) >= CLOSE || calm >= 2_500 }
        }
        val (row, score) = near.firstOrNull() ?: throw if (screen == null) NotYet("Le Play Store ne répond pas.", soon = true) else NotPossible("Je ne trouve pas « $name » sur le Play Store. Écris-moi son nom exact dans la discussion.")
        val title = titleOf(row)
        val same = normalize(title) == normalize(name) || normalize(title.split(HEAD).first()) == normalize(name)
        if (!(score >= CLOSE && (alone || same)) && !confirm("J'ai trouvé « $title ». C'est bien ça ?")) throw NotPossible("D'accord, je ne télécharge rien. Écris-moi son nom exact dans la discussion.")
        enter(screen ?: service().screen(), row, title, name)
        // La prochaine fois, il saura de laquelle on parle.
        keep(name, Market.App(title, ""))
        return title
    }

    private fun bar(element: Element, screen: Screen) = element.box.bottom * 100 <= screen.height * 12

    /** Le nom de l'application : ce que le Play Store écrit d'abord sur une ligne, avant son éditeur, sa note… */
    private fun titleOf(element: Element): String {
        fun first(node: Node): String? = (node.info.text?.takeIf { it.isNotBlank() } ?: node.info.contentDescription?.takeIf { it.isNotBlank() })?.toString() ?: node.inside.filter { it.visible }.firstNotNullOfOrNull(::first)
        return (first(element.piece) ?: element.label).trim().replace(KIND, "").lineSequence().first().substringBefore(" · ").trim().take(80)
    }

    /** Appuie sur [row], et attend sa page. */
    private suspend fun enter(from: Screen, row: Element, title: String, query: String) {
        val wanted = Wanted(title, exact = true)
        val asked = normalize(query)
        for (way in 0..1) {
            finder.moving(from)
            val sent = if (way == 0) service().click(row) else service().touch(row.box)
            val start = now()
            while (sent && now() - start < ENTER_MS * patience) {
                delay(LOOK_MS)
                val screen = service().screen()
                // Une autre page, qui parle bien de la même application. Sur celle des résultats, ce qu'il a cherché reste écrit en haut.
                val results = screen.elements.any { bar(it, screen) && asked in normalize(it.label) }
                if (screen.packageName == PLAY && screen.differs(from.texts) && !results && named(screen, wanted) >= 0) { finder.elsewhere(); return }
            }
        }
        throw NotPossible("J'ai trouvé « $title », mais sa page ne s'ouvre pas.")
    }

    // --- La page de l'application ---

    /** Le Play Store n'a pas cette page, ou la refuse. */
    private class Gone(val why: String) : Exception()

    /** Ce que montre la page. [named] : le nom de l'application y est écrit. [press] appuie sur ce que désigne [sight], avec un vrai doigt ou non. */
    private class View(val sight: Market.Sight?, val named: Boolean, val press: (finger: Boolean) -> Boolean)

    private fun ordered(screen: Screen) = screen.elements.sortedBy { it.box.top }
    private fun lines(elements: List<Element>) = elements.map { Market.Line(it.label, it.interactive && it.node.isEnabled, "coché" in it.states || "sélectionné" in it.states, it.field) }
    /** Où est écrit son nom, de haut en bas, ou -1. */
    private fun named(screen: Screen, wanted: Wanted) = ordered(screen).indexOfFirst { !it.field && wanted.note(titleOf(it)) >= CLOSE }

    /** Ce que la page dit à Android. */
    private fun told(screen: Screen, wanted: Wanted, pressed: Boolean): View {
        if (screen.packageName != PLAY && !(pressed && screen.packageName in GOOGLE)) return View(null, false) { false }
        fun view(all: List<Element>, sight: Market.Sight?, named: Boolean) = View(sight, named) { finger -> all[sight!!.at].let { if (finger) service().touch(it.box) else service().click(it) } }
        // Une petite fenêtre posée par-dessus : c'est à elle qu'il faut répondre.
        val windows = screen.roots.filter { root -> root.info.packageName?.toString().let { it == PLAY || it in GOOGLE } }
        if (windows.size > 1) {
            val front = windows.first().flat().toSet()
            val all = ordered(screen).filter { it.piece in front }
            return view(all, Market.read(lines(all), pressed, asks = true), named = false)
        }
        val all = ordered(screen)
        val title = named(screen, wanted)
        val to = if (title < 0) all.size else reach(all.map { it.box }, title, screen.height)
        return view(all, Market.read(lines(all), pressed, from = title, to = to), named = title >= 0)
    }

    /** Le grand bouton n'est jamais loin sous le nom de l'application : il commence avant cette ligne-là. */
    private fun reach(boxes: List<Box>, title: Int, height: Int) = boxes.indexOfFirst { it.top > boxes[title].top + height * 2 / 5 }.let { if (it < 0) boxes.size else it }

    /** Ce qui est écrit sur l'image de l'écran, quand la page ne dit rien de son bouton à Android. */
    private suspend fun drawn(wanted: Wanted, pressed: Boolean, named: Boolean): View {
        val prints = Reader.read(service()).sortedBy { it.box.top }
        val title = prints.indexOfFirst { wanted.note(it.text) >= CLOSE }
        val to = if (title < 0) prints.size else reach(prints.map { it.box }, title, service().resources.displayMetrics.heightPixels)
        val sight = Market.read(prints.map { Market.Line(it.text, button = true) }, pressed, from = title, to = to)
        return View(sight, named || title >= 0) { service().touch(prints[sight!!.at].box) }
    }

    /** Attend que la page dise si l'application peut se télécharger. */
    private suspend fun wait(title: String, wanted: Wanted): View {
        var reads = 0
        var helped = 0
        var named = false
        var there = false
        return finder.watch("la page de $title", PAGE_MS * patience, reactMs = REACT_MS, emptyMs = EMPTY_MS * patience, trust = false) { screen, calm ->
            if (screen.packageName != PLAY) return@watch null
            var view = told(screen, wanted, pressed = false)
            named = named || view.named
            there = there || !screen.blank
            if (view.sight == null && calm >= 2_000 && helped < 2 && finder.nudge(screen)) { helped++; return@watch null }
            if (view.sight == null && calm >= 2_500 && reads < 3) { reads++; view = drawn(wanted, pressed = false, view.named) }
            val page = view.sight?.page
            view.takeIf { page != null && (page in TROUBLE || view.named) && (page == Page.READY || calm >= SETTLED_MS) }
        } ?: throw if (named) NotYet("Je suis sur la page de $title, mais je ne vois pas de bouton « Installer ».", soon = true)
        else if (there) Gone("Je ne reconnais pas la page de $title dans le Play Store.") else NotYet("La page de $title ne s'ouvre pas dans le Play Store.", soon = true)
    }

    /** Appuie sur « Installer », répond « Ignorer » à ce qui n'est pas nécessaire, et vérifie que le téléchargement a bien commencé. */
    private suspend fun press(title: String, wanted: Wanted, first: View): String {
        var view = first
        var mark = 0
        var still = now()
        var presses = 0
        var pressedAt = now()
        var asides = 0
        var wifi = false
        var coming = 0L
        var readAt = 0L
        while (true) {
            val time = now()
            val sight = view.sight
            if (sight?.page != Page.COMING) coming = 0
            when (sight?.page) {
                Page.READY -> if (presses == 0 || view.named && presses < 3 && time - pressedAt > AGAIN_MS) {
                    tell("J'appuie sur « Installer »", true)
                    // Si l'application n'a pas voulu de l'appui d'Android, un vrai doigt fait parfois mieux.
                    view.press(presses > 0)
                    presses++
                    pressedAt = now()
                }
                Page.COMING -> when {
                    presses == 0 -> return "$title est déjà en train de se télécharger."
                    coming == 0L -> coming = time
                    // Un téléphone plein ne se dit qu'une seconde ou deux plus tard.
                    time - coming >= COMING_MS -> return if (wifi) "$title attend le Wi-Fi : le téléchargement commencera tout seul dès que tu seras connecté." else "C'est parti, $title se télécharge."
                }
                Page.OWNED -> return if (presses > 0) "$title est installé." else "$title est déjà sur ton téléphone."
                Page.ASIDE, Page.WIFI -> if (asides < 6 && time - pressedAt > ASIDE_MS) {
                    view.press(false)
                    wifi = wifi || sight.page == Page.WIFI
                    asides++
                    pressedAt = now()
                }
                null -> Unit
                else -> if (presses == 0 || time - still >= SETTLED_MS) refuse(sight, title)
            }
            if (now() - pressedAt > STARTING_MS * patience) throw NotPossible("J'ai appuyé sur « Installer », mais je ne vois pas $title se télécharger. La page est ouverte : appuie dessus toi-même.")
            delay(LOOK_MS)
            val screen = service().screen()
            if (screen.signature != mark) { mark = screen.signature; still = now() }
            view = told(screen, wanted, pressed = true)
            // Si le bouton n'existe que sur l'image, ce qui le remplace aussi.
            if (view.sight == null && now() - still >= 2_000 && now() - readAt > READ_MS) { readAt = now(); view = drawn(wanted, pressed = true, view.named) }
        }
    }

    private fun refuse(sight: Market.Sight?, title: String): Nothing = when (sight?.page) {
        Page.PAID -> throw NotPossible("$title est payant, ${sight.detail} : je n'achète rien à ta place.")
        Page.SOON -> throw NotYet("$title n'est pas encore sorti : on peut seulement s'y inscrire.")
        Page.REFUSED -> throw Gone("Le Play Store ne me laisse pas télécharger $title. Il dit : « ${sight.detail} »")
        Page.OFFLINE -> throw NotYet("Le Play Store n'a pas Internet : je ne peux pas télécharger $title pour l'instant.", soon = true)
        Page.ACCOUNT -> throw NotYet("Le Play Store demande que tu te connectes à ton compte Google.")
        Page.FULL -> throw NotPossible("Il n'y a plus assez de place sur ton téléphone pour $title. Libère de l'espace, puis redis-le-moi.")
        Page.SECRET -> throw NotPossible("Le Play Store te demande de confirmer toi-même pour $title. La page est ouverte.")
        else -> throw NotPossible("Je n'arrive pas à télécharger $title.")
    }

    companion object {
        const val PLAY = "com.android.vending"
        /** Une question du compte Google peut s'ouvrir par-dessus le Play Store. */
        private val GOOGLE = setOf("com.google.android.gms", "com.google.android.gsf")
        /** Ce que dit le Play Store quand il n'a pas de page à montrer. */
        private val TROUBLE = setOf(Page.OFFLINE, Page.ACCOUNT, Page.REFUSED)
        /** « Discord - Discute et joue », « Shazam : trouve la musique » : le nom, puis ce que l'éditeur ajoute. */
        /** « Application : Discord », pour ceux qui écoutent leur écran. */
        private val KIND = Regex("^(?:application|appli|app|jeu|game) ?: ", RegexOption.IGNORE_CASE)
        private val HEAD = Regex("\\s[-–—|]\\s|\\s?[:,(]\\s?|\\s?®")
        private const val LOOK_MS = 250L
        private const val SETTLED_MS = 1_200L
        /** Le temps qu'on laisse au Play Store pour quitter la page où il était. */
        private const val REACT_MS = 5_000L
        private const val AGAIN_MS = 5_000L
        private const val ASIDE_MS = 1_500L
        private const val COMING_MS = 2_500L
        private const val READ_MS = 3_000L
        private const val ENTER_MS = 7_000L
        private const val PAGE_MS = 30_000L
        private const val SEARCH_MS = 30_000L
        private const val STARTING_MS = 20_000L
        /** Un écran qui reste vide. */
        private const val EMPTY_MS = 12_000L
        private const val NETWORK_MS = 15 * 60_000L
        private const val RETRY_MS = 60_000L
        private const val TRIES = 5
        /** Un titre assez proche pour être celui que l'on cherche, et un autre qui mérite qu'on pose la question. */
        private const val CLOSE = 0.88
        private const val NEAR = 0.66
    }
}
