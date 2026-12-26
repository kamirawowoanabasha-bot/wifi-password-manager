package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.FakePhone.Field
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.normalize
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** « Va sur la barre de recherche, écris Spotify, rentre et choisis l'album… » : la barre en bas de l'écran d'accueil d'un Samsung, et « écris… » qui attend la zone de texte. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class HomeSearchTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var controller: ServiceController<JarvisService>

    // --- L'écran d'accueil ---

    /** Où est la barre : en bas de l'accueil, sur la page d'à côté, avec toutes les applications (faux champ, ou vrai), ou nulle part. */
    private enum class Bar { HOME, NEXT, DRAWER, FIELD, NONE }
    private var bar = Bar.HOME
    /** Ce qui a été validé dans la recherche du téléphone. */
    private val searched = mutableListOf<String>()

    private fun plate() = Key(
        "Rechercher", Rect(60, 2130, 1020, 2270), id = "search_plate", kind = "android.widget.FrameLayout",
        inside = listOf(Key("Recherche vocale", Rect(880, 2140, 1000, 2260), kind = "android.widget.ImageView") { phone.show(Page(FINDER, "micro")) }),
    ) { phone.later(700) { finder() } }

    private fun query(box: Rect) = Field("Rechercher", box, id = "search_edit_text", stays = true) { searched += it }
    private fun finder() {
        val field = query(Rect(60, 90, 900, 220)).apply { focused = true }
        fun result(name: String, place: Int, press: () -> Unit) = Key(name, Rect(60, place, 1020, place + 150), shown = { field.text.length > 1 && normalize(name).startsWith(normalize(field.text)) }, press = press)
        phone.show(Page(FINDER, "recherche du téléphone", keys = listOf(result("Spotify", 400) { phone.apps.getValue(SPOTIFY)() }, result("Karim Benali", 600) { phone.show(Page(FINDER, "fiche de Karim")) }), fields = listOf(field)))
    }
    private fun swiped(direction: Direction) {
        when {
            bar == Bar.NEXT && direction == Direction.LEFT -> phone.later(300) { phone.show(Page(FakePhone.HOME, "page 2", keys = listOf(Key("Horloge", Rect(0, 300, 270, 550)), plate()))) }
            direction == Direction.UP -> phone.later(350) {
                val icons = List(8) { Key("Application $it", Rect(it % 4 * 270, 300 + it / 4 * 300, it % 4 * 270 + 270, 550 + it / 4 * 300)) }
                phone.show(Page(FakePhone.HOME, "applications", keys = icons + if (bar == Bar.DRAWER) listOf(plate()) else emptyList(), fields = if (bar == Bar.FIELD) listOf(query(Rect(60, 2130, 1020, 2270))) else emptyList()))
            }
        }
    }

    // --- Spotify ---

    private val albums = mutableListOf<String>()
    /** Où se trouve l'album : à l'accueil de Spotify, dans la bibliothèque, ou seulement en le cherchant. */
    private var where = "accueil"
    private fun tabs() = listOf<Pair<String, () -> Unit>>("Accueil" to ::spotify, "Rechercher" to ::explore, "Bibliothèque" to ::library).mapIndexed { i, (label, open) -> Key(label, Rect(i * 360, 2110, i * 360 + 360, 2340), kind = "android.view.ViewGroup") { phone.later(500) { open() } } }
    private fun destin(at: String) = if (where == at) listOf(Line("Destin", "Album · Ninho") { albums += "Destin" }) else emptyList()
    private fun spotify(): Unit = phone.show(Page(SPOTIFY, "accueil Spotify", List(3) { Line("Mix $it", "Ninho", height = 300) } + destin("accueil") + List(30) { Line("Conseil $it", "Playlist", height = 400) }, tabs()))
    private fun library(): Unit = phone.show(Page(SPOTIFY, "bibliothèque", List(12) { Line("Playlist $it", "Playlist · Moi") } + destin("bibliothèque") + List(6) { Line("Ancienne playlist $it", "Playlist · Moi") }, tabs()))
    private fun explore(): Unit = phone.show(Page(SPOTIFY, "explorer", keys = listOf(Key("Que souhaitez-vous écouter ?", Rect(40, 220, 1040, 340)) { phone.later(400) { ask() } }) + List(6) { Key("Genre $it", Rect(it % 2 * 540, 400 + it / 2 * 300, it % 2 * 540 + 500, 680 + it / 2 * 300)) } + tabs()))
    /** Un album presque pareil, dans les résultats. */
    private var alike: String? = "Destinée"
    private fun ask() {
        val field = Field("Que souhaitez-vous écouter ?", Rect(40, 60, 1040, 180), id = "query") { asked ->
            val close = alike?.let { listOf(Line(it, "Album · Guy Marchand") { albums += it }) }.orEmpty()
            phone.later(700) { phone.show(Page(SPOTIFY, "résultats", listOf(Line("Destin", "Titre · Jul") { albums += "mauvais titre" }) + close + (if (normalize(asked).startsWith("destin")) destin("recherche") else emptyList()) + List(5) { Line("Résultat $it", "Titre · Inconnu") }, tabs())) }
        }.apply { focused = true }
        phone.show(Page(SPOTIFY, "recherche Spotify", fields = listOf(field), keys = listOf(Key("Annuler", Rect(900, 60, 1080, 180)))))
    }

    // --- Une messagerie ---

    private val filter = Field("Rechercher", Rect(40, 220, 1040, 340), id = "filter", stays = true)
    private val entry = Field("Message", Rect(0, 2100, 850, 2250), id = "entry", stays = true)
    private var loading = 2_500L
    private fun chats(): Unit = phone.show(Page(CHAT, "discussions", listOf("Karim", "Inès", "Maman").map { name -> Line(name, "Vu") { phone.later(loading) { chat(name) } } }, fields = listOf(filter), top = 400))
    private fun chat(name: String): Unit = phone.show(Page(CHAT, name, List(4) { Line("Salut $it", "Hier", clickable = false) }, listOf(Key("Retour", Rect(0, 80, 150, 200))), fields = listOf(entry)))

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        phone.install("Spotify", SPOTIFY) { phone.later(2_000) { spotify() } }
        phone.install("Messages", CHAT) { phone.later(1_000) { chats() } }
        phone.extras = { if (bar == Bar.HOME) listOf(plate()) else emptyList() }
        phone.homeSwiped = ::swiped
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.goHome(); phone.run(100)
    }

    @After fun stop() {
        controller.destroy(); phone.release()
        Routines(app).apply { all.forEach(::remove) }; Memory(app).clear(); Chat.clear()
        app.getSharedPreferences("jarvis", 0).edit().clear().commit()
    }

    private fun say(text: String, ms: Long = 90_000): String {
        controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2)
        phone.run(ms) { JarvisState.phase.value.let { it == Phase.SPEAKING || it == Phase.WAITING } && JarvisState.answer.value.isNotEmpty() || JarvisState.phase.value == Phase.WAITING }
        return JarvisState.answer.value.also { phone.run(300) }
    }
    private fun clear() { phone.pressed.clear(); phone.slides.clear(); searched.clear(); albums.clear() }
    private fun other(): Unit = phone.show(Page("com.jeu", "un jeu", keys = listOf(Key("Jouer", Rect(100, 900, 980, 1100)), Key("Réglages", Rect(100, 1200, 980, 1400)), Key("Scores", Rect(100, 1500, 980, 1700)))))
    private val story get() = "« ${JarvisState.answer.value} » touché ${phone.pressed} glissé ${phone.slides} vu ${phone.shown.map { it.first }} dit ${Chat.lines.value.map { it.text }}"

    // --- Sa routine ---

    @Test fun `en bien bien ouvre Spotify et choisit l'album`() {
        val answer = say("lorsque je dis en bien bien, il part sur la barre recherchée, écrit Spotify, rentre et choisit l'album Destin")
        assertTrue(answer, answer.startsWith("D'accord. Quand tu diras « en bien bien »"))
        for (from in listOf(phone::goHome, ::other, ::chats)) {
            from(); phone.run(100); clear()
            assertEquals("C'est fait.", say("en bien bien"))
            assertEquals(story, listOf("Destin"), albums)
            assertEquals("il ouvre Spotify directement", listOf("Destin"), phone.touched)
        }
    }

    @Test fun `la lecon donnee avec la version d'avant marche sans la refaire`() {
        for (orders in listOf("écris « Spotify »\nclique sur « Spotify »\nclique sur « Destin »", "écris « Spo »\nclique sur « Spotify »\nclique sur « Destin »", "écris « Spotify »\nappuie sur entrée\nclique sur « Destin »")) {
            Routines(app).add("en bien bien", orders, shown = true)
            phone.goHome(); phone.run(100); clear()
            assertEquals(orders, "C'est fait.", say("en bien bien")); assertEquals(story, listOf("Destin"), albums)
        }
    }

    @Test fun `le meme ordre sans routine, et aussi depuis une application sans recherche`() {
        for (from in listOf(phone::goHome, ::other)) {
            from(); phone.run(100); clear()
            say("va sur la barre de recherche, écris Spotify, rentre et choisis l'album Destin"); assertEquals(story, listOf("Destin"), albums)
        }
    }

    // --- L'album n'est pas sous les yeux ---

    private fun routine(orders: String = "va sur la barre de recherche, écris Spotify, rentre et choisis l'album Destin") {
        Paths(app).clear()
        Routines(app).add("en bien bien", orders)
    }
    /** Dit la phrase depuis l'écran d'accueil. Renvoie la réponse, et le temps que ça a pris. */
    private fun again(): Pair<String, Long> {
        phone.goHome(); phone.run(100); clear()
        val start = SystemClock.uptimeMillis()
        return say("en bien bien") to SystemClock.uptimeMillis() - start
    }

    @Test fun `il va chercher l'album dans la bibliotheque, et la fois d'apres il y va tout droit`() {
        where = "bibliothèque"; routine()
        val (_, first) = again(); assertEquals(story, listOf("Destin"), albums)
        val (_, second) = again(); assertEquals(story, listOf("Destin"), albums)
        assertEquals(story, listOf("Bibliothèque", "Destin"), phone.touched)
        assertTrue("$first puis $second ms", second < first - 1_000 && second < 4_500)
        // S'il est de nouveau à l'accueil de Spotify, il le voit au passage.
        where = "accueil"; again(); assertEquals(story, listOf("Destin"), phone.touched)
    }

    @Test fun `sinon avec la recherche de Spotify, sans confondre avec le titre du meme nom`() {
        where = "recherche"; routine()
        val (_, first) = again(); assertEquals(story, listOf("Destin"), albums)
        val (_, second) = again(); assertEquals(story, listOf("Destin"), albums)
        assertEquals(story, listOf("Rechercher", "Que souhaitez-vous écouter ?", "⏎", "Destin"), phone.touched)
        assertTrue("$first puis $second ms", second < first - 2_000 && second < 6_000)
        // Il a changé de place : la recherche ne donne plus rien, alors il regarde dans la bibliothèque.
        where = "bibliothèque"; alike = null; again(); assertEquals(story, listOf("Destin"), albums)
    }

    @Test fun `l'album n'est nulle part`() {
        where = "nulle part"; alike = null; routine()
        assertEquals("Je ne vois pas « album Destin », même en le cherchant dans Spotify.", again().first); assertEquals(story, emptyList<String>(), albums)
    }

    @Test fun `un nom proche, il demande une fois et s'en souvient`() {
        where = "nulle part"; alike = "Festin"; routine()
        phone.goHome(); phone.run(100); clear()
        controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, "en bien bien")).startCommand(0, 2)
        phone.run(60_000) { JarvisState.question.value != null }
        assertTrue(story, JarvisState.question.value != null)
        assertEquals("Je ne vois pas « album Destin ». Tu veux dire « Festin » ?", JarvisState.question.value)
        controller.withIntent(Intent().setAction(JarvisService.ACTION_YES)).startCommand(0, 3); phone.run(1_500)
        assertEquals(story, listOf("Festin"), albums)
        again(); assertEquals("sans redemander : $story", listOf("Festin"), albums)
    }

    @Test fun `un album et son artiste, une playlist, ou un ordre dit dans Spotify`() {
        where = "recherche"
        for (order in listOf("choisis l'album Destin de Ninho", "ouvre l'album Destin", "clique sur l'album Destin")) {
            Paths(app).clear(); spotify(); phone.run(100); clear()
            say(order); assertEquals("$order : $story", listOf("Destin"), albums)
        }
        Paths(app).clear(); phone.goHome(); phone.run(100); clear()
        say("ouvre l'album Destin sur Spotify"); assertEquals(story, listOf("Destin"), albums)
        // Spotify s'est rouvert sur une page sans onglets : il repart de la première.
        Paths(app).clear(); clear()
        phone.show(Page(SPOTIFY, "lecture", keys = listOf(Key("Pause", Rect(400, 1800, 680, 2000)), Key("Réduire", Rect(0, 80, 150, 200)), Key("Partager", Rect(900, 80, 1080, 200))))); phone.run(100)
        say("choisis l'album Destin"); assertEquals(story, listOf("Destin"), albums)
    }

    @Test fun `il montre une fois comment faire avec la barre`() {
        fun send(action: String, text: String? = null) { controller.withIntent(Intent().setAction(action).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2) }
        fun touch(label: String, then: String) { phone.touch(label); assertTrue("$label $story", phone.run(10_000) { phone.page.name == then }); phone.run(900) }
        Paths(app).clear()
        say("regarde-moi faire quand je dis en bien bien"); phone.run(1_000)
        touch("Rechercher", "recherche du téléphone")
        phone.type("Spotify"); phone.run(700)
        touch("Spotify", "accueil Spotify")
        phone.touch("Destin"); phone.run(1_500); assertEquals(listOf("Destin"), albums)
        send(JarvisService.ACTION_SHOWN); phone.run(2_000)
        assertEquals(listOf("va sur la barre de recherche du téléphone", "écris « Spotify »", "clique sur « Spotify »", "clique sur « Destin »"), Routines(app).find("en bien bien")?.orders?.lines())
        val (answer, time) = again()
        assertEquals("C'est fait.", answer); assertEquals(story, listOf("Destin"), phone.touched); assertTrue("$time ms", time < 3_500)
        // L'accueil de Spotify a changé : il sait que c'était un album.
        where = "recherche"; again(); assertEquals(story, listOf("Destin"), albums)
    }

    // --- La vraie barre, quand il ne s'agit pas d'ouvrir une application ---

    @Test fun `la barre du telephone, ou qu'elle soit`() {
        for (place in Bar.entries) for (from in listOf(phone::goHome, ::other)) {
            bar = place
            app.getSharedPreferences("jarvis", 0).edit().clear().commit()
            val packages = shadowOf(app.packageManager)
            val searcher = ComponentName(FINDER, "$FINDER.Main")
            if (place == Bar.NONE) {
                packages.addActivityIfNotPresent(searcher)
                packages.addIntentFilterForActivity(searcher, IntentFilter(SearchManager.INTENT_ACTION_GLOBAL_SEARCH).apply { addCategory(Intent.CATEGORY_DEFAULT) })
                phone.intents[SearchManager.INTENT_ACTION_GLOBAL_SEARCH] = { phone.later(700) { finder() } }
                phone.apps[FINDER] = { phone.later(700) { finder() } }
            }
            from(); phone.run(100); clear()
            say("va sur la barre de recherche, écris recette de crêpes, valide")
            assertEquals("$place : $story", listOf("recette de crêpes"), searched)
            from(); phone.run(100); clear()
            say("cherche des baskets dans la barre de recherche du téléphone")
            assertEquals("$place : $story", listOf("baskets"), searched)
        }
    }

    @Test fun `il se souvient de l'endroit ou elle est`() {
        bar = Bar.DRAWER; phone.goHome(); phone.run(100)
        say("va sur la barre de recherche, écris recette de crêpes, valide")
        assertEquals("la page d'à côté, puis les applications $story", listOf(Direction.LEFT, Direction.UP), phone.slides)
        other(); phone.run(100); clear()
        say("va sur la barre de recherche, écris recette de gaufres, valide")
        assertEquals(listOf(Direction.UP), phone.slides); assertEquals(listOf("recette de gaufres"), searched)
        // La barre a changé de place : il la cherche de nouveau partout.
        bar = Bar.HOME; other(); phone.run(100); clear()
        say("va sur la barre de recherche, écris tarte aux pommes, valide"); assertEquals(story, listOf("tarte aux pommes"), searched)
    }

    @Test fun `apres accueil, il attend que l'ecran d'accueil soit la`() {
        phone.homing = 700; bar = Bar.NEXT
        for (orders in listOf("retourne à l'accueil et glisse à gauche", "retourne à l'accueil, glisse à gauche et clique sur Horloge")) {
            var lost = 0
            phone.show(Page("com.jeu", "un jeu", keys = listOf(Key("Horloge", Rect(100, 900, 980, 1100)) { lost++ }, Key("Scores", Rect(100, 1500, 980, 1700))), swiped = { lost++ })); phone.run(100); clear()
            say(orders); phone.run(1_000)
            assertEquals("$orders : $story", "page 2", phone.page.name); assertEquals("aucun geste dans l'application d'avant", 0, lost)
        }
    }

    @Test fun `un contact trouve avec la barre`() {
        say("va sur la barre de recherche, écris Karim, clique sur Karim Benali")
        assertEquals(story, "fiche de Karim", phone.page.name)
    }

    @Test fun `dans une application, c'est sa recherche a elle`() {
        spotify(); phone.run(100); clear()
        where = "recherche"
        say("va sur la barre de recherche, écris Destin, valide"); phone.run(1_000)
        assertEquals(story, "résultats", phone.page.name)
        phone.goHome(); phone.run(100); clear()
        say("ouvre Spotify, va sur la barre de recherche, écris Destin, valide"); phone.run(1_000)
        assertEquals(story, "résultats", phone.page.name)
    }

    // --- « Écris » attend la zone de texte ---

    @Test fun `ecris attend que la conversation arrive`() {
        say("ouvre Messages, clique sur Karim, écris coucou")
        assertEquals(story, "coucou", entry.text); assertEquals("pas dans la recherche", "", filter.text)
    }

    @Test fun `ecris ne se trompe pas de zone quand une autre etait active`() {
        chats(); filter.focused = true; phone.draw(); phone.run(100)
        say("clique sur Karim et écris coucou")
        assertEquals(story, "coucou", entry.text); assertEquals("", filter.text)
    }

    @Test fun `ecris tout de suite quand la zone est deja la`() {
        chat("Karim"); entry.focused = true; phone.draw(); phone.run(100)
        val start = SystemClock.uptimeMillis()
        say("écris coucou"); assertEquals("coucou", entry.text)
        assertTrue("${SystemClock.uptimeMillis() - start} ms", SystemClock.uptimeMillis() - start < 900)
        // Il vient de toucher la zone lui-même : la page n'a pas changé, mais le clavier est là.
        entry.text = ""; entry.focused = false; phone.draw(); phone.run(100)
        say("clique sur message et écris salut"); assertEquals("salut", entry.text)
    }

    @Test fun `un faux champ s'ouvre d'abord`() {
        val comment = Field("Ajouter un commentaire", Rect(0, 1300, 900, 1450), id = "comment").apply { focused = true }
        phone.show(Page("com.video", "vidéo", keys = listOf(Key("J'aime", Rect(900, 900, 1080, 1100)), Key("Partager", Rect(900, 1100, 1080, 1300)), Key("Ajouter un commentaire…", Rect(0, 2100, 900, 2250)) { phone.later(500) { phone.show(Page("com.video", "commentaires", fields = listOf(comment))) } }))); phone.run(100)
        say("écris trop drôle"); assertEquals(story, "trop drôle", comment.text)
    }

    @Test fun `rien ou ecrire, il le dit vite, et jamais dans un mot de passe`() {
        other(); phone.run(100)
        val start = SystemClock.uptimeMillis()
        assertEquals("Je ne vois pas de champ où écrire. Touche d'abord la zone de texte.", say("écris coucou"))
        assertTrue("${SystemClock.uptimeMillis() - start} ms", SystemClock.uptimeMillis() - start < 3_500); assertEquals(emptyList<String>(), phone.touched)
        val secret = Field("Mot de passe", Rect(100, 600, 980, 720), id = "secret", password = true).apply { focused = true }
        phone.show(Page(CHAT, "compte", keys = listOf(Key("Se connecter", Rect(100, 1000, 980, 1150))), fields = listOf(secret))); phone.run(100)
        say("écris coucou"); assertEquals("", secret.text)
    }

    private companion object {
        const val SPOTIFY = "com.spotify.music"
        const val CHAT = "com.messages"
        const val FINDER = "com.samsung.android.app.galaxyfinder"
    }
}
