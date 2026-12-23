package com.jarvis.perso

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.SystemClock
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.VisibleForTesting
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.WakeWord
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Le cœur de Jarvis : reste actif en arrière-plan, écoute son nom et enchaîne les actions. */
class JarvisService : LifecycleService() {
    private lateinit var settings: Settings
    private lateinit var voice: Voice
    private lateinit var ears: Ears
    private lateinit var eyes: Eyes
    private lateinit var actions: PhoneActions
    private lateinit var brain: Brain

    private var job: Job? = null
    private var bubbleJob: Job? = null
    private var question: CompletableDeferred<Boolean>? = null
    private var armedUntil = 0L
    private val history = ArrayDeque<String>()
    private val fallback = FreeFallback()

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        voice = Voice(this)
        brain = Brain({ settings.apiKey })
        actions = PhoneActions(this, ::confirm)
        eyes = Eyes(this, this, ::onGesture)
        ears = Ears(
            assets,
            onReady = { ui { if (JarvisState.phase.value == Phase.LOADING) { idle(); say("Je suis prêt. Dis Jarvis, puis ta demande.") } } },
            onPartial = { text -> ui { onPartial(text) } },
            onPhrase = { text -> ui { onPhrase(text) } },
            onError = { ui { JarvisState.answer.value = "Le micro ne répond pas. Ferme les applications qui l'utilisent, puis relance Jarvis."; shutDown() } },
        )
    }

    private fun ui(block: suspend () -> Unit) { lifecycleScope.launch { block() } }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        if (intent?.action == ACTION_STOP) { settings.wasRunning = false; shutDown(); return START_NOT_STICKY }
        if (!JarvisState.running.value) {
            if (!goForeground()) { shutDown(); return START_NOT_STICKY }
            JarvisState.running.value = true
            JarvisState.phase.value = Phase.LOADING
            settings.wasRunning = true
            if (micEnabled) ears.start()
        } else if (MainActivity.visible) {
            goForeground() // La caméra a pu être autorisée depuis le démarrage.
        }
        when (intent?.action) {
            ACTION_TEXT -> intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let(::handle)
            ACTION_LISTEN -> arm()
            ACTION_GESTURES -> { cancelWork(); job = lifecycleScope.launch { toggleGestures(!eyes.watching) } }
        }
        return START_NOT_STICKY // Android interdit de rouvrir le micro sans action de l'utilisateur.
    }

    private fun goForeground(): Boolean = try {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (allowed(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        ServiceCompat.startForeground(this, Notifications.ID, Notifications.ongoing(this, eyes.watching), types)
        true
    } catch (e: Exception) {
        Log.e("Jarvis", "Démarrage refusé", e)
        JarvisState.answer.value = "Android a refusé de démarrer l'écoute. Vérifie l'autorisation du micro."
        false
    }

    private fun allowed(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // --- Écoute ---

    private fun onPartial(text: String) {
        val wake = WakeWord.find(text)
        if (wake == null && question == null && !armed()) return
        if (JarvisState.phase.value == Phase.WAITING) JarvisState.phase.value = Phase.LISTENING
        bubble("🎙 " + (wake?.ifBlank { "Je t'écoute…" } ?: text), 6_000)
    }

    private fun armed() = SystemClock.elapsedRealtime() < armedUntil

    private fun onPhrase(text: String) {
        val wake = WakeWord.find(text)
        val pending = question
        if (pending != null) {
            CommandParser.yesNo(wake ?: text)?.let { pending.complete(it); return }
            if (wake.isNullOrBlank()) return
        }
        when {
            wake != null && wake.isBlank() -> arm()
            wake != null -> handle(wake)
            armed() -> handle(text)
            else -> if (JarvisState.phase.value == Phase.LISTENING) idle()
        }
    }

    /** « Jarvis » tout seul : on attend la suite sans qu'il faille répéter son nom. */
    private fun arm(quiet: Boolean = false) {
        if (!quiet) { cancelWork(); voice.beep() }
        armedUntil = SystemClock.elapsedRealtime() + 8_000
        JarvisState.phase.value = Phase.LISTENING
        bubble("🎙 Je t'écoute…", 8_000)
        lifecycleScope.launch { delay(8_100); if (!armed() && JarvisState.phase.value == Phase.LISTENING) idle() }
    }

    // --- Traitement ---

    private fun cancelWork() {
        armedUntil = 0
        question?.cancel()
        question = null
        voice.stop()
        job?.cancel()
        job = null
    }

    private fun handle(text: String) {
        cancelWork()
        JarvisState.heard.value = text
        JarvisState.answer.value = ""
        JarvisState.phase.value = Phase.WORKING
        bubble("⏳ $text")
        job = lifecycleScope.launch {
            try {
                process(text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: NotPossible) {
                say(e.message.orEmpty())
            } catch (e: BrainException) {
                say(e.message.orEmpty())
            } catch (e: Exception) {
                Log.e("Jarvis", "Échec de « $text »", e)
                say("Désolé, ça n'a pas marché.")
            }
            if (!armed()) idle()
        }
    }

    private suspend fun process(text: String) {
        when (val command = CommandParser.parse(text)) {
            Command.Stop -> { bubble("D'accord", 1_500); return }
            Command.Sleep -> { say("À plus tard."); settings.wasRunning = false; shutDown(); return }
            is Command.Gestures -> { toggleGestures(command.on); return }
            is Command.Look -> { say(look(command)); return }
            null -> say(think(text))
            else -> try {
                say(actions.run(command))
            } catch (e: NotPossible) {
                if (e.aiMayHelp && settings.hasApiKey) say(think(text, e.message)) else throw e
            }
        }
    }

    private fun unlocked(): Boolean = !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** [failure] : ce qui a empêché la commande de marcher sans IA, s'il y en a eu une. */
    private suspend fun think(text: String, failure: String? = null): String {
        if (!settings.hasApiKey) return withoutAi(text, failure)
        if (!unlocked()) return "Déverrouille d'abord ton téléphone."
        return fallback.answer({ brain.ask(text, situation(), hands = AgentHands(actions, ::confirm, ::photo)) }, { withoutAi(text, failure) })
    }

    private fun withoutAi(text: String, failure: String?): String = when {
        failure != null -> failure
        CommandParser.looksLikeQuestion(text) && unlocked() -> actions.search(text)
        else -> "Je n'ai pas compris « $text ». Dis « Jarvis, aide » pour des exemples."
    }

    private suspend fun look(command: Command.Look): String {
        if (!settings.hasApiKey) return "Pour décrire ce que je vois, il me faut une clé d'IA. Tu peux l'ajouter dans l'application."
        if (!unlocked()) return "Déverrouille d'abord ton téléphone."
        bubble("📷 Je regarde…")
        val picture = photo(command.front)
        return brain.ask(command.question, situation() + "\nLa photo vient d'être prise avec la caméra ${if (command.front) "avant" else "arrière"}.", picture, AgentHands(actions, ::confirm, ::photo))
    }

    private suspend fun photo(front: Boolean): ByteArray {
        if (!allowed(Manifest.permission.CAMERA)) throw NotPossible("Je n'ai pas accès à la caméra. Autorise-la dans l'application Jarvis.")
        return try { eyes.photo(front) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.w("Jarvis", "Photo impossible", e)
            throw NotPossible("Je n'arrive pas à ouvrir la caméra. Ouvre l'application Jarvis et réessaie.")
        }
    }

    private fun situation(): String = buildString {
        append("Nous sommes le ").append(LocalDateTime.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy 'à' HH:mm", Locale.FRANCE))).append('.')
        if (history.isNotEmpty()) append("\nDerniers échanges :\n").append(history.joinToString("\n"))
    }

    private suspend fun toggleGestures(on: Boolean) {
        if (on) {
            if (!allowed(Manifest.permission.CAMERA)) { say("Je n'ai pas accès à la caméra. Autorise-la dans l'application Jarvis, puis relance-moi."); idle(); return }
            try {
                eyes.watchGestures()
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                Log.w("Jarvis", "Caméra indisponible", e)
                say("Je n'arrive pas à ouvrir la caméra. Ouvre l'application Jarvis et réessaie."); idle(); return
            }
        } else eyes.stopGestures()
        JarvisState.gesturesOn.value = eyes.watching
        getSystemService(android.app.NotificationManager::class.java).notify(Notifications.ID, Notifications.ongoing(this, eyes.watching))
        say(if (eyes.watching) "Je regarde tes gestes." else "Caméra éteinte.")
        idle()
    }

    // --- Gestes ---

    private fun onGesture(gesture: Gesture) {
        val pending = question
        if (pending != null) {
            if (gesture == Gesture.THUMB_UP) pending.complete(true)
            if (gesture == Gesture.THUMB_DOWN) pending.complete(false)
            return
        }
        if (gesture == Gesture.VICTORY) { arm(); return }
        if (JarvisState.phase.value != Phase.WAITING) return
        lifecycleScope.launch {
            try {
                when (gesture) {
                    Gesture.POINT_UP -> { actions.run(Command.Swipe(Direction.UP)); bubble("☝️ Suivant", 900) }
                    Gesture.OPEN_PALM -> { actions.mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); bubble("✋ Pause / lecture", 900) }
                    Gesture.FIST -> { actions.run(Command.Back); bubble("✊ Retour", 900) }
                    Gesture.THUMB_UP -> { actions.run(Command.Volume(delta = 1)); bubble("👍 Volume +", 900) }
                    Gesture.THUMB_DOWN -> { actions.run(Command.Volume(delta = -1)); bubble("👎 Volume −", 900) }
                    Gesture.LOVE -> { actions.run(Command.Home); bubble("🤟 Accueil", 900) }
                    Gesture.VICTORY -> Unit
                }
            } catch (e: NotPossible) { bubble(e.message.orEmpty(), 3_000) }
        }
    }

    // --- Parole ---

    private suspend fun say(text: String) {
        if (text.isBlank()) return
        JarvisState.answer.value = text
        JarvisState.phase.value = Phase.SPEAKING
        history.addLast("Jarvis : ${text.take(300)}")
        JarvisState.heard.value.takeIf { it.isNotBlank() }?.let { if (history.none { line -> line == "Utilisateur : $it" }) history.add(history.size - 1, "Utilisateur : $it") }
        while (history.size > 8) history.removeFirst()
        bubble("💬 $text")
        speakMuted(text)
        // Si Jarvis pose une question, on peut lui répondre directement.
        if (text.trimEnd().endsWith("?") && question == null) arm(quiet = true)
    }

    /** Coupe l'oreille pendant qu'il parle, pour qu'il ne s'entende pas lui-même. */
    private suspend fun speakMuted(text: String) {
        ears.muted = true
        try { voice.speak(text); delay(250) } finally { ears.muted = false }
    }

    private suspend fun confirm(text: String): Boolean {
        JarvisState.answer.value = text
        bubble("❓ $text\n(oui / non, ou 👍 / 👎)")
        val answer = CompletableDeferred<Boolean>()
        speakMuted(text)
        question = answer
        JarvisState.phase.value = Phase.LISTENING
        try {
            return withTimeoutOrNull(15_000) { answer.await() } ?: false
        } finally {
            if (question === answer) question = null
            JarvisState.phase.value = Phase.WORKING
        }
    }

    private fun idle() {
        if (!JarvisState.running.value) return
        JarvisState.phase.value = Phase.WAITING
        if (bubbleJob?.isActive != true) bubble(null)
    }

    /** Affiche la bulle ; [ms] la fait disparaître toute seule. Un appui dessus arrête tout. */
    private fun bubble(text: String?, ms: Long = 0) {
        bubbleJob?.cancel()
        bubbleJob = null
        val control = PhoneControlService.instance ?: return
        if (text == null) { control.hideBubble(); return }
        control.showBubble(text) { cancelWork(); bubble(null); idle() }
        if (ms > 0) bubbleJob = lifecycleScope.launch { delay(ms); control.hideBubble() }
    }

    private fun shutDown() {
        cancelWork()
        bubble(null)
        JarvisState.running.value = false
        JarvisState.gesturesOn.value = false
        JarvisState.phase.value = Phase.OFF
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        ears.stop()
        eyes.release()
        voice.release()
        PhoneControlService.instance?.hideBubble()
        JarvisState.running.value = false
        JarvisState.gesturesOn.value = false
        JarvisState.phase.value = Phase.OFF
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "stop"
        const val ACTION_TEXT = "text"
        const val ACTION_LISTEN = "listen"
        const val ACTION_GESTURES = "gestures"
        const val EXTRA_TEXT = "text"

        /** Coupé dans les tests : le moteur vocal n'existe que pour Android. */
        @VisibleForTesting var micEnabled = true

        fun send(context: Context, action: String? = null, text: String? = null) {
            val intent = Intent(context, JarvisService::class.java).setAction(action).putExtra(EXTRA_TEXT, text)
            if (JarvisState.running.value) context.startService(intent) else if (action != ACTION_STOP) ContextCompat.startForegroundService(context, intent)
        }
    }
}
