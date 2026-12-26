package com.jarvis.perso.core

/**
 * Retient comment la petite oreille écrit « Jarvis » quand c'est cet utilisateur qui le dit : « J'arrive », « Charlie », « Garvie »…
 * Un nom retenu ne compte que suivi d'un ordre clair : voir [WakeWord.learned].
 */
class NameLearner {
    private class Missed(val name: String, val orders: List<Any?>, val at: Long)

    private var missed: Missed? = null
    private val once = mutableSetOf<String>()

    /** Cette phrase n'a réveillé personne. Si elle est aussitôt redite avec son nom, c'est qu'il l'avait mal entendu. */
    fun ignored(text: String, now: Long) {
        val (name, order) = WakeWord.split(text) ?: return
        missed = Missed(name, meaning(order), now)
    }

    /** Un ordre bien reçu : renvoie la façon d'écrire « Jarvis » à retenir s'il répète la phrase ignorée juste avant. */
    fun understood(order: String, now: Long): String? {
        val name = missed?.takeIf { now - it.at < REPEAT_MS && it.orders == meaning(order) }?.name ?: return null
        missed = null
        // « Paris » ou « Karim » ne ressemblent pas à « Jarvis » : on attend que cela se reproduise.
        return name.takeIf { WakeWord.maybe(it) || !once.add(normalize(it)) }
    }

    /** Ce que donne une phrase de l'entraînement. */
    sealed interface Heard {
        /** Son nom et l'ordre étaient déjà bien compris. */
        data object Well : Heard
        /** L'ordre est compris, mais son nom s'écrit [name]. */
        data class Learned(val name: String) : Heard
        data object Badly : Heard
    }

    companion object {
        private const val REPEAT_MS = 20_000

        /** À lire pendant l'entraînement. Les débuts sont variés : le « s » de « Jarvis » se colle au mot qui suit. */
        val LESSON = listOf("Jarvis, quelle heure est-il ?", "Jarvis, ouvre YouTube", "Jarvis, monte le son", "Jarvis, vidéo suivante", "Jarvis, baisse la luminosité")

        private fun meaning(order: String): List<Any?> = Phrasebook.find(order)?.let { listOf(it.name) } ?: CommandParser.plan(order).map { it.command }
        private fun kind(order: String) = CommandParser.plan(order).first().command?.let { it::class }

        /** [asked] : la phrase à lire. [heard] : ce que l'oreille en a fait. */
        fun lesson(asked: String, heard: String): Heard {
            val expected = kind(WakeWord.find(asked)!!)
            if (WakeWord.find(heard)?.let(::kind) == expected) return Heard.Well
            val (name, order) = WakeWord.split(heard) ?: return Heard.Badly
            return if (kind(order) == expected) Heard.Learned(name) else Heard.Badly
        }
    }
}
