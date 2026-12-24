package com.jarvis.perso.core

enum class Channel { SMS, WHATSAPP }
enum class Direction { UP, DOWN, LEFT, RIGHT }
enum class Media { PLAY, PAUSE, NEXT, PREVIOUS }
enum class SettingsPage { MAIN, WIFI, BLUETOOTH, AIRPLANE, LOCATION, BATTERY, DISPLAY, SOUND, DATA }

/** Ce que Jarvis sait faire tout seul, sans IA ni Internet. */
sealed interface Command {
    /** [inside] : « va dans la bibliothèque » désigne plutôt un endroit de l'application ouverte. */
    data class OpenApp(val name: String, val inside: Boolean = false) : Command
    data class Call(val contact: String) : Command
    data class SendMessage(val channel: Channel, val contact: String, val body: String) : Command
    data class Torch(val on: Boolean) : Command
    /** [delta] en crans, ou [percent] pour une valeur précise. */
    data class Volume(val delta: Int = 0, val percent: Int? = null) : Command
    data class Alarm(val hour: Int, val minute: Int) : Command
    data class Timer(val seconds: Int) : Command
    /** « Rappelle-moi [at] de [what] ». [at] est nul si le moment n'est pas dit. */
    data class Remind(val what: String, val at: Moment?) : Command
    data object ReadReminders : Command
    data object CancelReminders : Command
    data class MediaControl(val action: Media) : Command
    /** [service] est vide si l'utilisateur ne l'a pas dit : « mets le son Bottega ». */
    data class PlayOn(val query: String, val service: String) : Command
    data class WebSearch(val query: String) : Command
    /** [here] : « va à la bibliothèque » peut aussi désigner un bouton à l'écran. */
    data class Navigate(val destination: String, val here: Boolean = false) : Command
    data class Scroll(val direction: Direction) : Command
    data class Swipe(val direction: Direction) : Command
    /** [exact] : le texte même du bouton, relevé à l'écran. Sinon, ce que l'utilisateur en a dit. */
    data class Click(val label: String, val exact: Boolean = false) : Command
    /**
     * « Clique sur le troisième son » : l'élément numéro [rank] de la liste à l'écran, compté depuis la fin s'il est négatif. Zéro : s'arrêter au bout du chemin.
     * [path] : par où passer d'abord, comme dans « le troisième son de ma playlist Akimbo sur Spotify ».
     * [of] : ne compter que les lignes qui en parlent, comme dans « le deuxième son de Jul ».
     */
    data class Pick(val rank: Int, val thing: Thing? = null, val path: List<Command> = emptyList(), val of: String? = null) : Command
    /** La touche Entrée du clavier. */
    data object Enter : Command
    /** Recherche dans l'application déjà ouverte. */
    data class SearchHere(val query: String) : Command
    /** « Quand je dis [word], ouvre [app] ». */
    data class Teach(val word: String, val app: String) : Command
    /** « Quand je dis [name], [orders] » : plusieurs ordres d'un coup. */
    data class Routine(val name: String, val orders: String) : Command
    /** « Regarde-moi faire » : Jarvis retient les gestes de l'utilisateur, pour les refaire quand il dira [name]. */
    data class Show(val name: String?) : Command
    /** « Retiens que [fact] ». */
    data class Remember(val fact: String) : Command
    data object Recall : Command
    /** [about] est nul pour « oublie tout ». */
    data class Forget(val about: String?) : Command
    data class TypeText(val text: String) : Command
    data class Gestures(val on: Boolean) : Command
    data object CameraOff : Command
    data class Look(val question: String, val front: Boolean) : Command
    data class OpenSettings(val page: SettingsPage) : Command
    data object Time : Command
    data object Date : Command
    data object Battery : Command
    data object Home : Command
    data object Back : Command
    data object Recents : Command
    data object ReadNotifications : Command
    data object QuickSettings : Command
    data object Screenshot : Command
    data object Lock : Command
    data object ReadScreen : Command
    data object TakePhoto : Command
    data object AnswerCall : Command
    data object HangUp : Command
    data object Stop : Command
    /** « Encore » : refait le dernier ordre. */
    data object Again : Command
    data object Sleep : Command
    data object Help : Command
    data object Greeting : Command
}

sealed interface Moment {
    data class In(val seconds: Int) : Moment
    /**
     * [day] : 0 pour la prochaine fois qu'il sera cette heure, 1 pour demain, 2 pour après-demain.
     * [sure] : « du matin » ou « du soir » a été dit. Sinon, « à huit heures » peut vouloir dire vingt heures.
     */
    data class At(val hour: Int, val minute: Int, val day: Int = 0, val sure: Boolean = false) : Moment
}

/** Un ordre dans une demande qui peut en contenir plusieurs. [command] est nul si Jarvis ne l'a pas compris seul. */
data class Step(val text: String, val command: Command?, val times: Int = 1)
