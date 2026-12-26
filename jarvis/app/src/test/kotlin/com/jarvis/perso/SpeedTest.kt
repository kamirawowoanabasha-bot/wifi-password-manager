package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.FakePhone.Field
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page
import com.jarvis.perso.JarvisState.Phase
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** Une routine ne doit pas attendre pour rien : ce que Jarvis ajoute au temps que prennent les applications, la première fois puis la deuxième. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class SpeedTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var controller: ServiceController<JarvisService>
    private var over = false

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    @After fun stop() { controller.destroy(); phone.release(); Routines(app).apply { all.forEach(::remove) }; Chat.clear() }

    /** Fait deux fois la routine. [apps] : le temps que prennent les applications. [most] : ce que Jarvis peut y ajouter, la première fois puis la deuxième. */
    private fun routine(orders: String, apps: Long, most: Pair<Long, Long>, shown: Boolean = false, reset: () -> Unit = {}, done: () -> Boolean = { over }) {
        Paths(app).clear()
        Routines(app).add("ma routine", orders, shown)
        for (limit in most.toList()) {
            over = false; reset(); phone.goHome(); phone.run(400); phone.pressed.clear(); JarvisState.answer.value = ""
            val start = SystemClock.uptimeMillis()
            controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, "ma routine")).startCommand(0, 2)
            val finished = phone.run(40_000, done)
            val own = SystemClock.uptimeMillis() - start - apps
            val story = "$own ms au lieu de $limit : ${phone.pressed.map { (name, at) -> "$name ${at - start}" }} « ${JarvisState.answer.value} »"
            assertTrue(story, finished && own <= limit)
            phone.run(3_000)
        }
    }

    private fun tabs(vararg names: Pair<String, () -> Unit>) = names.toList().mapIndexed { i, (label, open) -> Key(label, Rect(i * 360, 2110, i * 360 + 360, 2340), kind = "android.view.ViewGroup") { phone.later(100, open) } }

    /** « Bottega » est le [at]e son de la playlist. */
    private fun music(at: Int) {
        lateinit var library: () -> Page
        fun page(title: String, lines: List<Line>): Page = Page("com.spotify.music", title, lines, tabs("Accueil" to {}, "Bibliothèque" to { phone.later(PAGE) { phone.show(library()) } }))
        phone.install("Spotify", "com.spotify.music") { phone.later(OPEN) { phone.show(page("accueil", List(5) { Line("Mix $it", height = 700, clickable = false) })) } }
        library = { page("bibliothèque", listOf(Line("Titres likés", "Playlist")) + Line("Akimbo", "Playlist · Moi") { phone.later(100 + PAGE) { phone.show(page("Akimbo", List(40) { i -> Line(if (i == at) "Bottega" else "Son $i", "Ninho") { if (i == at) over = true } })) } } + List(12) { Line("Playlist $it", "Playlist · Moi") }) }
    }

    @Test fun `trois boutons de suite`() {
        music(5)
        val apps = OPEN + 2 * (100 + PAGE)
        routine("ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega", apps, 600L to 600L)
        routine("ouvre « Spotify »\nclique sur « Bibliothèque »\nclique sur « Akimbo »\nclique sur « Bottega »", apps, 600L to 600L, shown = true)
    }

    @Test fun `un son plus bas, il y va plus vite la deuxieme fois`() {
        music(23)
        routine("ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le son Bottega", OPEN + 2 * (100 + PAGE), 2_600L to 1_900L)
        routine("ouvre Spotify, clique sur bibliothèque, clique sur Akimbo, clique sur le 24e son", OPEN + 2 * (100 + PAGE), 2_600L to 2_600L)
    }

    @Test fun `des videos qui ne s'arretent jamais de bouger`() {
        var frame = 0
        var reels = 0
        fun reel(): Page = Page("com.tiktok", "vidéo $reels", keys = listOf(Key("J'aime · ${reels * 7 + 3}", Rect(900, 900, 1080, 1100)), Key("Commentaires · ${reels * 3 + 1}", Rect(900, 1100, 1080, 1300)), Key("Auteur $reels", Rect(50, 1600, 800, 1700)), Key("paroles qui défilent $frame", Rect(50, 1700, 800, 1800), clickable = false), Key("Accueil", Rect(0, 2110, 300, 2340)), Key("Profil", Rect(700, 2110, 1080, 2340))), swiped = { reels++; phone.later(250) { phone.show(reel()) } })
        fun tick() { if (phone.page.pkg == "com.tiktok") { frame++; phone.show(reel()) }; phone.later(100) { tick() } }
        var ticking = false
        phone.install("TikTok", "com.tiktok") { phone.later(OPEN) { phone.show(reel()); if (!ticking) { ticking = true; tick() } } }
        phone.install("Snapchat", "com.snap") { phone.later(OPEN) { if (reels == 3) over = true; phone.show(Page("com.snap", "snap", keys = listOf("Discussions", "Caméra", "Stories").mapIndexed { i, name -> Key(name, Rect(i * 360, 2110, i * 360 + 360, 2340)) })) } }
        // Le doigt met 220 ms à glisser, et la vidéo suivante 250 ms à arriver.
        val apps = 2 * OPEN + 3 * 470
        routine("ouvre TikTok, scrolle trois fois, ouvre Snapchat", apps, 1_500L to 1_500L, reset = { reels = 0 })
        routine("ouvre « TikTok »\nvidéo suivante\nvidéo suivante\nvidéo suivante\nouvre « Snapchat »", apps, 1_500L to 1_500L, shown = true, reset = { reels = 0 })
    }

    @Test fun `des interrupteurs sur la meme page`() {
        val on = mutableSetOf<String>()
        fun page(): Page = Page("com.android.settings", "réglages", listOf("Mode sombre", "Économie de batterie", "Ne pas déranger", "Rotation automatique", "Lumière bleue").map { name -> Line(name, "Réglage", on = { name in on }) { if (!on.add(name)) on.remove(name); phone.later(60) { phone.draw() } } } + List(4) { Line("Autre page $it", "Détails") })
        phone.install("Paramètres", "com.android.settings") { phone.later(OPEN) { phone.show(page()) } }
        routine("ouvre « Paramètres »\ncoche « Mode sombre »\ncoche « Économie de batterie »\ncoche « Ne pas déranger »\ncoche « Lumière bleue »", OPEN, 700L to 700L, reset = { on.clear() }) { on.size == 4 }
    }

    @Test fun `des boutons sur la meme page`() {
        val done = mutableListOf<String>()
        phone.install("Instagram", "com.insta") { phone.later(OPEN) { phone.show(Page("com.insta", "publication", listOf(Line("Une photo", "de Karim", height = 900)), listOf("J'aime", "Enregistrer", "Suivre", "Activer le son").mapIndexed { i, name -> Key(name, Rect(i * 270, 1960, i * 270 + 270, 2100)) { done += name } })) } }
        // La première fois, il ne sait pas encore que ces boutons ne changent pas la page.
        routine("ouvre Instagram, clique sur j'aime, clique sur enregistrer, clique sur suivre, clique sur activer le son", OPEN, 3_600L to 1_400L, reset = { done.clear() }) { done.size == 4 }
    }

    @Test fun `une recherche, puis le premier resultat`() {
        fun results() = Page("com.vinted", "résultats", List(12) { Line("Baskets $it", "Taille 42", "25 euros", height = 400) { over = true } })
        fun search() = Page("com.vinted", "recherche", fields = listOf(Field("Rechercher un article", Rect(100, 80, 1000, 220)) { phone.later(PAGE) { phone.show(results()) } }), keys = listOf("Femmes", "Hommes", "Enfants").mapIndexed { i, name -> Key(name, Rect(0, 500 + i * 200, 1080, 700 + i * 200)) })
        phone.install("Vinted", "com.vinted") { phone.later(OPEN) { phone.show(Page("com.vinted", "accueil", List(8) { Line("Annonce $it", "10 euros", height = 400) }, tabs("Accueil" to {}, "Rechercher" to { phone.show(search()) }))) } }
        routine("ouvre Vinted, cherche des baskets noires, clique sur le premier résultat", OPEN + 100 + PAGE, 1_700L to 1_700L)
    }

    @Test fun `un message apres avoir ouvert la conversation`() {
        fun chat() = Page("com.discord", "général", List(6) { Line("Message $it", "Karim", height = 200) }, fields = listOf(Field("Envoyer un message", Rect(100, 2000, 900, 2150)) { over = true }), keys = listOf(Key("Retour", Rect(0, 80, 150, 200))), bottom = 1900)
        phone.install("Discord", "com.discord") { phone.later(OPEN) { phone.show(Page("com.discord", "salons", List(6) { Line(if (it == 2) "général" else "salon $it", "texte") { phone.later(100 + PAGE) { phone.show(chat()) } } })) } }
        routine("ouvre « Discord »\nclique sur « général »\nécris « bonjour tout le monde »\nappuie sur entrée", OPEN + 100 + PAGE, 1_000L to 1_000L)
    }

    @Test fun `trois applications`() {
        for ((label, id) in listOf("Spotify" to "a.a", "Discord" to "b.b", "Snapchat" to "c.c")) phone.install(label, id) { phone.later(OPEN) { phone.show(Page(id, label, List(6) { Line("$label $it", "détail", height = 250) })); if (id == "c.c") over = true } }
        routine("ouvre Spotify, ouvre Discord, ouvre Snapchat", 3 * OPEN, 1_000L to 1_000L)
    }

    private companion object {
        /** Ce que met une application à s'ouvrir, et une page à arriver. */
        const val OPEN = 2_000L
        const val PAGE = 600L
    }
}
