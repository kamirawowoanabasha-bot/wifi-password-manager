package com.jarvis.perso

import android.util.Base64
import android.util.Log
import com.jarvis.perso.core.toBytes
import com.jarvis.perso.core.toShorts
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/** Ce qui arrive pendant une conversation en direct. */
sealed interface LiveEvent {
    data object Ready : LiveEvent
    class Audio(val samples: ShortArray, val rate: Int) : LiveEvent
    /** Un bout de ce que l'utilisateur vient de dire. */
    data class Heard(val text: String) : LiveEvent
    /** Un bout de ce que Jarvis est en train de dire. */
    data class Said(val text: String) : LiveEvent
    data object Interrupted : LiveEvent
    data object TurnDone : LiveEvent
    data class Call(val id: String, val name: String, val args: JSONObject) : LiveEvent
    data class CallsCancelled(val ids: List<String>) : LiveEvent
    /** De quoi reprendre la même conversation après une coupure. */
    data class Resumable(val handle: String) : LiveEvent
    data object LeavingSoon : LiveEvent
    /** [code] : fermeture WebSocket. [http] : refus avant même l'ouverture. Aucun des deux : le réseau. */
    data class Closed(val code: Int?, val http: Int?, val reason: String) : LiveEvent {
        val missing get() = http == 404 || "not found" in reason.lowercase()
    }
}

/** Un message de Google peut contenir plusieurs choses à la fois : on les rend toutes, dans l'ordre utile. */
internal fun readLive(message: String): List<LiveEvent> = buildList {
    val root = JSONObject(message)
    if (root.has("setupComplete")) add(LiveEvent.Ready)
    root.optJSONObject("sessionResumptionUpdate")?.let { update ->
        if (update.optBoolean("resumable")) update.optString("newHandle").takeIf { it.isNotEmpty() }?.let { add(LiveEvent.Resumable(it)) }
    }
    root.optJSONObject("serverContent")?.let { content ->
        content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { add(LiveEvent.Heard(it)) }
        if (content.optBoolean("interrupted")) add(LiveEvent.Interrupted)
        content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { add(LiveEvent.Said(it)) }
        content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) {
                val data = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                val type = data.optString("mimeType")
                if (type.isNotEmpty() && !type.startsWith("audio/")) continue
                val samples = Base64.decode(data.optString("data"), Base64.DEFAULT).toShorts()
                if (samples.size > 2) add(LiveEvent.Audio(samples, Regex("rate=(\\d+)").find(type)?.groupValues?.get(1)?.toInt() ?: 24_000))
            }
        }
        if (content.optBoolean("turnComplete")) add(LiveEvent.TurnDone)
    }
    root.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
        for (i in 0 until calls.length()) calls.getJSONObject(i).let { add(LiveEvent.Call(it.optString("id"), it.optString("name"), it.optJSONObject("args") ?: JSONObject())) }
    }
    root.optJSONObject("toolCallCancellation")?.optJSONArray("ids")?.let { ids -> add(LiveEvent.CallsCancelled(List(ids.length()) { ids.getString(it) })) }
    if (root.has("goAway")) add(LiveEvent.LeavingSoon)
    root.optJSONObject("error")?.let { add(LiveEvent.Closed(it.optInt("code"), null, it.optString("message"))) }
}

/** Qui est Jarvis pour cette conversation. */
class LiveSetup(val instruction: String, val voice: String, val functions: JSONArray)

/**
 * La liaison avec Gemini Live, l'IA de Google qui écoute et répond de vive voix.
 * [MODELS] : le premier est le seul compris dans l'offre gratuite ; les autres servent si la clé est payante ou si Google change ses noms.
 */
class LiveLink(
    private val key: () -> String?,
    private val url: String = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent",
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val client by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(0, TimeUnit.SECONDS).pingInterval(15, TimeUnit.SECONDS).followRedirects(false).build()
    }
    private val resting = HashMap<String, Long>()

    /** Ce qui a marché la dernière fois, pour ne pas refaire tous les essais. */
    private var known: Pair<String, Boolean>? = null

    /** Vrai s'il reste un modèle à essayer. */
    val available get() = MODELS.any { (resting[it] ?: 0) <= now() }

    /** [patient] : Google accepte qu'un résultat attende que Jarvis ait fini de parler. */
    class Socket internal constructor(private val ws: () -> WebSocket?, internal val incoming: Channel<LiveEvent>, private val patient: Boolean) {
        val events: ReceiveChannel<LiveEvent> get() = incoming

        /** Renvoie faux si le réseau n'arrive plus à suivre. */
        private fun send(json: JSONObject): Boolean { val socket = ws() ?: return false; return socket.queueSize() < 512_000 && socket.send(json.toString()) }
        private fun live(what: String, value: Any) = send(JSONObject().put("realtimeInput", JSONObject().put(what, value)))
        private fun media(type: String, data: ByteArray) = JSONObject().put("mimeType", type).put("data", Base64.encodeToString(data, Base64.NO_WRAP))

        /** Du son est parti depuis le dernier « j'ai fini ». */
        @Volatile private var flowing = false

        fun audio(samples: ShortArray): Boolean { flowing = true; return live("audio", media("audio/pcm;rate=$SAMPLE_RATE", samples.toBytes())) }
        /** Le micro se tait : Google répond sans attendre la suite. */
        fun endOfAudio() { if (flowing) { flowing = false; live("audioStreamEnd", true) } }
        fun picture(jpeg: ByteArray): Boolean = live("video", media("image/jpeg", jpeg))
        fun text(text: String): Boolean = live("text", text)

        fun answer(call: LiveEvent.Call, result: String, failed: Boolean, later: Boolean): Boolean {
            val reply = JSONObject().put("id", call.id).put("name", call.name).put("response", JSONObject().put(if (failed) "error" else "result", result))
            if (later && patient) reply.put("scheduling", "WHEN_IDLE")
            return send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(reply))))
        }

        fun close() { ws()?.let { if (!it.close(1000, null)) it.cancel() }; incoming.close() }
    }

    /** Ouvre la conversation, ou la reprend avec [handle]. En cas d'échec, l'exception dit quoi en penser. */
    suspend fun connect(setup: LiveSetup, handle: String? = null): Socket {
        val key = key()?.takeIf { it.isNotBlank() } ?: throw BrainException("Il me faut une clé d'IA pour discuter. Elle est gratuite, tout est expliqué dans l'application Jarvis.", unavailable = true)
        val models = MODELS.filter { (resting[it] ?: 0) <= now() }
        val tries = (listOfNotNull(known?.takeIf { it.first in models }) + models.flatMap { listOf(it to true, it to false) }).distinct().toMutableList()
        var problem = "La conversation en direct se repose. Elle reviendra un peu plus tard."
        var network = 0
        while (tries.isNotEmpty()) {
            val attempt = tries.removeAt(0)
            val (model, full) = attempt
            val (socket, closed) = open(key, config(setup, model, full, handle), full)
            if (socket != null) { known = attempt; return socket }
            Log.w("Jarvis", "Conversation refusée ($model, ${if (full) "complète" else "simple"}) : $closed")
            when (verdict(closed!!)) {
                Verdict.KEY -> throw BrainException("Ta clé d'IA n'est pas valide. Vérifie-la dans l'application Jarvis.", unavailable = true)
                Verdict.COUNTRY -> throw BrainException("Google ne propose pas son IA gratuite dans ton pays.", unavailable = true)
                Verdict.NETWORK -> if (network++ < 1) tries.add(0, attempt) else throw BrainException("Je n'arrive pas à joindre l'IA. Vérifie ta connexion Internet.", unavailable = true)
                Verdict.QUOTA -> { restForQuota(model, closed); tries.removeAll { it.first == model } }
                // Une option peut ne pas être ouverte à ce modèle : l'essai plus simple, qui suit, le dira.
                Verdict.MODEL -> if (!full || closed.missing) { rest(model, now() + 86_400_000); tries.removeAll { it.first == model }; problem = "Google n'ouvre pas la conversation en direct à ta clé pour l'instant." }
                Verdict.OPTIONS -> if (!full) { rest(model, now() + 3_600_000); problem = "Google a refusé la conversation en direct : ${closed.reason.take(150)}" }
            }
        }
        throw BrainException(problem, unavailable = true)
    }

    /** Google a raccroché juste après avoir décroché, sans rien répondre. Dit pourquoi, et évite de recommencer pour rien. */
    fun refused(closed: LiveEvent.Closed): BrainException {
        val model = known?.first
        Log.w("Jarvis", "Conversation coupée avant la réponse ($model) : $closed")
        return when (verdict(closed)) {
            Verdict.KEY -> BrainException("Ta clé d'IA n'est pas valide. Vérifie-la dans l'application Jarvis.", unavailable = true)
            Verdict.NETWORK -> BrainException("La conversation a été coupée.", unavailable = true)
            Verdict.QUOTA -> { model?.let { restForQuota(it, closed) }; BrainException("La conversation gratuite est épuisée pour le moment.", unavailable = true) }
            else -> { model?.let { rest(it, now() + 3_600_000) }; BrainException("Google a coupé la conversation : ${closed.reason.take(150)}", unavailable = true) }
        }
    }

    private fun restForQuota(model: String, closed: LiveEvent.Closed) =
        rest(model, if (Regex("per ?day|daily", RegexOption.IGNORE_CASE).containsMatchIn(closed.reason)) tomorrow() else now() + 600_000)

    private fun rest(model: String, until: Long) { resting[model] = until; if (known?.first == model) known = null }

    /** Le quota du jour revient à minuit en Californie. */
    private fun tomorrow(): Long = ZoneId.of("America/Los_Angeles").let { zone -> Instant.ofEpochMilli(now()).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() }

    /** Attend que Google soit prêt. Renvoie la liaison, ou la raison du refus. */
    private suspend fun open(key: String, config: JSONObject, full: Boolean): Pair<Socket?, LiveEvent.Closed?> {
        val events = Channel<LiveEvent>(Channel.UNLIMITED)
        val listener = object : WebSocketListener() {
            private var over = false
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(config.toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { readLive(text) }.onFailure { Log.w("Jarvis", "Message illisible", it) }.getOrNull()?.forEach { events.trySend(it) }
            }
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null); finish(LiveEvent.Closed(code, null, reason)) }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                val body = response?.let { r -> runCatching { r.body.string() }.getOrNull() }
                finish(LiveEvent.Closed(null, response?.code, body?.takeIf { it.isNotBlank() } ?: t.toString()))
            }
            private fun finish(event: LiveEvent.Closed) { if (!over) { over = true; events.trySend(event); events.close() } }
        }
        val ws = client.newWebSocket(Request.Builder().url(url).header("x-goog-api-key", key).build(), listener)
        var ready = false
        try {
            val first = withTimeoutOrNull(READY_MS) {
                for (event in events) if (event is LiveEvent.Ready || event is LiveEvent.Closed) return@withTimeoutOrNull event
                null
            }
            ready = first is LiveEvent.Ready
            return if (ready) Socket({ ws }, events, full) to null else null to (first as? LiveEvent.Closed ?: LiveEvent.Closed(null, null, "Pas de réponse"))
        } finally { if (!ready) ws.cancel() }
    }

    internal enum class Verdict { KEY, COUNTRY, QUOTA, MODEL, OPTIONS, NETWORK }

    companion object {
        val MODELS = listOf("gemini-4-live", "gemini-live-1", "gemini-3.8-live", "gemini-3.1-flash-live-preview")
        private const val READY_MS = 12_000L

        /** Les voix de Google les plus connues, avec leur caractère. */
        val VOICES = listOf(
            "Charon" to "homme, posée et grave", "Orus" to "homme, ferme", "Fenrir" to "homme, énergique", "Puck" to "homme, enjouée", "Enceladus" to "homme, douce et feutrée",
            "Fola" to "voix par défaut de Google", "Kore" to "femme, ferme", "Aoede" to "femme, légère", "Leda" to "femme, jeune", "Sulafat" to "femme, chaleureuse",
        )

        internal fun verdict(closed: LiveEvent.Closed): Verdict {
            val reason = closed.reason.lowercase()
            fun says(vararg words: String) = words.any { it in reason }
            return when {
                says("api key not valid", "api_key_invalid", "invalid api key", "api key expired", "valid api key") || closed.http == 401 -> Verdict.KEY
                says("location is not supported") -> Verdict.COUNTRY
                says("quota", "resource_exhausted", "resource has been exhausted", "rate limit", "too many") || closed.http == 429 -> Verdict.QUOTA
                says("not found", "not supported for", "is not supported", "billing", "paid", "free tier", "permission") || closed.http == 404 || closed.http == 403 -> Verdict.MODEL
                closed.code == 1007 || closed.code == 1008 || closed.code == 400 || closed.http == 400 || says("invalid", "unknown name", "unsupported") -> Verdict.OPTIONS
                else -> Verdict.NETWORK
            }
        }

        /** [full] : avec la recherche Google, la voix choisie et la reprise après coupure. Sinon, le strict nécessaire. */
        internal fun config(setup: LiveSetup, model: String, full: Boolean, handle: String?): JSONObject {
            val generation = JSONObject().put("responseModalities", JSONArray().put("AUDIO"))
            if (full) generation.put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", setup.voice))))
            val functions = JSONArray()
            for (i in 0 until setup.functions.length()) {
                val function = JSONObject(setup.functions.getJSONObject(i).toString())
                if (!full) function.remove("behavior")
                functions.put(function)
            }
            val tools = JSONArray().put(JSONObject().put("functionDeclarations", functions))
            if (full) tools.put(JSONObject().put("googleSearch", JSONObject()))
            val body = JSONObject()
                .put("model", "models/$model")
                .put("generationConfig", generation)
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", setup.instruction))))
                .put("tools", tools)
                .put("inputAudioTranscription", JSONObject())
                .put("outputAudioTranscription", JSONObject())
            if (full) {
                body.put("sessionResumption", JSONObject().apply { handle?.let { put("handle", it) } })
                body.put("contextWindowCompression", JSONObject().put("slidingWindow", JSONObject()))
            }
            return JSONObject().put("setup", body)
        }
    }
}
