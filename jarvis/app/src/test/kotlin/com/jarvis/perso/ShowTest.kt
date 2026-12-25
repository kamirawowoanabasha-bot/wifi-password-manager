package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.media.AudioManager
import android.os.SystemClock
import android.view.MotionEvent
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.FakePhone.Field
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Direction
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.shadows.ShadowWindowManagerImpl
import java.time.Duration

/** « Regarde-moi faire » : un doigt imité montre des gestes à travers la vitre, puis Jarvis les refait seul. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class ShowTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var controller: ServiceController<JarvisService>
    private val audio get() = app.getSystemService(AudioManager::class.java)
    private fun volume(level: Int) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, level, 0)

    // --- Une application de musique ---

    private val played = mutableListOf<String>()
    private var opening = 2_500L
    /** Le temps que chaque onglet reste vide, quand le réseau est lent. */
    private var empty = 0L
    private fun tabs() = listOf<Pair<String, () -> Unit>>("Accueil" to ::home, "Rechercher" to { search() }, "Bibliothèque" to ::library).mapIndexed { i, (label, open) -> Key(label, Rect(i * 360, 2110, i * 360 + 360, 2250)) { phone.later(300) { if (empty > 0) { music("chargement", emptyList()); phone.later(empty) { open() } } else open() } } }
    private fun music(name: String, lines: List<Line>, vararg keys: Key, fields: List<Field> = emptyList()): Unit = phone.show(Page(MUSIC, name, lines, keys.toList() + tabs(), fields = fields))
    private fun home(): Unit = music("accueil Spotify", List(5) { Line("Mix $it", height = 700, clickable = false) })
    private fun library(): Unit = music("bibliothèque", List(14) { Line("Playlist numéro $it", "Playlist · Moi") } + Line("Akimbo", "Playlist · Moi") { phone.later(900) { playlist() } } + List(6) { Line("Album $it", "Album") })
    private fun playlist(): Unit = music("Akimbo", List(30) { i -> Line(if (i == 22) "Bottega" else "Son $i", "Ninho", menu = true) { played += if (i == 22) "Bottega" else "Son $i" } }, Key("Retour", Rect(0, 80, 150, 200)) { library() })
    private fun search() {
        val field = Field("Titres, artistes ou podcasts", Rect(40, 220, 1040, 340), id = "query") { asked -> phone.later(700) { results(asked) } }
        music("recherche", emptyList(), *List(6) { Key("Genre $it", Rect(it % 2 * 540, 400 + it / 2 * 300, it % 2 * 540 + 500, 680 + it / 2 * 300)) }.toTypedArray(), fields = listOf(field))
    }
    private fun results(asked: String): Unit = music("résultats", List(8) { Line("$asked version ${it + 1}", "Titre") { played += "$asked version ${it + 1}" } }, fields = listOf(Field("Titres, artistes ou podcasts", Rect(40, 60, 1040, 180), id = "query").apply { text = asked }))

    // --- Une messagerie ---

    private val people = listOf("Karim Benali", "Inès Dupont", "Maman", "Yanis", "Sofiane", "Léa Martin", "Hugo", "Nora", "Amine", "Chloé", "Théo", "Lina", "Rayan")
    private val sent = mutableListOf<Pair<String, String>>()
    private fun chats(): Unit = phone.show(Page(CHAT, "discussions", people.map { name -> Line(name, "Vu", hold = { menu(name) }) { phone.later(400) { chat(name) } } }, listOf(Key("Paramètres", Rect(900, 80, 1080, 200)) { phone.later(300) { account() } })))
    private fun menu(name: String): Unit = phone.show(Page(CHAT, "menu de $name", listOf("Épingler", "Archiver", "Marquer comme non lu").map { Line("$it la discussion") { pinned += "$it $name"; chats() } }))
    private val pinned = mutableListOf<String>()
    private fun chat(name: String) {
        val messages = sent.filter { it.first == name }.map { Line(it.second, "Envoyé", clickable = false) }
        val old = phone.page.takeIf { it.name == name }?.fields?.single()
        val field = Field("Message", Rect(0, 2100, 850, 2250), id = "entry", stays = true) { text -> sent += name to text; phone.later(200) { chat(name) } }.apply { focused = old?.focused == true }
        phone.show(Page(CHAT, name, messages, listOf(Key(name, Rect(200, 80, 800, 200)), Key("Envoyer", Rect(850, 2100, 1080, 2250), shown = { field.text.isNotEmpty() }) { sent += name to field.text; chat(name) }), fields = listOf(field)))
    }
    private fun account(): Unit = phone.show(Page(CHAT, "compte", keys = listOf(Key("Se connecter", Rect(100, 1000, 980, 1150))), fields = listOf(Field("Adresse e-mail", Rect(100, 400, 980, 520), id = "mail"), Field("Mot de passe", Rect(100, 600, 980, 720), id = "secret", password = true))))

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        volume(5)
        phone = FakePhone(app)
        install("Spotify", MUSIC, ::home)
        install("Messages", CHAT, ::chats)
        phone.back = { when (phone.page.name) { "bibliothèque", "recherche" -> home(); "Akimbo" -> library(); "discussions", "accueil Spotify" -> phone.goHome(); else -> if (phone.page.pkg == CHAT) chats() } }
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    /** Une application se rouvre là où on l'avait laissée, sauf si on lui demande de repartir du début. */
    private fun install(label: String, id: String, first: () -> Unit) = phone.install(label, id) {
        val old = phone.left[id]
        if (phone.fresh || old == null) phone.later(opening) { first() } else if (phone.page.pkg != id) phone.later(500) { phone.show(old) }
    }

    @After fun stop() {
        controller.destroy(); phone.release()
        assertNull("aucune vitre ne reste", phone.control.pane)
        if (phone.slowness <= 60) assertEquals("aucun geste arrêté par la vitre", 0, phone.stopped)
        Routines(app).apply { all.forEach(::remove) }; Learned(app).clear(); Memory(app).clear(); Chat.clear()
    }

    private fun send(action: String, text: String? = null) { controller.withIntent(Intent().setAction(action).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2) }
    private fun wait(): String {
        phone.run(120_000) { JarvisState.question.value != null || JarvisState.phase.value.let { it == Phase.SPEAKING || it == Phase.WAITING || it == Phase.LISTENING } && JarvisState.answer.value.isNotEmpty() || JarvisState.phase.value == Phase.WAITING }
        return (JarvisState.question.value ?: JarvisState.answer.value).also { phone.run(300) }
    }
    private fun say(text: String): String { send(JarvisService.ACTION_TEXT, text); return wait() }
    /** Commence une leçon pour [phrase]. */
    private fun teach(phrase: String) { say("regarde-moi faire quand je dis $phrase"); phone.run(500); assertEquals("accueil du téléphone", "accueil", phone.page.name); assertEquals(FakePhone.HOME, phone.page.pkg); assertNotNull("la vitre est là", phone.control.pane) }
    private fun finish(): String { phone.run(600); send(JarvisService.ACTION_SHOWN); return wait().also { phone.run(300); assertNull("la vitre est partie", phone.control.pane) } }
    /** Touche [label], puis laisse à la page [then] le temps d'arriver. */
    private fun touch(label: String, then: String? = null) { phone.touch(label); if (then == null) phone.run(700) else { assertTrue("$label → $then, mais on est sur ${phone.page.name}", phone.run(20_000) { phone.page.name == then }); phone.run(900) } }
    private fun up(times: Int = 1) = repeat(times) { phone.drag(540 to 1700, 540 to 600); phone.run(800) }
    private fun orders(name: String) = Routines(app).find(name)?.orders?.lines()
    /** Repart de l'accueil, et demande de refaire. */
    private fun replay(phrase: String): String { phone.goHome(); phone.pressed.clear(); played.clear(); phone.run(500); return say(phrase).also { phone.run(1_500) } }

    @Test fun `il montre sa routine une fois, et Jarvis la refait`() {
        Routines(app).add("bébé bébé, fais-moi plaisirs", "pause")
        assertEquals("D'accord. Quelle phrase diras-tu pour que je le refasse ?", say("regarde-moi faire"))
        assertTrue(say("bébé, fais-moi plaisir").startsWith("D'accord, pour « bébé, fais-moi plaisir »"))
        phone.run(500)
        volume(12); phone.run(1_500)
        touch("Spotify", "accueil Spotify")
        touch("Bibliothèque", "bibliothèque")
        up(); touch("Akimbo", "Akimbo")
        up(3); touch("Bottega")
        assertEquals("le doigt fait bien son effet pendant la leçon", listOf("Bottega"), played)
        // La bulle porte le bouton « Terminer ».
        val bubble = Shadow.extract<ShadowWindowManagerImpl>(phone.control.getSystemService(WindowManager::class.java)).views.first { "terminer" in (it.contentDescription ?: "") }
        bubble.performClick()
        assertEquals("C'est retenu, en 5 étapes. Dis « bébé, fais-moi plaisir » et je le referai.", wait())
        assertNull(phone.control.pane)
        assertEquals(listOf("volume à 80", "ouvre « Spotify »", "clique sur « Bibliothèque »", "clique sur « Akimbo »", "clique sur « Bottega »"), orders("bébé fais-moi plaisir"))

        assertEquals("elle remplace celle qui s'entendait pareil", listOf("bébé, fais-moi plaisir"), Routines(app).all.map { it.name })

        volume(3)
        replay("bébé fais-moi plaisir")
        assertEquals(listOf("Bottega"), played)
        assertEquals(12, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertEquals("directement", listOf("Bibliothèque", "Akimbo", "Bottega"), phone.touched)
    }

    @Test fun `les detours ne sont pas retenus`() {
        teach("ma playlist")
        touch("Messages", "discussions")
        phone.goHome(); phone.run(600)
        touch("Spotify", "accueil Spotify")
        touch("Rechercher", "recherche")
        touch("Bibliothèque", "bibliothèque"); touch("Playlist numéro 3")
        up(); touch("Akimbo", "Akimbo")
        phone.back(); phone.run(1_500)
        assertEquals("bibliothèque", phone.page.name)
        up(); touch("Akimbo", "Akimbo")
        finish()
        val kept = orders("ma playlist")!!
        assertEquals("la dernière application compte", "ouvre « Spotify »", kept.first())
        assertEquals(kept.toString(), 1, kept.count { "Akimbo" in it })
        assertTrue(kept.toString(), kept.none { it == "retour" })
        replay("ma playlist")
        assertEquals("Akimbo", phone.page.name)
    }

    @Test fun `un telephone lent a ouvrir la vitre`() {
        // Les premiers gestes de Jarvis s'arrêtent sur sa propre vitre : il les refait, sans les prendre pour ceux de l'utilisateur.
        phone.slowness = 300
        teach("ma playlist")
        touch("Spotify", "accueil Spotify"); touch("Bibliothèque", "bibliothèque")
        phone.drag(540 to 1700, 540 to 600); phone.run(2_500)
        assertTrue("la vitre a arrêté des gestes", phone.stopped >= 2); assertEquals("un seul défilement", listOf(Direction.UP), phone.slides)
        touch("Akimbo", "Akimbo")
        val before = phone.stopped
        phone.drag(540 to 1700, 540 to 600); phone.run(2_500)
        assertEquals("il a compris le temps qu'il faut", before, phone.stopped); assertEquals(2, phone.slides.size)
        finish()
        assertEquals(listOf("ouvre « Spotify »", "clique sur « Bibliothèque »", "clique sur « Akimbo »", "descends"), orders("ma playlist"))
    }

    @Test fun `un glissement eclair reste un glissement`() {
        teach("ma musique")
        touch("Spotify", "accueil Spotify"); touch("Bibliothèque", "bibliothèque")
        // Android n'en montre que le début et la fin.
        val glass = phone.control.pane!!
        fun send(action: Int, y: Float) = SystemClock.uptimeMillis().let { MotionEvent.obtain(it, it, action, 540f, y, 0) }.let { glass.dispatchTouchEvent(it); it.recycle() }
        send(MotionEvent.ACTION_DOWN, 1_700f); phone.run(60); send(MotionEvent.ACTION_UP, 600f); phone.run(1_000)
        assertEquals(listOf(Direction.UP), phone.slides)
        touch("Akimbo", "Akimbo"); finish()
        assertEquals(listOf("ouvre « Spotify »", "clique sur « Bibliothèque »", "clique sur « Akimbo »"), orders("ma musique"))
    }

    @Test fun `une page vide entre deux pages n'est pas un retour`() {
        empty = 1_500
        teach("ma playlist")
        touch("Spotify", "accueil Spotify")
        touch("Rechercher", "recherche"); touch("Accueil", "accueil Spotify"); touch("Bibliothèque", "bibliothèque")
        up(); touch("Akimbo", "Akimbo")
        finish()
        assertEquals(listOf("ouvre « Spotify »", "clique sur « Rechercher »", "clique sur « Accueil »", "clique sur « Bibliothèque »", "clique sur « Akimbo »"), orders("ma playlist"))
        replay("ma playlist")
        assertEquals("Akimbo", phone.page.name)
    }

    @Test fun `une recherche ecrite puis validee au clavier`() {
        teach("mon son du moment")
        touch("Spotify", "accueil Spotify"); touch("Rechercher", "recherche")
        touch("Titres, artistes ou podcasts")
        assertTrue("le vrai champ a reçu l'appui", phone.keyboard)
        phone.type("Djadja"); phone.enter()
        phone.run(2_500)
        touch("Djadja version 2")
        finish()
        assertEquals(listOf("ouvre « Spotify »", "clique sur « Rechercher »", "clique sur « Titres, artistes ou podcasts »", "écris « Djadja »", "appuie sur entrée", "clique sur « Djadja version 2 »"), orders("mon son du moment"))
        replay("mon son du moment")
        assertEquals(listOf("Djadja version 2"), played)
    }

    @Test fun `un message ne part pas sans accord`() {
        teach("je rentre")
        touch("Messages", "discussions"); touch("Karim Benali", "Karim Benali"); touch("Message")
        phone.type("J'arrive"); phone.enter(); phone.run(1_500)
        assertEquals("la touche du clavier l'a envoyé", listOf("Karim Benali" to "J'arrive"), sent)
        phone.closeKeyboard(); phone.run(500)
        finish()
        assertEquals(listOf("ouvre « Messages »", "clique sur « Karim Benali »", "écris « J'arrive »", "appuie sur entrée"), orders("je rentre")!!.filterNot { it == "clique sur « Message »" })
        phone.goHome(); phone.run(300)
        val question = say("je rentre")
        assertTrue(question, "J'arrive" in question)
        assertEquals(1, sent.size)
        send(JarvisService.ACTION_YES); wait()
        assertEquals(2, sent.size)
    }

    @Test fun `jamais un mot de passe`() {
        teach("connecte-toi")
        touch("Messages", "discussions"); touch("Paramètres", "compte")
        touch("Adresse e-mail"); phone.type("moi@exemple.fr"); phone.closeKeyboard(); phone.run(400)
        phone.touch("Mot de passe"); phone.run(300)
        val answer = wait()
        assertTrue(answer, answer.startsWith("Je ne regarde pas les mots de passe"))
        assertNull(phone.control.pane)
        assertNull("rien n'est gardé", orders("connecte-toi"))
        assertTrue(Chat.lines.value.none { "exemple.fr" in it.text })
    }

    @Test fun `ni une application de banque`() {
        install("Ma Banque", "fr.exemple.mabanque", { error("ouverte par Jarvis") })
        phone.goHome()
        teach("mon argent")
        phone.touch("Ma Banque"); phone.run(300)
        val answer = wait()
        assertTrue(answer, "banque" in answer)
        assertNull(orders("mon argent"))
    }

    @Test fun `une demande ratee, montree une fois, sert pour un autre nom`() {
        assertTrue(say("ouvre la discussion de Karim").contains("regarde-moi faire") || JarvisState.answer.value.isNotEmpty())
        val answer = say("regarde-moi faire")
        assertTrue(answer, answer.startsWith("D'accord, pour « ouvre la discussion de Karim »"))
        phone.run(500)
        touch("Messages", "discussions"); touch("Karim Benali", "Karim Benali")
        finish()
        assertEquals("ouvre « Messages »\nclique sur « Karim Benali »", Learned(app).ways.single().orders)
        assertTrue(Routines(app).all.isEmpty())
        replay("ouvre la discussion de Karim"); assertEquals("Karim Benali", phone.page.name)
        replay("ouvre la discussion de Rayan"); assertEquals("quelqu'un d'autre", "Rayan", phone.page.name)
    }

    @Test fun `un bouton sans nom, et un appui long`() {
        var liked = 0
        val video = { phone.show(Page(VIDEO, "vidéo", keys = listOf(Key("", Rect(900, 1200, 1060, 1360), kind = "android.widget.ImageView") { liked++ }, Key("Karim", Rect(40, 1900, 500, 2000), clickable = false)))) }
        install("TokTok", VIDEO) { video() }
        phone.goHome()
        teach("j'adore")
        touch("TokTok", "vidéo")
        phone.touch(980, 1280); phone.run(500)
        assertEquals(1, liked)
        val answer = finish()
        assertTrue(answer, "un bouton n'a pas de nom" in answer)
        assertEquals(listOf("ouvre « TokTok »", "touche l'écran à 90 % et 54 %"), orders("j'adore"))
        replay("j'adore"); assertEquals(2, liked)

        teach("épingle Nora")
        touch("Messages", "discussions")
        phone.touch("Nora", ms = 700); phone.run(700)
        assertEquals("menu de Nora", phone.page.name)
        touch("Épingler la discussion", "discussions")
        finish()
        assertEquals(listOf("ouvre « Messages »", "appuie longtemps sur « Nora »", "clique sur « Épingler la discussion »"), orders("épingle Nora"))
        replay("épingle Nora"); assertEquals(listOf("Épingler Nora", "Épingler Nora"), pinned)
    }

    @Test fun `plusieurs boutons du meme nom, et un bouton sourd`() {
        val followed = mutableListOf<Int>()
        val list = { phone.show(Page(VIDEO, "suggestions", keys = List(4) { i -> Key("Suivre", Rect(700, 300 + i * 200, 1000, 400 + i * 200), deaf = true) { followed += i } } + List(4) { i -> Key("Compte $i", Rect(40, 300 + i * 200, 600, 400 + i * 200), clickable = false) })) }
        install("TokTok", VIDEO) { list() }
        phone.goHome()
        teach("suis le troisième")
        touch("TokTok", "suggestions")
        phone.touch(850, 750); phone.run(700)
        assertTrue("l'application ignore les appuis d'Android", followed.isEmpty())
        phone.touch(850, 750); phone.run(700)
        assertEquals("au second, le vrai doigt passe", listOf(2), followed)
        finish()
        assertEquals("et il n'est retenu qu'une fois", listOf("ouvre « TokTok »", "clique sur le 3e « Suivre »"), orders("suis le troisième"))
    }

    @Test fun `un ordre dit pendant la lecon en fait partie`() {
        teach("ambiance")
        say("volume à 80"); phone.run(1_500)
        assertEquals(12, audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        assertNotNull("la leçon continue", phone.control.pane)
        say("ouvre Spotify et clique sur bibliothèque"); phone.run(1_500)
        up(); touch("Akimbo", "Akimbo")
        say("quelle heure est-il")
        say("c'est bon")
        assertEquals(listOf("volume à 80", "ouvre Spotify", "clique sur bibliothèque", "clique sur « Akimbo »"), orders("ambiance"))
        replay("ambiance"); assertEquals("Akimbo", phone.page.name)
    }

    @Test fun `il recommence, puis il annule`() {
        teach("test numéro un")
        touch("Messages", "discussions")
        assertEquals("On recommence. Montre-moi, puis touche Terminer.", say("recommence")); phone.run(500)
        assertEquals(FakePhone.HOME, phone.page.pkg)
        touch("Spotify", "accueil Spotify")
        send(JarvisService.ACTION_SHOWN); wait()
        assertEquals(listOf("ouvre « Spotify »"), orders("test numéro un"))
        teach("test numéro deux")
        touch("Spotify", "accueil Spotify")
        assertEquals("D'accord, j'oublie ce que tu m'as montré.", say("annule"))
        assertNull(phone.control.pane); assertNull(orders("test numéro deux"))
        teach("test numéro trois")
        assertTrue(finish().startsWith("Je n'ai vu aucun geste"))
        assertNull(orders("test numéro trois"))
    }

    @Test fun `il s'arrete tout seul, et la vitre ne reste jamais`() {
        teach("ma musique")
        touch("Spotify", "accueil Spotify"); touch("Bibliothèque", "bibliothèque")
        phone.run(65_000)
        assertNull(phone.control.pane)
        assertEquals("ce qu'il a vu est gardé", listOf("ouvre « Spotify »", "clique sur « Bibliothèque »"), orders("ma musique"))
        // Dans l'application Jarvis, la vitre s'efface ; elle revient ensuite.
        teach("ma musique")
        MainActivity.front.value = true; phone.run(300); assertNull(phone.control.pane)
        MainActivity.front.value = false; phone.run(300); assertNotNull(phone.control.pane)
        // Plus personne ne s'en occupe : elle s'enlève.
        controller.get().let { service -> JarvisService::class.java.getDeclaredField("showing").apply { isAccessible = true }.get(service) }.let { showing -> showing!!.javaClass.getDeclaredMethod("getWatcher").apply { isAccessible = true }.invoke(showing) as Watcher }
            .let { watcher -> Watcher::class.java.getDeclaredField("job").apply { isAccessible = true }.get(watcher) as kotlinx.coroutines.Job }.cancel()
        phone.run(6_000); assertNull(phone.control.pane)
    }

    @Test fun `un gros ralentissement ne casse pas la lecon`() {
        teach("ma musique")
        touch("Spotify", "accueil Spotify")
        val pane = phone.control.pane
        // L'application met six secondes à répondre, pendant que Jarvis lit l'écran.
        var at = -1L; var stuck = false
        PhoneControlService.now = {
            val time = SystemClock.uptimeMillis()
            if (time == at && !stuck) { stuck = true; ShadowSystemClock.advanceBy(Duration.ofSeconds(6)) }
            at = time
            SystemClock.uptimeMillis()
        }
        phone.run(1_000) { stuck }; phone.run(300)
        assertTrue(stuck); assertSame("la même vitre", pane, phone.control.pane)
        touch("Bibliothèque", "bibliothèque")
        finish()
        assertEquals(listOf("ouvre « Spotify »", "clique sur « Bibliothèque »"), orders("ma musique"))
    }

    @Test fun `une question qui ne revient pas a chaque fois`() {
        var asks = true
        phone.apps[MUSIC] = { phone.later(1_000) { home(); if (asks) phone.popup = Page(MUSIC, "cookies", keys = listOf(Key("Tes données", Rect(100, 900, 980, 1000), clickable = false), Key("Tout accepter", Rect(100, 1050, 980, 1150)) { phone.popup = null })) } }
        teach("la zik")
        touch("Spotify", "accueil Spotify")
        touch("Tout accepter"); assertNull(phone.popup)
        touch("Bibliothèque", "bibliothèque")
        finish()
        assertEquals(listOf("ouvre « Spotify »", "si besoin, clique sur « Tout accepter »", "clique sur « Bibliothèque »"), orders("la zik"))
        asks = false
        replay("la zik"); assertEquals("${phone.pressed} ${phone.shown} ${Chat.lines.value.map { it.text }}", "bibliothèque", phone.page.name)
        asks = true
        replay("la zik"); assertEquals("${phone.pressed} ${phone.shown} ${Chat.lines.value.map { it.text }}", "bibliothèque", phone.page.name); assertNull(phone.popup)
    }

    @Test fun `l'application s'est rouverte ailleurs, il la reprend du debut`() {
        teach("ma playlist")
        touch("Spotify", "accueil Spotify"); touch("Bibliothèque", "bibliothèque"); up(); touch("Akimbo", "Akimbo")
        finish()
        // Le lecteur en plein écran n'a ni onglets, ni bouton retour qui ait un nom.
        phone.show(Page(MUSIC, "lecteur", keys = listOf(Key("Bottega", Rect(100, 1500, 980, 1600), clickable = false), Key("Ninho", Rect(100, 1600, 980, 1700), clickable = false))))
        phone.run(500)
        val answer = replay("ma playlist")
        assertEquals(answer, "Akimbo", phone.page.name)
        assertTrue(Chat.lines.value.any { "depuis le début" in it.text })
    }

    @Test fun `des videos l'une apres l'autre, et des pages que l'on glisse`() {
        var video = 0
        fun clip(): Unit = phone.show(Page(VIDEO, "clip $video", listOf(Line("Vidéo $video", "Description ${video * 7}", height = 1_750), Line("Vidéo ${video + 1}", height = 1_750)), swiped = { if (it == Direction.UP) { video++; clip() } }))
        install("TokTok", VIDEO) { clip() }
        phone.goHome()
        teach("deux vidéos plus loin")
        touch("TokTok", "clip 0")
        up(2); assertEquals(2, video)
        phone.drag(900 to 700, 150 to 700); phone.run(800)
        assertEquals(Direction.LEFT, phone.slides.last())
        finish()
        assertEquals(listOf("ouvre « TokTok »", "vidéo suivante", "vidéo suivante", "glisse à gauche à hauteur 29"), orders("deux vidéos plus loin"))
        video = 0; phone.left.clear()
        replay("deux vidéos plus loin"); assertEquals(2, video); assertEquals(Direction.LEFT, phone.slides.last())
    }

    private companion object { const val MUSIC = "com.spotify.music"; const val CHAT = "com.exemple.messages"; const val VIDEO = "com.exemple.toktok" }
}
