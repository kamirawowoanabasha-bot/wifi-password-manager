package com.jarvis.perso

import android.os.SystemClock
import android.util.Log
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Command
import com.jarvis.perso.core.CommandParser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.onTimeout
import kotlinx.coroutines.selects.select
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue

/** Ce que la conversation en direct demande au reste de Jarvis. */
interface LiveHost {
    /** Branche le micro : [to] reçoit le son, et sait si quelqu'un parle. Null pour le rendre à l'écoute habituelle. */
    fun microphone(to: ((ShortArray, Boolean) -> Unit)?)
    /** Jarvis est en train de dire [text] : seuls son nom et « stop » l'interrompent. Null : il a fini. */
    fun speaking(text: String?)
    /** Le micro n'entend pas la voix de Jarvis : on peut lui parler par-dessus. */
    fun openMic(): Boolean
    /** L'IA vient de répondre à une question sans se servir du téléphone. */
    fun answered(question: String, answer: String) {}
    /** Fait ce que l'IA demande. Peut poser une question à l'utilisateur avec [LiveTalk.aside]. */
    suspend fun run(tool: String, input: JSONObject): ToolResult
}

/** Une vraie conversation : on parle, il répond de vive voix, on enchaîne sans redire son nom. */
class LiveTalk(private val link: LiveLink, private val host: LiveHost, private val output: (Int) -> Output = ::Speaker) {
    /** Comment s'est finie la conversation. */
    sealed interface End {
        data object Silence : End
        data object Goodbye : End
        data class Lost(val reason: String) : End
    }

    private var session: Session? = null
    val active: Boolean get() = session != null
    val available: Boolean get() = link.available

    /**
     * Ouvre une conversation et ne revient qu'à la fin. [opening] : la première demande, déjà enregistrée, et [line] sa ligne dans la discussion.
     * Lève une [BrainException] si Google n'a pas voulu l'ouvrir ; rien n'a alors été dit.
     */
    suspend fun talk(setup: LiveSetup, opening: ShortArray?, line: Long, silenceS: Int): End = coroutineScope {
        val mine = Session(this, setup, line, silenceS * 1000L)
        session = mine
        try { mine.run(opening) } finally { if (session === mine) session = null; mine.close() }
    }

    /** L'utilisateur vient de lui couper la parole. */
    fun cut() { session?.cut() }

    /** Glisse un message écrit dans la conversation. Renvoie faux s'il n'y a pas de conversation. */
    fun tell(text: String): Boolean = session?.tell(text) ?: false

    /** Finit la conversation dès qu'il se tait, par exemple parce que de la musique vient de démarrer. */
    fun leave() { session?.leave() }

    /** Met la conversation de côté le temps d'une question posée par le téléphone lui-même. */
    suspend fun <T> aside(block: suspend () -> T): T = session?.aside(block) ?: block()

    private inner class Session(private val scope: CoroutineScope, private val setup: LiveSetup, private var openingLine: Long, private val silenceMs: Long) {
        @Volatile private var socket: LiveLink.Socket? = null
        private var out: Output? = null
        private var handle: String? = null
        private val tasks = LinkedHashMap<String, Job>()

        /** Ce que l'utilisateur dit pendant que la ligne s'ouvre. */
        private val early = ConcurrentLinkedQueue<ShortArray>()

        private val heard = StringBuilder()
        private var heardLine = 0L
        private val said = StringBuilder()
        private var saidLine = 0L

        /** La question à laquelle il répond en ce moment. Google l'écrit parfois trop tard : [fresh] dit si c'est bien celle qu'on vient de poser. */
        private var asked = ""
        private var fresh = false
        private var turnAt = 0L
        /** Il a fallu agir pour répondre. */
        private var acted = false

        /** Google est en train d'envoyer une réponse. */
        private var arriving = false

        /** Jarvis se fait entendre en ce moment. */
        private var talking = false
        private var quietSince = 0L

        /** Google a déjà donné signe de vie : s'il raccroche avant, c'est un refus. */
        private var answered = false

        /** On lui a coupé la parole : la fin de sa phrase, déjà en route, ne sera pas jouée. */
        private var skipping = false

        /** Questions du téléphone en cours, et ce que Google a envoyé pendant ce temps. */
        private var asides = 0
        private val held = ArrayDeque<LiveEvent>()

        private var goodbyeAt = 0L
        private var openMic = false
        @Volatile private var lastSign = now()
        @Volatile private var lastVoice = 0L

        private fun now() = SystemClock.elapsedRealtime()

        suspend fun run(opening: ShortArray?): End {
            show(if (opening == null) Phase.LISTENING else Phase.WORKING)
            if (opening == null) host.microphone { samples, speaking -> early.add(samples); if (early.size > EARLY) early.poll(); if (speaking) lastVoice = now() }
            socket = link.connect(setup)
            JarvisState.live.value = true
            opening?.let { samples -> for (from in samples.indices step CHUNK) socket?.audio(samples.copyOfRange(from, minOf(samples.size, from + CHUNK))); socket?.endOfAudio() }
            lastSign = now()
            listen()
            var drops = 0
            while (true) {
                converse()?.let { return it }
                // Coupure : au bout de dix minutes c'est normal, et Google sait reprendre où on en était.
                host.microphone(null)
                val from = handle
                if (from == null || ++drops > MAX_DROPS) return End.Lost("J'ai perdu la liaison avec l'IA.")
                socket?.close()
                socket = try { link.connect(setup, from) } catch (e: BrainException) { if (answered) return End.Lost(e.message.orEmpty()) else throw e }
                arriving = false
                listen()
            }
        }

        /** Traite ce qui arrive. Renvoie null si la liaison est tombée. */
        @OptIn(ExperimentalCoroutinesApi::class)
        private suspend fun converse(): End? {
            val events = socket!!.events
            while (true) {
                while (asides == 0) take(held.removeFirstOrNull() ?: break)
                val event = select {
                    events.onReceiveCatching { it.getOrNull() ?: LiveEvent.Closed(null, null, "Fermé") }
                    onTimeout(TICK_MS) { null }
                }
                when {
                    event is LiveEvent.Closed -> {
                        Log.i("Jarvis", "Conversation fermée : $event")
                        if (goodbyeAt > 0) return End.Goodbye
                        if (!answered && handle == null) throw link.refused(event)
                        return null
                    }
                    event == null -> Unit
                    asides > 0 && event !is LiveEvent.CallsCancelled -> held.addLast(event)
                    else -> take(event)
                }
                tick()?.let { return it }
            }
        }

        private fun take(event: LiveEvent) {
            if (event !is LiveEvent.Resumable) lastSign = now()
            if (event is LiveEvent.Said || event is LiveEvent.Audio || event is LiveEvent.Call) answered = true
            when (event) {
                is LiveEvent.Heard -> hear(event.text)
                is LiveEvent.Said -> { arriving = true; if (!skipping) say(event.text) }
                is LiveEvent.Audio -> { arriving = true; if (!skipping) play(event) }
                LiveEvent.Interrupted -> { hush(); endTurn() }
                LiveEvent.TurnDone -> { if (asked.isNotEmpty() && fresh && !acted && said.isNotBlank()) host.answered(asked, said.toString().trim()); endTurn() }
                is LiveEvent.Call -> call(event)
                is LiveEvent.CallsCancelled -> event.ids.forEach { tasks.remove(it)?.cancel() }
                is LiveEvent.Resumable -> handle = event.handle
                LiveEvent.LeavingSoon, LiveEvent.Ready, is LiveEvent.Closed -> Unit
            }
        }

        private fun hear(text: String) {
            if (heard.isEmpty()) { fresh = openingLine != 0L || lastVoice > turnAt; heardLine = openingLine; openingLine = 0 }
            heard.append(text)
            val shown = heard.toString().trim()
            if (shown.isEmpty()) return
            JarvisState.heard.value = shown
            if (heardLine == 0L) heardLine = Chat.add(Chat.Who.ME, shown) else Chat.change(heardLine, shown)
            // Pendant qu'une tâche tourne, « stop » doit marcher tout de suite, sans attendre l'avis de l'IA.
            if (tasks.isNotEmpty() && CommandParser.parse(shown) == Command.Stop) stopTasks()
        }

        private fun say(text: String) {
            if (heard.isNotBlank()) asked = "$asked $heard".trim()
            heard.setLength(0)
            said.append(text)
            val shown = said.toString().trim()
            if (shown.isEmpty()) return
            JarvisState.answer.value = shown
            if (saidLine == 0L) saidLine = Chat.add(Chat.Who.JARVIS, shown) else Chat.change(saidLine, shown)
            if (talking && !openMic) host.speaking(shown)
        }

        /** La réponse est entièrement arrivée ; il reste peut-être à l'écouter. */
        private fun endTurn() { arriving = false; skipping = false; said.setLength(0); saidLine = 0; heard.setLength(0); asked = ""; acted = false; turnAt = now() }

        private fun play(audio: LiveEvent.Audio) {
            val speaker = out ?: output(audio.rate).also { out = it }
            if (!talking) {
                talking = true
                openMic = host.openMic()
                if (!openMic) { host.speaking(said.toString().ifBlank { "…" }); socket?.endOfAudio() }
                show(Phase.SPEAKING)
            }
            quietSince = 0
            speaker.play(audio.samples)
        }

        private fun hush() { out?.flush(); if (talking) finished() }

        private fun finished() {
            talking = false
            quietSince = 0
            lastSign = now()
            host.speaking(null)
            show(if (tasks.isEmpty()) Phase.LISTENING else Phase.WORKING)
        }

        fun leave() { if (goodbyeAt == 0L) goodbyeAt = now() }

        fun tell(text: String): Boolean {
            if (socket?.text(text) != true) return false
            if (talking) cut()
            lastSign = now()
            JarvisState.heard.value = text
            Chat.add(Chat.Who.ME, text)
            show(Phase.WORKING)
            return true
        }

        fun cut() {
            if (!talking) return
            skipping = arriving
            hush()
            said.setLength(0)
            saidLine = 0
        }

        /** Regarde où on en est entre deux messages. Renvoie la raison de finir, s'il y en a une. */
        private fun tick(): End? {
            val time = now()
            if (talking && out?.silent != false) {
                if (quietSince == 0L) quietSince = time
                // Le son met un instant à quitter la pièce ; et la suite de la phrase peut encore arriver.
                if (time - quietSince > TAIL_MS) finished()
            } else quietSince = 0
            if (talking || asides > 0) return null
            // Il peut encore dire « à plus tard » après avoir décidé de raccrocher.
            if (goodbyeAt > 0 && time - maxOf(goodbyeAt, lastSign) > if (arriving) GOODBYE_MS * 3 else GOODBYE_MS) return End.Goodbye
            if (tasks.isNotEmpty()) return null
            val waited = time - lastVoice
            if (JarvisState.phase.value == Phase.LISTENING && heard.isNotEmpty() && waited in 700..4_000) show(Phase.WORKING)
            if (JarvisState.phase.value == Phase.WORKING && waited > 6_000 && time - lastSign > 6_000) show(Phase.LISTENING)
            // Une télé qui parle toute seule ne doit pas garder la ligne ouverte : au bout d'un moment, seul Google compte.
            val sign = if (time - lastSign < DEAF_MS) maxOf(lastSign, lastVoice) else lastSign
            return if (time - sign > silenceMs) End.Silence else null
        }

        // --- Micro ---

        private fun listen() {
            if (asides > 0) return
            var kept: ShortArray? = null
            fun send(samples: ShortArray) {
                val all = kept?.let { it + samples } ?: samples
                if (all.size >= CHUNK / 2) { kept = null; socket?.audio(all) } else kept = all
            }
            host.microphone { samples, speaking ->
                if (speaking) lastVoice = now()
                while (true) send(early.poll() ?: break)
                send(samples)
            }
        }

        suspend fun <T> aside(block: suspend () -> T): T {
            asides++
            try {
                out?.drain()
                host.microphone(null)
                socket?.endOfAudio()
                if (talking) finished()
                return block()
            } finally { asides--; lastSign = now(); if (session === this) listen() }
        }

        // --- Actions ---

        private fun call(call: LiveEvent.Call) {
            if (call.id in tasks) return
            acted = true
            if (call.name == "end_conversation") { goodbyeAt = now(); socket?.answer(call, "D'accord.", failed = false, later = false); return }
            if (call.name == "stop_task") { val any = tasks.isNotEmpty(); stopTasks(); socket?.answer(call, if (any) "Arrêté." else "Rien n'était en cours.", failed = false, later = false); return }
            if (!talking) show(Phase.WORKING)
            val slow = call.name in SLOW
            tasks[call.id] = scope.launch(start = CoroutineStart.LAZY) {
                val result = try { host.run(call.name, call.args) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    Log.w("Jarvis", "Action « ${call.name} »", e)
                    ToolResult(e.message ?: "Ça n'a pas marché.", isError = true)
                }
                tasks.remove(call.id)
                lastSign = now()
                result.image?.let { socket?.picture(it) }
                socket?.answer(call, result.text, result.isError, later = slow)
            }.also { it.start() }
        }

        private fun stopTasks() { tasks.values.toList().forEach(Job::cancel); tasks.clear(); if (!talking) show(Phase.LISTENING) }

        private fun show(phase: Phase) { if (asides == 0) JarvisState.phase.value = phase }

        fun close() {
            tasks.values.toList().forEach(Job::cancel)
            host.microphone(null)
            host.speaking(null)
            socket?.close()
            out?.release()
            JarvisState.live.value = false
        }
    }

    companion object {
        /** Un dixième de seconde à 16 kHz. */
        private const val CHUNK = 1_600
        /** Dix secondes de micro, par morceaux de 32 ms. */
        private const val EARLY = 312
        private const val TICK_MS = 60L
        private const val TAIL_MS = 320L
        private const val GOODBYE_MS = 1_500L
        private const val DEAF_MS = 45_000L
        private const val MAX_DROPS = 5

        /** Ces actions durent : Jarvis peut continuer à parler, et donne le résultat ensuite. */
        val SLOW = setOf("use_apps")

        private fun function(name: String, description: String, later: Boolean, vararg fields: Triple<String, String, String>): JSONObject {
            val function = JSONObject().put("name", name).put("description", description)
            if (later) function.put("behavior", "NON_BLOCKING")
            if (fields.isNotEmpty()) {
                val properties = JSONObject()
                fields.forEach { (field, type, about) -> properties.put(field, JSONObject().put("type", type).put("description", about)) }
                function.put("parameters", JSONObject().put("type", "OBJECT").put("properties", properties).put("required", JSONArray(fields.map { it.first })))
            }
            return function
        }

        val FUNCTIONS: JSONArray = JSONArray()
            .put(function("phone_command", "Fait tout de suite un ordre simple sur le téléphone. Donne l'ordre en français, comme l'utilisateur l'a dit. Exemples : « ouvre YouTube », « appelle Maman », « envoie un message WhatsApp à Karim pour dire que j'arrive », « mets un réveil à 7 heures 30 », « rappelle-moi dans 10 minutes de sortir le plat », « à 18 heures, coupe le son » (il le fera tout seul à ce moment-là), « télécharge Discord » (sur le Play Store), « allume la lampe », « volume à 40 », « mets Stromae sur Spotify », « emmène-moi à la gare de Lyon », « lis mes notifications », « clique sur le troisième son de ma playlist Akimbo sur Spotify », « rentre dans le son » (le son en cours, en grand), « mets les paroles », « appuie sur la parole on se voit demain », « active la caméra pour les gestes ».", false, Triple("command", "STRING", "L'ordre en français")))
            .put(function("use_apps", "Fait une tâche en plusieurs étapes dans les applications du téléphone, en regardant l'écran et en touchant à la place de l'utilisateur. Par exemple lire ou résumer des messages, régler une option, chercher quelque chose dans une appli. Peut prendre une minute : préviens en deux mots avant.", true, Triple("task", "STRING", "La tâche complète, avec tous les détails utiles")))
            .put(function("look", "Regarde avec la caméra du téléphone. Tu reçois ensuite la photo.", false, Triple("camera", "STRING", "back : ce que l'utilisateur vise. front : l'utilisateur lui-même.")))
            .put(function("remember", "Retient durablement une information que l'utilisateur te demande de retenir.", false, Triple("fact", "STRING", "L'information, en une phrase à la première personne, comme l'utilisateur la dirait")))
            .put(function("forget", "Oublie une information retenue.", false, Triple("about", "STRING", "De quoi parle l'information")))
            .put(function("stop_task", "Arrête tout de suite la tâche use_apps en cours.", false))
            .put(function("end_conversation", "Met fin à la conversation, quand l'utilisateur dit au revoir, merci c'est tout, ou te demande d'arrêter d'écouter.", false))
    }
}
