package com.jarvis.perso.core

/** Choisit entre plusieurs écoutes de la même phrase. */
object Hearing {
    /** Chaque ordre de la phrase est compris. */
    const val CLEAR = 2.0

    /** De combien décaler les relectures, en secondes, de la plus utile à la moins utile (mesuré sur dix voix). */
    private val SHIFTS = listOf(0.8f, 0.32f)

    /**
     * À quel point une phrase veut dire quelque chose pour Jarvis, de 0 à [CLEAR].
     * [called] : on lui parle déjà, son nom n'est plus nécessaire. [ai] : une IA répondra aux questions.
     */
    fun clarity(text: String, called: Boolean = false, ai: Boolean = false): Double {
        val request = WakeWord.find(text) ?: if (called) text else return 0.0
        if (request.isBlank()) return 0.5
        if (Phrasebook.find(request) != null) return CLEAR
        if (ai && CommandParser.looksLikeQuestion(request)) return CLEAR
        val steps = CommandParser.plan(request)
        return 1 + steps.count { it.command != null }.toDouble() / steps.size
    }

    /** Une réécoute n'apprendrait rien : c'est l'une des phrases de l'utilisateur, ou un ordre tout simple, sans nom ni nombre. */
    fun sure(text: String, called: Boolean = false): Boolean {
        val request = WakeWord.find(text) ?: if (called) text else return false
        return Phrasebook.find(request) != null || CommandParser.plan(request).all { it.command != null && simple(it.command) }
    }

    private fun simple(command: Command) = when (command) {
        is Command.Volume -> command.percent == null
        is Command.Swipe -> command.at == null
        is Command.OpenPlayer -> command.song == null
        is Command.Lyrics -> command.line == null
        is Command.Torch, is Command.MediaControl, is Command.Scroll, is Command.Gestures, Command.CameraOff, Command.Home, Command.Back, Command.Recents, Command.ReadNotifications, Command.QuickSettings,
        Command.Screenshot, Command.Lock, Command.ReadScreen, Command.TakePhoto, Command.Time, Command.Date, Command.Battery, Command.Stop, Command.Help, Command.Greeting, Command.Recall, Command.ReadReminders -> true
        else -> false
    }

    /** Relit une phrase, au plus [tries] fois, tant qu'elle n'est pas claire. [again] la relit avec un décalage. */
    fun clearest(first: String, tries: Int, clarity: (String) -> Double, again: (Float) -> String): String {
        if (WakeWord.find(first)?.isBlank() == true) return first // « Jarvis » tout seul : la demande suit.
        var best = first
        var score = clarity(first)
        for (shift in SHIFTS.take(tries)) {
            if (score >= CLEAR) break
            val other = again(shift)
            val value = clarity(other)
            if (value > score) { best = other; score = value }
        }
        return best
    }
}
