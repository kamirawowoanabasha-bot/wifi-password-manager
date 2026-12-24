package com.jarvis.perso

import android.Manifest
import android.app.KeyguardManager
import android.app.SearchManager
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.BatteryManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.MediaStore
import android.provider.Telephony
import android.telecom.TelecomManager
import android.telephony.PhoneNumberUtils
import android.telephony.TelephonyManager
import android.view.KeyEvent
import com.jarvis.perso.core.Channel
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Media
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.Numbers
import com.jarvis.perso.core.SettingsPage
import com.jarvis.perso.core.VolumeFader
import com.jarvis.perso.core.normalize
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import android.provider.Settings as AndroidSettings

/** Action impossible, avec l'explication à dire. [aiMayHelp] : l'IA peut tenter autrement. */
class NotPossible(message: String, val aiMayHelp: Boolean = false) : Exception(message)

class PhoneActions(private val context: Context, private val confirm: suspend (String) -> Boolean) {
    private data class App(val label: String, val packageName: String)
    private data class Contact(val name: String, val number: String)

    private val settings = Settings(context)
    private val reminders = Reminders(context)

    /** Application lancée par le dernier ordre. */
    private var opened: String? = null

    private val control: PhoneControlService
        get() = PhoneControlService.instance
            ?: throw NotPossible(KeepAlive.controlProblem(context))

    /** Renvoie la phrase à dire, ou une chaîne vide si l'action se voit d'elle-même. */
    suspend fun run(command: Command): String {
        if (context.getSystemService(KeyguardManager::class.java).isKeyguardLocked && !allowedWhenLocked(command))
            throw NotPossible("Ton téléphone est verrouillé. Déverrouille-le d'abord.")
        return when (command) {
            is Command.OpenApp -> openApp(command.name)
            is Command.Call -> call(command.contact)
            is Command.SendMessage -> message(command)
            is Command.Torch -> torch(command.on)
            is Command.Volume -> volume(command)
            is Command.Alarm -> alarm(command)
            is Command.Timer -> timer(command.seconds)
            is Command.MediaControl -> media(command.action)
            is Command.PlayOn -> play(command)
            is Command.WebSearch -> search(command.query)
            is Command.Navigate -> navigate(command.destination)
            is Command.OpenSettings -> settings(command.page)
            is Command.Scroll -> done(control.scroll(command.direction), "Je n'arrive pas à faire défiler ici.")
            is Command.Swipe -> done(control.swipe(command.direction), "Je n'arrive pas à glisser ici.")
            is Command.Click -> click(command.label)
            is Command.SearchHere -> searchHere(command.query)
            is Command.Teach -> teach(command)
            is Command.TypeText -> done(control.type(command.text, append = true), "Je ne vois pas de champ où écrire. Touche d'abord la zone de texte.")
            is Command.Remind -> remind(command)
            Command.ReadReminders -> reminders.all.let { list -> if (list.isEmpty()) "Tu n'as aucun rappel." else "Tu as ${list.size} rappel${if (list.size > 1) "s" else ""}. " + list.take(5).joinToString(" ") { "${it.what.ifEmpty { "Sans titre" }.replaceFirstChar(Char::uppercase)}, ${reminders.describe(it)}." } }
            Command.CancelReminders -> cancelReminders()
            Command.Time -> LocalDateTime.now().let { "Il est ${it.hour} heure${if (it.hour > 1) "s" else ""}${if (it.minute == 0) "" else " ${it.minute}"}." }
            Command.Date -> "Nous sommes le ${LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy", Locale.FRANCE))}."
            Command.Battery -> battery()
            Command.Home -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
            Command.Back -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Command.Recents -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_RECENTS)
            Command.QuickSettings -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)
            Command.Lock -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            Command.Screenshot -> { global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT); "Capture faite." }
            Command.ReadNotifications -> notifications()
            Command.ReadScreen -> readScreen()
            Command.TakePhoto -> takePhoto()
            Command.AnswerCall -> answerCall()
            Command.HangUp -> hangUp()
            Command.Greeting -> "Oui, je suis là. Qu'est-ce que je peux faire pour toi ?"
            Command.Help -> "Tu peux me dire par exemple : ouvre YouTube, appelle Maman, envoie un message WhatsApp à Karim, mets un réveil à sept heures, " +
                "rappelle-moi dans dix minutes de sortir le plat, monte le volume, lis mes notifications, ou plusieurs choses d'affilée : ouvre TikTok, scrolle trois fois et ouvre Snapchat. Tu peux aussi me dire : retiens que, puis ce que je dois savoir. Tout est dans l'application, page Aide."
            is Command.Gestures, Command.CameraOff, is Command.Look, Command.Stop, Command.Sleep, Command.Again,
            is Command.Remember, Command.Recall, is Command.Forget, is Command.Routine -> error("Géré par JarvisService")
        }
    }

    private fun done(ok: Boolean, failure: String): String = if (ok) "" else throw NotPossible(failure, aiMayHelp = true)

    private fun global(action: Int): String = done(control.performGlobalAction(action), "Android n'a pas voulu faire cette action.")

    // --- Applications ---

    private fun apps(): List<App> {
        val pm = context.packageManager
        return pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), PackageManager.ResolveInfoFlags.of(0))
            .map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
    }

    private fun find(name: String): App? {
        val known = apps()
        settings.taughtApp(name)?.let { taught -> known.firstOrNull { it.packageName == taught }?.let { return it } }
        fun best(wanted: String, min: Double) = NameMatcher.rank(ALIASES[normalize(wanted)] ?: wanted, known) { it.label }.firstOrNull { it.score >= min }?.item
        best(name, 0.7)?.let { return it }
        // « Discord Swron » : la fin de la phrase s'est parfois collée au nom.
        val words = name.trim().split(' ')
        return (words.size - 1 downTo 1).firstNotNullOfOrNull { best(words.take(it).joinToString(" "), 0.8) }
    }

    suspend fun openApp(name: String): String {
        val wanted = normalize(name)
        val app = find(name)
        if (settings.taughtApp(name) == null) {
            if (ALIASES[wanted] == "camera") { launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)); return "J'ouvre l'appareil photo." }
            if (app == null && MAIL.matches(wanted)) { launchFirst(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_EMAIL)); return "J'ouvre tes mails." }
        }
        return open(app ?: guess(name))
    }

    /** Nom inconnu : on propose le plus proche, et la réponse est retenue pour la prochaine fois. */
    private suspend fun guess(name: String): App {
        val known = apps()
        val nicknames = known.flatMap { app -> listOf(app) + NICKNAMES[app.packageName].orEmpty().map { App(it, app.packageName) } }
        val close = NameMatcher.rank(name, nicknames, min = 0.5) { it.label }.firstOrNull()?.item
        if (close != null && confirm("Je ne connais pas $name. Tu veux dire ${close.label} ?")) {
            settings.teachApp(name, close.packageName)
            return close
        }
        throw NotPossible("Je ne trouve pas l'application $name. Tu peux me l'apprendre : dis par exemple, quand je dis $name, ouvre YouTube.", aiMayHelp = close == null)
    }

    private fun open(app: App): String {
        val intent = context.packageManager.getLaunchIntentForPackage(app.packageName) ?: throw NotPossible("${app.label} ne peut pas être ouverte.")
        launch(intent)
        opened = app.packageName
        return "J'ouvre ${app.label}."
    }

    private fun teach(command: Command.Teach): String {
        val app = find(command.app) ?: throw NotPossible("Je ne trouve pas l'application ${command.app}. Dis son nom comme il est écrit sous son icône.")
        settings.teachApp(command.word, app.packageName)
        return "C'est retenu. Quand tu dis ${command.word}, j'ouvre ${app.label}."
    }

    /** Pour l'IA, quand elle ne sait pas à quelle application correspond un nom mal entendu. */
    fun appNames(): String = apps().map { it.label }.distinct().sorted().joinToString(", ")

    /** Attend que l'écran soit prêt avant l'ordre suivant : une application met un moment à s'ouvrir. */
    suspend fun settle() {
        val expected = opened
        opened = null
        val control = PhoneControlService.instance ?: return delay(1_500)
        if (expected == null) control.settled() else control.settled(app = expected, capMs = 6_000)
    }

    /** Cherche dans l'application ouverte : bouton ou champ de recherche, texte, puis touche Entrée. */
    private suspend fun searchHere(query: String): String {
        val failure = "Je ne trouve pas la recherche dans cette application."
        val button = control.waitFor(3_000) { _, element -> SEARCH.containsMatchIn(normalize(element.label)) } ?: throw NotPossible(failure, aiMayHelp = true)
        val before = control.signature()
        control.click(button)
        control.settled(before)
        if (control.focusedField() == null) control.waitFor(2_000) { _, element -> element.kind == "champ" }?.let { control.click(it); control.settled() }
        if (!control.type(query)) throw NotPossible(failure, aiMayHelp = true)
        delay(400)
        if (!control.pressEnter()) throw NotPossible("J'ai écrit $query, mais je n'arrive pas à lancer la recherche.", aiMayHelp = true)
        return ""
    }

    /** Android n'autorise l'ouverture d'une application en arrière-plan que par le service d'accessibilité. */
    private fun launch(intent: Intent) {
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val from: Context = if (MainActivity.visible) PhoneControlService.instance ?: context else control
        from.startActivity(intent)
    }

    private fun launchFirst(vararg intents: Intent) {
        for (intent in intents) {
            try { launch(intent); return } catch (_: ActivityNotFoundException) { /* On essaie le suivant. */ }
        }
        throw NotPossible("Aucune application ne peut faire ça sur ton téléphone.")
    }

    // --- Contacts, appels et messages ---

    private fun has(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun contacts(): List<Contact> {
        if (!has(Manifest.permission.READ_CONTACTS)) throw NotPossible("Je n'ai pas accès à tes contacts. Autorise-les dans l'application Jarvis.")
        val phone = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val columns = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER)
        val list = mutableListOf<Contact>()
        context.contentResolver.query(phone, columns, null, null, "${ContactsContract.CommonDataKinds.Phone.IS_SUPER_PRIMARY} DESC")?.use {
            while (it.moveToNext()) list += Contact(it.getString(0) ?: continue, it.getString(1) ?: continue)
        }
        return list.distinctBy { normalize(it.name) }
    }

    /** Choisit le bon contact, et demande en cas de doute. Le booléen dit si l'utilisateur vient de confirmer. */
    private suspend fun pick(spoken: String, question: (String) -> String): Pair<Contact, Boolean> {
        val digits = Numbers.toDigits(normalize(spoken)).replace(" ", "")
        if (digits.length >= 3 && digits.all(Char::isDigit)) {
            if (!confirm(question(digits.chunked(2).joinToString(" ")))) throw NotPossible("D'accord, je ne fais rien.")
            return Contact(digits, digits) to true
        }
        val ranked = NameMatcher.rank(spoken, contacts()) { it.name }.take(3)
        if (ranked.isEmpty()) throw NotPossible("Je ne trouve pas $spoken dans tes contacts.")
        val best = ranked.first()
        val sure = best.score >= NameMatcher.SURE && (ranked.size == 1 || best.score - ranked[1].score > 0.03)
        if (sure) return best.item to false
        for (candidate in ranked) if (confirm(question(candidate.item.name))) return candidate.item to true
        throw NotPossible("D'accord, je ne fais rien.")
    }

    private suspend fun call(name: String): String {
        if (!has(Manifest.permission.CALL_PHONE)) throw NotPossible("Je n'ai pas le droit de téléphoner. Autorise-le dans l'application Jarvis.")
        val (contact, _) = pick(name) { "J'appelle $it ?" }
        try {
            context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", contact.number, null), Bundle())
        } catch (_: SecurityException) { throw NotPossible("Android a refusé l'appel.") }
        return "J'appelle ${contact.name}."
    }

    private suspend fun message(command: Command.SendMessage): String {
        val app = if (command.channel == Channel.WHATSAPP) "WhatsApp" else "SMS"
        val service = control
        val (contact, _) = pick(command.contact) { "Le message est pour $it ?" }
        if (!confirm("Message $app à ${contact.name} : « ${command.body} ». J'envoie ?")) throw NotPossible("D'accord, je n'envoie rien.")
        val target = if (command.channel == Channel.WHATSAPP) WHATSAPP.firstOrNull(::installed) ?: throw NotPossible("WhatsApp n'est pas installé.")
        else Telephony.Sms.getDefaultSmsPackage(context) ?: throw NotPossible("Je ne trouve pas d'application de SMS.")
        val intent = if (command.channel == Channel.WHATSAPP) {
            val number = international(contact.number)?.removePrefix("+") ?: throw NotPossible("Le numéro de ${contact.name} n'est pas complet.")
            Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$number?text=${Uri.encode(command.body)}"))
        } else {
            Intent(Intent.ACTION_SENDTO, Uri.fromParts("smsto", contact.number, null)).putExtra("sms_body", command.body)
        }
        launch(intent.setPackage(target))
        val button = service.waitFor(9_000) { screen, element ->
            screen.packageName == target && PhoneControlService.isSendButton(element) && holds(screen, command.body)
        } ?: throw NotPossible("J'ai préparé le message, mais je ne trouve pas le bouton Envoyer. Appuie dessus toi-même.")
        if (!service.click(button)) throw NotPossible("Le message est prêt, mais je n'ai pas pu appuyer sur Envoyer.")
        return "J'ai appuyé sur Envoyer pour ${contact.name}."
    }

    /** Vérifie que le bon texte est bien dans la zone d'écriture avant d'appuyer sur Envoyer. */
    private fun holds(screen: Screen, body: String): Boolean =
        screen.elements.any { it.kind == "champ" && normalize(it.label).startsWith(normalize(body).take(60)) }

    private fun international(number: String): String? {
        val telephony = context.getSystemService(TelephonyManager::class.java)
        val country = listOf(telephony.simCountryIso, telephony.networkCountryIso, Locale.getDefault().country).firstOrNull { !it.isNullOrBlank() } ?: "FR"
        return PhoneNumberUtils.formatNumberToE164(number, country.uppercase(Locale.ROOT))
    }

    private fun installed(name: String) = context.packageManager.getLaunchIntentForPackage(name) != null

    @Suppress("DEPRECATION")
    private fun answerCall(): String {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) throw NotPossible("Je n'ai pas le droit de décrocher.")
        val telecom = context.getSystemService(TelecomManager::class.java)
        if (!telecom.isRinging()) throw NotPossible("Aucun appel ne sonne.")
        telecom.acceptRingingCall()
        return ""
    }

    private fun TelecomManager.isRinging(): Boolean = context.getSystemService(AudioManager::class.java).mode == AudioManager.MODE_RINGTONE

    @Suppress("DEPRECATION")
    private fun hangUp(): String {
        if (!has(Manifest.permission.ANSWER_PHONE_CALLS)) throw NotPossible("Je n'ai pas le droit de raccrocher.")
        return if (context.getSystemService(TelecomManager::class.java).endCall()) "" else throw NotPossible("Il n'y a pas d'appel en cours.")
    }

    // --- Réglages rapides ---

    private fun torch(on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        val id = cameras.cameraIdList.firstOrNull { cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }
            ?: throw NotPossible("Ton téléphone n'a pas de lampe.")
        try { cameras.setTorchMode(id, on) } catch (_: Exception) { throw NotPossible("La lampe est déjà utilisée par la caméra.") }
        return if (on) "Lampe allumée." else "Lampe éteinte."
    }

    /** Fait glisser le volume sans à-coups tant que [held] est vrai. [nudge] : bouge d'un cran tout de suite. */
    suspend fun fadeVolume(up: Boolean, nudge: Boolean, held: () -> Boolean) {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        var shown = audio.getStreamVolume(stream)
        val fader = VolumeFader(audio.getStreamMaxVolume(stream), shown, up)
        fun show(level: Int) { if (level != shown) { shown = level; audio.setStreamVolume(stream, level, AudioManager.FLAG_SHOW_UI) } }
        if (nudge) show(fader.nudge())
        var last = SystemClock.elapsedRealtime()
        while (held()) {
            delay(30)
            val now = SystemClock.elapsedRealtime()
            show(fader.advance(now - last))
            last = now
        }
    }

    private fun volume(command: Command.Volume): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        val percent = command.percent
        val level = if (percent != null) (percent * max / 100.0).roundToInt() else audio.getStreamVolume(stream) + command.delta * maxOf(1, max / 15)
        audio.setStreamVolume(stream, level.coerceIn(0, max), AudioManager.FLAG_SHOW_UI)
        return if (percent != null) "Volume à $percent pour cent." else ""
    }

    private fun alarm(command: Command.Alarm): String {
        launchFirst(
            Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, command.hour).putExtra(AlarmClock.EXTRA_MINUTES, command.minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis").putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        )
        return "Réveil demandé pour ${command.hour} heure${if (command.hour > 1) "s" else ""}${if (command.minute == 0) "" else " ${command.minute}"}."
    }

    private fun remind(command: Command.Remind): String {
        val at = command.at ?: throw NotPossible("À quel moment ? Dis par exemple : rappelle-moi dans dix minutes de ${command.what}.")
        return "D'accord, je te le rappelle ${reminders.describe(reminders.add(command.what, at))}."
    }

    private suspend fun cancelReminders(): String {
        val list = reminders.all
        if (list.isEmpty()) return "Tu n'as aucun rappel."
        if (list.size > 1 && !confirm("J'annule tes ${list.size} rappels ?")) return "D'accord, je les garde."
        reminders.clear()
        return if (list.size > 1) "Rappels annulés." else "Rappel annulé."
    }

    private fun timer(seconds: Int): String {
        launchFirst(
            Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds.coerceIn(1, 86_400))
                .putExtra(AlarmClock.EXTRA_MESSAGE, "Jarvis").putExtra(AlarmClock.EXTRA_SKIP_UI, true),
        )
        val parts = listOfNotNull(
            (seconds / 3600).takeIf { it > 0 }?.let { "$it heure${if (it > 1) "s" else ""}" },
            (seconds % 3600 / 60).takeIf { it > 0 }?.let { "$it minute${if (it > 1) "s" else ""}" },
            (seconds % 60).takeIf { it > 0 }?.let { "$it seconde${if (it > 1) "s" else ""}" },
        )
        return "Minuteur lancé pour ${parts.joinToString(" ")}."
    }

    fun media(action: Media): String {
        val key = when (action) {
            Media.PLAY -> KeyEvent.KEYCODE_MEDIA_PLAY
            Media.PAUSE -> KeyEvent.KEYCODE_MEDIA_PAUSE
            Media.NEXT -> KeyEvent.KEYCODE_MEDIA_NEXT
            Media.PREVIOUS -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
        }
        mediaKey(key)
        return ""
    }

    fun mediaKey(key: Int) {
        val audio = context.getSystemService(AudioManager::class.java)
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
        audio.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
    }

    private fun play(command: Command.PlayOn): String {
        val q = command.query
        when (command.service) {
            "spotify", "deezer" -> launchFirst(
                Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH).putExtra(SearchManager.QUERY, q)
                    .setPackage(if (command.service == "spotify") "com.spotify.music" else "deezer.android.app"),
                web(if (command.service == "spotify") "https://open.spotify.com/search/${Uri.encode(q)}" else "https://www.deezer.com/search/${Uri.encode(q)}"),
            )
            "youtube music" -> launchFirst(web("https://music.youtube.com/search?q=${Uri.encode(q)}"))
            else -> launchFirst(
                Intent(Intent.ACTION_SEARCH).setPackage("com.google.android.youtube").putExtra(SearchManager.QUERY, q),
                web("https://www.youtube.com/results?search_query=${Uri.encode(q)}"),
            )
        }
        return "Voilà pour $q."
    }

    private fun web(url: String) = Intent(Intent.ACTION_VIEW, Uri.parse(url))

    fun search(query: String): String {
        launchFirst(web("https://www.google.com/search?q=${Uri.encode(query)}"))
        return "Voici ce que je trouve."
    }

    private fun navigate(destination: String): String {
        launchFirst(web("google.navigation:q=${Uri.encode(destination)}"), web("geo:0,0?q=${Uri.encode(destination)}"), web("https://www.google.com/maps/search/?api=1&query=${Uri.encode(destination)}"))
        return "En route pour $destination."
    }

    private fun settings(page: SettingsPage): String {
        val action = when (page) {
            SettingsPage.MAIN -> AndroidSettings.ACTION_SETTINGS
            SettingsPage.WIFI -> AndroidSettings.Panel.ACTION_WIFI
            SettingsPage.BLUETOOTH -> AndroidSettings.ACTION_BLUETOOTH_SETTINGS
            SettingsPage.AIRPLANE -> AndroidSettings.ACTION_AIRPLANE_MODE_SETTINGS
            SettingsPage.LOCATION -> AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS
            SettingsPage.BATTERY -> AndroidSettings.ACTION_BATTERY_SAVER_SETTINGS
            SettingsPage.DISPLAY -> AndroidSettings.ACTION_DISPLAY_SETTINGS
            SettingsPage.SOUND -> AndroidSettings.ACTION_SOUND_SETTINGS
            SettingsPage.DATA -> AndroidSettings.Panel.ACTION_INTERNET_CONNECTIVITY
        }
        launchFirst(Intent(action), Intent(AndroidSettings.ACTION_SETTINGS))
        return if (page == SettingsPage.MAIN) "Voilà les réglages." else "Voilà la page. Android me laisse l'ouvrir, dis-moi ensuite sur quoi cliquer."
    }

    private fun battery(): String {
        val manager = context.getSystemService(BatteryManager::class.java)
        val level = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        return "Il te reste $level pour cent de batterie${if (manager.isCharging) ", et le téléphone est en charge" else ""}."
    }

    // --- Écran ---

    private fun click(label: String): String {
        val element = control.findByLabel(label) ?: throw NotPossible("Je ne vois pas « $label » à l'écran.", aiMayHelp = true)
        return done(control.click(element), "Je n'arrive pas à appuyer sur « $label ».")
    }

    private suspend fun notifications(): String {
        global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
        delay(1_200)
        val lines = control.screen().elements.filter { it.node.packageName == "com.android.systemui" && it.label.length > 12 }.map { it.label }.distinct().take(6)
        return if (lines.isEmpty()) "Je ne vois pas de notification." else "Voici tes notifications. " + lines.joinToString(". ") { it.take(180) }
    }

    private fun readScreen(): String {
        val text = control.screen().elements.filter { it.label.length > 2 && "mot de passe" !in it.states }.joinToString(". ") { it.label }
        return if (text.isBlank()) throw NotPossible("Je n'arrive pas à lire cet écran.", aiMayHelp = true) else text.take(700)
    }

    private suspend fun takePhoto(): String {
        launch(Intent(MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
        delay(1_500)
        val shutter = control.waitFor(5_000) { _, e ->
            val label = normalize(e.label)
            e.viewId?.lowercase()?.contains("shutter") == true || Regex("^(?:prendre (?:une |la )?photo|declencheur|obturateur|shutter|take (?:a )?(?:photo|picture)|capturer?)\\b").containsMatchIn(label)
        } ?: throw NotPossible("L'appareil photo est ouvert, mais je ne trouve pas le déclencheur.", aiMayHelp = true)
        return done(control.click(shutter), "Je n'ai pas pu appuyer sur le déclencheur.").ifEmpty { "Photo prise." }
    }

    companion object {
        private val WHATSAPP = listOf("com.whatsapp", "com.whatsapp.w4b")
        private val ALIASES = mapOf(
            "appareil photo" to "camera", "photo" to "camera", "camera" to "camera", "l appareil photo" to "camera",
            "insta" to "Instagram", "face book" to "Facebook", "snap" to "Snapchat", "play store" to "Google Play Store",
            "youtub" to "YouTube", "une tube" to "YouTube", "tic tac" to "TikTok", "ticket" to "TikTok", "ticonque" to "TikTok", "titon" to "TikTok",
            "du score" to "Discord", "ce portefeuille" to "Spotify", "slapsha" to "Snapchat", "sepsha" to "Snapchat", "g mail" to "Gmail",
            "hotmail" to "Outlook",
        )
        private val MAIL = Regex("(?:mes |nos |ma |la )?(?:mails?|emails?|e mails?|boite (?:mail|de reception|aux lettres)|messagerie|courriels?|hotmail)")
        private val SEARCH = Regex("^(?:rechercher?|search|recherche)\\b|\\brechercher\\b")

        /** Autres noms sous lesquels on connaît certaines applications. */
        private val NICKNAMES = mapOf("com.microsoft.office.outlook" to listOf("Hotmail"), "com.google.android.gm" to listOf("Mails"), "com.twitter.android" to listOf("Twitter"))

        /** Téléphone verrouillé : rien qui montre ou envoie des informations personnelles. */
        fun allowedWhenLocked(command: Command): Boolean = when (command) {
            is Command.Torch, is Command.Volume, is Command.MediaControl, is Command.Alarm, is Command.Timer, is Command.Remind,
            Command.Time, Command.Date, Command.Battery, Command.Help, Command.Greeting, Command.Stop, Command.Sleep,
            Command.AnswerCall, Command.HangUp, Command.Lock -> true
            else -> false
        }
    }
}
