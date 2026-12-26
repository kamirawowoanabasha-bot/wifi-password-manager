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
    private val ask: suspend (String, Element) -> Unit,
) {
    /** Appuie sur [label], où qu'il soit dans [app], que l'utilisateur appelle [name]. */
    suspend fun click(label: String, exact: Boolean, app: String, name: String, approve: suspend (String) -> Boolean): String {
        val last = paths.of(app, label)?.by ?: By.PAGE
        // À l'accueil, l'application propose ce qu'elle veut : seul le nom exact y compte, et sans aller loin.
        val home = finder.atStart
        // Quand il a déjà fallu aller le chercher, inutile d'attendre qu'il apparaisse tout seul.
        val here = if (last != By.PAGE) finder.glance(label, exact, approve) else finder.seek(label, exact, turns = if (home) 2 else Int.MAX_VALUE, By.PAGE, alikeMs = if (home) Long.MAX_VALUE else 0, approve)
        if (here) return ""
        val patience = if (home && last != By.PAGE) 12_000L else 2_000L
        val song = Labels.kindOf(label) == Thing.SONG
        val ways = when { last == By.SEARCH -> listOf(By.SEARCH, By.LIBRARY); song && last == By.PAGE -> listOf(By.SEARCH); else -> listOf(By.LIBRARY, By.SEARCH) }
        for ((i, way) in ways.withIndex()) {
            val limit = if (i == 0) patience else 2_000L
            if (if (way == By.LIBRARY) library(label, exact, app, limit, approve) else search(label, exact, app, limit, approve)) return ""
        }
        finder.closest?.let { finder.same(it) }?.takeIf { it.element.interactive && confirm("Je ne vois pas « $label ». Tu veux dire « ${it.element.short} » ?") }?.let { near ->
            if (!finder.press(near)) throw NotPossible("Je n'arrive pas à appuyer sur « ${near.element.short} ».", aiMayHelp = true)
            paths.found(app, label, near.element.label, by = By.SEARCH)
            return ""
        }
        throw NotPossible("Je ne vois pas « $label », même en le cherchant dans $name.", aiMayHelp = true)
    }

    /** Ce que donne [look], qui a un temps limité. Si rien ne vient, c'est qu'une autre page cache les onglets de [app] : on repart de la première. */
    private suspend fun <T : Any> from(app: String, limitMs: Long, look: suspend (Long) -> T?): T? = look(limitMs) ?: if (finder.reset(app)) look(8_000) else null

    private suspend fun library(label: String, exact: Boolean, app: String, limitMs: Long, approve: suspend (String) -> Boolean): Boolean {
        val tab = from(app, limitMs) { limit -> finder.first("la bibliothèque", limit) { isTab(it.piece) && LIBRARY.containsMatchIn(normalize(it.label)) } } ?: return false
        tell("Je cherche « $label » dans ta bibliothèque", true)
        finder.press(tab)
        // Plus loin, la recherche ira plus vite.
        return finder.seek(label, exact, turns = 8, By.LIBRARY, alikeMs = 0, approve)
    }

    private suspend fun search(label: String, exact: Boolean, app: String, limitMs: Long, approve: suspend (String) -> Boolean): Boolean {
        val field = from(app, limitMs, bars::inApp) ?: return false
        tell("Je cherche « $label » dans l'application", true)
        ask(if (exact) label else Labels.namesFor(label).let { it.getOrNull(1).takeIf { Labels.kindOf(label) != null } ?: label }, field)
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
