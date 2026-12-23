package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Safety
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay
import org.json.JSONObject

/** Traduit les choix de l'IA en actions, avec des garde-fous qu'elle ne peut pas contourner. */
class AgentHands(
    private val actions: PhoneActions,
    private val confirm: suspend (String) -> Boolean,
    private val photo: suspend (front: Boolean) -> ByteArray,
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
        "open_app" -> {
            val said = try { actions.openApp(input.getString("name")) } catch (e: NotPossible) { throw NotPossible("${e.message}\nApplications installées : ${actions.appNames()}") }
            actions.settle()
            look(said)
        }
        "observe_screen" -> look()
        "view_screenshot" -> {
            guard(control.screen())
            val bitmap = control.screenshot()
            if (bitmap == null) ToolResult("Cette application interdit les captures d'écran.", isError = true)
            else ToolResult("Écran actuel", CameraEyes.toJpeg(bitmap))
        }
        "tap" -> tap(input.optInt("id", -1))
        "type_text" -> {
            val field = if (input.has("id") && !input.isNull("id")) element(input.getInt("id")) else null
            guard(control.screen())
            if (!control.type(input.getString("text"), field)) throw NotPossible("Impossible d'écrire ici (aucun champ, ou champ de mot de passe).")
            delay(500)
            look()
        }
        "press_enter" -> enter()
        "scroll" -> {
            guard(control.screen())
            when (input.optString("direction")) {
                "up" -> control.scroll(Direction.UP)
                "left" -> control.swipe(Direction.LEFT)
                "right" -> control.swipe(Direction.RIGHT)
                else -> control.scroll(Direction.DOWN)
            }
            delay(800)
            look()
        }
        "system_action" -> {
            val action = when (input.optString("action")) {
                "back" -> AccessibilityService.GLOBAL_ACTION_BACK
                "home" -> AccessibilityService.GLOBAL_ACTION_HOME
                "recents" -> AccessibilityService.GLOBAL_ACTION_RECENTS
                "notifications" -> AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS
                "quick_settings" -> AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS
                else -> throw NotPossible("Action inconnue.")
            }
            control.performGlobalAction(action)
            delay(900)
            look()
        }
        "take_photo" -> ToolResult("Photo prise à l'instant", photo(input.optString("camera") == "front"))
        else -> ToolResult("Outil inconnu : $tool", isError = true)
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

    private suspend fun tap(id: Int): ToolResult {
        val target = element(id)
        guard(control.screen())
        // Le bouton doit être encore là, avec le même libellé que celui que l'IA a vu.
        if (!target.node.refresh()) throw NotPossible("L'écran a changé. Rappelle observe_screen.")
        if (Safety.needsConfirmation(target.label, target.node.contentDescription?.toString(), target.viewId?.substringAfter('/'))) {
            val draft = control.screen().elements.firstOrNull { it.kind == "champ" && control.fieldText(it.node).isNotBlank() }?.let { control.fieldText(it.node) }
            val about = if (draft != null && PhoneControlService.isSendButton(target)) " pour envoyer : « ${draft.take(200)} »" else ""
            if (!confirm("J'appuie sur « ${target.label.take(60)} »$about ?")) return ToolResult("L'utilisateur a refusé. Arrête cette action.", isError = true)
        }
        if (!control.click(target)) throw NotPossible("Cet élément ne réagit pas.")
        delay(1_100)
        return look()
    }

    private suspend fun enter(): ToolResult {
        val screen = control.screen()
        guard(screen)
        val field = control.focusedField() ?: throw NotPossible("Aucun champ actif.")
        val hint = normalize(listOfNotNull(field.hintText, field.viewIdResourceName?.substringAfter('/'), field.contentDescription).joinToString(" "))
        val isSearch = Regex("search|recherch|cherch|url|query|adresse web").containsMatchIn(hint)
        if (!isSearch && !confirm("Je valide « ${control.fieldText(field).take(200)} » ?")) return ToolResult("L'utilisateur a refusé. Arrête cette action.", isError = true)
        if (!control.pressEnter()) throw NotPossible("La touche Entrée n'est pas disponible ici.")
        delay(1_200)
        return look()
    }

    private suspend fun command(text: String): ToolResult {
        val command = CommandParser.parse(text) ?: return ToolResult("Ordre non reconnu, utilise les autres outils.", isError = true)
        when (command) {
            is Command.Click, is Command.TypeText, is Command.SearchHere -> return ToolResult("Utilise tap ou type_text.", isError = true)
            is Command.Teach, is Command.Gestures, Command.CameraOff, is Command.Look, Command.Stop, Command.Sleep -> return ToolResult("Ordre réservé à l'utilisateur.", isError = true)
            is Command.Call -> if (!confirm("J'appelle ${command.contact} ?")) return ToolResult("L'utilisateur a refusé.", isError = true)
            Command.ReadScreen -> return look()
            else -> Unit
        }
        return ToolResult(actions.run(command).ifEmpty { "Fait." })
    }
}
