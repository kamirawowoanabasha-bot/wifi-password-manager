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
    /** « À 6 h 30, [orders] » : à faire tout seul, le moment venu. */
    data class Later(val at: Moment, val orders: String) : Command
    /** « Annule ce que tu dois faire à 6 h 30 ». [at] est nul pour tout ce qui est prévu. */
    data class CancelLater(val at: Moment? = null) : Command
    /** « Télécharge [app] » : depuis le Play Store, si elle est gratuite. */
    data class Install(val app: String) : Command
    data class MediaControl(val action: Media) : Command
    /** [service] est vide si l'utilisateur ne l'a pas dit : « mets le son Bottega ». */
    data class PlayOn(val query: String, val service: String) : Command
    data class WebSearch(val query: String) : Command
    /** [here] : « va à la bibliothèque » peut aussi désigner un bouton à l'écran. */
    data class Navigate(val destination: String, val here: Boolean = false) : Command
    /** [end] : jusqu'au bout. */
    data class Scroll(val direction: Direction, val end: Boolean = false) : Command
    /** « Descends jusqu'à Bottega » : fait défiler jusqu'à voir [label], sans appuyer dessus. */
    data class ScrollTo(val label: String) : Command
    /** [at] : à quelle hauteur de l'écran glisser vers la gauche ou la droite, en pour cent depuis le haut. */
    data class Swipe(val direction: Direction, val at: Int? = null) : Command
    /**
     * [exact] : le texte même du bouton, relevé à l'écran. Sinon, ce que l'utilisateur en a dit.
     * [on] : l'état voulu d'un interrupteur ; s'il y est déjà, on n'y touche pas.
     * [nth] : plusieurs boutons portent ce nom, c'est celui-là, compté depuis le haut. [long] : en laissant le doigt appuyé.
     * [maybe] : une question que l'application ne pose pas à chaque fois ; s'il n'est pas là, on continue.
     */
    data class Click(val label: String, val exact: Boolean = false, val on: Boolean? = null, val nth: Int = 1, val long: Boolean = false, val maybe: Boolean = false) : Command
    /** Un endroit de l'écran, pour ce qui n'a pas de nom : en pour cent, depuis la gauche et depuis le haut. */
    data class Touch(val x: Int, val y: Int) : Command
    /**
     * « Clique sur le troisième son » : l'élément numéro [rank] de la liste à l'écran, compté depuis la fin s'il est négatif. Zéro : s'arrêter au bout du chemin.
     * [path] : par où passer d'abord, comme dans « le troisième son de ma playlist Akimbo sur Spotify ».
     * [of] : ne compter que les lignes qui en parlent, comme dans « le deuxième son de Jul ».
     */
    data class Pick(val rank: Int, val thing: Thing? = null, val path: List<Command> = emptyList(), val of: String? = null) : Command
    /**
     * « Rentre dans le son » : ouvre en grand le son en cours, celui que montre la barre du bas.
     * [song] : seulement si c'est celui-là qui joue, comme dans « clique sur Bottega, rentre dedans ».
     * [or] : ce que ces mots veulent dire là où il n'y a pas de musique. « Clique en bas » est peut-être un bouton.
     */
    data class OpenPlayer(val song: String? = null, val or: Command? = null) : Command
    /** « Mets les paroles » du son en cours. [line] : la phrase sur laquelle appuyer, en faisant défiler jusqu'à elle. [or] : voir [OpenPlayer]. */
    data class Lyrics(val line: String? = null, val or: Command? = null) : Command
    /** La touche Entrée du clavier. */
    data object Enter : Command
    /** « Va sur la barre de recherche ». [phone] : celle de l'écran d'accueil, et non celle de l'application ouverte. */
    data class SearchBar(val phone: Boolean = false) : Command
    /** Recherche dans l'application déjà ouverte, ou avec la barre du téléphone si [phone] est vrai. */
    data class SearchHere(val query: String, val phone: Boolean = false) : Command
    /** « Quand je dis [word], ouvre [app] ». */
    data class Teach(val word: String, val app: String) : Command
    /** « Quand je dis [name], [orders] » : plusieurs ordres d'un coup. */
    data class Routine(val name: String, val orders: String) : Command
    /** « Regarde-moi faire » : Jarvis retient les gestes de l'utilisateur, pour les refaire quand il dira [name]. */
    data class Show(val name: String?) : Command
    /** « Retiens que [fact] ». */
    data class Remember(val fact: String) : Command
    data object Recall : Command
    /** [about] est nul pour « oublie tout ». [routine] : c'est le nom d'une routine. */
    data class Forget(val about: String?, val routine: Boolean = false) : Command
    /** « Retiens ta réponse » : Jarvis la redira sans l'IA. */
    data object Keep : Command
    /** « Demande à l'IA… », ou « c'est pas ça » quand [question] est nul : la dernière demande est à refaire avec elle. */
    data class AskAi(val question: String?) : Command
    /** [whole] : remplace ce qui était écrit. [bar] : « … dans la barre de recherche » ; un plan en fait deux ordres. */
    data class TypeText(val text: String, val whole: Boolean = false, val bar: SearchBar? = null) : Command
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

/** Rien à voir avec l'écran : inutile d'attendre avant, ou après. */
val Command.standsAlone: Boolean get() = when (this) {
    is Command.Volume, is Command.Torch, is Command.Alarm, is Command.Timer, is Command.Remind, Command.ReadReminders, Command.CancelReminders, is Command.Later, is Command.CancelLater, Command.Time, Command.Date, Command.Battery,
    is Command.Remember, Command.Recall, is Command.Forget, Command.Keep, is Command.Teach, is Command.Routine, is Command.Gestures, Command.CameraOff, Command.Greeting, Command.Help, Command.Stop, Command.Sleep -> true
    else -> false
}

/** Ceux qui cherchent un bouton ou une zone de texte patientent eux-mêmes, et pas du tout s'ils les voient déjà. Les autres attendent que l'écran se calme. */
val Command.needsCalm: Boolean get() = !standsAlone && !waits && this !is Command.SearchHere && this != Command.Enter

/** Cherche lui-même ce qu'il lui faut à l'écran, aussi longtemps que nécessaire. */
val Command.waits: Boolean get() = this is Command.Install || this is Command.Click || this is Command.Pick || this is Command.OpenApp || this is Command.OpenPlayer || this is Command.Lyrics || this is Command.ScrollTo || this is Command.SearchBar || this is Command.TypeText

/** Agit sur ce qui est affiché : sans la bonne page, il ferait n'importe quoi. */
val Command.dependsOnScreen: Boolean get() = when (this) {
    is Command.OpenApp -> inside
    is Command.SearchHere -> !phone
    is Command.SearchBar -> !phone
    is Command.Pick, Command.Enter, is Command.Click, is Command.Touch, is Command.TypeText, is Command.Swipe, is Command.Scroll, is Command.ScrollTo, is Command.OpenPlayer, is Command.Lyrics,
    Command.Back, Command.ReadScreen, Command.TakePhoto, is Command.MediaControl -> true
    else -> false
}

/** Sa réponse compte, contrairement à « J'ouvre Discord ». */
val Command.informs: Boolean get() = when (this) {
    is Command.OpenApp, is Command.OpenSettings, is Command.WebSearch, is Command.PlayOn, is Command.Torch, is Command.Volume, is Command.SearchBar, Command.Greeting -> false
    else -> true
}

/** Mène à une autre application, d'où que l'on parte. */
val Command.leads: Boolean get() = when (this) {
    is Command.OpenApp -> !inside
    is Command.SearchHere -> phone
    is Command.SearchBar -> phone
    is Command.OpenSettings, is Command.PlayOn, is Command.WebSearch, is Command.Navigate, is Command.Install, Command.Home -> true
    else -> false
}

/** Parle de la demande d'avant : « c'est pas ça », « retiens ta réponse ». */
val Command.aboutLast: Boolean get() = this == Command.Keep || this is Command.AskAi && question == null

/** Peut faire partie de ce qu'on montre à Jarvis : agit sur le téléphone, et voudra dire la même chose la prochaine fois. */
val Command.repeats: Boolean get() = when (this) {
    is Command.Teach, is Command.Routine, is Command.Show, is Command.Remember, Command.Recall, is Command.Forget, Command.Keep, is Command.AskAi, is Command.Remind, Command.ReadReminders, Command.CancelReminders,
    is Command.Later, is Command.CancelLater, is Command.Install, is Command.Gestures, Command.CameraOff, is Command.Look, Command.Time, Command.Date, Command.Battery, Command.ReadNotifications, Command.ReadScreen, Command.AnswerCall, Command.HangUp,
    Command.Stop, Command.Again, Command.Sleep, Command.Help, Command.Greeting -> false
    else -> true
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

/** Deux étapes incomprises de suite n'en font qu'une : la phrase a peut-être été mal coupée, et une seule question à l'IA suffit. */
fun List<Step>.merged(): List<Step> = fold(mutableListOf()) { kept, step ->
    val last = kept.lastOrNull()
    if (last != null && last.command == null && step.command == null) kept[kept.lastIndex] = Step("${last.text}, puis ${step.text}", null) else kept += step
    kept
}
