package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import com.jarvis.perso.core.Act
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.Safety
import com.jarvis.perso.core.dependsOnScreen
import com.jarvis.perso.core.leads
import org.json.JSONObject

/**
 * Les gestes faits pour une demande, écrits comme des ordres : de quoi la refaire sans l'IA.
 * [done] : ceux que Jarvis avait déjà faits seul. [start] : l'application qui était à l'écran avant eux.
 */
class Trail(done: List<String> = emptyList(), start: String? = null) {
    val acts = mutableListOf<Act>()
    /** L'application où il fallait déjà être. Null si l'un des gestes en ouvre une avant d'y toucher. */
    var place: String? = null
        private set
    private var free = false
    /** L'un de ces gestes ne se referait pas à l'aveugle : une photo, une lecture… */
    var once = false
    /** L'IA s'est servie du téléphone, au moins pour le regarder. */
    var used = done.isNotEmpty()
    /** L'utilisateur a dit non. */
    var refused = false

    init { done.forEach { add(Act(it, moved = true), start) } }

    /** [front] : l'application à l'écran à ce moment-là. */
    fun add(act: Act?, front: String?) {
        if (act == null) { once = true; return }
        val commands = CommandParser.plan(act.order).mapNotNull { it.command }
        if (!free && place == null && commands.firstOrNull { it.leads || it.dependsOnScreen }?.dependsOnScreen == true) place = front
        free = free || commands.any { it.leads }
        acts += act
    }
}

/** Traduit les choix de l'IA en actions, avec des garde-fous qu'elle ne peut pas contourner. */
class AgentHands(
    private val actions: PhoneActions,
    private val confirm: suspend (String) -> Boolean,
    private val photo: suspend (front: Boolean) -> ByteArray,
    /** Raconte à l'utilisateur ce qui se passe, étape par étape. */
    private val tell: (String) -> Unit = {},
    private val trail: Trail = Trail(),
    /** Fait une routine que l'utilisateur vient de dire, et renvoie ce qu'elle répond. Null si ce n'en est pas une. */
    private val routine: suspend (String) -> String? = { null },
    /** Note ce qu'il faudra faire plus tard, et renvoie ce qu'il faut en dire. */
    private val later: suspend (Command.Later) -> String = { throw NotPossible("Je ne peux rien prévoir pour l'instant.") },
) : Hands {
    private var seen: Screen? = null

    override suspend fun run(tool: String, input: JSONObject): ToolResult = try {
        trail.used = true
        act(tool, input).also { if (it === REFUSED) { trail.once = true; trail.refused = true } }
    } catch (e: NotPossible) {
        ToolResult(e.message.orEmpty(), isError = true)
    }

    private val control get() = PhoneControlService.instance ?: throw NotPossible("Le contrôle du téléphone n'est pas activé : l'utilisateur doit activer Jarvis dans les réglages d'accessibilité.")

    private suspend fun act(tool: String, input: JSONObject): ToolResult = when (tool) {
        "phone_command" -> command(input.getString("command"))
        "open_app" -> open(input.getString("name")).let { look(it) }
        "observe_screen" -> look()
        "view_screenshot" -> {
            guard(control.screen())
            tell("Je regarde l'écran")
            val bitmap = control.screenshot()
            if (bitmap == null) ToolResult("Cette application interdit les captures d'écran.", isError = true)
            else ToolResult("Écran actuel", CameraEyes.toJpeg(bitmap))
        }
        "tap" -> if (tap(element(input.optInt("id", -1)))) look() else REFUSED
        "type_text" -> { type(input.getString("text"), if (input.has("id") && !input.isNull("id")) element(input.getInt("id")) else null); look() }
        "press_enter" -> if (enter()) look() else REFUSED
        "scroll" -> { scroll(input.optString("direction")); look() }
        "system_action" -> { system(input.optString("action")); look() }
        "do_steps" -> steps(input)
        "take_photo" -> { trail.once = true; tell("Je prends une photo"); ToolResult("Photo prise à l'instant", photo(input.optString("camera") == "front")) }
        else -> ToolResult("Outil inconnu : $tool", isError = true)
    }

    /** Plusieurs gestes d'affilée, sans redemander à l'IA à chaque fois. S'arrête au premier qui coince. */
    private suspend fun steps(input: JSONObject): ToolResult {
        val steps = input.getJSONArray("steps")
        val done = mutableListOf<String>()
        for (i in 0 until minOf(steps.length(), MAX_STEPS)) {
            val step = steps.getJSONObject(i)
            val value = step.optString("value")
            val action = step.optString("action")
            try {
                val accepted = when (action) {
                    "open_app" -> { open(value); true }
                    "tap" -> tap(named(value))
                    "type" -> { type(value, null); true }
                    "enter" -> enter()
                    "scroll" -> { scroll(value); true }
                    "back", "home" -> { system(action); true }
                    else -> throw NotPossible("Geste inconnu : $action.")
                }
                if (!accepted) return REFUSED
                done += "$action $value".trim()
            } catch (e: NotPossible) {
                val sofar = if (done.isEmpty()) "Rien n'a été fait." else "Fait : ${done.joinToString(" ; ")}."
                val screen = runCatching { look().text }.getOrDefault("")
                return ToolResult("$sofar\nBloqué à « $action $value » : ${e.message}\n\n$screen", isError = true)
            }
        }
        return look("Fait : ${done.joinToString(" ; ")}.")
    }

    private fun guard(screen: Screen) {
        if (Safety.isSensitivePackage(screen.packageName)) throw NotPossible("Application bancaire, de paiement ou de mots de passe : Jarvis n'a pas le droit de la lire ni de la toucher. Dis à l'utilisateur de le faire lui-même.")
    }

    private fun look(prefix: String = ""): ToolResult {
        val screen = control.screen()
        guard(screen)
        seen = screen
        return ToolResult(listOf(prefix, screen.toString()).filter { it.isNotEmpty() }.joinToString("\n\n"))
    }

    private fun element(id: Int): Element = seen?.elements?.getOrNull(id) ?: throw NotPossible("Numéro d'élément inconnu. Rappelle observe_screen.")

    /** L'élément visible qui porte ce nom. En cas de doute, on ne touche à rien. */
    private suspend fun named(label: String): Element {
        fun search(): Element? {
            val screen = control.screen()
            guard(screen)
            val found = NameMatcher.rank(label, screen.elements, min = 0.86) { it.label.take(120) }.filter { it.item.interactive && !screen.covered(it.item.piece) }
            val best = found.firstOrNull() ?: return null
            val twins = found.filter { it.score > best.score - 0.02 }
            if (twins.size > 1) throw NotPossible("Plusieurs éléments s'appellent « $label ». Utilise leur numéro.")
            return best.item
        }
        return search() ?: run { control.settled(); search() } ?: throw NotPossible("« $label » n'est pas à l'écran.")
    }

    private suspend fun open(name: String): String {
        tell("J'ouvre $name")
        val said = try { actions.openApp(name) } catch (e: NotPossible) { throw NotPossible("${e.message}\nApplications installées : ${actions.appNames()}") }
        actions.settle()
        trail.add(Act(Recipes.quote("ouvre", name), moved = true), null)
        return said
    }

    private suspend fun type(text: String, field: Element?) {
        val screen = control.screen()
        guard(screen)
        tell("J'écris « ${text.take(80)} »")
        // Entre plusieurs champs, celui-ci n'est retrouvé que si on le touche d'abord.
        val others = field != null && !field.node.isFocused && screen.elements.count { it.field } > 1
        val first = if (others) actions.order(screen, field) else null
        if (!control.type(text, field)) throw NotPossible("Impossible d'écrire ici (aucun champ, ou champ de mot de passe).")
        control.settled()
        if (others) trail.add(first, screen.packageName)
        trail.add(Act(Recipes.quote("écris", text)), screen.packageName)
    }

    private suspend fun scroll(direction: String) {
        val screen = control.screen()
        guard(screen)
        tell("Je fais défiler")
        val before = screen.signature
        when (direction) {
            "up" -> control.scroll(Direction.UP)
            "left" -> control.swipe(Direction.LEFT)
            "right" -> control.swipe(Direction.RIGHT)
            else -> control.scroll(Direction.DOWN)
        }
        control.settled(before)
        trail.add(Act(when (direction) { "up" -> Recipes.UP; "left" -> "glisse à gauche"; "right" -> "glisse à droite"; else -> Recipes.DOWN }), screen.packageName)
    }

    private suspend fun system(name: String) {
        val action = when (name) {
            "back" -> AccessibilityService.GLOBAL_ACTION_BACK
            "home" -> AccessibilityService.GLOBAL_ACTION_HOME
            "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
            "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
            "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
            else -> throw NotPossible("Action inconnue.")
        }
        val screen = control.screen()
        control.performGlobalAction(action)
        control.settled(screen.signature)
        when (name) {
            "back" -> trail.add(Act(Recipes.BACK), screen.packageName)
            "home" -> trail.add(Act(Recipes.HOME, moved = true), null)
            "quick_settings" -> trail.add(Act("réglages rapides", moved = true), null)
            else -> trail.once = true
        }
    }

    /** Renvoie faux si l'utilisateur a refusé. */
    private suspend fun tap(target: Element): Boolean {
        var screen = control.screen()
        guard(screen)
        // Le bouton doit être encore là, avec le même libellé que celui que l'IA a vu.
        if (!target.node.refresh()) throw NotPossible("L'écran a changé. Rappelle observe_screen.")
        if (screen.elements.any { it.node == target.node && screen.covered(it.piece) }) throw NotPossible("Cet élément est caché derrière la barre du bas : fais d'abord défiler. Pour ouvrir le son en cours, utilise phone_command « ${Recipes.SONG} ».")
        if (Safety.needsConfirmation(target.label, target.node.contentDescription?.toString(), target.viewId?.substringAfter('/'))) {
            val draft = screen.elements.firstOrNull { it.field && control.fieldText(it.node).isNotBlank() }?.let { control.fieldText(it.node) }
            val about = if (draft != null && PhoneControlService.isSendButton(target)) " pour envoyer : « ${draft.take(200)} »" else ""
            if (!confirm("J'appuie sur « ${target.label.take(60)} »$about ?")) return false
            screen = control.screen()
        }
        tell("J'appuie sur « ${target.label.take(60)} »")
        val there = screen.elements.firstOrNull { it.node == target.node } ?: screen.elements.firstOrNull { it.label == target.label && it.box == target.box }
        val act = there?.let { actions.order(screen, it) }
        if (!control.click(target)) throw NotPossible("Cet élément ne réagit pas.")
        val after = control.settled(screen.signature)
        val moved = after.differs(screen.texts)
        actions.opened(screen, after)?.let { trail.add(Act(it, moved = true), screen.packageName); return true }
        // Sur l'écran d'accueil, les boutons sont des applications.
        if (act != null && actions.isHome(screen.packageName)) trail.add(Act(act.order.replaceBefore('«', "ouvre "), moved = true), null)
        else trail.add(act?.let { Act(it.order, moved, it.row) }, screen.packageName)
        return true
    }

    /** Renvoie faux si l'utilisateur a refusé. */
    private suspend fun enter(): Boolean {
        val screen = control.screen()
        guard(screen)
        if (control.focusedField() == null) throw NotPossible("Aucun champ actif.")
        if (!actions.approvedText()) return false
        if (!control.pressEnter()) throw NotPossible("La touche Entrée n'est pas disponible ici.")
        control.settled(screen.signature)
        trail.add(Act(Recipes.ENTER, moved = true), screen.packageName)
        return true
    }

    /** Un ordre en français, comme l'utilisateur en dit : « clique sur le troisième son de ma playlist Akimbo sur Spotify » évite bien des allers-retours. */
    private suspend fun command(text: String): ToolResult {
        routine(text)?.let { trail.once = true; return ToolResult(it) }
        val steps = CommandParser.plan(text)
        if (steps.any { it.command == null }) return ToolResult("Ordre non reconnu, utilise les autres outils.", isError = true)
        val answers = mutableListOf<String>()
        for ((i, step) in steps.withIndex()) {
            val command = step.command!!
            when (command) {
                is Command.TypeText, is Command.SearchHere, is Command.SearchBar -> return ToolResult("Utilise tap ou type_text.", isError = true)
                is Command.Teach, is Command.Gestures, Command.CameraOff, is Command.Look, Command.Stop, Command.Sleep, Command.Again,
                is Command.Remember, Command.Recall, is Command.Forget, Command.Keep, is Command.AskAi, is Command.Routine, is Command.Show, Command.CancelReminders, is Command.CancelLater -> return ToolResult("Ordre réservé à l'utilisateur.", isError = true)
                // « À 6 h 30, télécharge… » : il s'en souviendra, et le fera tout seul.
                is Command.Later -> { trail.once = true; return ToolResult(later(command)) }
                is Command.Install -> { trail.once = true; if (!confirm("Je télécharge ${command.app} ?")) return REFUSED }
                is Command.Call -> if (!confirm("J'appelle ${command.contact} ?")) return REFUSED
                Command.ReadScreen -> return look()
                Command.Enter -> { if (!enter()) return REFUSED; continue }
                // Ce qu'elle a lu ou cherché aura changé la prochaine fois.
                Command.ReadNotifications, Command.ReadReminders, Command.Time, Command.Date, Command.Battery, is Command.WebSearch -> trail.once = true
                else -> Unit
            }
            tell(step.text.replaceFirstChar(Char::uppercase))
            val chooses = command is Command.Click || command is Command.Touch || command is Command.Pick || command is Command.OpenPlayer || command is Command.Lyrics
            if (chooses) guard(control.screen()) else if (i > 0 && command !is Command.OpenApp) actions.settle()
            val place = PhoneControlService.instance?.front()
            repeat(step.times) { n -> if (n > 0) actions.between(command); actions.run(command, patient = i > 0, careful = true).takeIf { n == 0 && it.isNotEmpty() }?.let(answers::add) }
            trail.add(Act(step.text, moved = true), place)
            if (chooses) { actions.settle(); if (i == steps.lastIndex) return look("Fait.") }
        }
        return ToolResult(answers.joinToString(" ").ifEmpty { "Fait." })
    }

    private companion object {
        const val MAX_STEPS = 8
        val REFUSED = ToolResult("L'utilisateur a refusé. Arrête cette action.", isError = true)
    }
}
