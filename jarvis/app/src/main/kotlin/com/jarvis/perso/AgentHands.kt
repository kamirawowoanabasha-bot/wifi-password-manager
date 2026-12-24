package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Safety
import com.jarvis.perso.core.normalize
import org.json.JSONObject

/** Traduit les choix de l'IA en actions, avec des garde-fous qu'elle ne peut pas contourner. */
class AgentHands(
    private val actions: PhoneActions,
    private val confirm: suspend (String) -> Boolean,
    private val photo: suspend (front: Boolean) -> ByteArray,
    /** Raconte à l'utilisateur ce qui se passe, étape par étape. */
    private val tell: (String) -> Unit = {},
) : Hands {
    private var seen: Screen? = null

    override suspend fun run(tool: String, input: JSONObject): ToolResult = try {
        act(tool, input)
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
        "take_photo" -> { tell("Je prends une photo"); ToolResult("Photo prise à l'instant", photo(input.optString("camera") == "front")) }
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
            val found = NameMatcher.rank(label, screen.elements, min = 0.86) { it.label.take(120) }.filter { it.item.interactive }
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
        return said
    }

    private suspend fun type(text: String, field: Element?) {
        guard(control.screen())
        tell("J'écris « ${text.take(80)} »")
        if (!control.type(text, field)) throw NotPossible("Impossible d'écrire ici (aucun champ, ou champ de mot de passe).")
        control.settled()
    }

    private suspend fun scroll(direction: String) {
        guard(control.screen())
        tell("Je fais défiler")
        val before = control.signature()
        when (direction) {
            "up" -> control.scroll(Direction.UP)
            "left" -> control.swipe(Direction.LEFT)
            "right" -> control.swipe(Direction.RIGHT)
            else -> control.scroll(Direction.DOWN)
        }
        control.settled(before)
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
        val before = control.signature()
        control.performGlobalAction(action)
        control.settled(before)
    }

    /** Renvoie faux si l'utilisateur a refusé. */
    private suspend fun tap(target: Element): Boolean {
        guard(control.screen())
        // Le bouton doit être encore là, avec le même libellé que celui que l'IA a vu.
        if (!target.node.refresh()) throw NotPossible("L'écran a changé. Rappelle observe_screen.")
        if (Safety.needsConfirmation(target.label, target.node.contentDescription?.toString(), target.viewId?.substringAfter('/'))) {
            val draft = control.screen().elements.firstOrNull { it.kind == "champ" && control.fieldText(it.node).isNotBlank() }?.let { control.fieldText(it.node) }
            val about = if (draft != null && PhoneControlService.isSendButton(target)) " pour envoyer : « ${draft.take(200)} »" else ""
            if (!confirm("J'appuie sur « ${target.label.take(60)} »$about ?")) return false
        }
        tell("J'appuie sur « ${target.label.take(60)} »")
        val before = control.signature()
        if (!control.click(target)) throw NotPossible("Cet élément ne réagit pas.")
        control.settled(before)
        return true
    }

    /** Renvoie faux si l'utilisateur a refusé. */
    private suspend fun enter(): Boolean {
        val screen = control.screen()
        guard(screen)
        val field = control.focusedField() ?: throw NotPossible("Aucun champ actif.")
        val hint = normalize(listOfNotNull(field.hintText, field.viewIdResourceName?.substringAfter('/'), field.contentDescription).joinToString(" "))
        val isSearch = Regex("search|recherch|cherch|url|query|adresse web").containsMatchIn(hint)
        if (!isSearch && !confirm("Je valide « ${control.fieldText(field).take(200)} » ?")) return false
        val before = control.signature()
        if (!control.pressEnter()) throw NotPossible("La touche Entrée n'est pas disponible ici.")
        control.settled(before)
        return true
    }

    /** Un ordre en français, comme l'utilisateur en dit : « clique sur le troisième son de ma playlist Akimbo sur Spotify » évite bien des allers-retours. */
    private suspend fun command(text: String): ToolResult {
        val steps = CommandParser.plan(text)
        if (steps.any { it.command == null }) return ToolResult("Ordre non reconnu, utilise les autres outils.", isError = true)
        val answers = mutableListOf<String>()
        for ((i, step) in steps.withIndex()) {
            val command = step.command!!
            when (command) {
                is Command.TypeText, is Command.SearchHere -> return ToolResult("Utilise tap ou type_text.", isError = true)
                is Command.Teach, is Command.Gestures, Command.CameraOff, is Command.Look, Command.Stop, Command.Sleep, Command.Again,
                is Command.Remember, Command.Recall, is Command.Forget, is Command.Routine, is Command.Show, Command.CancelReminders -> return ToolResult("Ordre réservé à l'utilisateur.", isError = true)
                is Command.Call -> if (!confirm("J'appelle ${command.contact} ?")) return ToolResult("L'utilisateur a refusé.", isError = true)
                Command.ReadScreen -> return look()
                Command.Enter -> { if (!enter()) return REFUSED; continue }
                else -> Unit
            }
            tell(step.text.replaceFirstChar(Char::uppercase))
            val chooses = command is Command.Click || command is Command.Pick
            if (chooses) guard(control.screen()) else if (i > 0 && command !is Command.OpenApp) actions.settle()
            repeat(step.times) { actions.run(command, patient = i > 0, careful = true).takeIf(String::isNotEmpty)?.let(answers::add) }
            if (chooses) { actions.settle(); if (i == steps.lastIndex) return look("Fait.") }
        }
        return ToolResult(answers.joinToString(" ").ifEmpty { "Fait." })
    }

    private companion object {
        const val MAX_STEPS = 8
        val REFUSED = ToolResult("L'utilisateur a refusé. Arrête cette action.", isError = true)
    }
}
