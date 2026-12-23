package com.jarvis.perso.core

/** Comprend les ordres courants en français. Renvoie null quand il faut passer la main à l'IA. */
object CommandParser {
    private val POLITE = Regex("^(?:(?:s il te plait|s il vous plait|stp|est ce que tu peux|est ce que tu pourrais|tu peux|peux tu|tu pourrais|pourrais tu|je veux que tu|je voudrais que tu|j aimerais que tu|alors|et|euh|bon|ok|(?:dis|dit)(?! (?:a|au) )|hey|he|maintenant|vas y) )+")
    private val POLITE_END = Regex("(?: (?:s il te plait|s il vous plait|stp|merci|jarvis|jarvi|jarvie))+$")
    private val CHAINED = Regex(" (?:et|puis|ensuite|apres) (?:puis |ensuite |apres )?(?:ouvre|ouvrir|lance|mets|met|envoie|appelle|clique|appuie|cherche|recherche|ecris|dis|lis|allume|eteins|va|reponds|active|baisse|monte|descends|ajoute|regarde|supprime|prends)\\b")

    /** « WhatsApp à » est souvent transcrit d'une drôle de façon par le modèle de voix. */
    private val HEARD_WHATSAPP = Regex("(?:\\b(?:de |sur )?(?:whatsappa|watsappa|ouate ?sapa|où happe à|ou happe à|au[ -]dessap{1,2}a|au tsap{1,2}a))\\b", RegexOption.IGNORE_CASE)

    fun parse(text: String): Command? {
        val u = Utterance(text.replace(HEARD_WHATSAPP, "WhatsApp à"))
        val n = u.norm
        val start = POLITE.find(n)?.value?.length ?: 0
        val end = POLITE_END.find(n)?.range?.first ?: n.length
        if (start >= end) return null
        val s = n.substring(start, end)

        fun group(m: MatchResult, name: Int): String {
            val r = m.groups[name]?.range ?: return ""
            return u.originalOf(r.first + start..r.last + start)
        }
        fun rx(pattern: String) = Regex("^(?:$pattern)$").find(s)

        // Les messages passent avant tout : leur texte peut contenir n'importe quel mot.
        message(s, ::group)?.let { return it }
        rx("(?:ecris|ecrit|tape|saisis|saisi) (?!un |une |le |a )(.+)")?.let { return Command.TypeText(group(it, 1)) }

        if (CHAINED.containsMatchIn(s)) return null
        simple(s)?.let { return it }
        quantities(Numbers.toDigits(s))?.let { return it }

        rx("(?:appelle|appel|appeler|telephone a|telephoner a|passe un appel a|compose le) (?:moi )?(.+)")?.let { return Command.Call(group(it, 1)) }
        rx("(?:mets|met|joue|lance|lis|ecoute|cherche|recherche)(?: moi)? (?:la video |la musique |la chanson |le son |une video de |des videos de |de la musique de )?(.+?) (?:sur|dans) (youtube|spotify|deezer|youtube music)")
            ?.let { return Command.PlayOn(group(it, 1), it.groupValues[2]) }
        rx("(?:emmene moi|amene moi|conduis moi|guide moi|navigue|itineraire|va|on va|l itineraire|donne moi l itineraire)(?: (?:pour aller|vers|jusqu|pour))? (?:a la|a l|a|au|aux|chez|vers|jusqu a) (.+)")
            ?.let { return Command.Navigate(group(it, 1)) }
        rx("(?:cherche|recherche|google|fais une recherche sur|trouve)(?: moi)? (.+?)(?: (?:sur|dans) (?:internet|google|le web|chrome))?")
            ?.let { return Command.WebSearch(group(it, 1)) }
        rx("(?:clique|clic|appuie|appui|touche|tape|selectionne|choisis) (?:sur |a )?(?:le bouton |la touche |l onglet |le |la |l |les )?(.+)")
            ?.let { return Command.Click(group(it, 1)) }
        rx("(?:ouvre|ouvrir|ouvres|ouvert|lance|lancer|demarre|va sur|va dans|affiche)(?: moi)? (?:l application |l appli |l app |application |le |la |les |l |mon |ma |mes )?(.+)")
            ?.let { return openApp(group(it, 1)) }
        return look(s, u.original)
    }

    private fun openApp(name: String): Command? {
        val n = normalize(name)
        // « ouvre WhatsApp dans la conversation de Paul » demande de l'IA.
        return if (n.split(' ').size > 4) null else Command.OpenApp(name)
    }

    private fun message(s: String, group: (MatchResult, Int) -> String): Command? {
        val whatsapp = Regex("\\b(?:whatsapp|what s app|whats app|watsapp|wat sap|ouate sap)\\b").containsMatchIn(s)
        val app = "(?:(?:whatsapp|what s app|whats app|watsapp|sms) )?"
        val via = "(?:(?:sur|par|de|en) (?:whatsapp|what s app|whats app|watsapp|sms|message) )?"
        val send = "(?:envoie|envoi|envoyer|envoies|ecris|ecrit|ecrire)(?: moi)?"
        val patterns = listOf(
            "^$send (?:un |une |le )?(?:message |texto |sms |mot )?$via$app$via(?:a|au) (.+?) $via(?:pour (?:lui )?dire (?:que |qu )?|en disant (?:que |qu )?|disant (?:que |qu )?|et dis lui (?:que |qu )?|et dis (?:que |qu )?|avec le texte |le message )(.+)$",
            "^(?:dis|dit|dire|previens|previent) (?:a |au )?(.+?) $via(?:que |qu )(.+)$",
            "^$send (?:un |une )?(?:message |texto |sms |mot )$via$app$via(?:a|au) ((?:mon |ma )?[a-z0-9]+) $via(.+)$",
            "^$send $app$via(?:a|au) ((?:mon |ma )?[a-z0-9]+) $via(.+)$",
        )
        for (p in patterns) {
            val m = Regex(p).find(s) ?: continue
            val contact = group(m, 1).trim(',', ':', ' ')
            if (normalize(contact) in setOf("moi", "lui", "elle", "eux")) return null
            return Command.SendMessage(if (whatsapp) Channel.WHATSAPP else Channel.SMS, contact, group(m, 2).trim(',', ':', ' '))
        }
        return null
    }

    private fun has(s: String, pattern: String) = Regex("^(?:$pattern)$").containsMatchIn(s)

    private fun simple(s: String): Command? = when {
        has(s, "stop|arrete|arrete toi|arrete tout|annule|laisse tomber|tais toi|silence|chut|c est bon arrete") -> Command.Stop
        has(s, "arrete (?:de m ecouter|d ecouter|l ecoute)|dors|va dormir|mets toi en veille|desactive toi|eteins toi|au revoir|bonne nuit") -> Command.Sleep
        has(s, "aide|aide moi|que (?:sais|peux) tu faire|qu est ce que tu (?:sais|peux) faire|tu (?:sais|peux) faire quoi") -> Command.Help
        has(s, "bonjour|salut|coucou|bonsoir|ca va|comment ca va|tu es la|t es la|merci") -> Command.Greeting
        has(s, "(?:allume|active|mets)(?: moi)? (?:la |ma )?(?:lampe(?: torche| de poche| sorte| du telephone)?|lente torche|torche|lumiere|flash)") -> Command.Torch(true)
        has(s, "(?:eteins|eteint|etends|coupe|desactive|arrete)(?: moi)? (?:la |ma )?(?:lampe(?: torche| de poche| sorte| du telephone)?|lente torche|torche|lumiere|flash)") -> Command.Torch(false)
        has(s, "(?:monte|augmente|hausse)(?: (?:un peu))?(?: le)? (?:volume|son)(?: un peu)?|plus fort|mets plus fort") -> Command.Volume(delta = 2)
        has(s, "(?:baisse|diminue|reduis)(?: (?:un peu))?(?: le)? (?:volume|son)(?: un peu)?|moins fort|mets moins fort") -> Command.Volume(delta = -2)
        has(s, "(?:coupe|enleve|desactive)(?: le)? (?:volume|son)|(?:mets(?: toi)?|passe) en (?:silencieux|muet|mode silencieux)") -> Command.Volume(percent = 0)
        has(s, "(?:mets )?(?:le )?(?:volume|son) (?:a fond|au maximum|au max)") -> Command.Volume(percent = 100)
        has(s, "(?:mets |met )?(?:en )?pause|mets la musique en pause|(?:arrete|coupe|stoppe)(?: la)? (?:musique|video|chanson|lecture)") -> Command.MediaControl(Media.PAUSE)
        has(s, "(?:reprends|relance|continue|remets|lance|mets|joue)(?: la| de la)? (?:musique|lecture|video|chanson)|lecture|play|reprends") -> Command.MediaControl(Media.PLAY)
        has(s, "(?:chanson|musique|piste|morceau|titre|son) suivante?|(?:passe )?(?:a )?(?:la |le )?(?:chanson|musique|piste|morceau|titre) suivante?|next") -> Command.MediaControl(Media.NEXT)
        has(s, "(?:remets |passe a |mets )?(?:la |le )?(?:chanson|musique|piste|morceau|titre) precedente?") -> Command.MediaControl(Media.PREVIOUS)
        has(s, "(?:quelle heure|quel heure|qu elle heure|donne moi l heure|il est quelle heure|l heure)(?: (?:est ?(?:ce )?(?:t )?il|il est))?(?: s il te plait)?") -> Command.Time
        has(s, "(?:on est |nous sommes )?(?:quel jour|quelle date|quel jour on est|quel jour sommes nous|quelle est la date|quelle date on est|on est quel jour|donne moi la date)(?: (?:sommes nous|on est|est on))?(?: aujourd hui)?") -> Command.Date
        has(s, "(?:combien|quel est|donne moi|il me reste|il reste).*\\bbatterie|(?:niveau de )?(?:la )?batterie") -> Command.Battery
        has(s, "(?:va |retourne |retour |reviens )?(?:a |sur )?(?:l )?(?:ecran d )?accueil|ferme (?:l appli|l application|l app|tout)|home") -> Command.Home
        has(s, "retour|reviens|(?:fais |va |reviens |retourne )(?:en arriere|retour)|page precedente|precedent") -> Command.Back
        has(s, "(?:montre |affiche |ouvre )?(?:moi )?(?:les )?(?:applis|applications|apps) (?:recentes|ouvertes)|multitache") -> Command.Recents
        has(s, "(?:lis|lit|montre|affiche|ouvre|donne)(?: moi)? (?:mes |les )?(?:notifications?|notifs?)|(?:j ai|est ce que j ai) (?:des )?(?:notifications?|notifs?)|(?:mes )?notifications") -> Command.ReadNotifications
        has(s, "(?:ouvre |affiche )?(?:les )?(?:reglages|parametres) rapides") -> Command.QuickSettings
        has(s, "(?:fais |prends |fait )?(?:une )?(?:capture(?: d ecran)?|screenshot|capture de l ecran|screen)") -> Command.Screenshot
        has(s, "(?:verrouille|bloque|eteins)(?: (?:le telephone|l ecran|mon telephone|le tel|mon tel))?") -> Command.Lock
        has(s, "(?:lis|lit)(?: moi)? (?:l ecran|ce qu il y a (?:sur l ecran|a l ecran)|la page|ce qui est ecrit|ca)|qu est ce qu il y a (?:sur l ecran|a l ecran)") -> Command.ReadScreen
        has(s, "(?:prends|prend|fais)(?: moi)? (?:une |la )?photo|prends moi en photo|photo") -> Command.TakePhoto
        has(s, "decroche|reponds|repond|(?:reponds|repond) (?:a l appel|au telephone)|accepte l appel") -> Command.AnswerCall
        has(s, "raccroche|raccrocher|refuse l appel|rejette l appel|termine l appel") -> Command.HangUp
        has(s, "(?:active|allume|lance|ouvre|demarre|mets)(?: moi)? (?:la |les |le |ma )?(?:camera|gestes?|controle par gestes?|mode gestes?|commandes? par gestes?|camera pour les gestes)|active les gestes a la camera") -> Command.Gestures(true)
        has(s, "(?:desactive|eteins|eteint|coupe|arrete|ferme)(?: moi)? (?:la |ma )?camera") -> Command.CameraOff
        has(s, "(?:desactive|eteins|eteint|coupe|arrete|ferme)(?: moi)? (?:les |le )?(?:gestes?|controle par gestes?|mode gestes?)") -> Command.Gestures(false)
        has(s, "(?:video |page )?suivante?|passe (?:a )?la (?:video )?suivante|scrolle|swipe") -> Command.Swipe(Direction.UP)
        has(s, "video precedente|remets la video (?:precedente|d avant)") -> Command.Swipe(Direction.DOWN)
        has(s, "(?:descends?|defile|fais defiler|va|descendre)(?: (?:la page|l ecran))?(?: (?:vers le bas|en bas|plus bas|un peu))?|plus bas|en bas") && s != "va" -> Command.Scroll(Direction.DOWN)
        has(s, "(?:monte|remonte|defile|fais defiler|va|remonter)(?: (?:la page|l ecran))?(?: (?:vers le haut|en haut|plus haut|un peu))?|plus haut|en haut") && s != "va" -> Command.Scroll(Direction.UP)
        has(s, "(?:glisse|balaie|balaye|swipe|va) (?:a |vers la )gauche") -> Command.Swipe(Direction.LEFT)
        has(s, "(?:glisse|balaie|balaye|swipe|va) (?:a |vers la )droite") -> Command.Swipe(Direction.RIGHT)
        else -> settings(s)
    }

    private fun settings(s: String): Command? {
        val verb = "(?:ouvre|affiche|active|allume|desactive|eteins|coupe|mets|va dans|va sur|connecte|connecte moi au|lance)(?: moi)? (?:le |la |les |l |en |mes |mon )?(?:reglages?(?: du| de la| de l| de| d)? |parametres?(?: du| de la| de l| de| d)? |mode )?"
        return when {
            has(s, "$verb(?:wifi|wi fi|wiki)") -> Command.OpenSettings(SettingsPage.WIFI)
            has(s, "$verb(?:bluetooth|blue tooth|bloutouf)") -> Command.OpenSettings(SettingsPage.BLUETOOTH)
            has(s, "$verb(?:mode )?avion") -> Command.OpenSettings(SettingsPage.AIRPLANE)
            has(s, "$verb(?:gps|localisation|position)") -> Command.OpenSettings(SettingsPage.LOCATION)
            has(s, "$verb(?:donnees(?: mobiles)?|4g|5g|internet)") -> Command.OpenSettings(SettingsPage.DATA)
            has(s, "(?:$verb)(?:batterie|economie d energie|economiseur de batterie)") -> Command.OpenSettings(SettingsPage.BATTERY)
            has(s, "(?:$verb)(?:luminosite|ecran|affichage)|(?:monte|baisse|augmente|diminue) la luminosite") -> Command.OpenSettings(SettingsPage.DISPLAY)
            has(s, "(?:ouvre|affiche|va dans|lance)(?: moi)? (?:les |mes )?(?:reglages|parametres)") -> Command.OpenSettings(SettingsPage.MAIN)
            else -> null
        }
    }

    /** [s] a déjà ses nombres en chiffres. */
    private fun quantities(s: String): Command? {
        Regex("(?:volume|son)(?: \\w+)? (?:a |de )?(\\d+)(?: (?:pour 100|pourcent))?$").find(s)
            ?.let { return Command.Volume(percent = it.groupValues[1].toInt().coerceIn(0, 100)) }

        if (Regex("\\b(?:minuteur|minuterie|compte a rebours|timer|chrono)\\b").containsMatchIn(s)) return duration(s)?.let { Command.Timer(it) }
        val wantsAlarm = Regex("\\b(?:reveil|reveille|alarme|reveiller)\\b").containsMatchIn(s)
        if (wantsAlarm) {
            Regex("\\bdans \\d").find(s)?.let { return duration(s)?.let { d -> Command.Timer(d) } }
            return clock(s)
        }
        return null
    }

    fun duration(s: String): Int? {
        val hours = Regex("(\\d+) ?(?:heures?|h)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val minutes = Regex("(\\d+) ?(?:minutes?|min|mn)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val seconds = Regex("(\\d+) ?(?:secondes?|sec)\\b").find(s)?.groupValues?.get(1)?.toInt() ?: 0
        val half = when {
            Regex("heures? et demie?").containsMatchIn(s) -> 1800
            Regex("minutes? et demie?").containsMatchIn(s) -> 30
            Regex("(?:une |1 )?demi heure").containsMatchIn(s) -> return 1800
            Regex("(?:quart d heure)").containsMatchIn(s) -> return 900
            else -> 0
        }
        return (hours * 3600 + minutes * 60 + seconds + half).takeIf { it > 0 }
    }

    private fun clock(s: String): Command.Alarm? {
        var hour: Int
        var minute = 0
        val m = Regex("(\\d{1,2}) ?(?:heures?|h)(?: ?(\\d{1,2}))?\\b").find(s)
        when {
            m != null -> { hour = m.groupValues[1].toInt(); minute = m.groupValues[2].toIntOrNull() ?: 0 }
            Regex("\\bmidi\\b").containsMatchIn(s) -> { hour = 12; minute = Regex("midi (\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 }
            Regex("\\bminuit\\b").containsMatchIn(s) -> { hour = 0; minute = Regex("minuit (\\d+)").find(s)?.groupValues?.get(1)?.toInt() ?: 0 }
            else -> return null
        }
        if (Regex("(?:du soir|de l apres midi|cet apres midi|ce soir)").containsMatchIn(s) && hour in 1..11) hour += 12
        when {
            Regex("moins le quart|moins 1 quart").containsMatchIn(s) -> { hour = (hour + 23) % 24; minute = 45 }
            Regex("moins (\\d+)").containsMatchIn(s) -> {
                val less = Regex("moins (\\d+)").find(s)!!.groupValues[1].toInt()
                if (less !in 1..59) return null
                hour = (hour + 23) % 24; minute = 60 - less
            }
            Regex("et quart").containsMatchIn(s) -> minute = 15
            Regex("et demie?").containsMatchIn(s) -> minute = 30
        }
        return if (hour in 0..23 && minute in 0..59) Command.Alarm(hour, minute) else null
    }

    private fun look(s: String, original: String): Command? {
        val sees = Regex("(?:qu est ce que tu vois|que vois tu|tu vois quoi|regarde (?:ca|ce|cette|devant|autour|avec la camera)|c est quoi (?:ca|cet objet|ce truc)|qu est ce que c est (?:que )?(?:ca)?$|decris ce que tu vois|lis ce (?:texte|papier|document|panneau)|qu est ce que je tiens|qu est ce que j ai dans la main)")
        if (!sees.containsMatchIn(s)) return null
        val front = Regex("(?:regarde moi|j ai dans la main|je tiens|camera avant|mon visage)").containsMatchIn(s)
        return Command.Look(original, front)
    }

    /** « oui » → true, « non » → false, autre chose → null. */
    fun yesNo(text: String): Boolean? {
        val s = normalize(text)
        return when {
            Regex("\\b(?:non|nan|annule|stop|arrete|pas|surtout pas|laisse tomber|jamais)\\b").containsMatchIn(s) -> false
            Regex("^(?:oui|ouais|ouai|yes|ok|okay|d accord|vas y|envoie|envoi|confirme|je confirme|c est bon|valide|bien sur|parfait|exactement|absolument)\\b").containsMatchIn(s) -> true
            else -> null
        }
    }

    /** Sans IA, une question part au moins sur Internet. */
    fun looksLikeQuestion(text: String): Boolean =
        Regex("^(?:c est quoi|qui|que|quoi|quel|quelle|quels|quelles|comment|pourquoi|combien|ou est|quand|qu est ce|est ce|donne moi|quelle est|la meteo|meteo|il fait|parle moi|raconte)\\b")
            .containsMatchIn(normalize(text).replace(POLITE, ""))
}
