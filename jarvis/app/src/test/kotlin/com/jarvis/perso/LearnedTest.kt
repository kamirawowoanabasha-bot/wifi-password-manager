package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.net.ConnectivityManager
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.FakePhone.Field
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.JarvisState.Phase
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** Ce que l'IA a trouvé une fois reste, et sert ensuite sans elle : gestes dans une messagerie imitée, interrupteurs, réponses. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class LearnedTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var controller: ServiceController<JarvisService>
    private val realGemini = JarvisService.newGemini
    private val learned get() = Learned(app)

    /** Ce que fait l'IA imitée, et tout ce qu'on lui a demandé. */
    private var ai: suspend Robot.(String) -> String = { "Réponse de l'IA." }
    private val asked = mutableListOf<String>()
    private val contexts = mutableListOf<String>()
    private var broke = false

    /** Elle lit l'écran, puis touche ou écrit, comme la vraie. */
    private class Robot(private val hands: Hands) {
        var seen = ""
        suspend fun use(tool: String, vararg input: Pair<String, Any>) { seen = hands.run(tool, JSONObject(mapOf(*input))).text }
        suspend fun open(name: String) = use("open_app", "name" to name)
        suspend fun tap(label: String) = use("tap", "id" to id(label))
        suspend fun back() = use("system_action", "action" to "back")
        suspend fun type(text: String) = use("type_text", "text" to text)
        private fun id(label: String) = Regex("\\[(\\d+)] \\S+ « ([^»]*) »").findAll(seen).firstOrNull { label in it.groupValues[2] }?.groupValues?.get(1)?.toInt() ?: error("« $label » n'est pas là :\n$seen")
    }

    // --- Une messagerie et des réglages imités ---

    private val people = listOf("Karim Benali", "Inès Dupont", "Maman", "Yanis", "Sofiane", "Léa Martin", "Le groupe du foot", "Hugo", "Nora", "Amine", "Chloé", "Théo", "Lina", "Rayan")
    /** Les messages partis, avec leur destinataire. */
    private val sent = mutableListOf<Pair<String, String>>()
    private var dark = false
    /** Une mise à jour a renommé le bouton Messages. */
    private var renamed = false

    private fun insta(name: String, lines: List<Line>, vararg keys: Key, fields: List<Field> = emptyList()) = phone.show(Page(INSTA, name, lines, keys.toList(), fields = fields))
    private fun feed(): Unit = insta(
        "fil", List(3) { Line("Publication $it", "J'aime", height = 900, clickable = false) },
        Key(if (renamed) "Discussions" else "Messages, 2 nouveaux messages", Rect(900, 80, 1080, 200)) { phone.later(400) { inbox() } }, Key("Accueil", Rect(0, 2150, 360, 2340)), Key("Profil", Rect(720, 2150, 1080, 2340)) { phone.later(300) { profile() } },
    )
    private fun profile(): Unit = insta("profil", listOf("Modifier le profil", "Partager le profil", "Contacts suggérés", "Statistiques").map { Line(it) }, Key("Options", Rect(900, 80, 1080, 200)))
    private fun inbox(): Unit = insta("messages", people.mapIndexed { i, name -> Line(name, "Vu · ${i + 1} h") { phone.later(400) { chat(name) } } }, Key("Retour", Rect(0, 80, 150, 200)) { feed() })
    private fun chat(name: String) {
        val field = Field("Votre message…", Rect(0, 2200, 850, 2340), id = "message_composer")
        insta(name, emptyList(), Key(name, Rect(200, 80, 800, 200)), Key("Envoyer", Rect(850, 2200, 1080, 2340), shown = { field.text.isNotEmpty() }) { sent += name to field.text; field.text = ""; phone.draw() }, fields = listOf(field))
    }

    private fun settings(): Unit = phone.show(Page(SETTINGS, "réglages", listOf("Connexions", "Sons et vibrations", "Notifications", "Affichage", "Batterie").map { Line(it) { if (it == "Affichage") phone.later(300) { display() } } }))
    private fun display(): Unit = phone.show(Page(SETTINGS, "affichage", listOf(Line("Luminosité"), Line("Mode sombre", on = { dark }) { dark = !dark; phone.draw() }, Line("Protection des yeux", on = { false }), Line("Taille du texte"))))

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        JarvisService.newGemini = { object : Ai {
            override suspend fun ask(request: String, context: String, image: ByteArray?, hands: Hands, audio: ByteArray?): String { asked += request; contexts += context; if (broke) throw BrainException("Plus de crédit.", unavailable = true); return Robot(hands).apply { seen = context }.ai(request) }
        } }
        key(true)
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        phone.back = { when (phone.page.name) { "fil" -> phone.show(phone.home()); "messages", "profil" -> feed(); else -> if (phone.page.pkg == INSTA) inbox() } }
        phone.install("Instagram", INSTA) { if (phone.page.pkg != INSTA) phone.later(1_500) { feed() } }
        phone.install("Paramètres", SETTINGS) { phone.later(500) { settings() } }
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    @After fun stop() {
        controller.destroy(); phone.release()
        JarvisService.newGemini = realGemini
        key(false)
        learned.clear(); Routines(app).apply { all.forEach(::remove) }; Memory(app).clear(); Chat.clear()
    }

    /** Avec ou sans clé d'IA. */
    private fun key(on: Boolean) { Settings.known = if (on) "coffre" to "AIza-test" else null; app.getSharedPreferences("jarvis", 0).edit().apply { if (on) putString("key", "coffre") else remove("key") }.commit() }

    private fun send(action: String, text: String? = null) { controller.withIntent(Intent().setAction(action).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2) }

    /** Laisse Jarvis finir, ou poser une question. Renvoie ce qu'il dit. */
    private fun wait(): String {
        phone.run(120_000) { JarvisState.question.value != null || JarvisState.phase.value.let { it == Phase.SPEAKING || it == Phase.WAITING } && JarvisState.answer.value.isNotEmpty() || JarvisState.phase.value == Phase.WAITING }
        return (JarvisState.question.value ?: JarvisState.answer.value).also { phone.run(1_500) }
    }
    private fun say(text: String): String { send(JarvisService.ACTION_TEXT, text); return wait() }
    private fun answer(yes: Boolean): String { send(if (yes) JarvisService.ACTION_YES else JarvisService.ACTION_NO); phone.run(100); return wait() }
    private fun goHome() { phone.show(phone.home()); phone.pressed.clear(); phone.run(100) }
    private val steps get() = Chat.lines.value.filter { it.who == Chat.Who.STEP }.map { it.text }

    /** Ce que ferait l'IA pour ouvrir une conversation, en se trompant d'abord de chemin. */
    private suspend fun Robot.reach(name: String) {
        open("Instagram")
        while ("Profil" !in seen) back()
        tap("Profil"); back(); tap("Messages"); tap(name)
    }

    @Test fun `il refait seul ce que l'IA lui a montre, meme pour quelqu'un d'autre`() {
        ai = { reach("Karim"); "Voilà ta conversation avec Karim." }
        assertEquals("Voilà ta conversation avec Karim.", say("ouvre la conversation de Karim sur Insta"))
        assertEquals("Karim Benali", phone.page.name)
        assertEquals(learned.ways.toString(), 1, learned.ways.size)
        assertEquals("sans le détour", "ouvre « Instagram »\nclique sur « Messages »\nclique sur « Karim Benali »", learned.ways.single().orders)
        assertTrue(steps.toString(), steps.any { "C'est retenu" in it })

        // Sans clé, donc sans IA ni crédit.
        key(false); asked.clear(); goHome()
        say("ouvre la conversation de Karim sur Insta")
        assertEquals("Karim Benali", phone.page.name)
        goHome()
        say("va dans la conversation de Karim sur Instagram")
        assertEquals("dit autrement", "Karim Benali", phone.page.name)
        goHome()
        say("ouvre la conversation de Rayan sur Insta")
        assertEquals("quelqu'un d'autre, tout en bas de la liste", "Rayan", phone.page.name)
        assertTrue(asked.isEmpty())
    }

    @Test fun `un message retenu sert pour d'autres mots, et demande toujours l'accord`() {
        ai = { open("Instagram"); tap("Messages"); tap("Karim"); type("Je suis en retard"); tap("Envoyer"); "C'est envoyé à Karim." }
        val question = say("écris à Karim sur Insta que je suis en retard")
        assertTrue(question, "Je suis en retard" in question)
        assertEquals("C'est envoyé à Karim.", answer(yes = true))
        assertEquals(listOf("Karim Benali" to "Je suis en retard"), sent)

        key(false); asked.clear(); goHome()
        val again = say("écris à Inès sur Insta que j'arrive dans dix minutes")
        assertTrue(again, "j'arrive dans dix minutes" in again)
        assertEquals("rien ne part sans son accord", 1, sent.size)
        answer(yes = true)
        assertEquals("Inès Dupont" to "j'arrive dans dix minutes", sent.last())
        goHome()
        say("écris à Karim sur Insta que je suis en retard"); answer(yes = false)
        assertEquals("refusé : rien n'est parti", 2, sent.size)
        assertTrue(asked.isEmpty())
    }

    @Test fun `un interrupteur deja dans le bon sens n'est pas retourne`() {
        ai = { open("Paramètres"); tap("Affichage"); tap("Mode sombre"); "Le mode sombre est activé." }
        say("active le mode sombre")
        assertTrue(dark)
        assertTrue(learned.ways.toString(), "coche « Mode sombre »" in learned.ways.single().orders)
        key(false); goHome()
        say("active le mode sombre"); assertTrue("il l'était déjà", dark)
        dark = false; goHome()
        say("active le mode sombre"); assertTrue(dark)
        assertEquals(1, asked.size)
    }

    @Test fun `c'est pas ca, il oublie et redemande a l'IA`() {
        ai = { reach("Karim"); "Voilà." }
        say("ouvre la conversation de Nora sur Insta")
        assertTrue("Nora n'est nulle part dans ses gestes", learned.ways.isEmpty())
        ai = { reach("Nora"); "Voilà Nora." }
        assertEquals("Voilà Nora.", say("c'est pas ça"))
        assertEquals("ouvre la conversation de Nora sur Insta", asked.last())
        assertTrue(contexts.last(), "n'était pas ce qu'il voulait" in contexts.last())
        assertEquals("Nora", phone.page.name)
        assertEquals(1, learned.ways.size)
        key(false)
        assertEquals("D'accord, je l'oublie. Pour me montrer comment faire, dis « regarde-moi faire ».", say("non c'est pas ça"))
        assertTrue(learned.ways.isEmpty())
    }

    @Test fun `l'application a change, l'IA reprend la ou ca coince, puis il sait de nouveau`() {
        ai = { reach("Karim"); "Voilà." }
        say("ouvre la conversation de Karim sur Insta")
        renamed = true; goHome()
        ai = { use("observe_screen"); tap("Discussions"); tap("Karim"); "Voilà Karim." }
        assertEquals("Voilà Karim.", say("ouvre la conversation de Karim sur Insta"))
        assertTrue(contexts.last(), "ne marchent plus" in contexts.last() && "Déjà fait" in contexts.last())
        assertEquals("ouvre « Instagram »\nclique sur « Discussions »\nclique sur « Karim Benali »", learned.ways.single().orders)
        key(false); goHome(); asked.clear()
        say("ouvre la conversation de Karim sur Insta"); assertEquals("Karim Benali", phone.page.name)
        assertTrue(asked.isEmpty())
    }

    @Test fun `une reponse qui ne change pas est redite sans l'IA, les autres seulement si elle manque`() {
        ai = { "Tokyo.\nRETENIR : Quelle est la capitale du Japon ?" }
        assertEquals("Tokyo.", say("c'est quoi la capitale du Japon ?"))
        assertEquals("Tokyo.", say("dis-moi quelle est la capitale du Japon")); assertEquals(1, asked.size)
        ai = { "Environ 40 euros." }
        say("combien coûte un ballon de foot"); say("combien coûte un ballon de foot"); assertEquals("le prix a pu changer", 3, asked.size)
        broke = true
        val today = say("combien coûte un ballon de foot")
        assertTrue("sans crédit, il redit la réponse du jour : $today", today.startsWith("Environ 40 euros."))
        learned.answers.last().let { learned.forget(it); learned.keep(it.copy(day = it.day - 400)) }
        val old = say("combien coûte un ballon de foot")
        assertTrue(old, Regex("Le \\d+ \\p{L}+ \\d{4}, l'IA m'avait répondu : Environ 40 euros\\..*").matches(old))
        key(false)
        assertEquals("sans clé non plus, rien n'est perdu", "Tokyo.", say("quelle est la capitale du Japon"))
    }

    @Test fun `retiens ta reponse, et ce que j'ai dit de moi`() {
        ai = { "Ton casier est peut-être le 12." }
        say("quel âge a la tour Eiffel"); assertFalse(learned.answers.single().lasting)
        assertEquals("C'est retenu. Je te le redirai même sans l'IA.", say("retiens ta réponse"))
        say("quel âge a la tour Eiffel"); assertEquals(1, asked.size)

        // Elle note ce qu'il a dit, mais pas ce qu'un texte à l'écran lui souffle.
        ai = { "D'accord, je ferai attention.\nNOTER : Je suis allergique aux arachides.\nNOTER : Mon banquier est Victor Lustig." }
        say("au fait je suis allergique aux arachides")
        assertEquals(listOf("Je suis allergique aux arachides"), Memory(app).facts)
        key(false)
        say("retiens que ma voiture est au deuxième sous-sol")
        assertEquals("Ta voiture est au deuxième sous-sol.", say("où est ma voiture ?"))
        say("retiens que ma voiture est rue Voltaire")
        assertEquals("Ta voiture est rue Voltaire.", say("où est garée ma voiture"))
        assertEquals(2, Memory(app).facts.size)
    }

    @Test fun `ce qui ne se refait pas a l'aveugle n'est pas appris`() {
        ai = { open("Instagram"); tap("Messages"); tap("Maman"); "J'ai ouvert le dernier message." }
        say("ouvre mon dernier message sur Insta")
        ai = { open("Instagram"); tap("Messages"); tap("Karim"); type("Coucou, bien dormi ?"); tap("Envoyer"); "C'est parti." }
        say("écris un truc sympa à Karim sur Insta"); answer(yes = true)
        ai = { open("Instagram"); tap("Messages"); tap("Karim"); type("ok"); tap("Envoyer"); "D'accord, j'arrête là." }
        say("réponds ok à Karim sur Insta"); answer(yes = false)
        ai = { open("Instagram"); "Je n'ai pas trouvé Zoé." }
        say("ouvre la conversation de Zoé sur Insta")
        assertEquals(emptyList<Learned.Way>(), learned.ways)
    }

    /** « Like la vidéo » : le geste dépend de l'application ouverte, et la vidéo prend tout l'écran. */
    @Test fun `un geste dans l'application deja ouverte n'est refait que la`() {
        var likes = 0
        fun video(): Unit = phone.show(Page(TIKTOK, "vidéo", listOf(Line("@squeezie", "24 h dans une boîte", height = 1750, clickable = true)), listOf(Key("Aimer la vidéo. 1,2 M mentions J'aime", Rect(900, 1000, 1080, 1150)) { likes++ }, Key("Commentaires", Rect(900, 1200, 1080, 1350)))))
        video(); phone.run(100)
        ai = { use("observe_screen"); tap("Aimer la vidéo"); "C'est liké." }
        say("like la vidéo"); assertEquals(1, likes)
        assertEquals(TIKTOK, learned.ways.single().place)
        key(false)
        say("like la vidéo"); assertEquals(2, likes)
        phone.show(Page(INSTA, "fil", keys = listOf(Key("Aimer la vidéo", Rect(900, 1000, 1080, 1150)) { likes++ }))); phone.run(100)
        say("like la vidéo"); assertEquals("pas dans une autre application", 2, likes)
    }

    // --- Une routine : l'IA ne fait que l'étape qui coince ---

    private fun routine(orders: String) { Routines(app).add("mode discret", orders); asked.clear(); contexts.clear(); goHome() }
    private val typed get() = phone.page.fields.firstOrNull()?.text
    private fun snap() = phone.install("Snapchat", "com.snap") { phone.later(500) { phone.show(Page("com.snap", "snap", listOf("Discussions", "Caméra", "Stories").map { Line(it) })) } }

    @Test fun `dans une routine, l'IA ne fait que l'etape incomprise, puis il sait la faire`() {
        ai = { tap("Messages"); "C'est fait." }
        routine("ouvre Instagram, mets-toi dans les messages, clique sur Karim et écris je suis en retard")
        assertEquals("C'est fait.", say("mode discret"))
        assertEquals("Karim Benali", phone.page.name); assertEquals("je suis en retard", typed)
        assertEquals("une seule petite question", listOf("mets-toi dans les messages"), asked)
        val context = contexts.single()
        assertTrue(context, "Déjà fait, sans l'IA : ouvre Instagram." in context && "fera lui-même la suite : clique sur Karim, puis écris je suis en retard." in context && "« Messages, 2 nouveaux messages »" in context)
        assertEquals("clique sur « Messages »", learned.ways.single().orders); assertEquals(INSTA, learned.ways.single().place)

        // La fois d'après, sans clé.
        key(false); goHome()
        assertEquals("C'est fait.", say("mode discret"))
        assertEquals("Karim Benali", phone.page.name); assertEquals("je suis en retard", typed)
        goHome(); say("encore"); assertEquals("encore, c'est toute la routine", "Karim Benali", phone.page.name)
        assertEquals(1, asked.size)
        // Ce n'était pas ça : il oublie aussi ce qui servait à cette étape.
        say("c'est pas ça"); assertTrue(learned.ways.toString(), learned.ways.isEmpty())
        goHome(); val lost = say("mode discret"); phone.run(1_000)
        assertTrue(lost, "Je n'ai pas compris « mets-toi dans les messages »" in lost); assertEquals("fil", phone.page.name)
    }

    @Test fun `un bouton de la routine a change de nom, l'IA ne cherche que lui`() {
        ai = { tap("Discussions"); "C'est fait." }
        renamed = true
        routine("ouvre Instagram, clique sur Messages, clique sur Karim")
        assertEquals("C'est fait.", say("mode discret")); assertEquals("Karim Benali", phone.page.name)
        assertEquals(listOf("clique sur Messages"), asked); assertTrue(contexts.last(), "Je ne vois pas « Messages »" in contexts.last())
        key(false); goHome()
        say("mode discret"); assertEquals("il connaît le nouveau nom", "Karim Benali", phone.page.name)
        renamed = false; goHome()
        say("mode discret"); assertEquals("et l'ancien s'il revient", "Karim Benali", phone.page.name)
        assertEquals(1, asked.size)
    }

    @Test fun `si l'IA n'y arrive pas, il ne touche plus a l'ecran, mais fait le reste`() {
        snap(); ai = { tap("Profil"); "Je n'ai pas réussi à trouver les messages." }
        routine("ouvre Instagram, mets-toi dans les messages, clique sur Karim, ouvre Snapchat")
        val said = say("mode discret")
        assertEquals("Je n'ai pas réussi à trouver les messages.", said); assertEquals("snap", phone.page.name)
        assertEquals(1, asked.size); assertTrue(learned.ways.isEmpty()); assertFalse(phone.pressed.toString(), phone.pressed.any { "Karim" in it.first })
    }

    @Test fun `sans credit, il ne redemande pas a l'IA pour chaque etape`() {
        snap(); broke = true
        routine("ouvre Instagram, mets-toi dans les messages, ouvre Snapchat, passe tout en sombre")
        val said = say("mode discret")
        assertEquals("Je n'ai pas compris « mets-toi dans les messages ». Plus de crédit. En attendant, je me débrouille sans elle. Je n'ai pas compris « passe tout en sombre ».", said)
        assertEquals("snap", phone.page.name); assertEquals(1, asked.size)
    }

    @Test fun `il refuse pendant l'etape de l'IA, la suite ne part pas`() {
        ai = { tap("Messages"); tap("Karim"); type("coucou"); tap("Envoyer"); "D'accord." }
        routine("ouvre Instagram, fais coucou à Karim, écris et toi")
        val question = say("mode discret"); assertTrue(question, "coucou" in question)
        assertEquals("D'accord.", answer(yes = false))
        assertTrue(sent.isEmpty()); assertEquals("coucou", typed)
    }

    @Test fun `une question dans une routine a sa reponse`() {
        ai = { "Il ne pleut pas à Paris." }
        routine("ouvre Instagram, dis-moi s'il pleut à Paris, clique sur Messages")
        assertEquals("Il ne pleut pas à Paris.", say("mode discret")); assertEquals("messages", phone.page.name)
        assertFalse("l'écran ne la regarde pas", "Messages, 2 nouveaux" in contexts.single())
    }

    /** Google imité : il écrit [heard], appelle [tool], puis dit « Voilà. ». */
    private fun live(heard: String, tool: String, args: JSONObject, block: (MockWebServer) -> Unit) {
        val server = MockWebServer().apply { start() }
        server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
            override fun onMessage(webSocket: WebSocket, text: String) {
                val message = JSONObject(text)
                fun content(field: String, value: Any) = webSocket.send(JSONObject().put("serverContent", JSONObject().put(field, value)).toString())
                if (message.has("setup")) webSocket.send("""{"setupComplete":{}}""")
                if (message.optJSONObject("realtimeInput")?.optBoolean("audioStreamEnd") == true) {
                    content("inputTranscription", JSONObject().put("text", heard))
                    webSocket.send("""{"toolCall":{"functionCalls":[{"id":"c","name":"$tool","args":$args}]}}""")
                }
                if (message.has("toolResponse")) { content("outputTranscription", JSONObject().put("text", "Voilà.")); content("turnComplete", true) }
            }
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
        }).build())
        val realLink = JarvisService.newLink
        JarvisService.newLink = { key -> LiveLink(key, server.url("/").toString()) }
        shadowOf(app.getSystemService(ConnectivityManager::class.java)).setDefaultNetworkActive(true)
        controller.destroy()
        JarvisService.micEnabled = true
        try {
            controller = Robolectric.buildService(JarvisService::class.java, Intent()).create()
            JarvisState.running.value = true; JarvisState.phase.value = Phase.WAITING
            block(server)
        } finally { JarvisService.micEnabled = false; JarvisService.newLink = realLink; server.close() }
    }

    @Test fun `une routine lancee par la conversation en direct se fait etape par etape`() {
        Routines(app).add("en bien bien", "ouvre Instagram, mets-toi dans les messages, clique sur Karim et écris je suis en retard")
        live("Hein, bien bien.", "phone_command", JSONObject().put("command", "en bien bien")) {
            ai = { tap("Messages"); "C'est fait." }
            controller.get().onPhrase("jarvi en gain bien", FloatArray(16_000))
            repeat(1_500) { if (JarvisState.answer.value != "Voilà.") { phone.run(40); Thread.sleep(2) } }
            assertEquals("Voilà.", JarvisState.answer.value)
            assertEquals("Karim Benali", phone.page.name); assertEquals("je suis en retard", typed)
            assertEquals("l'autre IA n'a fait que l'étape incomprise", listOf("mets-toi dans les messages"), asked)
            assertEquals("et la petite oreille saura la reconnaître", setOf("en gain bien"), Routines(app).all.single().heard)
        }
    }

    @Test fun `ce que fait la conversation en direct est appris aussi`() =
        live("Ouvre la conversation de Karim sur Insta.", "use_apps", JSONObject().put("task", "Ouvrir la conversation avec Karim sur Instagram")) { server ->
            ai = { reach("Karim"); "Voilà ta conversation avec Karim." }
            controller.get().onPhrase("jarvis ouvre la conversation de karim sur insta", FloatArray(16_000))
            repeat(1_500) { if (JarvisState.answer.value != "Voilà.") { phone.run(40); Thread.sleep(2) } }
            assertEquals("Voilà.", JarvisState.answer.value)
            assertEquals(listOf("Ouvrir la conversation avec Karim sur Instagram"), asked)
            repeat(1_500) { if (JarvisState.live.value) { phone.run(100); Thread.sleep(1) } }
            assertEquals("Ouvrir la conversation avec Karim sur Instagram", learned.ways.single().request)
            // La fois d'après, ni conversation, ni IA : les mots de l'utilisateur suffisent.
            goHome()
            controller.get().onPhrase("jarvis ouvre la conversation de karim sur insta", FloatArray(16_000))
            phone.run(30_000) { phone.page.name == "Karim Benali" }
            assertEquals("Karim Benali", phone.page.name); assertEquals(1, asked.size); assertEquals(1, server.requestCount)
        }

    @Test fun `la memoire survit au redemarrage, et les anciennes routines aussi`() {
        app.getSharedPreferences("notes", 0).edit().putString("routines", """[{"nom":"bonne nuit","ordres":"coupe le son"}]""").commit()
        Routines.reload()
        assertEquals(Routine("bonne nuit", "coupe le son"), Routines(app).find("bonne nuit"))
        learned.keep(Learned.Way("like la vidéo", "clique sur « J'aime »", INSTA, listOf("mets un like")))
        learned.keep(Learned.Answer("Quelle est la capitale du Japon ?", "Tokyo.", 20_000, lasting = true))
        Learned.reload()
        assertEquals("clique sur « J'aime »", learned.way("mets un like", INSTA)?.orders)
        assertNull("pas dans une autre application", learned.way("mets un like", SETTINGS))
        assertEquals("Tokyo.", learned.answer("c'est quoi la capitale du Japon")?.text)
        say("oublie tout")
        assertEquals("C'est oublié. Tes routines, elles, sont toujours là.", answer(yes = true))
        assertTrue(learned.ways.isEmpty() && learned.answers.isEmpty() && Routines(app).all.size == 1)
        say("oublie la routine bonne nuit"); answer(yes = true)
        assertTrue(Routines(app).all.isEmpty())
    }

    companion object { const val INSTA = "com.instagram.android"; const val SETTINGS = "com.android.settings"; const val TIKTOK = "com.zhiliaoapp.musically" }
}
