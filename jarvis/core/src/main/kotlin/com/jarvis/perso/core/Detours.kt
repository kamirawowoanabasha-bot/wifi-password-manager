package com.jarvis.perso.core

/** « Va sur la barre de recherche, écris Spotify, rentre » : pour ouvrir une application, autant l'ouvrir. C'est plus rapide, et ça marche à tous les coups. */
object Detours {
    /** L'application de recherche du téléphone, qui s'ouvre quand on touche la barre. */
    private val SEARCHERS = setOf("google", "recherche", "rechercher", "recherche google", "finder", "recherche finder", "samsung finder")

    /**
     * Les mêmes ordres, sans passer par la barre du téléphone quand elle ne sert qu'à ouvrir une application.
     * [start] : ils partent de l'écran d'accueil. [app] : le nom exact de l'application que ce texte désigne, ou null.
     */
    fun direct(steps: List<Step>, start: Boolean = true, app: (String) -> String?): List<Step> {
        val result = mutableListOf<Step>()
        var home = start
        var at = 0
        while (at < steps.size) {
            val command = steps[at].command
            val found = if (home || command == Command.SearchBar(phone = true) || command is Command.SearchHere && command.phone) opened(steps, at, app) else null
            if (found != null) {
                while (result.lastOrNull()?.command == Command.Home) result.removeLast()
                result += Step("ouvre ${found.app}", Command.OpenApp(found.app))
                at = found.next
                home = false
                continue
            }
            val last = result.lastOrNull()?.command
            when {
                // Une recherche valide toute seule.
                command == Command.Enter && (last is Command.WebSearch || last is Command.SearchHere) -> Unit
                home && command is Command.SearchBar -> result += steps[at].copy(command = Command.SearchBar(phone = true))
                home && command is Command.SearchHere -> result += steps[at].copy(command = command.copy(phone = true))
                else -> result += steps[at]
            }
            home = command == Command.Home || home && command != null && command.standsAlone
            at++
        }
        return result
    }

    private class Found(val app: String, val next: Int)

    /** Les ordres qui commencent en [from] ne font qu'ouvrir une application : laquelle, et où reprendre ensuite. */
    private fun opened(steps: List<Step>, from: Int, app: (String) -> String?): Found? {
        var at = from
        fun command() = steps.getOrNull(at)?.command
        fun searcher() = (command() as? Command.OpenApp)?.name?.let(::normalize) in SEARCHERS
        // « Ouvre Google, écris Spotify » : là, il faut en plus qu'il touche Spotify.
        var sure = !searcher()
        while (CommandParser.isSearch(command()) || searcher()) at++
        val said = when (val command = command()) {
            is Command.TypeText -> command.text
            is Command.SearchHere -> command.query
            is Command.WebSearch -> { sure = false; command.query }
            else -> return null
        }
        var entered = command() !is Command.TypeText
        at++
        while (command() == Command.Enter || searcher()) { entered = true; at++ }
        val wanted = app(said)
        val next = command()
        val touched = when (next) {
            is Command.Click -> next.label.takeIf { next.on == null && !next.long }
            is Command.OpenApp -> next.name
            else -> null
        }
        // Il l'a touchée dans les résultats, parfois avant d'avoir écrit son nom en entier.
        val named = touched?.let(app)
        if (named != null && (named == wanted || normalize(said).let { it.length > 1 && normalize(named).startsWith(it) })) return Found(named, at + 1)
        if (wanted == null || !sure) return null
        if (touched != null && normalize(touched).startsWith(normalize(wanted) + " ")) return Found(wanted, at + 1)
        return when {
            next == Command.Click("Envoyer") || next is Command.Click && Safety.needsConfirmation(next.label) -> null
            // Rien n'est validé, et rien ne suit : il voulait seulement l'écrire.
            next == null || !next.dependsOnScreen -> if (entered && steps[at - 1].command.let { it !is Command.SearchHere }) Found(wanted, at) else null
            else -> Found(wanted, at)
        }
    }
}
