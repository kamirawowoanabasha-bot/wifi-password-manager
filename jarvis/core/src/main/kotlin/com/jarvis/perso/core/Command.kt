package com.jarvis.perso.core

enum class Channel { SMS, WHATSAPP }
enum class Direction { UP, DOWN, LEFT, RIGHT }
enum class Media { PLAY, PAUSE, NEXT, PREVIOUS }
enum class SettingsPage { MAIN, WIFI, BLUETOOTH, AIRPLANE, LOCATION, BATTERY, DISPLAY, SOUND, DATA }

/** Ce que Jarvis sait faire tout seul, sans IA ni Internet. */
sealed interface Command {
    data class OpenApp(val name: String) : Command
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
    data class PlayOn(val query: String, val service: String) : Command
    data class WebSearch(val query: String) : Command
    data class Navigate(val destination: String) : Command
    data class Scroll(val direction: Direction) : Command
    data class Swipe(val direction: Direction) : Command
    data class Click(val label: String) : Command
    /** Recherche dans l'application déjà ouverte. */
    data class SearchHere(val query: String) : Command
    /** « Quand je dis [word], ouvre [app] ». */
    data class Teach(val word: String, val app: String) : Command
    /** « Quand je dis [name], [orders] » : plusieurs ordres d'un coup. */
    data class Routine(val name: String, val orders: String) : Command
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
