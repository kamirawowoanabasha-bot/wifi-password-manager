package com.jarvis.perso

import com.jarvis.perso.Paths.By
import com.jarvis.perso.core.Labels
import com.jarvis.perso.core.Thing
import com.jarvis.perso.core.normalize

/**
 * Un son, un album ou une playlist, dans une application de musique : s'il n'est pas sous les yeux, il est dans la bibliothèque, ou la recherche le trouvera.
 * L'accueil de ces applications change tous les jours : ce qui s'y trouvait hier n'y est peut-être plus.
 */
class Music(
    private val finder: Finder,
    private val bars: SearchBars,
    private val paths: Paths,
    private val tell: (String, Boolean) -> Unit,
    private val confirm: suspend (String) -> Boolean,
    /** Écrit ce texte dans la recherche qui vient de s'ouvrir, et la lance. */
    private val ask: suspend (String) -> Unit,
) {
    /** Appuie sur [label], où qu'il soit dans [app], que l'utilisateur appelle [name]. */
    suspend fun click(label: String, exact: Boolean, app: String, name: String, approve: suspend (String) -> Boolean): String {
        val last = paths.of(app, label)?.by ?: By.PAGE
        // À l'accueil, l'application propose ce qu'elle veut : seul le nom exact y compte, et sans aller loin.
        val home = finder.atStart
        if (finder.seek(label, exact, turns = if (last != By.PAGE) 0 else if (home) 2 else Int.MAX_VALUE, By.PAGE, alikeMs = if (last != By.PAGE || home) Long.MAX_VALUE else 0, approve)) return ""
        val song = Labels.kindOf(label) == Thing.SONG
        val ways = when { last == By.SEARCH -> listOf(By.SEARCH, By.LIBRARY); song && last == By.PAGE -> listOf(By.SEARCH); else -> listOf(By.LIBRARY, By.SEARCH) }
        for (way in ways) if (if (way == By.LIBRARY) library(label, exact, app, approve) else search(label, exact, app, approve)) return ""
        finder.closest?.let { finder.same(it) }?.takeIf { it.element.interactive && confirm("Je ne vois pas « $label ». Tu veux dire « ${it.element.short} » ?") }?.let { near ->
            if (!finder.press(near)) throw NotPossible("Je n'arrive pas à appuyer sur « ${near.element.short} ».", aiMayHelp = true)
            paths.found(app, label, near.element.label, by = By.SEARCH)
            return ""
        }
        throw NotPossible("Je ne vois pas « $label », même en le cherchant dans $name.", aiMayHelp = true)
    }

    /** Un onglet de [app]. S'il n'est pas là, c'est qu'une autre page le cache : on repart de la première. */
    private suspend fun tab(app: String, name: String, match: Screen.(Element) -> Boolean): Finder.Hit? =
        finder.first(name, 2_000, match) ?: if (finder.reset(app)) finder.first(name, 8_000, match) else null

    private suspend fun library(label: String, exact: Boolean, app: String, approve: suspend (String) -> Boolean): Boolean {
        val tab = tab(app, "la bibliothèque") { isTab(it.piece) && LIBRARY.containsMatchIn(normalize(it.label)) } ?: return false
        tell("Je cherche « $label » dans ta bibliothèque", true)
        finder.press(tab)
        return finder.seek(label, exact, turns = Int.MAX_VALUE, By.LIBRARY, alikeMs = 0, approve)
    }

    private suspend fun search(label: String, exact: Boolean, app: String, approve: suspend (String) -> Boolean): Boolean {
        if (!bars.inApp(2_000) && !(finder.reset(app) && bars.inApp(8_000))) return false
        tell("Je cherche « $label » dans l'application", true)
        ask(if (exact) label else Labels.namesFor(label).let { it.getOrNull(1).takeIf { Labels.kindOf(label) != null } ?: label })
        if (finder.seek(label, exact, turns = 1, By.SEARCH, alikeMs = 1_000, approve)) return true
        // Tout est mélangé dans les résultats : un filtre ne garde que les albums, ou que les titres.
        val kind = Labels.kindOf(label) ?: paths.of(app, label)?.kind ?: return false
        val filter = finder.first("le filtre", 600) { !isTab(it.piece) && normalize(it.label) in kind.words.filter { word -> word.endsWith("s") } } ?: return false
        finder.press(filter)
        return finder.seek(label, exact, turns = 1, By.SEARCH, alikeMs = 1_000, approve)
    }

    private companion object {
        val LIBRARY = Regex("^(?:(?:la |ma |ta |votre |your )?(?:bibliotheque|library)|favoris|ma musique|collection)\\b")
    }
}
