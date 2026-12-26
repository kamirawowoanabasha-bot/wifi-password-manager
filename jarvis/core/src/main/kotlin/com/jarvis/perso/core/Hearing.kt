package com.jarvis.perso.core

/** Choisit entre plusieurs écoutes de la même phrase. */
object Hearing {
    /** Chaque ordre de la phrase est compris. */
    const val CLEAR = 2.0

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

    /**
     * Garde la plus claire de ces écoutes ; la première, si elles se valent. Tant qu'aucune n'est claire, [again] relit la phrase, au plus [tries] fois.
     * Si rien n'est clair, l'ordre qui sonne pareil l'emporte : voir [Nearest].
     * [more] : quelque chose suit « Jarvis », même si rien n'en est écrit.
     */
    fun clearest(heard: List<String>, tries: Int, clarity: (String) -> Double, more: Boolean = false, again: (Int) -> String): String {
        val all = heard.toMutableList()
        var best = heard.maxBy(clarity)
        if (!more && WakeWord.find(best)?.isBlank() == true) return best // « Jarvis » tout seul : la demande suit.
        var score = clarity(best)
        for (time in 0 until tries) {
            if (score >= CLEAR) break
            val other = again(time).also { all += it }
            val value = clarity(other)
            if (value > score) { best = other; score = value }
        }
        if (score >= CLEAR) return best
        return all.filter { clarity(it) > 0 }.mapNotNull(Nearest::mend).maxByOrNull { it.second }?.first?.takeIf { clarity(it) >= CLEAR } ?: best
    }
}
