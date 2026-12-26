package com.jarvis.perso

import android.app.Application
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.core.toBytes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.encodeUtf8
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** La conversation en direct, contre un faux Google qui parle le même langage. */
@RunWith(RobolectricTestRunner::class)
class LiveTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val server = MockWebServer()
    private val setups = CopyOnWriteArrayList<JSONObject>()
    private val received = CopyOnWriteArrayList<JSONObject>()
    private var time = 1_000_000L

    /** Ce que Jarvis a fait entendre. */
    private val played = CopyOnWriteArrayList<Short>()
    private val speaking = CopyOnWriteArrayList<String?>()
    private val done = CopyOnWriteArrayList<String>()
    @Volatile private var microphone: ((ShortArray, Boolean) -> Unit)? = null
    @Volatile private var loud = false
    private var flushed = 0

    private val output = object : Output {
        override fun play(samples: ShortArray) { played += samples.toList() }
        override fun flush() { flushed++; loud = false }
        override val silent get() = !loud
        override fun release() = Unit
    }
    private lateinit var talk: LiveTalk
    private var answer: suspend (String, JSONObject) -> ToolResult = { tool, input -> done += "$tool $input"; ToolResult("fait") }
    private val host = object : LiveHost {
        override fun microphone(to: ((ShortArray, Boolean) -> Unit)?) { microphone = to }
        override fun speaking(text: String?) { this@LiveTest.speaking += text }
        override fun openMic() = false
        override fun answered(question: String, answer: String) { replies += question to answer }
        override suspend fun run(tool: String, input: JSONObject) = answer(tool, input)
    }
    private val replies = CopyOnWriteArrayList<Pair<String, String>>()

    @Before fun prepare() { server.start(); Chat.open(app); Chat.clear() }
    @After fun stop() { server.close(); JarvisState.phase.value = JarvisState.Phase.OFF }

    private fun link() = LiveLink({ "cle" }, server.url("/live").toString()) { time }.also { talk = LiveTalk(it, host) { output } }

    /** Un Google qui répond « prêt » puis joue [script] avec chaque message reçu. */
    private fun google(script: (WebSocket, JSONObject) -> Unit = { _, _ -> }) = server.enqueue(
        MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                if (message.has("setup")) { setups += message.getJSONObject("setup"); webSocket.send("""{"setupComplete":{}}""".encodeUtf8()) } else received += message
                script(webSocket, message)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build(),
    )

    private fun refusal(code: Int, reason: String) = server.enqueue(
        MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) { setups += JSONObject(text).getJSONObject("setup"); webSocket.close(code, reason) }
        }).build(),
    )

    private fun voice(vararg samples: Short) = """{"serverContent":{"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"${Base64.encodeToString(samples.toList().toShortArray().toBytes(), Base64.NO_WRAP)}"}}]}}}"""
    private fun content(field: String, value: Any) = JSONObject().put("serverContent", JSONObject().put(field, value)).toString()
    private fun heard(text: String) = content("inputTranscription", JSONObject().put("text", text))
    private fun said(text: String) = content("outputTranscription", JSONObject().put("text", text))
    private val turnDone = content("turnComplete", true)
    private fun call(id: String, name: String, args: JSONObject = JSONObject()) = JSONObject().put("toolCall", JSONObject().put("functionCalls", JSONArray().put(JSONObject().put("id", id).put("name", name).put("args", args)))).toString()

    private val setup = LiveSetup("Tu es Jarvis.", "Charon", LiveTalk.FUNCTIONS)
    private fun JSONObject.isEndOfAudio() = optJSONObject("realtimeInput")?.optBoolean("audioStreamEnd") == true
    private suspend fun until(what: String, condition: () -> Boolean) = try { withTimeout(8_000) { while (!condition()) delay(5) } } catch (e: Exception) { throw AssertionError("Jamais arrivé : $what", e) }
    private fun conversation(opening: ShortArray? = null, line: Long = 0, silence: Int = 12, block: suspend CoroutineScope.() -> Unit): LiveTalk.End =
        runBlocking { val end = async { talk.talk(setup, opening, line, silence) }; block(); withTimeout(8_000) { end.await() } }
    private fun later(ms: Long) = ShadowSystemClock.advanceBy(Duration.ofMillis(ms))

    @Test fun `la premiere demande part, la reponse s'entend et s'ecrit`() {
        link()
        lateinit var socket: WebSocket
        google { ws, message ->
            socket = ws
            if (message.isEndOfAudio()) listOf(heard("Quel temps"), heard(" fait-il ?"), said("Il fait "), voice(5, 6, 7), said("beau."), voice(8, 9, 10), turnDone).forEach(ws::send)
        }
        val line = Chat.add(Chat.Who.ME, "kel temps fait il")
        loud = true
        val end = conversation(ShortArray(4_000) { 3 }, line) {
            until("la voix") { played.size == 6 }
            until("la fin du tour") { JarvisState.answer.value == "Il fait beau." }
            assertEquals(JarvisState.Phase.SPEAKING, JarvisState.phase.value)
            assertTrue(JarvisState.live.value && talk.active)
            assertTrue("la bouche est annoncée à l'oreille", speaking.last() == "Il fait beau.")
            loud = false
            delay(120); later(400)
            until("la fin de la voix") { JarvisState.phase.value == JarvisState.Phase.LISTENING }
            assertEquals("l'oreille est rendue", null, speaking.last())
            microphone!!(ShortArray(512) { 1 }, true); microphone!!(ShortArray(512) { 2 }, true)
            until("le micro") { received.count { it.optJSONObject("realtimeInput")?.has("audio") == true } >= 4 }
            socket.send(call("c1", "end_conversation"))
            until("la réponse à l'appel") { received.any { it.has("toolResponse") } }
            delay(100); later(3_000)
        }
        assertEquals(LiveTalk.End.Goodbye, end)
        assertEquals(listOf("Quel temps fait-il ?" to "Il fait beau."), replies)
        assertEquals(listOf(Chat.Who.ME to "Quel temps fait-il ?", Chat.Who.JARVIS to "Il fait beau."), Chat.lines.value.map { it.who to it.text })
        assertFalse(JarvisState.live.value); assertEquals(null, microphone)

        val config = setups.single()
        assertEquals("models/gemini-4-live", config.getString("model"))
        assertEquals("AUDIO", config.getJSONObject("generationConfig").getJSONArray("responseModalities").getString(0))
        assertTrue(config.toString().contains("Charon") && config.toString().contains("googleSearch") && config.has("sessionResumption") && config.has("inputAudioTranscription"))
        assertEquals("cle", server.takeRequest().headers["x-goog-api-key"])
    }

    @Test fun `une option refusee, il reessaie plus simple et s'en souvient`() {
        val link = link()
        refusal(1007, "Request contains an invalid argument.")
        google(); google()
        runBlocking { link.connect(setup).close(); link.connect(setup).close() }
        assertEquals(3, setups.size)
        assertEquals(1, setups.map { it.getString("model") }.toSet().size)
        assertFalse(setups[1].toString().contains("googleSearch") || setups[1].has("sessionResumption") || setups[1].toString().contains("behavior"))
        assertFalse("le réglage qui marche est repris", setups[2].toString().contains("googleSearch"))
    }

    @Test fun `modele absent ou quota fini, il passe au suivant puis laisse la main`() {
        val link = link()
        refusal(1008, "models/gemini-4-live is not found for API version v1beta")
        server.enqueue(MockResponse(429, body = """{"error":{"message":"Quota exceeded per day"}}"""))
        google()
        runBlocking { link.connect(setup).close() }
        assertEquals(LiveLink.MODELS[2], setups.last().getString("model").removePrefix("models/"))
        repeat(2) { refusal(1011, "You exceeded your current quota") }
        assertTrue(assertThrows(BrainException::class.java) { runBlocking { link.connect(setup) } }.unavailable)
        assertFalse("on ne redemande pas pour rien", link.available)
        time += 700_000
        assertTrue("dix minutes plus tard", link.available)
    }

    @Test fun `une cle refusee est dite tout de suite`() {
        refusal(1008, "API key not valid. Please pass a valid API key.")
        assertTrue(assertThrows(BrainException::class.java) { runBlocking { link().connect(setup) } }.message!!.contains("n'est pas valide"))
        assertEquals(1, setups.size)
    }

    @Test fun `il agit et dit le resultat`() {
        link()
        google { ws, message ->
            if (message.isEndOfAudio()) ws.send(call("a", "phone_command", JSONObject().put("command", "allume la lampe")))
            if (message.toString().contains("\"id\":\"a\"")) ws.send(call("b", "end_conversation"))
        }
        conversation(ShortArray(100)) { until("deux réponses") { received.count { it.has("toolResponse") } == 2 }; delay(100); later(3_000) }
        assertEquals(listOf("""phone_command {"command":"allume la lampe"}"""), done)
        val reply = received.first { it.has("toolResponse") }.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("a", reply.getString("id")); assertEquals("fait", reply.getJSONObject("response").getString("result")); assertFalse(reply.has("scheduling"))
    }

    @Test fun `couper la parole jette la fin de la phrase mais pas la suivante`() {
        link()
        lateinit var socket: WebSocket
        google { ws, _ -> socket = ws }
        loud = true
        val end = conversation(ShortArray(100)) {
            until("la ligne") { JarvisState.live.value }
            listOf(said("Je vais te raconter"), voice(1, 2, 3)).forEach(socket::send)
            until("le début") { played.size == 3 }
            talk.cut()
            assertEquals(1, flushed); assertEquals(JarvisState.Phase.LISTENING, JarvisState.phase.value)
            listOf(voice(4, 5, 6), said(" une longue histoire"), turnDone).forEach(socket::send)
            loud = true
            listOf(said("D'accord."), voice(7, 8, 9)).forEach(socket::send)
            until("la réponse suivante") { played.size == 6 }
            assertEquals(listOf<Short>(1, 2, 3, 7, 8, 9), played.toList())
            // Réponse entièrement arrivée, coupée pendant qu'on l'écoute : la suivante doit quand même s'entendre.
            socket.send(turnDone); delay(150)
            talk.cut(); loud = true
            listOf(voice(10, 11, 12)).forEach(socket::send)
            until("encore la suivante") { played.size == 9 }
            loud = false; delay(120); later(400); delay(150); later(13_000)
        }
        assertEquals(LiveTalk.End.Silence, end)
    }

    @Test fun `apres une coupure, la conversation reprend ou elle en etait`() {
        link()
        google { ws, message -> if (message.has("setup")) { ws.send("""{"sessionResumptionUpdate":{"newHandle":"fil-7","resumable":true}}"""); ws.send("""{"goAway":{"timeLeft":"1s"}}"""); ws.close(1001, "bye") } }
        google { ws, message -> if (message.has("setup")) ws.send(call("z", "end_conversation")) }
        val end = conversation { until("la reprise") { setups.size == 2 }; until("la réponse") { received.any { it.has("toolResponse") } }; delay(100); later(3_000) }
        assertEquals(LiveTalk.End.Goodbye, end)
        assertEquals("fil-7", setups[1].getJSONObject("sessionResumption").getString("handle"))
    }

    @Test fun `ce qui est dit pendant que la ligne s'ouvre n'est pas perdu`() {
        link()
        google()
        val end = conversation {
            until("le micro") { microphone != null }
            repeat(10) { n -> microphone!!(ShortArray(512) { n.toShort() }, true) }
            until("la ligne") { JarvisState.live.value }
            microphone!!(ShortArray(512) { 99 }, false)
            until("tout le son") { received.sumOf { Base64.decode(it.getJSONObject("realtimeInput").getJSONObject("audio").getString("data"), 0).size } >= 10 * 1_024 }
            talk.leave(); later(3_000)
        }
        assertEquals(LiveTalk.End.Goodbye, end)
        assertEquals("audio/pcm;rate=16000", received[0].getJSONObject("realtimeInput").getJSONObject("audio").getString("mimeType"))
    }

    @Test fun `pendant une question du telephone, Google attend`() {
        link()
        var question = ""
        answer = { _, _ -> talk.aside { question = "J'envoie ?"; assertEquals("le micro revient au téléphone", null, microphone); delay(200) }; ToolResult("envoyé") }
        google { ws, message -> if (message.isEndOfAudio() && question.isEmpty()) { ws.send(call("m", "phone_command", JSONObject().put("command", "x"))); ws.send(voice(1, 2, 3)) } }
        conversation(ShortArray(100)) {
            until("la question") { question.isNotEmpty() }
            assertTrue("rien ne parle par-dessus la question", played.isEmpty())
            until("l'accord transmis") { received.any { it.has("toolResponse") } }
            until("la voix retenue") { played.size == 3 }
            assertTrue(microphone != null)
            talk.leave(); delay(100); later(400); delay(100); later(5_000)
        }
    }

    @Test fun `on peut ecrire en pleine conversation, et une longue tache attend le bon moment pour repondre`() {
        link()
        google { ws, message -> if (message.optJSONObject("realtimeInput")?.optString("text") == "regarde mes mails") ws.send(call("t", "use_apps", JSONObject().put("task", "lire les mails"))) }
        assertFalse("personne au bout du fil", talk.tell("coucou"))
        conversation {
            until("la ligne") { JarvisState.live.value }
            assertTrue(talk.tell("regarde mes mails"))
            until("le résultat") { received.any { it.has("toolResponse") } }
            talk.leave(); delay(100); later(3_000)
        }
        val reply = received.first { it.has("toolResponse") }.getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("WHEN_IDLE", reply.getString("scheduling"))
        assertEquals(listOf("regarde mes mails"), Chat.lines.value.map { it.text })
    }

    @Test fun `une question ecrite trop tard n'est pas attribuee a la reponse suivante`() {
        link()
        lateinit var socket: WebSocket
        google { ws, _ -> socket = ws }
        conversation {
            until("la ligne") { microphone != null && JarvisState.live.value }
            // Google n'écrit la première question qu'une fois sa réponse finie, et ne transcrit pas la deuxième.
            listOf(said("Tokyo."), turnDone, heard("Quelle est la capitale du Japon ?"), said("Rome."), turnDone).forEach(socket::send)
            until("les réponses") { Chat.lines.value.count { it.who == Chat.Who.JARVIS } == 2 }
            later(500); microphone!!(ShortArray(512) { 1 }, true)
            listOf(heard("Et le plus haut sommet ?"), said("L'Everest."), turnDone).forEach(socket::send)
            until("la bonne") { replies.isNotEmpty() }
            talk.leave(); delay(100); later(3_000)
        }
        assertEquals(listOf("Et le plus haut sommet ?" to "L'Everest."), replies)
    }

    @Test fun `lit tous les morceaux d'un message`() {
        val both = JSONObject(voice(1, 2, 3)).apply { getJSONObject("serverContent").put("outputTranscription", JSONObject().put("text", "Oui")).put("turnComplete", true) }
        assertEquals(listOf("Said", "Audio", "TurnDone"), readLive(both.toString()).map { it.javaClass.simpleName })
        assertTrue("un son vide est ignoré", readLive(voice(0, 0)).isEmpty())
        assertEquals(listOf(LiveEvent.CallsCancelled(listOf("a", "b"))), readLive("""{"toolCallCancellation":{"ids":["a","b"]}}"""))
        assertTrue(readLive("""{"sessionResumptionUpdate":{"newHandle":"x","resumable":false}}""").isEmpty())
    }
}
