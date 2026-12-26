package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Echo
import kotlinx.coroutines.CompletableDeferred
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import java.time.Duration
import java.util.concurrent.CopyOnWriteArrayList

/** Ce qui se passe quand on parle à Jarvis : quand il écoute, à qui il passe la demande, et quand il se tait. */
@RunWith(RobolectricTestRunner::class)
class TalkTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val settings = Settings(app)
    private val asked = CopyOnWriteArrayList<String>()
    private lateinit var controller: ServiceController<JarvisService>
    private val jarvis get() = controller.get()
    private val realGemini = JarvisService.newGemini
    private val realLink = JarvisService.newLink
    private var reply: suspend (String) -> String = { "Réponse de l'IA." }

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        JarvisService.newGemini = { object : Ai { override suspend fun ask(request: String, context: String, image: ByteArray?, hands: Hands, audio: ByteArray?): String { asked += request; return reply(request) } } }
        settings.apiKey = null
        settings.heardNames = emptySet()
        Chat.open(app); Chat.clear()
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING // Sans micro, le chargement ne se termine pas.
        MainActivity.front.value = true
        settle()
    }

    @After fun stop() {
        controller.destroy()
        JarvisService.newGemini = realGemini; JarvisService.newLink = realLink
        MainActivity.front.value = false
        Routines(app).apply { all.forEach(::remove) }; Memory(app).clear(); Chat.clear()
    }

    /** Le coffre-fort d'Android n'existe pas ici : la clé est donnée déjà ouverte. */
    private fun key(value: String) { Settings.known = "coffre" to value; app.getSharedPreferences("jarvis", 0).edit().putString("key", "coffre").commit() }
    private fun settle(ms: Long = 0) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun hear(text: String) { jarvis.onPartial(text); jarvis.onPhrase(text, FloatArray(1_600)); settle(9_000) }
    private fun send(action: String, text: String? = null) { controller.withIntent(Intent().setAction(action).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2); settle() }
    private val volume get() = app.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC)
    private val loudest get() = app.getSystemService(AudioManager::class.java).getStreamMaxVolume(AudioManager.STREAM_MUSIC)

    @Test fun `on enchaine sans redire son nom, mais seulement un ordre clair`() {
        jarvis.onPhrase("volume à fond", FloatArray(0)); settle(9_000)
        assertFalse("sans son nom, rien ne bouge", volume == loudest)
        jarvis.onPhrase("jarvis volume à fond", FloatArray(0)); settle(5_200)
        assertEquals(loudest, volume)
        assertTrue(JarvisState.followUp.value)
        jarvis.onPhrase("il a dit que la réunion était annulée", FloatArray(0)); settle(100)
        assertTrue("une conversation autour n'est pas pour lui", asked.isEmpty() && JarvisState.heard.value == "volume à fond")
        jarvis.onPhrase("coupe le son", FloatArray(0)); settle(100)
        assertEquals(0, volume)
        settle(20_000)
        assertFalse(JarvisState.followUp.value)
        jarvis.onPhrase("volume à fond", FloatArray(0)); settle(100)
        assertEquals("trop tard", 0, volume)
    }

    @Test fun `« Jarvis » tout seul attend la suite`() {
        jarvis.onPhrase("jarvis", FloatArray(0)); settle(100)
        assertEquals(Phase.LISTENING, JarvisState.phase.value)
        settle(6_000)
        jarvis.onPartial("volume"); settle(2_500); jarvis.onPartial("volume à"); settle(1_500)
        assertEquals("il ne coupe pas quelqu'un qui parle encore", Phase.LISTENING, JarvisState.phase.value)
        jarvis.onPhrase("volume à fond", FloatArray(0)); settle(100)
        assertEquals(loudest, volume)
        jarvis.onPhrase("jarvis", FloatArray(0)); settle(9_000)
        assertEquals("personne n'a rien dit : il retourne guetter", Phase.WAITING, JarvisState.phase.value)
    }

    @Test fun `une phrase mal comprise est relue, mais seulement si elle est pour lui`() {
        var reads = 0
        fun again(vararg texts: String): (Int) -> String = { texts[reads++] }
        assertEquals("on regarde la télé ce soir", jarvis.clearest(listOf("on regarde la télé ce soir"), again = again())); assertEquals(0, reads)
        assertEquals("jarvis quelle heure est-il", jarvis.clearest(listOf("jarvis keller est-il"), again = again("jarvis quelle heure est-il"))); assertEquals(1, reads)
        // Un ordre clair suit un mot sans rapport : c'était peut-être son nom.
        reads = 0; assertEquals("jarvis baisse la luminosité", jarvis.clearest(listOf("aujourd'hui baisse la luminosité"), again = again("jarvis baisse la luminosité"))); assertEquals(1, reads)
        reads = 0; assertEquals("jarvis blabla", jarvis.clearest(listOf("jarvis blabla"), again = again("jarvis blablabla", "blabla", "jarvis bla"))); assertEquals(3, reads)
        // Aucune lecture n'est claire, mais l'une d'elles sonne comme un ordre de tous les jours.
        reads = 0; assertEquals("Jarvis, coupe le son", jarvis.clearest(listOf("jarvis goutte le champ"), again = again("jarvis tout champ", "jarvis toute le son", "blabla"))); assertEquals(3, reads)
        reads = 0; assertEquals("on regarde toute le son", jarvis.clearest(listOf("on regarde toute le son"), again = again())); assertEquals(0, reads)
        // Son nom a été reconnu à l'oreille : l'ordre est relu, même si le début ne ressemble à rien ou si rien n'a été écrit.
        reads = 0; assertEquals("Jarvis, monte le son", jarvis.clearest(listOf("charlevest on tolérance"), true, again("", "Jarvis, monte le son"))); assertEquals(2, reads)
        reads = 0; assertEquals("Jarvis, monte le son", jarvis.clearest(listOf("Jarvis"), true, again("Jarvis, monte le son"))); assertEquals(1, reads)
        reads = 0; assertEquals("jarvis", jarvis.clearest(listOf("jarvis"), again = again())); assertEquals(0, reads)
        // Après « Jarvis » tout seul, son nom n'est plus attendu.
        jarvis.onPhrase("jarvis", FloatArray(0)); settle(100)
        reads = 0; assertEquals("volume à fond", jarvis.clearest(listOf("volumes affons"), again = again("volume à fond"))); assertEquals(1, reads)
        // Avec une IA, une question lui suffit telle quelle, et une phrase obscure n'est relue qu'une fois : elle recevra l'enregistrement.
        key("AIza-test")
        reads = 0; jarvis.clearest(listOf("jarvis c'est quoi la capitale du japon"), again = again()); assertEquals(0, reads)
        reads = 0; jarvis.clearest(listOf("jarvis blabla"), again = again("jarvis blablabla")); assertEquals(1, reads)
    }

    @Test fun `quand il faut repeter, il retient comment son nom avait ete entendu`() {
        jarvis.onPhrase("J’arrive volume à fond", FloatArray(0)); settle(4_000)
        assertFalse("« j'arrive » n'est pas son nom", volume == loudest)
        jarvis.onPhrase("Jarvis volume à fond", FloatArray(0)); settle(9_000)
        assertEquals(loudest, volume); assertEquals(setOf("J’arrive"), settings.heardNames)
        assertTrue("il le dit dans la discussion", Chat.lines.value.last { it.who == Chat.Who.STEP }.text.contains("« J’arrive »"))
        jarvis.onPhrase("J’arrive coupe le son", FloatArray(0)); settle(9_000)
        assertEquals("la fois d'après, il comprend", 0, volume)
        jarvis.onPhrase("J’arrive dans cinq minutes", FloatArray(0)); settle(100)
        assertEquals("mais il ne se réveille pas pour rien", Phase.WAITING, JarvisState.phase.value)
        settings.heardNames = emptySet()
        jarvis.onPhrase("J’arrive volume à fond", FloatArray(0)); settle(9_000)
        assertEquals("oublié", 0, volume)
    }

    @Test fun `la lecon ecoute sans rien executer`() {
        val before = volume
        JarvisState.answer.value = ""
        send(JarvisService.ACTION_LESSON)
        val lesson = { JarvisState.lesson.value!! }
        assertEquals("Jarvis, quelle heure est-il ?", lesson().phrase)
        jarvis.onPhrase("Jarvis quelle heure est-il?", FloatArray(0)); settle(100)
        assertEquals(1, lesson().step); assertEquals(1, lesson().recognized); assertEquals("rien n'est exécuté", "", JarvisState.answer.value)
        jarvis.onPhrase("il fait beau", FloatArray(0)); settle(100)
        assertEquals("on redemande la même", 1, lesson().step); assertEquals("il fait beau", lesson().heard)
        repeat(2) { jarvis.onPhrase("il fait beau", FloatArray(0)); settle(100) }
        assertEquals("au troisième essai raté, on passe à la suite", 2, lesson().step)
        jarvis.onPhrase("Lundi monte le son", FloatArray(0)); settle(100)
        assertEquals(setOf("Lundi"), lesson().learned); assertEquals(setOf("Lundi"), settings.heardNames)
        jarvis.onPhrase("Jarvis vidéo suivante", FloatArray(0)); jarvis.onPhrase("Jarvis baisse la luminosité", FloatArray(0)); settle(100)
        assertEquals("fini", null, lesson().phrase); assertEquals(3, lesson().recognized); assertEquals(before, volume)
        // Le bilan est encore affiché, mais Jarvis obéit de nouveau.
        jarvis.onPhrase("Lundi, volume à fond", FloatArray(0)); settle(9_000)
        assertEquals(loudest, volume)
        send(JarvisService.ACTION_LESSON_OVER); assertEquals(null, JarvisState.lesson.value)
        // Si plus personne ne lit, l'entraînement s'arrête tout seul.
        send(JarvisService.ACTION_LESSON); settle(61_000); assertEquals(null, JarvisState.lesson.value)
        settings.heardNames = emptySet()
    }

    @Test fun `stop et Jarvis lui coupent la parole`() {
        key("AIza-test")
        val slow = CompletableDeferred<String>()
        reply = { slow.await() }
        jarvis.onPhrase("jarvis raconte et explique", FloatArray(0)); settle(100)
        assertEquals(Phase.WORKING, JarvisState.phase.value)
        jarvis.onCut(Echo.Cut.Hush); settle()
        assertEquals(Phase.WAITING, JarvisState.phase.value)
        slow.complete("trop tard"); settle(5_000)
        assertFalse(JarvisState.answer.value == "trop tard")
        jarvis.onCut(Echo.Cut.Called("")); settle()
        assertEquals(Phase.LISTENING, JarvisState.phase.value)
        jarvis.onPhrase("jarvis volume à fond", FloatArray(0)); settle(100)
        assertEquals(loudest, volume)
    }

    @Test fun `memoire, routine et encore`() {
        hear("jarvis retiens que ma voiture est au deuxième sous-sol")
        assertEquals("C'est noté.", JarvisState.answer.value)
        hear("jarvis que sais-tu de moi")
        assertTrue(JarvisState.answer.value, "deuxième sous-sol" in JarvisState.answer.value)
        hear("jarvis quand je dis bonne nuit volume à 0 et mets un minuteur de cinq minutes")
        assertTrue(JarvisState.answer.value, JarvisState.answer.value.startsWith("D'accord. Quand tu diras « bonne nuit »"))
        hear("jarvis volume à fond"); assertEquals(loudest, volume)
        hear("jarvis bonne nuit"); assertEquals(0, volume)
        hear("jarvis monte le son"); val once = volume
        hear("jarvis encore"); assertTrue(volume > once)
        hear("jarvis oublie ma voiture")
        assertTrue(Memory(app).facts.isEmpty())
    }

    @Test fun `ecrire donne une reponse ecrite, et un bouton repond a une question`() {
        Memory(app).apply { remember("Ma voiture est rouge"); remember("Ma voiture est garée loin") }
        send(JarvisService.ACTION_TEXT, "oublie ma voiture"); settle(1_000)
        assertTrue(JarvisState.question.value.orEmpty(), "J'oublie ces 2 choses" in JarvisState.question.value.orEmpty())
        send(JarvisService.ACTION_YES); settle(1_000)
        assertTrue(Memory(app).facts.isEmpty()); assertEquals(null, JarvisState.question.value)
        assertEquals(listOf(Chat.Who.ME, Chat.Who.JARVIS, Chat.Who.JARVIS), Chat.lines.value.map { it.who })
    }

    // --- Le nom d'une routine, mal écrit par la petite oreille ---

    private fun quiet() { app.getSystemService(AudioManager::class.java).setStreamVolume(AudioManager.STREAM_MUSIC, 0, 0); settle(20_000) }
    /** Dit une phrase, que la petite oreille avait d'abord écrite [first]. Renvoie vrai si la routine est partie. */
    private fun launches(text: String, first: String = text): Boolean { quiet(); jarvis.onPhrase(text, FloatArray(0), first); settle(9_000); return volume == loudest }
    private fun answer(text: String) { jarvis.onPhrase(text, FloatArray(0)); settle(9_000) }

    @Test fun `il retient comment l'oreille ecrit le nom d'une routine`() {
        Routines(app).add("en bien bien", "volume à fond")
        assertTrue("ça s'entend pareil", launches("Gervi sent bien"))
        assertEquals("la discussion montre son vrai nom", "en bien bien", Chat.lines.value.last { it.who == Chat.Who.ME }.text); assertEquals("en bien bien", JarvisState.heard.value)
        assertFalse(launches("Jarvi, en gain bien")); assertFalse(launches("J’ai ravisant bien"))
        // L'écoute précise a mieux compris.
        assertTrue(launches("Jarvis, en bien bien.", first = "Jarvi, en gain bien")); assertTrue(launches("Jarvis, en bien bien.", first = "J’ai ravisant bien"))
        assertEquals(setOf("en gain bien"), Routines(app).all.single().heard); assertEquals(setOf("j ai ravisant bien"), Routines(app).all.single().calls)
        Routines.reload(); assertEquals("c'est gardé sur le téléphone", 1, Routines(app).all.single().calls.size)
        assertTrue("la fois d'après, la petite oreille suffit", launches("Jarvi, en gain bien")); assertTrue(launches("J’ai ravisant bien"))
        assertFalse("sans son nom, ce n'est pas pour lui", launches("en gain bien"))
        Routines(app).add("En bien bien", "volume à fond, puis pause")
        assertEquals("refaire la routine ne le fait pas oublier", 1, Routines(app).all.single().heard.size)
        // Ce qui n'a rien à voir, ou qui est déjà un ordre, n'est pas retenu.
        for (other in listOf("Jarvis, quelle heure est-il", "Jarvis", "Jarvis, raconte-moi une histoire", "On mange quoi ce soir", "Jarvis, en bas", "Jamais bien")) launches("Jarvis, en bien bien.", first = other)
        assertEquals(setOf("en gain bien"), Routines(app).all.single().heard); assertEquals(1, Routines(app).all.single().calls.size)
        // Ce n'était pas ça.
        assertTrue(launches("Jarvi, en gain bien")); answer("Jarvis, c'est pas ça")
        assertTrue(Routines(app).all.single().heard.isEmpty()); assertFalse(launches("Jarvi, en gain bien"))
    }

    @Test fun `une routine refaite remplace celle qui s'entend pareil`() {
        fun kept() = Routines(app).all.single().let { it.name to it.orders }
        hear("jarvis quand je dis en bien bien volume à fond"); assertEquals("en bien bien" to "volume à fond", kept())
        hear("jarvis quand je dis en bien coupe le son"); assertEquals("en bien bien" to "coupe le son", kept())
        assertEquals("D'accord. Quand tu diras « en bien bien », je ferai : coupe le son.", JarvisState.answer.value)
        send(JarvisService.ACTION_TEXT, "quand je dis en bien, volume à fond"); settle(1_000)
        assertEquals("en bien" to "volume à fond", kept())
        assertTrue(launches("Jarvis, en bien bien"))
    }

    @Test fun `dans le doute, il demande une seule fois`() {
        Routines(app).add("en bien bien", "volume à fond")
        assertFalse(launches("Jarvis, un bien"))
        assertEquals("Tu veux que je lance « en bien bien » ?", JarvisState.question.value)
        answer("oui"); assertEquals(loudest, volume)
        assertTrue("il s'en souvient", launches("Jarvis, un bien"))
        assertFalse(launches("Jarvis, c'est bien")); assertEquals("Tu veux que je lance « en bien bien » ?", JarvisState.question.value)
        answer("non"); assertEquals(0, volume); assertTrue(JarvisState.answer.value, "Je n'ai pas compris « c'est bien »" in JarvisState.answer.value)
        assertFalse(launches("Jarvis, c'est bien")); assertEquals("il ne redemande pas", null, JarvisState.question.value)
        assertFalse(launches("Jarvis, raconte-moi un truc")); assertEquals(null, JarvisState.question.value)
    }

    @Test fun `juste apres une reponse, une routine n'a pas besoin de son nom`() {
        Routines(app).add("au boulot", "volume à fond")
        jarvis.onPhrase("jarvis coupe le son", FloatArray(0))
        repeat(100) { if (!JarvisState.followUp.value) settle(100) }
        assertTrue(JarvisState.followUp.value); assertEquals(0, volume)
        jarvis.onPhrase("il est au boulot demain", FloatArray(0)); settle(500); assertEquals(0, volume)
        jarvis.onPhrase("au boulot", FloatArray(0)); settle(500)
        assertEquals(loudest, volume)
    }

    @Test fun `l'IA peut reconnaitre une routine, mais pas l'inventer`() {
        key("AIza-test"); Routines(app).add("en bien bien", "volume à fond")
        val contexts = mutableListOf<String>(); val answers = mutableListOf<ToolResult>()
        controller.destroy()
        JarvisService.newGemini = { object : Ai { override suspend fun ask(request: String, context: String, image: ByteArray?, hands: Hands, audio: ByteArray?): String {
            asked += request; contexts += context; answers += hands.run("phone_command", JSONObject().put("command", "en bien bien")); return "Voilà."
        } } }
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1); JarvisState.phase.value = Phase.WAITING
        assertTrue(launches("Jarvi, en gain bien pu"))
        assertTrue(contexts.single(), "« en bien bien »" in contexts.single()); assertFalse(answers.single().isError)
        assertTrue("la fois d'après, sans l'IA", launches("Jarvi, en gain bien pu")); assertEquals(1, asked.size)
        assertFalse("il n'a rien dit de tel", launches("Jarvis, raconte-moi une histoire")); assertTrue(answers.last().isError)
    }

    /** Google répond de vive voix ; s'il refuse, l'ancienne façon prend le relais sans que la demande se perde. */
    @Test fun `une question part en conversation, sinon a l'IA ordinaire`() {
        val server = MockWebServer().apply { start() }
        val setups = CopyOnWriteArrayList<JSONObject>()
        fun google(answer: (WebSocket) -> Unit) = server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                if (message.has("setup")) { setups += message.getJSONObject("setup"); webSocket.send("""{"setupComplete":{}}""") }
                if (message.optJSONObject("realtimeInput")?.optBoolean("audioStreamEnd") == true) answer(webSocket)
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build())
        fun until(what: String, stepMs: Long = 20, condition: () -> Boolean) { repeat(400) { if (condition()) return; settle(stepMs); Thread.sleep(5) }; throw AssertionError("Jamais arrivé : $what (${JarvisState.phase.value}, ${JarvisState.answer.value})") }

        key("AIza-test")
        Memory(app).remember("Je suis allergique aux arachides"); Routines(app).add("bonne nuit", "volume à 0")
        JarvisService.newLink = { key -> LiveLink(key, server.url("/").toString()) }
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setDefaultNetworkActive(true)
        controller.destroy()
        JarvisService.micEnabled = true
        try {
            // Le micro n'existe pas ici : on appelle l'oreille à la main.
            controller = Robolectric.buildService(JarvisService::class.java, Intent()).create()
            JarvisState.running.value = true; JarvisState.phase.value = Phase.WAITING

            google { ws ->
                ws.send("""{"serverContent":{"inputTranscription":{"text":"Quel temps fait-il à Lyon ?"}}}""")
                ws.send("""{"serverContent":{"outputTranscription":{"text":"Grand soleil."}}}"""); ws.send("""{"serverContent":{"turnComplete":true}}""")
            }
            jarvis.onPhrase("jarvis kel temps fait il a lyon", FloatArray(16_000))
            until("la réponse parlée") { JarvisState.answer.value == "Grand soleil." }
            assertTrue(JarvisState.live.value); assertTrue("l'IA ordinaire n'est pas dérangée", asked.isEmpty())
            assertEquals("la transcription de Google remplace la nôtre", "Quel temps fait-il à Lyon ?", Chat.lines.value.first { it.who == Chat.Who.ME }.text)
            val instruction = setups.single().getJSONObject("systemInstruction").toString()
            assertTrue(instruction, "allergique aux arachides" in instruction && "bonne nuit" in instruction)
            until("la fin après un silence", stepMs = 60) { !JarvisState.live.value && JarvisState.phase.value == Phase.WAITING }

            google { ws -> ws.close(1011, "You exceeded your current quota, per day") }
            jarvis.onPhrase("jarvis raconte moi une histoire", FloatArray(16_000))
            until("l'autre IA prend la suite") { JarvisState.answer.value == "Réponse de l'IA." }
            assertEquals(listOf("raconte moi une histoire"), asked.toList())
            assertTrue(JarvisState.liveProblem.value.orEmpty(), "épuisée" in JarvisState.liveProblem.value.orEmpty())
        } finally { JarvisService.micEnabled = false; JarvisState.liveProblem.value = null; server.close() }
    }
}
