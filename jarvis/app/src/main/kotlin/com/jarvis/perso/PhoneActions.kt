package com.jarvis.perso

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.view.KeyEvent
import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Channel
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Detours
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.Labels
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.Match
import com.jarvis.perso.core.Media
import com.jarvis.perso.core.Moment
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Nearest
import com.jarvis.perso.core.Numbers
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Safety
import com.jarvis.perso.core.SettingsPage
import com.jarvis.perso.core.Step
import com.jarvis.perso.core.Thing
import com.jarvis.perso.core.Utterance
import com.jarvis.perso.core.VolumeFader
import com.jarvis.perso.core.leads
import com.jarvis.perso.core.normalize
import com.jarvis.perso.core.standsAlone
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import android.provider.Settings as AndroidSettings

/** Action impossible, avec l'explication à dire. [aiMayHelp] : l'IA peut tenter autrement. */
open class NotPossible(message: String, val aiMayHelp: Boolean = false) : Exception(message)
/** Pas maintenant, mais ça marchera peut-être plus tard. [soon] : peut-être même dans une minute. */
class NotYet(message: String, val soon: Boolean = false) : NotPossible(message)

class PhoneActions(
    private val context: Context,
    /** Raconte ce qu'il cherche à l'écran. Le booléen dit si cela mérite de rester dans la discussion. */
    tell: (String, Boolean) -> Unit = { _, _ -> },
    private val confirm: suspend (String) -> Boolean,
) {
    private data class App(val label: String, val packageName: String)
    private data class Contact(val name: String, val number: String)

    private val settings = Settings(context)
    private val reminders = Reminders(context)

    private val control: PhoneControlService
        get() = PhoneControlService.instance
            ?: throw NotPossible(KeepAlive.controlProblem(context))

    /** Où étaient les boutons la dernière fois. */
    val paths = Paths(context)
    private val finder = Finder({ control }, tell, confirm, paths, ::restart)
    private val music by lazy { Music(finder, bars, paths, tell, confirm) { query, field -> ask(query, field) } }
    private val player = Player({ control }, finder, tell)
    val store = Store(context, { control }, finder, tell, confirm, owned = { name -> listApps().firstOrNull { normalize(it.label) == normalize(name) }?.label }) { launch(it) }
    private val bars = SearchBars({ control }, finder, settings, ::isHome) { runCatching { launch(Intent(SearchManager.INTENT_ACTION_GLOBAL_SEARCH)) }.isSuccess }
    /** L'ordre précédent a ouvert une recherche : ce qu'on y écrit remplace l'ancienne. */
    private var searching = false

    /**
     * Renvoie la phrase à dire, ou une chaîne vide si l'action se voit d'elle-même.
     * [patient] : cet ordre en suit d'autres, la page peut encore charger. [careful] : ordre appris et non dicté, un bouton qui engage demande l'accord.
     */
    suspend fun run(command: Command, patient: Boolean = false, careful: Boolean = false): String {
        if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked && !allowedWhenLocked(command))
            throw NotPossible("Ton téléphone est verrouillé. Déverrouille-le d'abord.")
        val approve: suspend (String) -> Boolean = { label -> !careful || approved(label) }
        if (!patient) finder.begin()
        val fresh = searching
        searching = command is Command.SearchBar
        return when (command) {
            is Command.OpenApp -> openApp(command.name, patient, command.inside, approve)
            is Command.Call -> call(command.contact)
            is Command.SendMessage -> message(command)
            is Command.Torch -> torch(command.on)
            is Command.Volume -> volume(command)
            is Command.Alarm -> alarm(command)
            is Command.Timer -> timer(command.seconds)
            is Command.MediaControl -> media(command.action)
            is Command.PlayOn -> play(command)
            is Command.WebSearch -> look(command.query, patient)
            is Command.Navigate -> navigate(command)
            is Command.OpenSettings -> settings(command.page)
            is Command.Scroll -> control.screen().let {
                finder.moving(it, takes = if (it.scroller == null) SWIPE_MS else SCROLL_MS)
                if (command.end && it.scroller != null) { finder.toEnd(down = command.direction == Direction.DOWN, it); "" } else done(control.scroll(command.direction, it), "Je n'arrive pas à faire défiler ici.")
            }
            is Command.ScrollTo -> if (player.sung(control.screen())) verse(command.label, press = false) else finder.reveal(command.label, patient)
            is Command.OpenPlayer -> song(command, patient, careful)
            is Command.Lyrics -> lyrics(command, patient, careful)
            is Command.Swipe -> { finder.moving(control.screen(), takes = SWIPE_MS); done(control.swipe(command.direction, command.at), "Je n'arrive pas à glisser ici.") }
            is Command.Click -> when {
                // Il a montré lui-même quoi répondre aux cookies : inutile de lui redemander à chaque fois.
                command.maybe -> finder.maybe(command.label) { label -> COOKIES.matches(normalize(label)) || approve(label) }
                command.nth > 1 -> finder.click(command.label, command.nth, patient, approve)
                else -> press(command, patient, approve)
            }
            is Command.Touch -> touch(command, approve)
            is Command.Pick -> pick(command, patient, approve)
            Command.Enter -> enter(careful, patient)
            is Command.SearchBar -> { bar(command.phone, patient); "" }
            is Command.SearchHere -> searchHere(command.query, command.phone, patient)
            is Command.Teach -> teach(command)
            is Command.TypeText -> write(command.text, patient, whole = command.whole || fresh)
            is Command.Remind -> remind(command)
            Command.ReadReminders -> planned()
            Command.CancelReminders -> cancelReminders()
            is Command.CancelLater -> cancelLater(command.at)
            is Command.Install -> store.install(command.app)
            Command.Time -> LocalDateTime.now().let { "Il est ${it.hour} heure${if (it.hour > 1) "s" else ""}${if (it.minute == 0) "" else " ${it.minute}"}." }
            Command.Date -> "Nous sommes le ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE))}."
            Command.Battery -> battery()
            Command.Home -> control.front().let { front -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME).also { finder.launched(launcher(), front) } }
            Command.Back -> away(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Command.Recents -> away(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)
            Command.QuickSettings -> away(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            Command.Lock -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            Command.Screenshot -> { global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT); "Capture faite." }
            Command.ReadNotifications -> notifications()
            Command.ReadScreen -> readScreen()
            Command.TakePhoto -> takePhoto()
            Command.AnswerCall -> answerCall()
            Command.HangUp -> hangUp()
            Command.Greeting -> "Oui, je suis là. Qu'est-ce que je peux faire pour toi ?"
            Command.Help -> "Tu peux me dire par exemple : ouvre YouTube, appelle Maman, envoie un message WhatsApp à Karim, mets un réveil à sept heures, " +
                "rappelle-moi dans dix minutes de sortir le plat, monte le volume, lis mes notifications, ou plusieurs choses d'affilée : ouvre TikTok, scrolle trois fois et ouvre Snapchat. Tu peux aussi me dire : retiens que, puis ce que je dois savoir. Tout est dans l'application, page Aide."
            is Command.Gestures, Command.CameraOff, is Command.Look, Command.Stop, Command.Sleep, Command.Again,
            is Command.Remember, Command.Recall, is Command.Forget, Command.Keep, is Command.AskAi, is Command.Routine, is Command.Show, is Command.Later -> error("Géré par JarvisService")
        }
    }

    /** Un endroit sans nom. Si un bouton s'y trouve aujourd'hui, son nom compte pour savoir s'il faut demander l'accord. */
    private suspend fun touch(command: Command.Touch, approve: suspend (String) -> Boolean): String {
        val screen = control.screen()
        val size = context.resources.displayMetrics
        val (x, y) = (size.widthPixels * command.x / 100).coerceIn(1, size.widthPixels - 1) to (size.heightPixels * command.y / 100).coerceIn(1, size.heightPixels - 1)
        val there = screen.page.firstNotNullOfOrNull { screen.under(x, y, it) }?.let(screen::element)
        if (!approve(there?.label.orEmpty())) throw NotPossible("D'accord, je n'appuie pas.")
        finder.moving(screen)
        return done(control.finger(x.toFloat(), y.toFloat()), "Je n'arrive pas à toucher cet endroit.")
    }

    /** Appuie sur un nom. Un album ou une playlist se cherche aussi dans la bibliothèque de l'application de musique, et avec sa recherche. */
    private suspend fun press(command: Command.Click, patient: Boolean, approve: suspend (String) -> Boolean): String {
        val label = command.label
        val plain = command.on == null && !command.long
        // « Clique sur Spotify » : ouvrir l'application vaut mieux que chercher son icône, à moins que ces mots soient un bouton de la page.
        val front = finder.front()
        val app = if (plain && !command.exact) appNamed(label) else null
        /** « Messages » ou « Musique » peut aussi bien être un bouton, un peu plus bas. */
        val known = app != null && !COMMON.matches(normalize(app))
        if (app != null && (isHome(front) || front == context.packageName || known && !patient && finder.spot(label) == null)) { openApp(app, patient); return "" }
        if (plain && front in MUSIC && !finder.atStart) sounding(label, patient)?.let { return it }
        return try {
            if (!plain || front !in MUSIC || !Labels.isTitle(label, command.exact)) finder.click(label, command.exact, patient, command.on, command.long, approve)
            else music.click(label, command.exact, front!!, apps().firstOrNull { it.packageName == front }?.label ?: "l'application", approve)
        } catch (e: NotPossible) { if (!known || !e.aiMayHelp) throw e; openApp(app); "" }
    }

    // --- Le son en cours ---

    /** Dans la musique, un nom désigne parfois le son qui passe, ou une phrase de ses paroles. Null si ce n'est qu'un bouton ou une ligne de liste. */
    private suspend fun sounding(label: String, patient: Boolean): String? {
        if (WORDS.matches(normalize(label))) return try { player.lyrics(patient); "" } catch (_: NotPossible) { null }
        if (patient || Labels.isButton(label) || Labels.kindOf(label).let { it != null && it != Thing.SONG }) return null
        val screen = control.screen()
        if (player.sung(screen)) return if (player.line(label)) "" else null
        // Appuyer encore sur le son qui passe le ferait repartir du début : ce qu'il veut, c'est rentrer dedans.
        if (!Labels.namesFor(label).any { player.plays(screen, it) }) return null
        player.open(null, patient = false)
        return ""
    }

    /** L'application ouverte joue de la musique : on la connaît, ou elle montre un son en cours. */
    private fun musical(): Boolean = finder.front() in MUSIC || PhoneControlService.instance?.screen()?.let { it.packageName == finder.front() && (it.playerBar != null || it.playing) } == true

    /** Nulle part où un son pourrait s'afficher : l'écran d'accueil, ou Jarvis lui-même. */
    private fun nowhere(): Boolean = finder.front().let { it == null || isHome(it) || it == context.packageName }

    /** Voir [Player.opened]. */
    fun opened(before: Screen, after: Screen): String? = player.opened(before, after)

    /** Le son en cours et ses paroles : il sait y aller tout seul, mieux qu'avec un geste retenu avant de l'avoir appris. */
    fun masters(command: Command?): Boolean = (command is Command.OpenPlayer || command is Command.Lyrics) && (nowhere() || musical())

    /** « Rentre dans le son » : celui que montre la barre du bas. */
    private suspend fun song(command: Command.OpenPlayer, patient: Boolean, careful: Boolean): String {
        if (musical()) { player.open(command.song, patient); return "" }
        // « Clique sur Karim, rentre dedans » : on y est déjà.
        if (command.song != null) return ""
        val other = command.or
        // Sur l'écran d'accueil, « clique sur le son » ne peut être que celui de la musique.
        if (other != null && !(nowhere() && other is Command.Click && SOUND.containsMatchIn(normalize(other.label)) && finder.spot(other.label) == null)) return run(other, patient, careful)
        if (other == null && !nowhere()) control.screen().let { screen ->
            // Sous une vidéo, le son est un bouton.
            screen.elements.firstOrNull { it.interactive && it.node.isEnabled && SOUND_BUTTON.containsMatchIn(normalize(it.label)) }?.let { if (finder.press(Finder.Hit(screen, it, 1.0))) return "" }
        }
        openMusic(patient)
        player.open(null, patient = true)
        return ""
    }

    /** « Mets les paroles », « clique sur la parole … ». */
    private suspend fun lyrics(command: Command.Lyrics, patient: Boolean, careful: Boolean): String {
        val line = command.line
        val screen = control.screen()
        val ready = musical() || player.sung(screen)
        // « La phrase … » est peut-être dans une conversation, et « paroles » un bouton d'une autre application.
        if (!ready && !nowhere()) {
            command.or?.let { return run(it, patient, careful) }
            if (line != null && player.line(line, here = true)) return ""
            if (line == null) player.door(screen)?.let { if (finder.press(Finder.Hit(screen, it, 1.0))) return "" }
        }
        if (!ready) openMusic(patient)
        player.lyrics(patient || !ready)
        return if (line == null) "" else verse(line)
    }

    private suspend fun verse(line: String, press: Boolean = true): String =
        if (player.line(line, press)) "" else throw NotPossible("Je ne trouve pas « $line » dans les paroles.", aiMayHelp = true)

    private fun done(ok: Boolean, failure: String): String = if (ok) "" else throw NotPossible(failure, aiMayHelp = true)

    private fun global(action: Int): String = done(control.performGlobalAction(action), "Android n'a pas voulu faire cette action.")

    /** Une action d'Android qui change ce qui est à l'écran. */
    private fun away(action: Int): String { finder.moving(control.screen()); return global(action) }

    // --- Applications ---

    /** Leurs noms, gardés : aller les lire dans chaque application prend du temps. Une mise à jour, ou une autre langue, les fait relire. */
    private val labels = ConcurrentHashMap<String, String>()
    @Volatile private var installed: Pair<Long, List<App>>? = null
    private fun apps(): List<App> {
        installed?.let { (at, list) -> if (PhoneControlService.now() - at in 0..LISTED_MS) return list }
        return listApps().also { installed = PhoneControlService.now() to it }
    }

    private fun listApps(): List<App> {
        val pm = context.packageManager
        val language = context.resources.configuration.locales.toLanguageTags()
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0)).map {
            val info = it.activityInfo
            App(labels.getOrPut("$language|${info.packageName}/${info.name}|${info.applicationInfo?.sourceDir}") { it.loadLabel(pm).toString() }, info.packageName)
        }.also { list -> Nearest.apps = list.map(App::label) }
    }

    /** Lit d'avance le nom des applications, et prépare la compréhension : la première demande n'aura pas à attendre. */
    fun warmUp() { runCatching { apps(); CommandParser.plan("une phrase que personne ne dit"); Nearest.warmUp() } }

    /** « Mon profil sur TikTok » : ce qu'on y veut, et l'application, si elle est installée. */
    private fun within(name: String): Pair<String, App>? {
        val u = Utterance(name)
        val found = Regex("^(.+) (?:sur|dans) (?:l |le |la |les |mon |ma )?(?:application |appli |app )?(.+)$").find(u.norm) ?: return null
        val app = find(found.groupValues[2])?.takeIf { it.score >= NameMatcher.SURE } ?: return null
        return u.originalOf(found.groups[1]!!.range) to app.item
    }

    /** [name] est celui d'une application installée. */
    fun hasApp(name: String): Boolean = name == CommandParser.MUSIC || ALIASES[normalize(name)] == "camera" || MAIL.matches(normalize(name)) || (find(name)?.score ?: 0.0) >= NameMatcher.SURE

    /** Le nom exact de l'application que désigne ce texte, ou null s'il peut vouloir dire autre chose : chercher « photo » n'est pas ouvrir l'appareil photo. */
    private fun appNamed(text: String): String? = if (ALIASES[normalize(text)] == "camera") null else find(text)?.takeIf { it.score >= NameMatcher.SURE }?.item?.label

    /**
     * Les mêmes ordres, sans passer par la barre de recherche du téléphone quand elle ne sert qu'à ouvrir une application.
     * [routine] : dits d'avance, ils partent de l'écran d'accueil où que l'on soit. [shown] : ils ont été montrés, en commençant par là.
     */
    fun direct(plan: List<Step>, routine: Boolean = false, shown: Boolean = false): List<Step> {
        if (plan.none { it.command is Command.SearchBar || it.command is Command.SearchHere || it.command is Command.TypeText || it.command == Command.Enter }) return plan
        val first = plan.indexOfFirst { it.command?.standsAlone != true }
        // La 2.2 ne notait pas l'appui sur la barre : la leçon commence alors par ce qui y est écrit.
        val steps = if (shown && plan.getOrNull(first)?.command is Command.TypeText) plan.take(first) + Step("va sur la barre de recherche du téléphone", Command.SearchBar(phone = true)) + plan.drop(first) else plan
        val control = PhoneControlService.instance ?: return steps
        val front = control.front()
        val own = isHome(front) || front == context.packageName
        val start = shown || own || when (plan.getOrNull(first)?.command) {
            is Command.TypeText -> false
            is Command.SearchBar, is Command.SearchHere -> routine || bars.here(control.screen()) == null
            else -> routine
        }
        return Detours.direct(steps, start, ::appNamed)
    }

    /** Sur l'écran d'accueil, cet endroit est sa barre de recherche. */
    fun isBar(screen: Screen, x: Int, y: Int): Boolean = bars.at(screen, x, y)

    /** L'écran d'accueil, où les boutons sont des applications. */
    fun isHome(app: String?): Boolean {
        if (app == null) return false
        // Certaines marques cachent le leur aux autres applications.
        return launcher()?.let { it == app } ?: LAUNCHER.containsMatchIn(app)
    }

    private fun launcher(): String? =
        context.packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo?.packageName?.takeIf { it != "android" }

    /** L'ordre qui referait plus tard cet appui, ou null si aucun nom ne désigne ce bouton à coup sûr. [many] : on peut dire « le 2e », parmi plusieurs du même nom. */
    fun order(screen: Screen, element: Element, many: Boolean = false): Act? = sound(screen, element) ?: finder.order(screen, element, many)

    /** Le même, s'il touche au son en cours : sa barre, ses paroles, ou l'une de leurs lignes. */
    fun sound(screen: Screen, element: Element): Act? = player.order(screen, element)

    /** Pendant une leçon : une application s'ouvre à sa première page, et non là où on l'avait laissée. Sinon, on montrerait un chemin qui commence au milieu. */
    var fresh = false

    /** Les ordres qui suivent viennent d'une routine, ou de ce qu'il a appris : ils ont déjà marché. */
    var known: Boolean by finder::known

    private fun restart(id: String): Boolean {
        val intent = context.packageManager.getLaunchIntentForPackage(id) ?: return false
        return runCatching { launch(intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)) }.isSuccess
    }

    /** L'application que désigne cette icône de l'écran d'accueil : son nom et son identifiant. */
    fun appCalled(label: String): Pair<String, String>? = Recipes.names(label).firstNotNullOfOrNull { name -> find(name)?.takeIf { it.score >= NameMatcher.SURE } }?.item?.let { it.label to it.packageName }

    /** L'ordre qui ouvrira [id], ou null si cette application n'a pas d'icône. */
    fun opener(id: String): String? {
        if (id == SYSTEM) return "réglages rapides"
        val app = apps().firstOrNull { it.packageName == id } ?: return null
        // Deux applications « Messages » : celle qu'il a montrée devient la bonne.
        if (find(app.label)?.item?.packageName != id) settings.teachApp(app.label, id)
        return Recipes.quote("ouvre", app.label)
    }

    private fun find(name: String): Match<App>? {
        val known = apps()
        settings.taughtApp(name)?.let { taught -> known.firstOrNull { it.packageName == taught }?.let { return Match(it, 1.0) } }
        fun best(wanted: String, min: Double) = NameMatcher.rank(ALIASES[normalize(wanted)] ?: wanted, known, min) { it.label }.firstOrNull()
        best(name, 0.7)?.let { return it }
        // « Discord Swron » : la fin de la phrase s'est parfois collée au nom.
        val words = name.trim().split(' ')
        return (words.size - 1 downTo 1).firstNotNullOfOrNull { best(words.take(it).joinToString(" "), 0.8) }?.let { Match(it.item, 0.8) }
    }

    /** Ouvre l'application [name], ou l'endroit qui porte ce nom à l'écran : « va dans la bibliothèque », « ouvre Akimbo ». */
    suspend fun openApp(name: String, patient: Boolean = false, inside: Boolean = false, approve: suspend (String) -> Boolean = { true }): String {
        if (name == CommandParser.MUSIC) return openMusic(patient)
        val wanted = normalize(name)
        val app = find(name)
        if (settings.taughtApp(name) == null) {
            if (ALIASES[wanted] == "camera") { launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); return "J'ouvre l'appareil photo." }
            if (app == null && MAIL.matches(wanted)) { launchFirst(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)); return "J'ouvre tes mails." }
        }
        if (app != null && app.score >= NameMatcher.SURE) return open(app.item, patient)
        // « Ouvre mon profil sur TikTok » : l'application d'abord, l'endroit ensuite.
        within(name)?.let { (place, holder) -> open(holder, patient); return press(Command.Click(place), patient = true, approve) }
        val seeing = PhoneControlService.instance != null
        // « Ouvre l'album Destin », dans une application de musique.
        if (seeing && Labels.kindOf(name) != null && finder.front() in MUSIC) return press(Command.Click(name), patient, approve)
        if (seeing) (if (patient) finder.glimpse(name) else finder.spot(name))?.let { hit ->
            if (!approve(hit.element.label)) throw NotPossible("D'accord, je n'appuie pas.")
            return done(finder.enter(hit, name), "Je n'arrive pas à appuyer sur « $name ».")
        }
        if (app != null) return open(app.item, patient)
        if (seeing && inside) try { return finder.click(name, patient = patient, approve = approve) } catch (_: NotPossible) { /* Peut-être une application au nom mal entendu. */ }
        guess(name)?.let { return open(it, patient) }
        if (seeing && !inside) try { return finder.click(name, patient = patient, approve = approve) } catch (_: NotPossible) { /* Ni application, ni bouton. */ }
        throw NotPossible("Je ne trouve rien qui s'appelle $name. Si c'est une application, apprends-la-moi : dis par exemple, quand je dis $name, ouvre YouTube.", aiMayHelp = true)
    }

    /** L'application de musique : celle qui est déjà ouverte, sinon la première installée. */
    private suspend fun openMusic(patient: Boolean): String {
        finder.front()?.takeIf { it in MUSIC }?.let { finder.launched(it); return "" }
        val known = apps()
        return open(MUSIC.keys.firstNotNullOfOrNull { id -> known.firstOrNull { it.packageName == id } } ?: throw NotPossible("Je ne trouve pas d'application de musique sur ton téléphone."), patient)
    }

    /** Nom inconnu : on propose le plus proche, et la réponse est retenue pour la prochaine fois. Null si rien n'y ressemble. */
    private suspend fun guess(name: String): App? {
        val known = apps()
        val nicknames = known.flatMap { app -> listOf(app) + NICKNAMES[app.packageName].orEmpty().map { App(it, app.packageName) } }
        val close = NameMatcher.rank(name, nicknames, min = 0.5) { it.label }.firstOrNull()?.item ?: return null
        if (!confirm("Je ne connais pas $name. Tu veux dire ${close.label} ?"))
            throw NotPossible("Je ne trouve pas l'application $name. Tu peux me l'apprendre : dis par exemple, quand je dis $name, ouvre YouTube.")
        settings.teachApp(name, close.packageName)
        return close
    }

    private suspend fun open(app: App, patient: Boolean = false): String {
        if (patient) finder.yield()
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: throw NotPossible("${app.label} ne peut pas être ouverte.")
        if (fresh) intent.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK)
        launch(intent)
        finder.launched(app.packageName)
        return "J'ouvre ${app.label}."
    }

    private fun teach(command: Command.Teach): String {
        val app = find(command.app)?.item ?: throw NotPossible("Je ne trouve pas l'application ${command.app}. Dis son nom comme il est écrit sous son icône.")
        settings.teachApp(command.word, app.packageName)
        return "C'est retenu. Quand tu dis ${command.word}, j'ouvre ${app.label}."
    }

    /** Pour l'IA, quand elle ne sait pas à quelle application correspond un nom mal entendu. */
    fun appNames(): String = apps().map { it.label }.distinct().sorted().joinToString(", ")

    /** Attend que l'écran soit prêt pour [next] : une application met un moment à s'ouvrir. S'il mène ailleurs, il suffit que le dernier geste soit passé. */
    suspend fun settle(next: Command? = null) = if (next?.leads == true) finder.yield() else finder.settle()

    /** L'application au premier plan, ou celle qui va y arriver. */
    fun front(): String? = if (PhoneControlService.instance == null) null else finder.front()

    /** L'IA vient de faire ses propres gestes : ce qui se cherchait avant ne compte plus. */
    fun elsewhere() = finder.elsewhere()

    /** Entre deux fois le même ordre : le temps que l'application ait fini le premier. */
    suspend fun between(command: Command) = when (command) {
        // Ceux-là attendent eux-mêmes ce qu'ils cherchent.
        is Command.Click, is Command.Pick, is Command.OpenApp, is Command.SearchBar, is Command.TypeText, is Command.OpenPlayer, is Command.Lyrics, is Command.ScrollTo -> Unit
        is Command.Swipe, is Command.Scroll, is Command.Touch, Command.Back -> finder.settle()
        is Command.Volume, is Command.MediaControl -> delay(400)
        else -> delay(900)
    }

    /** Un bouton qui envoie, paie ou supprime demande l'accord, en disant ce qui partirait. */
    private suspend fun approved(label: String): Boolean {
        if (Safety.isSensitivePackage(control.front())) throw NotPossible("Je n'appuie sur rien tout seul dans une application de banque ou de mots de passe.")
        if (!Safety.needsConfirmation(label)) return true
        val draft = control.screen().elements.firstNotNullOfOrNull { e -> if (e.field) control.fieldText(e.node).takeIf { it.isNotBlank() } else null }
        return confirm("J'appuie sur « ${label.take(60)} »${if (draft != null) ", avec « ${draft.take(200)} »" else ""} ?")
    }

    /** « Le dernier mail », « la première notification » : on ouvre d'abord l'endroit où ils sont. */
    private suspend fun pick(command: Command.Pick, patient: Boolean, approve: suspend (String) -> Boolean): String {
        val elsewhere = when (command.thing) {
            Thing.MAIL -> finder.front() !in mailApps()
            Thing.NOTIFICATION -> finder.front() != SYSTEM
            else -> false
        }
        if (elsewhere && command.thing == Thing.MAIL) openApp("mails", patient)
        if (elsewhere && command.thing == Thing.NOTIFICATION) { global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS); finder.launched(SYSTEM) }
        return finder.pick(command, patient || elsewhere, approve)
    }

    private fun mailApps(): Set<String> = context.packageManager
        .queryIntentActivities(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL), PackageManager.ResolveInfoFlags.of(0)).mapTo(HashSet()) { it.activityInfo.packageName }

    private suspend fun enter(careful: Boolean, patient: Boolean): String {
        // Le texte vient d'être écrit : l'application a besoin d'un instant pour le prendre.
        if (patient) { delay(200); finder.field(patient = false, door = null) }
        val screen = control.screen()
        if (careful && !approvedText()) throw NotPossible("D'accord, je ne valide pas.")
        if (!control.pressEnter()) throw NotPossible("Je ne vois pas de texte à valider. Touche d'abord la zone où tu écris.", aiMayHelp = true)
        finder.moving(screen)
        return ""
    }

    /** Valider une recherche ne risque rien ; le reste demande l'accord. */
    suspend fun approvedText(): Boolean {
        val field = control.focusedField() ?: return true
        val hint = normalize(listOfNotNull(field.hintText, field.viewIdResourceName?.substringAfter('/'), field.contentDescription).joinToString(" "))
        return QUERY.containsMatchIn(hint) || confirm("Je valide « ${control.fieldText(field).take(200)} » ?")
    }

    /** « Des baskets noires sur Vinted » : dans l'application si elle est là, sinon sur Internet. */
    private suspend fun look(query: String, patient: Boolean): String {
        val (what, app) = (if (PhoneControlService.instance != null) within(query) else null) ?: return search(query)
        open(app, patient)
        return searchHere(what, phone = false, patient = true)
    }

    /** « Va sur la barre de recherche » : celle de l'application ouverte, sinon celle du téléphone. Renvoie où écrire. */
    private suspend fun bar(phone: Boolean, patient: Boolean): Element {
        val app = finder.front()
        if (!phone && !isHome(app) && app != context.packageName) {
            bars.inApp(if (patient) 15_000 else 3_000)?.let { return it }
            if (patient) throw NotPossible("Je ne trouve pas la recherche dans cette application.", aiMayHelp = true)
        }
        return bars.onPhone() ?: throw NotPossible("Je ne trouve pas la barre de recherche de ton téléphone.", aiMayHelp = true)
    }

    /** Écrit dans la zone de texte, dès qu'il y en a une. [place] : celle qui vient de s'ouvrir. */
    private suspend fun write(text: String, patient: Boolean, whole: Boolean, place: Element? = null): String {
        finder.stray()
        // Sur l'écran d'accueil, on n'écrit que dans la barre de recherche.
        val field = place ?: if (isHome(finder.front()) && control.focusedField() == null) bar(phone = true, patient) else finder.field(patient)
        val early = finder.leaving
        done(control.type(text, field, append = !whole), "Je ne vois pas de champ où écrire. Touche d'abord la zone de texte.")
        // La page changeait peut-être encore, et le texte est parti avec l'ancienne.
        if (early) { delay(350); control.screen().focused?.takeIf { control.fieldText(it.node).isEmpty() }?.let { control.type(text, it) } }
        return ""
    }

    /** Cherche dans l'application ouverte, ou avec la barre du téléphone : la barre, le texte, puis la touche Entrée. */
    private suspend fun searchHere(asked: String, phone: Boolean, patient: Boolean): String {
        val query = asked.replace(Regex("(?i)^(?:des |du |de la |de l['’]|une? )"), "")
        return done(ask(query, bar(phone, patient)), "J'ai écrit $query, mais je n'arrive pas à lancer la recherche.")
    }

    /** Écrit [query] dans [field], la recherche qui vient de s'ouvrir, puis valide. Faux si la touche Entrée ne répond pas. */
    private suspend fun ask(query: String, field: Element): Boolean {
        write(query, patient = true, whole = true, field)
        delay(200)
        val before = control.screen()
        return control.pressEnter().also { finder.moving(before) }
    }

    /** Android n'autorise l'ouverture d'une application en arrière-plan que par le service d'accessibilité. */
    private fun launch(intent: Intent, shows: Boolean = true) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val from: Context = if (MainActivity.visible) PhoneControlService.instance ?: context else control
        val service = if (shows) PhoneControlService.instance else null
        val front = service?.front()
        // L'ordre suivant attendra cette application-là, si on peut savoir laquelle c'est.
        val app = if (service == null) null else (intent.`package` ?: context.packageManager.resolveActivity(intent, PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong()))?.activityInfo?.packageName)?.takeIf { it != "android" }
        val before = if (app == null || app == front) service?.screen() else null
        // Le volet des notifications resterait devant.
        if (front == SYSTEM) service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        from.startActivity(intent)
        if (before != null) finder.moving(before, doorway = true) else if (app != null) finder.launched(app, front)
    }

    private fun launchFirst(vararg intents: Intent, shows: Boolean = true) {
        for (intent in intents) {
            try { launch(intent, shows); return } catch (_: ActivityNotFoundException) { /* On essaie le suivant. */ }
        }
        throw NotPossible("Aucune application ne peut faire ça sur ton téléphone.")
    }

    // --- Contacts, appels et messages ---

    private fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun contacts(): List<Contact> {
        if (!has(Manifest.permission.READ_CONTACTS)) throw NotPossible("Je n'ai pas accès à tes contacts. Autorise-les dans l'application Jarvis.")
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val list = mutableListOf<Contact>()
        context.contentResolver.query(phone, columns, null, null, "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC")?.use {
            while (it.moveToNext()) list += Contact(it.getString(0) ?: continue, it.getString(1) ?: continue)
        }
        return list.distinctBy { normalize(it.name) }
    }

    /** Choisit le bon contact, et demande en cas de doute. Le booléen dit si l'utilisateur vient de confirmer. */
    private suspend fun pick(spoken: String, question: (String) -> String): Pair<Contact, Boolean> {
        val digits = Numbers.toDigits(normalize(spoken)).replace(" ", "")
        if (digits.length >= 3 && digits.all(Char::isDigit)) {
            if (!confirm(question(digits.chunked(2).joinToString(" ")))) throw NotPossible("D'accord, je ne fais rien.")
            return Contact(digits, digits) to true
        }
        val ranked = NameMatcher.rank(spoken, contacts()) { it.name }.take(3)
        if (ranked.isEmpty()) throw NotPossible("Je ne trouve pas $spoken dans tes contacts.")
        val best = ranked.first()
        val sure = best.score >= NameMatcher.SURE && (ranked.size == 1 || best.score - ranked[1].score > 0.03)
        if (sure) return best.item to false
        for (candidate in ranked) if (confirm(question(candidate.item.name))) return candidate.item to true
        throw NotPossible("D'accord, je ne fais rien.")
    }

    private suspend fun call(name: String): String {
        if (!has(Manifest.permission.CALL_PHONE)) throw NotPossible("Je n'ai pas le droit de téléphoner. Autorise-le dans l'application Jarvis.")
        val (contact, _) = pick(name) { "J'appelle $it ?" }
        try {
            context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", contact.number, null), Bundle())
        } catch (_: SecurityException) { throw NotPossible("Android a refusé l'appel.") }
        return "J'appelle ${contact.name}."
    }

    private suspend fun message(command: Command.SendMessage): String {
        val app = if (command.channel == Channel.WHATSAPP) "WhatsApp" else "SMS"
        val service = control
        val (contact, _) = pick(command.contact) { "Le message est pour $it ?" }
        if (!confirm("Message $app à ${contact.name} : « ${command.body} ». J'envoie ?")) throw NotPossible("D'accord, je n'envoie rien.")
        val target = if (command.channel == Channel.WHATSAPP) WHATSAPP.firstOrNull(::installed) ?: throw NotPossible("WhatsApp n'est pas installé.")
        else Telephony.Sms.getDefaultSmsPackage(context) ?: throw NotPossible("Je ne trouve pas d'application de SMS.")
        val intent = if (command.channel == Channel.WHATSAPP) {
            val number = international(contact.number)?.removePrefix("+") ?: throw NotPossible("Le numéro de ${contact.name} n'est pas complet.")
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(command.body)}"))
        } else {
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)).putExtra("sms_body", command.body)
        }
        launch(intent.setPackage(target))
        val button = service.waitFor(9_000) { screen, element ->
            screen.packageName == target && PhoneControlService.isSendButton(element) && holds(screen, command.body)
        } ?: throw NotPossible("J'ai préparé le message, mais je ne trouve pas le bouton Envoyer. Appuie dessus toi-même.")
        if (!service.click(button)) throw NotPossible("Le message est prêt, mais je n'ai pas pu appuyer sur Envoyer.")
        return "J'ai appuyé sur Envoyer pour ${contact.name}."
    }

    /** Vérifie que le bon texte est bien dans la zone d'écriture avant d'appuyer sur Envoyer. */
    private fun holds(screen: Screen, body: String): Boolean =
        screen.elements.any { it.field && normalize(it.label).startsWith(normalize(body).take(60)) }

    private fun international(number: String): String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val country = listOf(telephony.simCountryIso, telephony.networkCountryIso, Locale.getDefault().country).firstOrNull { !it.isNullOrBlank() } ?: "FR"
        return PhoneNumberUtils.formatNumberToE164(number, country.uppercase(Locale.ROOT))
    }

    private fun installed(name: String) = context.packageManager.getLaunchIntentForPackage(name) != null

    @Suppress("DEPRECATION")
    private fun answerCall(): String {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) throw NotPossible("Je n'ai pas le droit de décrocher.")
        val telecom = context.getSystemService(TelecomManager::class.java)
        if (!telecom.isRinging()) throw NotPossible("Aucun appel ne sonne.")
        telecom.acceptRingingCall()
        return ""
    }

    private fun TelecomManager.isRinging(): Boolean = context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_RINGTONE

    @Suppress("DEPRECATION")
    private fun hangUp(): String {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) throw NotPossible("Je n'ai pas le droit de raccrocher.")
        return if (context.getSystemService(TelecomManager::class.java).endCall()) "" else throw NotPossible("Il n'y a pas d'appel en cours.")
    }

    // --- Réglages rapides ---

    private fun torch(on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: throw NotPossible("Ton téléphone n'a pas de lampe.")
        try { cameras.setTorchMode(id, on) } catch (_: Exception) { throw NotPossible("La lampe est déjà utilisée par la caméra.") }
        return if (on) "Lampe allumée." else "Lampe éteinte."
    }

    /** Fait glisser le volume sans à-coups tant que [held] est vrai. [nudge] : bouge d'un cran tout de suite. */
    suspend fun fadeVolume(up: Boolean, nudge: Boolean, held: () -> Boolean) {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        var shown = audio.getStreamVolume(stream)
        val fader = VolumeFader(audio.getStreamMaxVolume(stream), shown, up)
        fun show(level: Int) { if (level != shown) { shown = level; audio.setStreamVolume(stream, level, AudioManager.FLAG_SHOW_UI) } }
        if (nudge) show(fader.nudge())
        var last = SystemClock.elapsedRealtime()
        while (held()) {
            delay(30)
            val now = SystemClock.elapsedRealtime()
            show(fader.advance(now - last))
            last = now
        }
    }

    private fun volume(command: Command.Volume): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        val percent = command.percent
        val level = if (percent != null) (percent * max / 100.0).roundToInt() else audio.getStreamVolume(stream) + command.delta * maxOf(1, max / 15)
        audio.setStreamVolume(stream, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
        return if (percent != null) "Volume à $percent pour cent." else ""
    }

    private fun alarm(command: Command.Alarm): String {
        launchFirst(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, command.hour).putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis").putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            shows = false,
        )
        return "Réveil demandé pour ${command.hour} heure${if (command.hour > 1) "s" else ""}${if (command.minute == 0) "" else " ${command.minute}"}."
    }

    private fun remind(command: Command.Remind): String {
        val at = command.at ?: throw NotPossible("À quel moment ? Dis par exemple : rappelle-moi dans dix minutes de ${command.what}.")
        return "D'accord, je te le rappelle ${reminders.describe(reminders.add(command.what, at))}."
    }

    /** « Qu'est-ce que tu dois faire ? » : ce qui est prévu, puis les rappels. */
    private fun planned(): String {
        val (orders, notes) = reminders.all.partition { it.orders != null }
        val first = orders.take(5).joinToString(" ") { "${reminders.describe(it).replaceFirstChar(Char::uppercase)}, je dois ${it.what.replaceFirstChar(Char::lowercase)}." }
        val then = if (notes.isEmpty()) "" else "Tu as ${notes.size} rappel${if (notes.size > 1) "s" else ""}. " + notes.take(5).joinToString(" ") { "${it.what.ifEmpty { "Sans titre" }.replaceFirstChar(Char::uppercase)}, ${reminders.describe(it)}." }
        return listOf(first, then).filter { it.isNotEmpty() }.joinToString(" ").ifEmpty { "Je n'ai rien de prévu, et tu n'as aucun rappel." }
    }

    private suspend fun cancelLater(moment: Moment?): String {
        val all = reminders.all.filter { it.orders != null }
        if (all.isEmpty()) return "Je n'avais rien de prévu."
        // « À 6 h 30 » : celui de cette heure-là, quel que soit le jour.
        val wanted = (moment as? Moment.At)?.let { at -> all.filter { reminder -> Instant.ofEpochMilli(reminder.at).atZone(ZoneId.systemDefault()).let { it.minute == at.minute && it.hour % 12 == at.hour % 12 } } } ?: all
        if (wanted.isEmpty()) return "Je n'ai rien de prévu à cette heure-là. " + planned()
        if (wanted.size > 1 && !confirm("J'annule les ${wanted.size} choses prévues ?")) return "D'accord, je les garde."
        wanted.forEach(reminders::remove)
        return "C'est annulé : ${wanted.joinToString(", ") { it.what.replaceFirstChar(Char::lowercase) }}."
    }

    private suspend fun cancelReminders(): String {
        val list = reminders.all.filter { it.orders == null }
        if (list.isEmpty()) return "Tu n'as aucun rappel."
        if (list.size > 1 && !confirm("J'annule tes ${list.size} rappels ?")) return "D'accord, je les garde."
        reminders.clear()
        return if (list.size > 1) "Rappels annulés." else "Rappel annulé."
    }

    private fun timer(seconds: Int): String {
        launchFirst(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceIn(1, 86_400))
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis").putExtra(AlarmClock.EXTRA_SKIP_UI, true),
            shows = false,
        )
        val parts = listOfNotNull(
            (seconds / 3600).takeIf { it > 0 }?.let { "$it heure${if (it > 1) "s" else ""}" },
            (seconds % 3600 / 60).takeIf { it > 0 }?.let { "$it minute${if (it > 1) "s" else ""}" },
            (seconds % 60).takeIf { it > 0 }?.let { "$it seconde${if (it > 1) "s" else ""}" },
        )
        return "Minuteur lancé pour ${parts.joinToString(" ")}."
    }

    fun media(action: Media): String {
        val key = when (action) {
            Media.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            Media.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            Media.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            Media.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        mediaKey(key)
        return ""
    }

    /**
     * Un geste de la main agit tout de suite. Une commande lit d'abord l'écran, pour savoir ensuite s'il a changé : le doigt levé
     * attendrait pour rien, et le geste suivant avec lui. Renvoie ce que Jarvis a fait.
     */
    fun hand(gesture: Gesture): String {
        val what = when (gesture) {
            Gesture.POINT_UP -> { done(control.swipe(Direction.UP), "Je n'arrive pas à glisser ici."); "Suivant" }
            Gesture.OPEN_PALM -> { mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); return "Pause / lecture" }
            Gesture.FIST -> { global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); "Retour" }
            Gesture.LOVE -> { global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME); "Accueil" }
            Gesture.THUMB_UP, Gesture.THUMB_DOWN, Gesture.VICTORY -> return "" // Le volume glisse, et ✌️ parle à Jarvis : le service s'en occupe.
        }
        finder.elsewhere()
        return what
    }

    fun mediaKey(key: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    private suspend fun play(command: Command.PlayOn): String {
        val q = command.query
        var service = command.service
        if (service.isEmpty()) {
            val screen = PhoneControlService.instance?.screen()
            // « Mets le son Bottega » devant une playlist : il y est sans doute.
            if (screen != null && screen.packageName in MUSIC && (Listing.find(screen.page, Thing.SONG)?.rows?.size ?: 0) >= 3) try { return finder.click(q) } catch (_: NotPossible) { /* On le cherche ailleurs. */ }
            service = MUSIC[screen?.packageName] ?: apps().map { it.packageName }.let { known -> MUSIC.entries.firstOrNull { it.key in known && it.value.isNotEmpty() } }?.value ?: "youtube"
        }
        when (service) {
            "spotify", "deezer" -> launchFirst(
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, q)
                    .setPackage(if (service == "spotify") "com.spotify.music" else "deezer.android.app"),
                web(if (service == "spotify") "https://open.spotify.com/search/${Uri.encode(q)}" else "https://www.deezer.com/search/${Uri.encode(q)}"),
            )
            "youtube music" -> launchFirst(web("https://music.youtube.com/search?q=${Uri.encode(q)}"))
            else -> launchFirst(
                Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q),
                web("https://www.youtube.com/results?search_query=${Uri.encode(q)}"),
            )
        }
        return "Voilà pour $q."
    }

    private fun web(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    fun search(query: String): String {
        launchFirst(web("https://www.google.com/search?q=${Uri.encode(query)}"))
        return "Voici ce que je trouve."
    }

    private fun navigate(command: Command.Navigate): String {
        val destination = command.destination
        // « Va à la bibliothèque », quand un onglet de l'écran s'appelle ainsi : pas besoin du GPS.
        if (command.here && PhoneControlService.instance != null) finder.spot(destination, min = 0.94)?.takeIf { it.element.interactive }?.let { return done(finder.press(it), "Je n'arrive pas à appuyer sur « $destination ».") }
        launchFirst(web("google.navigation:q=${Uri.encode(destination)}"), web("geo:0,0?q=${Uri.encode(destination)}"), web("https://www.google.com/maps/search/?api=1&query=${Uri.encode(destination)}"))
        return "En route pour $destination."
    }

    private fun settings(page: SettingsPage): String {
        val action = when (page) {
            SettingsPage.MAIN -> AndroidSettings.ACTION_SETTINGS
            SettingsPage.WIFI -> AndroidSettings.Panel.ACTION_WIFI
            SettingsPage.BLUETOOTH -> AndroidSettings.ACTION_BLUETOOTH_SETTINGS
            SettingsPage.AIRPLANE -> AndroidSettings.ACTION_AIRPLANE_MODE_SETTINGS
            SettingsPage.LOCATION -> AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingsPage.BATTERY -> AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS
            SettingsPage.DISPLAY -> AndroidSettings.ACTION_DISPLAY_SETTINGS
            SettingsPage.SOUND -> AndroidSettings.ACTION_SOUND_SETTINGS
            SettingsPage.DATA -> AndroidSettings.Panel.ACTION_INTERNET_CONNECTIVITY
        }
        launchFirst(Intent(action), Intent(AndroidSettings.ACTION_SETTINGS))
        return if (page == SettingsPage.MAIN) "Voilà les réglages." else "Voilà la page. Android me laisse l'ouvrir, dis-moi ensuite sur quoi cliquer."
    }

    private fun battery(): String {
        val manager = context.getSystemService(BatteryManager::class.java)
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Il te reste $level pour cent de batterie${if (manager.isCharging) ", et le téléphone est en charge" else ""}."
    }

    // --- Écran ---

    private suspend fun notifications(): String {
        global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        delay(1_200)
        val lines = control.screen().elements.filter { it.node.packageName == "com.android.systemui" && it.label.length > 12 }.map { it.label }.distinct().take(6)
        return if (lines.isEmpty()) "Je ne vois pas de notification." else "Voici tes notifications. " + lines.joinToString(". ") { it.take(180) }
    }

    private fun readScreen(): String {
        val text = control.screen().elements.filter { it.label.length > 2 && "mot de passe" !in it.states }.joinToString(". ") { it.label }
        return if (text.isBlank()) throw NotPossible("Je n'arrive pas à lire cet écran.", aiMayHelp = true) else text.take(700)
    }

    private suspend fun takePhoto(): String {
        launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        delay(1_500)
        val shutter = control.waitFor(5_000) { _, e ->
            val label = normalize(e.label)
            e.viewId?.lowercase()?.contains("shutter") == true || Regex("^(?:prendre (?:une |la )?photo|declencheur|obturateur|shutter|take (?:a )?(?:photo|picture)|capturer?)\\b").containsMatchIn(label)
        } ?: throw NotPossible("L'appareil photo est ouvert, mais je ne trouve pas le déclencheur.", aiMayHelp = true)
        return done(control.click(shutter), "Je n'ai pas pu appuyer sur le déclencheur.").ifEmpty { "Photo prise." }
    }

    companion object {
        private const val SYSTEM = "com.android.systemui"
        /** Ce que prend un doigt qui glisse, puis la page qui finit de tourner. */
        private const val SWIPE_MS = 600L
        private const val SCROLL_MS = 350L
        /** La liste des applications ne change pas entre deux ordres d'une même demande. */
        private const val LISTED_MS = 3_000L
        /** Applications de musique, de la plus courante à la moins courante, et le nom sous lequel Jarvis sait y chercher. */
        private val MUSIC = linkedMapOf(
            "com.spotify.music" to "spotify", "deezer.android.app" to "deezer", "com.google.android.apps.youtube.music" to "youtube music", "com.apple.android.music" to "",
            "com.soundcloud.android" to "", "com.amazon.mp3" to "", "com.sec.android.app.music" to "", "com.google.android.youtube" to "youtube",
        )
        private val WHATSAPP = listOf("com.whatsapp", "com.whatsapp.w4b")
        private val ALIASES = mapOf(
            "appareil photo" to "camera", "photo" to "camera", "camera" to "camera", "l appareil photo" to "camera",
            "insta" to "Instagram", "face book" to "Facebook", "snap" to "Snapchat", "play store" to "Google Play Store",
            "youtub" to "YouTube", "une tube" to "YouTube", "tic tac" to "TikTok", "ticket" to "TikTok", "ticonque" to "TikTok", "titon" to "TikTok",
            "du score" to "Discord", "ce portefeuille" to "Spotify", "slapsha" to "Snapchat", "sepsha" to "Snapchat", "g mail" to "Gmail",
            "hotmail" to "Outlook",
        )
        private val MAIL = Regex("(?:mes |nos |ma |la )?(?:mails?|emails?|e mails?|boite (?:mail|de reception|aux lettres)|messagerie|courriels?|hotmail)")
        private val COOKIES = Regex("(?:tout accepter|accepter tout|accepter(?: tous)? les cookies|accepter et fermer|accept all(?: cookies)?|allow all(?: cookies)?)")
        private val LAUNCHER = Regex("launcher|^com\\.miui\\.home$")
        private val SOUND = Regex("\\b(?:son|chanson|morceau|titre|musique|lecteur|player|lecture|paroles?)\\b")
        private val SOUND_BUTTON = Regex("^(?:son|musique|chanson|sound)\\b(?! (?:active|desactive|coupe|on\\b|off\\b))")
        /** Des noms d'applications qui sont aussi des boutons ailleurs. */
        private val COMMON = Regex(
            "(?:mes |google |samsung )?(?:messages?|messagerie|musique|music|photos?|galerie|notes?|calendrier|agenda|parametres|reglages|contacts?|telephone|horloge|internet|fichiers?|camera|appareil photo|calculatrice|meteo|rappels?|traduction|" +
                "traduire|recherche|finder|store|boutique|profil|jeux|themes?|membres|conseils|radio|videos?|livres?|actualites|cartes?|plans?|mails?|e mails?|email|home|maison|sante|health|voyages?|fit|drive|docs|pay|tv|one|find|assistant)",
        )
        /** Le bouton des paroles, relevé tel quel à l'écran. */
        private val WORDS = Regex("(?:(?:afficher|voir|apercu des) )?(?:les )?(?:paroles|lyrics)")
        /** Un champ de recherche ou d'adresse. */
        private val QUERY = Regex("search|recherch|cherch|url|query|adresse web")

        /** Autres noms sous lesquels on connaît certaines applications. */
        private val NICKNAMES = mapOf("com.microsoft.office.outlook" to listOf("Hotmail"), "com.google.android.gm" to listOf("Mails"), "com.twitter.android" to listOf("Twitter"))

        /** Téléphone verrouillé : rien qui montre ou envoie des informations personnelles. */
        fun allowedWhenLocked(command: Command): Boolean = when (command) {
            is Command.Torch, is Command.Volume, is Command.MediaControl, is Command.Alarm, is Command.Timer, is Command.Remind, is Command.Later, is Command.CancelLater,
            Command.Time, Command.Date, Command.Battery, Command.Help, Command.Greeting, Command.Stop, Command.Sleep,
            Command.AnswerCall, Command.HangUp, Command.Lock -> true
            else -> false
        }
    }
}
