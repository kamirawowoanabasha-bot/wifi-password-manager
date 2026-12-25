package com.jarvis.perso

import com.jarvis.perso.core.Labels
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.normalize

/** Un nom à trouver à l'écran. [path] : où il était la dernière fois. Les notes sont gardées : les mêmes textes reviennent à chaque lecture. */
internal class Wanted(label: String, exact: Boolean = false, val path: Paths.Path? = null) {
    private val names = if (exact) listOf(label) else Labels.namesFor(label)
    /** « Le son Bottega » se dit d'une ligne de liste : elle vaut la peine de défiler longtemps. */
    val listed = names.size > 1
    /** Un album ne se confond pas avec le son qui porte son nom. */
    private val kind = if (exact) path?.kind else Labels.kindOf(label)
    private val title = path?.name?.let(::titleOf)
    private val notes = HashMap<String, Double>()

    fun note(text: String): Double = notes.getOrPut(text) {
        val fits = fits(text)
        val best = names.withIndex().maxOf { (i, name) -> likeness(name, text) - i * 0.01 } + fits
        when {
            path == null -> best
            text.take(120) == path.name -> maxOf(best, KNOWN) + 0.01
            titleOf(text) == title && best >= WEAK && fits >= 0 -> maxOf(best, KNOWN)
            else -> best
        }
    }

    /** La ligne dit souvent elle-même ce qu'elle est : « Destin · Album · Ninho ». */
    private fun fits(text: String): Double = if (kind == null) 0.0 else when (Labels.kindOf(names.getOrElse(1) { names[0] }, text) ?: Labels.kindOf(titleOf(text), text)) { null -> 0.0; kind -> 0.005; else -> -0.5 }

    private fun likeness(name: String, text: String): Double {
        val wanted = normalize(name)
        if (wanted == normalize(text)) return 1.0
        val parts = text.split(" · ").filter { it.isNotBlank() }
        var best = 0.0
        for ((i, part) in parts.withIndex()) {
            val shown = normalize(part.take(120))
            // « Bottega » plutôt que « Bottega, remix de l'été ».
            val extra = (shown.count { it == ' ' } - wanted.count { it == ' ' }).coerceIn(0, 6)
            best = maxOf(best, (NameMatcher.likeness(name, part.take(120)) - extra * 0.01) * if (i == 0) 1.0 else 0.97)
        }
        if (parts.size > 1) best = maxOf(best, NameMatcher.likeness(name, text.take(120)) * 0.94, owned(wanted, parts))
        // « Plus d'options pour Bottega » n'est pas Bottega.
        val aside = ASIDE.find(normalize(text))?.value
        return if (aside != null && !wanted.startsWith(aside)) best - 0.2 else best
    }

    /** « Destin de Ninho » : un titre, et un nom que donnent les détails de la même ligne. */
    private fun owned(wanted: String, parts: List<String>): Double = OF.findAll(wanted).maxOfOrNull { of ->
        val (what, who) = wanted.take(of.range.first) to wanted.drop(of.range.last + 1)
        if (NameMatcher.likeness(what, parts[0].take(120)) >= NameMatcher.SURE && parts.drop(1).any { NameMatcher.likeness(who, it.take(120)) >= 0.7 }) 0.96 else 0.0
    } ?: 0.0

    /** C'est ce nom tel quel, ou ce qu'on avait trouvé la dernière fois, et non un nom qui sonne pareil. */
    fun exact(text: String): Boolean = names.any { name -> normalize(name).let { it == titleOf(text) || it == normalize(text.split(MARK).first()) } } || path != null && note(text) >= KNOWN

    private fun titleOf(text: String) = normalize(text.substringBefore(" · "))

    private fun noted(screen: Screen, player: Boolean): Sequence<Pair<Element, Double>> = screen.elements.asSequence()
        .filter { it.node.isEnabled && (!it.field || it.node.isShowingHintText || it.node.text.isNullOrEmpty()) && screen.inPlayer(it) == player }
        .map { it to note(it.label) }
        .filter { it.second >= WEAK }
        // Derrière la barre du bas, l'application peut appuyer elle-même sur la ligne, mais pas un doigt. Et à noms égaux, c'est celle que l'on voit.
        .mapNotNull { (element, note) -> if (!screen.covered(element.piece)) element to note else if (screen.answers(element.piece)) element to note - 0.03 else null }

    private fun value(noted: Pair<Element, Double>) = noted.second + if (noted.first.interactive) 0.05 else 0.0

    fun best(screen: Screen, player: Boolean = false): Finder.Hit? = noted(screen, player).maxByOrNull(::value)?.let { (element, note) -> Finder.Hit(screen, element, note) }

    /** Tous ceux qui portent aussi bien ce nom, dans l'ordre de l'écran. */
    fun twins(screen: Screen): List<Element> {
        val all = noted(screen, player = false).toList()
        val top = all.maxOfOrNull(::value) ?: return emptyList()
        return if (all.maxOf { it.second } < NameMatcher.SURE) emptyList() else all.filter { value(it) > top - 0.001 }.map { it.first }
    }

    private companion object {
        const val WEAK = 0.6
        const val KNOWN = 0.95
        val OF = Regex(" (?:de|d|du|des|par) ")
        /** Ce qui sépare un titre de ses détails, quand l'application met tout dans le même texte. */
        val MARK = Regex(" [·•|–-] |, |\\n")
        val ASIDE = Regex("^(?:plus d options|autres options|options|menu|more|ajouter|aimer|j aime|like|telecharger|download|supprimer|retirer|partager|share|effacer|modifier|masquer|remove|add|lire|lecture|play|rechercher|recherche|search)\\b")
    }
}
