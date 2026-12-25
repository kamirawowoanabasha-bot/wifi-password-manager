package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.media.AudioManager
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.JarvisState.Phase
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
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Attendre que la page charge, appuyer dès que le bouton est là, compter et faire défiler : sur une application de musique imitée, et lente. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class FinderTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var controller: ServiceController<JarvisService>

    private val songs = List(40) { i -> if (i == 23) "Bottega" else listOf("Jefe", "Laboratoire", "Tikita", "Paris", "Location", "Alpha", "Meuda", "Pyramide", "Saiyan", "Petrouchka")[i % 10] + " ${i + 1}" }
    private val artists = listOf("Ninho", "Jul", "Werenoi", "Gazo")
    /** Le temps que met chaque page à arriver. */
    private var opening = 5_000L
    private var loading = 1_500L

    private val player: Key = Key("", Rect(0, 1950, 1080, 2110), id = "now_playing_bar", inside = listOf(Key("Bottega", Rect(150, 1960, 700, 2100), clickable = false), Key("Lecture", Rect(900, 1960, 1060, 2100)))) { phone.show(Page(SPOTIFY, "lecteur")) }
    private fun tabs(): List<Key> = listOf<Pair<String, () -> Unit>>("Accueil" to ::home, "Rechercher" to ::home, "Bibliothèque" to { libraryTab() }).mapIndexed { i, (label, open) -> Key(label, Rect(i * 360, 2110, i * 360 + 360, 2340), kind = "android.view.ViewGroup") { phone.later(300) { open() } } }
    private fun screen(name: String, lines: List<Line>, vararg keys: Key): Page = Page(SPOTIFY, name, lines, keys.toList() + player + tabs())

    private fun home(): Unit = phone.show(screen("accueil Spotify", List(5) { Line("Mix $it", height = 700, clickable = false) }))
    private fun library() {
        phone.show(screen("chargement", emptyList()))
        phone.later(loading) { phone.show(screen("bibliothèque", listOf(Line("Titres likés", "Playlist · 230 titres")) + List(14) { Line("Playlist numéro $it", "Playlist · Moi") } + Line("Akimbo", "Playlist · Moi") { playlist() } + Line("Ajouter des artistes", id = "row_root"))) }
    }
    private fun playlist() {
        phone.later(300) { phone.show(screen("chargement", emptyList(), back())) }
        phone.later(300 + loading) {
            phone.show(screen("Akimbo", listOf(Line("Akimbo", "40 titres", height = 900, clickable = false, id = null), Line("Ajouter à cette playlist")) + songs.mapIndexed { i, title -> Line(title, artists[i % 4], menu = true) { played += title } } + listOf(Line("Titres recommandés", height = 200, clickable = false, id = null), Line("Djomb", "Bosh"), Line("Ohlala", "Bigflo")), back()))
        }
    }
    private fun back(): Key = Key("Retour", Rect(0, 80, 150, 200)) { library() }
    private val played = mutableListOf<String>()
    /** Ce que fait l'onglet Bibliothèque. */
    private var libraryTab: () -> Unit = { library() }

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        // Déjà ouverte, une application revient telle quelle.
        phone.install("Spotify", SPOTIFY) { if (phone.page.pkg != SPOTIFY) phone.later(opening) { home() } }
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    @After fun stop() {
        controller.destroy(); phone.release()
        Routines(app).apply { all.forEach(::remove) }; Memory(app).clear(); Chat.clear()
    }

    /** Dit une phrase, et laisse Jarvis la mener au bout. Renvoie ce qu'il répond. */
    private fun say(text: String, ms: Long = 90_000): String {
        controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2)
        phone.run(ms) { JarvisState.phase.value.let { it == Phase.SPEAKING || it == Phase.WAITING } && JarvisState.answer.value.isNotEmpty() || JarvisState.phase.value == Phase.WAITING }
        return JarvisState.answer.value.also { phone.run(300) }
    }

    @Test fun `sa routine attend Spotify, puis trouve le son sans rien rater`() {
        Routines(app).add("bébé fais-moi plaisir", "mets le volume à 80, ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega")
        val answer = say("bébé, fais-moi plaisir")
        assertEquals("$answer\n${phone.pressed}", listOf("Bottega"), played)
        assertEquals("ni la barre du bas, ni un autre bouton", listOf("Bibliothèque", "Akimbo", "Bottega"), phone.touched)
        assertEquals(12, app.getSystemService(AudioManager::class.java).getStreamVolume(AudioManager.STREAM_MUSIC))
        assertTrue("il appuie dès qu'il voit le bouton : ${phone.time("Bibliothèque") - phone.arrival("accueil Spotify")} ms", phone.time("Bibliothèque") - phone.arrival("accueil Spotify") <= 250)
    }

    /** Spotify est déjà ouvert sur la playlist. */
    private fun onPlaylist() { playlist(); phone.run(3_000); phone.pressed.clear() }

    @Test fun `le troisieme son, avec ou sans le chemin`() {
        onPlaylist()
        say("clique sur le troisième son"); assertEquals("sans compter « Ajouter à cette playlist »", "Tikita 3", played.last())
        home(); phone.run(100)
        say("ouvre le deuxième son de ma bibliothèque Spotify"); assertEquals("Playlist numéro 0", phone.touched.last())
        say("rentre sur Spotify et va dans la bibliothèque, clique sur le quatrième son"); assertEquals("Playlist numéro 2", phone.touched.last())
        say("mets le cinquième son de ma playlist Akimbo"); assertEquals("Location 5", played.last())
        assertTrue("il dit lequel il a choisi", Chat.lines.value.any { it.who == Chat.Who.STEP && it.text == "5e son : Location 5" })
    }

    @Test fun `au-dela de l'ecran, il compte en faisant defiler`() {
        onPlaylist()
        say("clique sur le vingtième son"); assertEquals(songs[19], played.last())
        onPlaylist()
        say("lance le dernier son"); assertEquals("pas un titre recommandé", songs.last(), played.last())
        onPlaylist()
        say("clique sur l'avant-dernier son"); assertEquals(songs[38], played.last())
        onPlaylist()
        say("clique sur le deuxième son de Jul"); assertEquals(songs[5], played.last())
        onPlaylist()
        assertEquals("Je n'en vois que 40 ici.", say("clique sur le son numéro 300"))
    }

    @Test fun `mets le son Bottega le cherche d'abord dans la liste`() {
        onPlaylist()
        say("mets le son Bottega"); assertEquals(listOf("Bottega"), played)
    }

    @Test fun `va a la bibliotheque n'est pas un trajet`() {
        home(); phone.run(100)
        say("va à la bibliothèque"); assertEquals(listOf("Bibliothèque"), phone.touched)
        phone.run(3_000); home(); phone.run(100)
        say("va dans la bibliothèque"); assertEquals(listOf("Bibliothèque", "Bibliothèque"), phone.touched)
    }

    @Test fun `Spotify s'est rouvert sur une autre page, avec une pub par-dessus`() {
        // L'onglet Bibliothèque rouvre la playlist où l'on était resté : Akimbo n'y est pas.
        var stale = true
        val other: () -> Unit = { phone.show(screen("autre playlist", List(60) { Line("Rap $it", "Inconnu") }, Key("Retour", Rect(0, 80, 150, 200)) { library() })) }
        phone.apps[SPOTIFY] = { phone.later(3_000) {
            phone.show(Page(SPOTIFY, "pub", keys = listOf(Key("Essaie Premium", Rect(100, 900, 980, 1100)), Key("Non merci", Rect(100, 1200, 980, 1300)) { phone.later(300) { home() } })))
        } }
        phone.back = { if (phone.page.name == "autre playlist") library() }
        libraryTab = { if (stale) { stale = false; other() } else library() }
        val answer = say("ouvre Spotify, clique sur bibliothèque et clique sur Akimbo")
        assertEquals("$answer ${phone.pressed}", listOf("Non merci", "Bibliothèque", "Akimbo"), phone.touched)
    }

    @Test fun `un appui perdu est refait`() {
        var ready = false
        phone.apps[SPOTIFY] = { phone.later(2_000) { home(); phone.later(1_200) { ready = true } } }
        libraryTab = { if (ready) library() }
        say("ouvre Spotify, clique sur bibliothèque et clique sur Akimbo")
        assertEquals("Akimbo", phone.touched.last()); assertEquals(2, phone.touched.count { it == "Bibliothèque" })
    }

    @Test fun `une page tres lente, puis un nom qui n'existe pas`() {
        opening = 9_000; loading = 7_000
        say("ouvre Spotify, clique sur bibliothèque et clique sur Akimbo"); assertEquals(listOf("Bibliothèque", "Akimbo"), phone.touched)
        opening = 1_000; loading = 500; phone.show(Page("com.sec.android.app.launcher", "accueil"))
        val answer = say("ouvre Spotify, clique sur bibliothèque et clique sur Zanzibar")
        assertEquals("Je ne vois pas « Zanzibar », même en faisant défiler.", answer)
        assertFalse("Zanzibar" in phone.touched)
    }

    @Test fun `un episode ne se confond pas avec un autre`() {
        phone.show(Page("com.netflix.mediaclient", "série", List(30) { i -> FakePhone.Line("Épisode ${i + 1}", "45 min") })); phone.run(300)
        for (i in listOf(11, 1, 21, 2)) { phone.pressed.clear(); say("clique sur l'épisode $i"); assertEquals(listOf("Épisode $i"), phone.touched) }
    }

    @Test fun `une application bloquee ne recoit pas deux fois le meme appui`() {
        home(); phone.run(100); phone.stuck = true
        say("clique sur bibliothèque"); phone.run(2_000)
        assertFalse(phone.stuck); assertEquals(listOf("Bibliothèque"), phone.touched)
    }

    @Test fun `sa routine ne perd pas patience devant une page vide`() {
        // Le réseau est lent : la page reste blanche six secondes. L'application n'est pas perdue pour autant.
        opening = 8_500; loading = 6_000
        Routines(app).add("bébé fais-moi plaisir", "ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega")
        say("bébé, fais-moi plaisir")
        assertEquals(listOf("Bibliothèque", "Akimbo", "Bottega"), phone.touched); assertEquals(listOf("Bottega"), played)
        assertFalse("il n'a pas repris du début", Chat.lines.value.any { "depuis le début" in it.text })
    }

    @Test fun `un telephone qui rame ne lui fait pas perdre patience`() {
        // Chaque regard à l'écran prend trois secondes, et l'application est lente aussi.
        opening = 12_000; loading = 15_000
        Routines(app).add("ma musique", "ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega")
        var at = -1L
        PhoneControlService.now = {
            if (SystemClock.uptimeMillis() != at) ShadowSystemClock.advanceBy(Duration.ofSeconds(3))
            SystemClock.uptimeMillis().also { at = it }
        }
        say("ma musique", 900_000)
        assertEquals("${phone.pressed} ${phone.shown} ${Chat.lines.value.map { it.text }}", listOf("Bottega"), played)
        assertFalse("il n'a pas repris du début", Chat.lines.value.any { "depuis le début" in it.text })
    }

    companion object { const val SPOTIFY = "com.spotify.music" }
}
