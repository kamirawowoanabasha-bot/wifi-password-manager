package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay

/** Trouve où chercher : la recherche de l'application ouverte, ou la barre du téléphone. */
class SearchBars(
    private val service: () -> PhoneControlService,
    private val finder: Finder,
    private val settings: Settings,
    private val isHome: (String?) -> Boolean,
    /** Ouvre la recherche d'Android. Faux si ce téléphone n'en a pas. */
    private val open: () -> Boolean,
) {
    /** Les endroits où un téléphone range sa barre : en bas de l'écran d'accueil, sur la page d'à côté, ou avec toutes les applications. À défaut, la recherche d'Android. */
    private enum class Place { HOME, NEXT, DRAWER, ANDROID }

    /** Le bouton ou la zone de recherche de l'application ouverte. */
    fun here(screen: Screen): Element? = screen.elements.firstOrNull { it.interactive && it.node.isEnabled && isSearch(it) }

    /** Va dans la recherche de l'application ouverte. Faux si elle n'en a pas, ou n'en montre pas à temps. */
    suspend fun inApp(limitMs: Long): Boolean {
        val button = finder.first("la recherche", limitMs) { isSearch(it) } ?: return false
        finder.press(button)
        // Dans certaines applications, la page de recherche s'ouvre d'abord, avec un faux champ à toucher.
        return finder.field(patient = true, door = FIELD) != null
    }

    /** Va sur la barre de recherche du téléphone, où qu'elle soit, en commençant par là où elle était la dernière fois. Faux s'il n'y en a pas. */
    suspend fun onPhone(): Boolean {
        val last = settings.searchPlace
        for (place in Place.entries.sortedByDescending { it.name == last }) if (reach(place)) { settings.searchPlace = place.name; return true }
        return false
    }

    private suspend fun reach(place: Place): Boolean {
        val control = service()
        if (place == Place.ANDROID) return open() && finder.field(patient = true, door = FIELD) != null
        val direction = when (place) { Place.NEXT -> Direction.LEFT; Place.DRAWER -> Direction.UP; else -> null }
        // Elle est peut-être déjà sous les yeux.
        val seen = if (isHome(control.front())) control.screen().let { screen -> bar(screen)?.let { Finder.Hit(screen, it, 1.0) } } else null
        val bar = seen ?: run {
            if (!home(control)) return false
            if (direction != null) control.swipe(direction)
            look(control, if (direction == null) 900 else 1_600)
        } ?: return false
        finder.press(bar)
        return finder.field(patient = true, door = FIELD) != null
    }

    /** Retourne à la première page de l'écran d'accueil. */
    private suspend fun home(control: PhoneControlService): Boolean {
        val before = control.signature()
        val away = !isHome(control.front())
        control.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        val start = PhoneControlService.now()
        while (PhoneControlService.now() - start < (if (away) 3_000 else 700)) {
            delay(LOOK_MS)
            if (isHome(control.front()) && control.signature() != before) return true
        }
        return isHome(control.front())
    }

    private suspend fun look(control: PhoneControlService, limitMs: Long): Finder.Hit? {
        val start = PhoneControlService.now()
        while (true) {
            val screen = control.screen()
            if (isHome(screen.packageName)) bar(screen)?.let { return Finder.Hit(screen, it, 1.0) }
            if (PhoneControlService.now() - start >= limitMs) return null
            delay(LOOK_MS)
        }
    }

    /** La barre se reconnaît à son nom et à sa largeur : « Google » peut aussi être une simple icône, et le micro est à côté. */
    private fun bar(screen: Screen): Element? {
        val size = service().resources.displayMetrics
        val found = screen.elements.filter { it.node.isEnabled && (isSearch(it) || it.viewId?.startsWith(GOOGLE) == true) }
        return found.filter { it.box.width * 100 >= size.widthPixels * 35 && it.box.height * 8 <= size.heightPixels }.maxWithOrNull(compareBy({ it.field }, { it.interactive }, { it.box.width }))
            ?: found.firstOrNull { it.interactive && ALONE.matches(normalize(it.label)) }
    }

    /** Ne pas confondre avec le micro ni l'appareil photo de la même barre. */
    private fun isSearch(element: Element): Boolean =
        element.label.split(" · ").map(::normalize).any { SEARCH.containsMatchIn(it) && !BESIDE.containsMatchIn(it) } || element.viewId?.substringAfter('/')?.lowercase()?.let { "search" in it && !BESIDE_ID.containsMatchIn(it) } == true

    private companion object {
        const val LOOK_MS = 120L
        /** Le widget de Google, posé sur l'écran d'accueil. */
        const val GOOGLE = "com.google.android.googlequicksearchbox:"
        val SEARCH = Regex("^(?:rechercher?|search|recherche)\\b|\\brechercher\\b")
        val BESIDE = Regex("\\b(?:vocale?|voix|voice|micro|image|photo|appareil|lens|annuler|effacer|cancel|clear)\\b")
        val BESIDE_ID = Regex("voice|mic|lens|camera|clear|cancel|close|back|result|suggest|history|recent")
        val ALONE = Regex("rechercher?|recherche|search|(?:recherche )?finder")
        /** Un faux champ, sur une page de recherche. */
        val FIELD = Regex("\\b(?:rechercher?|search|ecouter|listen|chercher|trouver)\\b")
    }
}
