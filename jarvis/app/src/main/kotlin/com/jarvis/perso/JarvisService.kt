package com.jarvis.perso

import android.Manifest
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.PowerManager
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
import com.jarvis.perso.core.EyesMode
import com.jarvis.perso.core.Gesture
import com.jarvis.perso.core.Step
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
    private lateinit var claude: Ai
    private lateinit var gemini: Ai
    private lateinit var earStore: FineEarStore

    private var job: Job? = null
    private var bubbleJob: Job? = null
    @Volatile private var question: CompletableDeferred<Boolean>? = null
    @Volatile private var armedUntil = 0L

    /** L'utilisateur a demandé d'éteindre la caméra : on ne la rallume pas sans qu'il le demande. */
    private var cameraRefused = false
    private var cameraLentToTorch = false
    private var volumeGesture: Gesture? = null
    private var volumeJob: Job? = null
    private var heldAt = 0L

    /** Écran éteint, la caméra ne guette plus ✌️ : personne n'est devant. */
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (JarvisState.eyes.value == EyesMode.GUARD) ui { setEyes(EyesMode.GUARD) }
        }
    }
    private val history = ArrayDeque<String>()
    private val fallback = FreeFallback()

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        voice = Voice(this)
        claude = Brain({ settings.apiKey })
        gemini = newGemini { settings.apiKey }
        actions = PhoneActions(this, ::confirm)
        eyes = newEyes(this, ::onGesture, ::onHold)
        ContextCompat.registerReceiver(
            this, screen, IntentFilter(Intent.ACTION_SCREEN_ON).apply { addAction(Intent.ACTION_SCREEN_OFF) }, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        ears = Ears(
            assets,
            onReady = { ui { if (JarvisState.phase.value == Phase.LOADING) { idle(); say("Je suis prêt. Dis Jarvis, puis ta demande.") } } },
            onPartial = { text -> ui { onPartial(text) } },
            onPhrase = { text, audio -> ui { onPhrase(text, audio) } },
            matters = { text -> question?.let { CommandParser.yesNo(text) == null } ?: (armed() || WakeWord.find(text) != null || WakeWord.maybe(text)) },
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
            if (micEnabled) { ears.start(); listenFinely() }
            guard()
        } else if (MainActivity.visible) {
            goForeground() // La caméra a pu être autorisée depuis le démarrage.
            guard()
        }
        when (intent?.action) {
            ACTION_TEXT -> intent.getStringExtra(EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let(::handle)
            ACTION_LISTEN -> arm()
            ACTION_GESTURES -> { cancelWork(); job = lifecycleScope.launch { changeEyes(if (JarvisState.eyes.value == EyesMode.ON) EyesMode.OFF else EyesMode.ON) } }
            ACTION_GUARD -> if (settings.guardGesture) { cameraRefused = false; guard() } else if (JarvisState.eyes.value == EyesMode.GUARD) ui { setEyes(EyesMode.OFF) }
        }
        return START_NOT_STICKY // Android interdit de rouvrir le micro sans action de l'utilisateur.
    }

    /** Branche l'écoute précise dès qu'elle est installée, même si son téléchargement finit pendant que Jarvis tourne. */
    private fun listenFinely() {
        earStore = FineEarStore(this)
        lifecycleScope.launch {
            while (true) { earStore.refresh(); if (FineEarStore.current.value is FineEarStore.Status.Downloading) delay(5_000) else break }
        }
        lifecycleScope.launch {
            FineEarStore.current.collect { ears.attach(if (it == FineEarStore.Status.Ready) earStore.open()?.also(FineEar::prepare) else null) }
        }
    }

    private fun goForeground(): Boolean = try {
        var types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        if (allowed(Manifest.permission.CAMERA)) types = types or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
        ServiceCompat.startForeground(this, Notifications.ID, Notifications.ongoing(this, JarvisState.eyes.value), types)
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

    private fun onPhrase(text: String, audio: FloatArray) {
        val wake = WakeWord.find(text)
        val pending = question
        if (pending != null) {
            CommandParser.yesNo(wake ?: text)?.let { pending.complete(it); return }
            if (wake.isNullOrBlank()) return
        }
        when {
            wake != null && wake.isBlank() -> arm()
            wake != null -> handle(wake, audio)
            armed() -> handle(text, audio)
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

    /** [audio] : la demande telle qu'elle a été dite, pour qu'une IA puisse la réécouter. */
    private fun handle(text: String, audio: FloatArray? = null) {
        cancelWork()
        JarvisState.heard.value = text
        JarvisState.answer.value = ""
        JarvisState.phase.value = Phase.WORKING
        bubble("⏳ $text")
        job = lifecycleScope.launch {
            try {
                process(text, audio)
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

    private suspend fun process(text: String, audio: FloatArray?) {
        val plan = CommandParser.plan(text)
        val only = plan.singleOrNull()
        val command = only?.command
        when {
            command != null && only.times == 1 -> try {
                execute(command)?.let { say(it) }
            } catch (e: NotPossible) {
                if (e.aiMayHelp && settings.hasApiKey) say(think(text, audio, e.message) { e.message.orEmpty() }) else throw e
            }
            plan.any { it.command == null } && settings.hasApiKey -> say(think(text, audio) { if (only != null) withoutAi(text) else follow(plan, text, null) })
            only != null && command == null -> say(withoutAi(text))
            else -> say(follow(plan, text, audio))
        }
    }

    /** Renvoie ce qu'il faut dire, ou null si Jarvis a déjà répondu ou s'arrête. */
    private suspend fun execute(command: Command): String? = when (command) {
        Command.Stop -> { bubble("D'accord", 1_500); null }
        Command.Sleep -> { say("À plus tard."); settings.wasRunning = false; shutDown(); null }
        is Command.Gestures -> { changeEyes(if (command.on) EyesMode.ON else if (settings.guardGesture) EyesMode.GUARD else EyesMode.OFF); null }
        Command.CameraOff -> { changeEyes(EyesMode.OFF); null }
        is Command.Torch -> torch(command)
        is Command.Look -> look(command)
        else -> actions.run(command)
    }

    /** Fait les ordres l'un après l'autre. Si l'un coince, l'IA prend la suite quand elle est là ; sinon on fait ce qu'on peut. */
    private suspend fun follow(plan: List<Step>, text: String, audio: FloatArray?): String {
        val answers = mutableListOf<String>()
        val problems = mutableListOf<String>()
        val done = mutableListOf<String>()
        var stuck = false
        for ((i, step) in plan.withIndex()) {
            val command = step.command
            // Après un échec, toucher l'écran au hasard serait risqué : on ne reprend qu'aux ordres qui se suffisent.
            if (stuck && (command == null || dependsOnScreen(command))) { if (command == null) problems += "Je n'ai pas compris « ${step.text} »."; continue }
            stuck = false
            if (command == null) { problems += "Je n'ai pas compris « ${step.text} »."; stuck = true; continue }
            bubble("⏳ ${i + 1}/${plan.size}  ${step.text}")
            if (done.isNotEmpty()) actions.settle()
            try {
                repeat(step.times) { n ->
                    if (n > 0) delay(900)
                    val said = execute(command)
                    if (n == 0 && informs(command)) said?.takeIf { it.isNotBlank() }?.let { answers += it }
                }
                if (!JarvisState.running.value || command == Command.Stop) return ""
                done += step.text
                JarvisState.phase.value = Phase.WORKING
            } catch (e: NotPossible) {
                if (e.aiMayHelp && settings.hasApiKey) {
                    val sofar = if (done.isEmpty()) "" else " Déjà fait : ${done.joinToString(" ; ")}."
                    return (answers + think(text, audio, "« ${step.text} » a échoué : ${e.message}$sofar") { e.message.orEmpty() }).joinToString(" ")
                }
                problems += e.message.orEmpty()
                stuck = true
            }
        }
        return (answers + problems).ifEmpty { listOf("C'est fait.") }.joinToString(" ")
    }

    private fun dependsOnScreen(command: Command) = when (command) {
        is Command.Click, is Command.TypeText, is Command.SearchHere, is Command.Swipe, is Command.Scroll, Command.Back, Command.ReadScreen, Command.TakePhoto, is Command.MediaControl -> true
        else -> false
    }

    /** Ordres dont la réponse compte, contrairement à « J'ouvre Discord ». */
    private fun informs(command: Command) = when (command) {
        is Command.OpenApp, is Command.OpenSettings, is Command.WebSearch, is Command.PlayOn, is Command.Torch, is Command.Volume, Command.Greeting -> false
        else -> true
    }

    private fun unlocked(): Boolean = !getSystemService(KeyguardManager::class.java).isKeyguardLocked

    /** [problem] : ce qui a empêché Jarvis de le faire sans IA. [otherwise] : ce qu'il fait si l'IA n'est pas disponible. */
    private suspend fun think(text: String, audio: FloatArray?, problem: String? = null, otherwise: suspend () -> String): String {
        if (!unlocked()) return "Déverrouille d'abord ton téléphone."
        val context = situation() + if (problem == null) "" else "\nUn premier essai sans IA n'a pas suffi : $problem"
        return fallback.answer({ ai.ask(text, context, null, AgentHands(actions, ::confirm, ::photo), audio?.takeIf { it.isNotEmpty() }?.let(::wav)) }, otherwise)
    }

    private val ai: Ai get() = if (settings.usesClaude) claude else gemini

    private fun withoutAi(text: String): String = when {
        CommandParser.looksLikeQuestion(text) && unlocked() -> actions.search(text)
        else -> "Je n'ai pas compris « $text ». Dis « Jarvis, aide » pour des exemples."
    }

    private suspend fun look(command: Command.Look): String {
        if (!settings.hasApiKey) return "Pour décrire ce que je vois, il me faut une clé d'IA. Elle est gratuite, tout est expliqué dans l'application Jarvis."
        if (!unlocked()) return "Déverrouille d'abord ton téléphone."
        bubble("📷 Je regarde…")
        val picture = photo(command.front)
        return ai.ask(command.question, situation() + "\nLa photo vient d'être prise avec la caméra ${if (command.front) "avant" else "arrière"}.", picture, AgentHands(actions, ::confirm, ::photo))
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

    // --- Caméra et gestes ---

    /** Se met à guetter ✌️, si l'utilisateur le veut et n'a pas éteint la caméra. */
    private fun guard() {
        if (settings.guardGesture && !cameraRefused && JarvisState.eyes.value == EyesMode.OFF && allowed(Manifest.permission.CAMERA)) ui { setEyes(EyesMode.GUARD) }
    }

    /** Renvoie faux si la caméra ne s'ouvre pas. */
    private suspend fun setEyes(mode: EyesMode): Boolean {
        var result = mode
        try {
            val open = mode == EyesMode.ON || mode == EyesMode.GUARD && getSystemService(PowerManager::class.java).isInteractive
            if (open) eyes.watchGestures() else eyes.stopGestures()
            eyes.guard = mode == EyesMode.GUARD
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            Log.w("Jarvis", "Caméra indisponible", e)
            result = EyesMode.OFF
        }
        JarvisState.eyes.value = result
        if (JarvisState.running.value) getSystemService(android.app.NotificationManager::class.java).notify(Notifications.ID, Notifications.ongoing(this, result))
        return result == mode
    }

    /** Sur certains téléphones, la lampe ne s'allume pas tant qu'une caméra est ouverte : on la lui laisse. */
    private suspend fun torch(command: Command.Torch): String = try {
        actions.run(command).also { if (!command.on && cameraLentToTorch) { cameraLentToTorch = false; guard() } }
    } catch (e: NotPossible) {
        if (!command.on || JarvisState.eyes.value == EyesMode.OFF) throw e
        setEyes(EyesMode.OFF)
        cameraLentToTorch = true
        delay(400)
        actions.run(command)
    }

    /** Changement demandé par l'utilisateur, à la voix ou dans l'application : Jarvis répond. */
    private suspend fun changeEyes(mode: EyesMode) {
        cameraRefused = mode == EyesMode.OFF
        say(
            when {
                mode != EyesMode.OFF && !allowed(Manifest.permission.CAMERA) -> "Je n'ai pas accès à la caméra. Autorise-la dans l'application Jarvis, puis relance-moi."
                !setEyes(mode) -> "Je n'arrive pas à ouvrir la caméra. Ouvre l'application Jarvis et réessaie."
                mode == EyesMode.ON -> "Je regarde tes gestes."
                mode == EyesMode.GUARD -> "J'arrête les gestes. Lève deux doigts pour les reprendre."
                settings.guardGesture -> "Caméra éteinte. Pour la rallumer, dis : Jarvis, active la caméra."
                else -> "Caméra éteinte."
            },
        )
        idle()
    }


    private fun onGesture(gesture: Gesture) {
        volumeGesture = null
        if (JarvisState.eyes.value == EyesMode.GUARD) {
            // Tant qu'on guette, une main devant l'écran ne doit rien déclencher d'autre.
            if (gesture == Gesture.VICTORY) ui { startGestures() }
            return
        }
        question?.let { pending ->
            if (gesture == Gesture.THUMB_UP) pending.complete(true)
            if (gesture == Gesture.THUMB_DOWN) pending.complete(false)
            return
        }
        when (JarvisState.phase.value) {
            Phase.OFF, Phase.LOADING, Phase.WORKING -> return
            // Un geste passe avant l'écoute : le son d'une vidéo ne doit pas le bloquer.
            Phase.LISTENING -> { armedUntil = 0; idle() }
            Phase.WAITING, Phase.SPEAKING -> Unit
        }
        if (gesture == Gesture.VICTORY) { arm(); return }
        if (gesture == Gesture.THUMB_UP || gesture == Gesture.THUMB_DOWN) {
            volumeGesture = gesture
            heldAt = SystemClock.elapsedRealtime()
            bubble("${gesture.sign} Volume ${if (gesture == Gesture.THUMB_UP) "+" else "−"}", 900)
            slideVolume(gesture, nudge = true)
            return
        }
        ui {
            try {
                bubble("${gesture.sign} ${act(gesture)}", 900)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w("Jarvis", "Geste sans effet : $gesture", e)
                // À voix haute : sans l'accès Accessibilité, la bulle ne peut pas s'afficher.
                tell((e as? NotPossible)?.message ?: "Ce geste n'a pas marché.")
            }
        }
    }

    /** Le geste reconnu est encore devant la caméra. */
    private fun onHold(gesture: Gesture) {
        if (gesture != volumeGesture) return // Par exemple un pouce levé qui vient de répondre « oui ».
        heldAt = SystemClock.elapsedRealtime()
        if (volumeJob?.isActive != true) slideVolume(gesture, nudge = false)
    }

    /** Le son glisse tant que le pouce est vu, et s'arrête tout seul si la caméra ne voit plus rien. */
    private fun slideVolume(gesture: Gesture, nudge: Boolean) {
        volumeJob?.cancel()
        volumeJob = lifecycleScope.launch {
            try {
                actions.fadeVolume(gesture == Gesture.THUMB_UP, nudge) { volumeGesture == gesture && SystemClock.elapsedRealtime() - heldAt < HOLD_MS }
            } catch (e: SecurityException) {
                Log.w("Jarvis", "Volume refusé", e) // Android le refuse dans certains modes « Ne pas déranger ».
                volumeGesture = null
            }
        }
    }

    private suspend fun act(gesture: Gesture): String = when (gesture) {
        Gesture.POINT_UP -> { actions.run(Command.Swipe(Direction.UP)); "Suivant" }
        Gesture.OPEN_PALM -> { actions.mediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE); "Pause / lecture" }
        Gesture.FIST -> { actions.run(Command.Back); "Retour" }
        Gesture.LOVE -> { actions.run(Command.Home); "Accueil" }
        Gesture.THUMB_UP, Gesture.THUMB_DOWN, Gesture.VICTORY -> "" // Traités dans onGesture.
    }

    /** ✌️ vu pendant que la caméra guettait. */
    private suspend fun startGestures() {
        if (!setEyes(EyesMode.ON) || question != null) return
        if (JarvisState.phase.value == Phase.LOADING || JarvisState.phase.value == Phase.WORKING) return
        tell(if (PhoneControlService.instance != null) "Gestes activés." else "Gestes activés. ${KeepAlive.controlProblem(this)}")
    }

    /** Dit quelque chose sans qu'on ait rien demandé à voix haute. */
    private fun tell(text: String) {
        cancelWork()
        JarvisState.heard.value = ""
        job = lifecycleScope.launch { say(text); idle() }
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
        bubble("❓ $text\n(oui / non${if (JarvisState.eyes.value == EyesMode.ON) ", ou 👍 / 👎" else ""})")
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
        JarvisState.eyes.value = EyesMode.OFF
        JarvisState.phase.value = Phase.OFF
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        unregisterReceiver(screen)
        ears.stop()
        eyes.release()
        voice.release()
        PhoneControlService.instance?.hideBubble()
        JarvisState.running.value = false
        JarvisState.eyes.value = EyesMode.OFF
        JarvisState.phase.value = Phase.OFF
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "stop"
        const val ACTION_TEXT = "text"
        const val ACTION_LISTEN = "listen"
        const val ACTION_GESTURES = "gestures"
        const val ACTION_GUARD = "guard"
        const val EXTRA_TEXT = "text"

        /** Coupé dans les tests : le moteur vocal n'existe que pour Android. */
        @VisibleForTesting var micEnabled = true
        @VisibleForTesting var newGemini: (() -> String?) -> Ai = { key -> Gemini(key) }
        @VisibleForTesting var newEyes: (JarvisService, (Gesture) -> Unit, (Gesture) -> Unit) -> Eyes =
            { service, onGesture, onHold -> CameraEyes(service, service, onGesture, onHold) }

        /** Une ou deux images ratées ne coupent pas le mouvement ; au-delà, la main est baissée. */
        private const val HOLD_MS = 200L

        fun send(context: Context, action: String? = null, text: String? = null) {
            val intent = Intent(context, JarvisService::class.java).setAction(action).putExtra(EXTRA_TEXT, text)
            if (JarvisState.running.value) context.startService(intent) else if (action != ACTION_STOP) ContextCompat.startForegroundService(context, intent)
        }
    }
}
