package com.jarvis.perso

import android.Manifest
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.JarvisState.Phase
import com.jarvis.perso.core.Box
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

/** Le son en cours : l'ouvrir en grand, montrer ses paroles, appuyer sur l'une d'elles. Ce qui est caché derrière la barre du bas ne doit jamais répondre à sa place. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp-xxhdpi")
class PlayerTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private lateinit var phone: FakePhone
    private lateinit var spotify: FakeSpotify
    private lateinit var controller: ServiceController<JarvisService>
    private val realReader = Reader.read
    private val realGemini = JarvisService.newGemini
    /** Ce que fait l'IA imitée, et ce qui l'a arrêtée. */
    private var ai: suspend Robot.(String) -> String = { error("L'IA n'avait rien à faire là.") }
    private var broken: Throwable? = null
    /** Combien de fois il a lu une image de l'écran. */
    private var reads = 0

    @Before fun start() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        JarvisService.micEnabled = false
        Settings(app).apiKey = null
        Chat.open(app); Chat.clear()
        phone = FakePhone(app)
        spotify = FakeSpotify(phone)
        // Lue sur une image, une phrase perd parfois un accent ou une lettre.
        Reader.read = { reads++; phone.written().map { (text, box) -> Reader.Print(text.replace('é', if (reads % 2 == 0) 'e' else 'é').replace("ll", "Il"), Box(box.left, box.top + reads % 3, box.right, box.bottom)) } }
        JarvisService.newGemini = { object : Ai {
            override suspend fun ask(request: String, context: String, image: ByteArray?, hands: Hands, audio: ByteArray?): String = try { Robot(hands).apply { seen = context }.ai(request) } catch (e: Throwable) { broken = e; throw e }
        } }
        controller = Robolectric.buildService(JarvisService::class.java, Intent()).create().startCommand(0, 1)
        JarvisState.phase.value = Phase.WAITING
        MainActivity.front.value = false
        phone.run(100)
    }

    @After fun stop() {
        controller.destroy(); phone.release()
        Reader.read = realReader; JarvisService.newGemini = realGemini; key(false)
        Routines(app).apply { all.forEach(::remove) }; Learned(app).clear(); Memory(app).clear(); Chat.clear()
    }

    private fun say(text: String, ms: Long = 120_000): String {
        JarvisState.answer.value = ""
        controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, text)).startCommand(0, 2)
        phone.run(ms) { JarvisState.phase.value.let { it == Phase.SPEAKING || it == Phase.WAITING } && JarvisState.answer.value.isNotEmpty() || JarvisState.phase.value == Phase.WAITING }
        broken?.let { throw it }
        return JarvisState.answer.value.also { phone.run(1_000) }
    }
    private val page get() = phone.page.name
    /** Avec ou sans clé d'IA. */
    private fun key(on: Boolean) { Settings.known = if (on) "coffre" to "AIza-test" else null; app.getSharedPreferences("jarvis", 0).edit().apply { if (on) putString("key", "coffre") else remove("key") }.commit() }

    // --- Entrer dans le son ---

    @Test fun `quelle que soit la phrase, c'est la barre du bas qui s'ouvre, jamais ce qui est cache derriere`() {
        for (said in listOf(
            "rentre dans le son", "clique sur le son en bas", "clique en bas", "clique tout en bas", "clique sur la barre en bas", "clique sur le son", "ouvre le son en grand", "ouvre le lecteur", "clique sur le lecteur",
            "rentre dans la musique", "clique sur la barre de lecture", "clique sur le son qui passe", "mets le son en plein écran",
        )) {
            spotify.onPlaylist()
            val answer = say(said)
            assertEquals("$said : « $answer », il a touché ${phone.touched}", "lecteur", page)
            assertEquals("$said : un seul appui", 1, phone.pressed.size)
            assertTrue("$said a relancé ${spotify.played}", spotify.played.isEmpty())
        }
    }

    @Test fun `cliquer sur le nom du son qui passe l'ouvre, au lieu de le relancer`() {
        spotify.onPlaylist("Bottega", offset = 4_300)
        assertTrue("il est sous ses yeux", phone.written().any { it.first == "Bottega" && it.second.top < 1_800 })
        say("clique sur Bottega")
        assertEquals("lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        // Un autre son de la liste, lui, se lance.
        spotify.onPlaylist("Tikita 3", offset = 4_300)
        say("clique sur Bottega")
        assertEquals("Akimbo", page); assertEquals(listOf("Bottega"), spotify.played)
        phone.run(1_500)
        say("clique sur Bottega")
        assertEquals("la deuxième fois, il rentre dedans", "lecteur", page); assertEquals(listOf("Bottega"), spotify.played)
    }

    @Test fun `la barre s'ouvre, quelle que soit la facon dont elle est faite`() {
        for (shape in FakeSpotify.Shape.entries) for (bar in FakeSpotify.Bar.entries) for ((id, oneBlock) in listOf("now_playing_bar_layout" to false, null to false, null to true)) {
            // Sans nom et sans pause, rien ne dit que c'est une barre de musique.
            if (shape == FakeSpotify.Shape.UNNAMED && id == null || shape == FakeSpotify.Shape.MERGED && bar == FakeSpotify.Bar.TITLE) continue
            spotify.shape = shape; spotify.bar = bar; spotify.barId = id; spotify.oneBlock = oneBlock; phone.upside = oneBlock
            spotify.onPlaylist()
            val answer = say("rentre dans le son")
            val case = "$shape, $bar, $id, $oneBlock"
            assertEquals("$case : « $answer », il a touché ${phone.touched}", "lecteur", page)
            assertTrue("$case : il a relancé ${spotify.played}", spotify.played.isEmpty())
            assertFalse("$case : ${phone.touched}", phone.touched.any { "pause" in it || "Ajouter" in it || it == "menu" })
        }
    }

    @Test fun `un appui sur le son, tombe dans le vide, est refait avant d'entrer dedans`() {
        spotify.onPlaylist("Alpha 6"); spotify.lost = 1
        val answer = say("clique sur Bottega puis rentre dans le son")
        assertEquals("« $answer », il a touché ${phone.touched}", "lecteur", page); assertEquals(listOf("Bottega"), spotify.played)
    }

    @Test fun `compter les sons, meme quand celui qu'il faut est cache`() {
        // Le titre de la playlist et sa pochette, tout en haut, ne sont pas un son. Certaines listes n'écoutent que les vrais doigts.
        for ((deaf, offset) in listOf(false to 0, false to 600, false to 900, true to 900)) for (rank in listOf(1, 5, 6, 7, 8, 9, 10, 11, 12, 13, 24)) {
            spotify.deaf = deaf; spotify.onPlaylist(offset = offset)
            val answer = say("clique sur le ${if (rank == 1) "premier" else "${rank}e"} son")
            assertEquals("$deaf, $offset, $rank : « $answer », il a touché ${phone.touched}", listOf(spotify.songs[rank - 1]), spotify.played); assertEquals("Akimbo", page)
        }
        spotify.deaf = true
        for (name in spotify.songs.subList(9, 13)) { spotify.onPlaylist(offset = 900); assertEquals("", say("clique sur $name")); assertEquals(listOf(name), spotify.played) }
        // Le tout dernier ne peut pas monter plus haut : un doigt toucherait un onglet à sa place.
        spotify.onPlaylist(offset = 900)
        val answer = say("clique sur le 40e son")
        assertTrue("« $answer »", answer.startsWith("Je n'arrive pas à appuyer")); assertTrue("${phone.touched}", phone.touched.isEmpty())
    }

    @Test fun `il est deja ouvert, ou il n'y en a pas`() {
        spotify.onPlayer()
        assertEquals("", say("rentre dans le son")); assertEquals("lecteur", page); assertTrue("${phone.touched}", phone.touched.isEmpty())
        spotify.onPlaylist(); spotify.playing = null; phone.draw()
        assertTrue(say("rentre dans le son").startsWith("Je ne vois pas de son en cours"))
        assertEquals("Akimbo", page); assertTrue("il ne touche à rien : ${phone.touched}", phone.touched.isEmpty())
    }

    @Test fun `un message vocal n'est pas de la musique`() {
        spotify.playing = "Bottega"
        fun key(label: String, x: Int, wide: Int = 130, press: Boolean = true) = FakePhone.Key(label, Rect(x, 1_900, x + wide, 2_030), clickable = press)
        val note = listOf(key("Supprimer", 30), key("Lire le message vocal", 180), key("Karim, 12 secondes", 320, 580, press = false), key("Envoyer", 910))
        phone.show(FakePhone.Page("com.whatsapp", "discussion", List(6) { FakePhone.Line("Message $it", "12:0$it") }, listOf(FakePhone.Key("", Rect(20, 1_890, 1_060, 2_040), kind = "android.view.ViewGroup", clickable = false, inside = note)), bottom = 1_880))
        phone.run(500)
        val answer = say("rentre dans le son")
        assertEquals("« $answer », il a touché ${phone.touched}", "lecteur", page); assertEquals(1, phone.touched.size)
    }

    @Test fun `depuis l'ecran d'accueil, il ouvre d'abord la musique`() {
        for (said in listOf("rentre dans le son", "clique sur le son", "ouvre le son en grand")) {
            spotify.onPlaylist(); phone.goHome(); phone.run(300); phone.pressed.clear()
            val answer = say(said)
            assertEquals("$said : « $answer »", "lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        }
    }

    @Test fun `un onglet reste un onglet, meme quand la liste passe derriere`() {
        spotify.onPlaylist()
        say("clique sur bibliothèque"); assertEquals("bibliothèque", page)
        say("clique sur Akimbo"); assertEquals("Akimbo", page)
        phone.pressed.clear()
        say("mets en pause le son en cliquant sur pause"); assertTrue("${phone.touched}", phone.touched.none { it in spotify.songs })
        // Et il s'en sert pour retrouver une playlist, depuis n'importe où.
        phone.goHome(); phone.run(300); phone.pressed.clear()
        val answer = say("clique sur le son Bottega de ma playlist Akimbo sur Spotify"); assertEquals("$page, « $answer », il a touché ${phone.touched}", listOf("Bottega"), spotify.played)
        assertTrue("${phone.touched}", "Bibliothèque" in phone.touched)
        for (said in listOf("mets ma playlist Akimbo sur Spotify", "clique sur le troisième son de ma playlist Akimbo sur Spotify")) {
            phone.goHome(); phone.run(300); phone.pressed.clear(); spotify.played.clear()
            assertEquals("$said, il a touché ${phone.touched}", "Akimbo", say(said).let { page }); assertTrue("$said : ${phone.touched}", "Bibliothèque" in phone.touched)
            if ("son" in said) assertEquals(listOf(spotify.songs[2]), spotify.played)
        }
        // Il ne la voit pas sur cette page : il va lui-même la chercher dans la bibliothèque.
        spotify.home(); phone.run(500); phone.pressed.clear()
        val found = say("clique sur la playlist Akimbo"); assertEquals("« $found », il a touché ${phone.touched}", listOf("Bibliothèque", "Akimbo"), phone.touched); assertEquals("Akimbo", page)
    }

    @Test fun `le troisieme son d'une playlist qu'on a sous les yeux`() {
        spotify.library(); phone.page.offset = 1_500; phone.draw(); phone.run(500); phone.pressed.clear()
        val answer = say("clique sur le troisième son d'Akimbo")
        assertEquals("« $answer », il a touché ${phone.touched}", listOf(spotify.songs[2]), spotify.played)
    }

    @Test fun `ce que voit l'IA ne contient pas les lignes cachees`() {
        spotify.onPlaylist()
        val screen = phone.control.screen()
        val hidden = screen.elements.filter { screen.covered(it.piece) }.map { it.label.substringBefore(" · ") }.filter { it in spotify.songs }
        assertTrue("des lignes passent derrière", hidden.size >= 2)
        val shown = "$screen"
        for (label in hidden) assertFalse("$label dans :\n$shown", "« $label" in shown)
        assertTrue(shown, Regex("Bottega.*barre du son en cours").containsMatchIn(shown))
        assertTrue("les autres y sont", spotify.songs.count { "« $it" in shown } >= 6)
    }

    @Test fun `ce que la liste recouvre ne la cache pas`() {
        // Comme sur une carte : le volet glisse par-dessus ses boutons, qui restent « visibles » pour Android.
        phone.ordered = true
        phone.show(FakePhone.Page("com.exemple.carte", "carte", List(12) { FakePhone.Line("Arrêt $it") }, listOf(FakePhone.Key("Ma position", android.graphics.Rect(400, 1400, 700, 1900), behind = true)), top = 900, bottom = 2300))
        val shown = "${phone.control.screen()}"
        for (i in 0..6) assertTrue("Arrêt $i dans :\n$shown", "« Arrêt $i" in shown)
    }

    // --- Les paroles ---

    @Test fun `il ouvre les paroles, ou qu'elles soient et quoi qu'elles ecoutent`() {
        for (door in FakeSpotify.Door.entries - FakeSpotify.Door.NONE) for (deaf in listOf(false, true)) for (from in listOf("la liste", "le son")) {
            spotify.door = door; spotify.doorDeaf = deaf
            if (from == "la liste") spotify.onPlaylist() else spotify.onPlayer()
            val answer = say(if (deaf) "rentre dans paroles" else "mets les paroles")
            assertEquals("$door, sourd=$deaf, depuis $from : « $answer », il a touché ${phone.touched}", "paroles", page)
            assertTrue("${spotify.played} ${spotify.sung}", spotify.played.isEmpty() && spotify.sung.isEmpty())
        }
    }

    @Test fun `elles n'y sont pas, y sont deja, ou arrivent en retard`() {
        spotify.door = FakeSpotify.Door.NONE; spotify.onPlayer()
        assertTrue(say("mets les paroles").startsWith("Je ne vois pas les paroles de ce son"))
        assertEquals("lecteur", page)
        spotify.door = FakeSpotify.Door.CARD; spotify.onLyrics()
        assertEquals("", say("mets les paroles")); assertEquals("paroles", page); assertTrue("${phone.touched}", phone.touched.isEmpty())
        spotify.late = 5_000; spotify.onPlaylist()
        assertEquals("", say("mets les paroles")); assertEquals("paroles", page)
    }

    @Test fun `ni un apercu, ni une liste de sons ne sont la page des paroles`() {
        spotify.door = FakeSpotify.Door.TITLE
        for (deaf in listOf(false, true)) for (offset in listOf(180, 220, 300, 500, 900, 1_500, 1_940, 2_140)) {
            spotify.doorDeaf = deaf; spotify.onPlayer(); phone.page.offset = offset; phone.draw(); phone.run(300)
            val answer = say("mets les paroles"); assertEquals("sourd=$deaf, $offset : « $answer », il a touché ${phone.touched}", "paroles", page)
        }
        // Sous ce titre, il n'y a que de quoi les partager.
        val keys = listOf(FakePhone.Key("Paroles", Rect(60, 600, 400, 680), clickable = false), FakePhone.Key("Partager", Rect(60, 700, 400, 900)), FakePhone.Key("", Rect(60, 1960, 1020, 2010), kind = "android.widget.SeekBar", clickable = false), FakePhone.Key("Mettre en pause", Rect(460, 2060, 620, 2200)))
        phone.show(FakePhone.Page("com.spotify.music", "lecteur", keys = keys)); phone.run(300); phone.pressed.clear()
        assertEquals("J'appuie sur « Paroles », mais elles ne s'ouvrent pas.", say("mets les paroles")); assertTrue("${phone.touched}", phone.touched.isEmpty())
        // La file d'attente : des sons, et une pause.
        phone.show(FakePhone.Page("com.spotify.music", "file d'attente", spotify.songs.map { FakePhone.Line(it, "Ninho", id = null) }, listOf(FakePhone.Key("Mettre en pause", Rect(460, 2060, 620, 2200))), top = 260, bottom = 1900)); phone.run(300); phone.pressed.clear()
        assertTrue(say("mets les paroles").isNotEmpty()); assertEquals("file d'attente", page); assertTrue("${phone.touched}", phone.touched.isEmpty())
    }

    @Test fun `l'onglet Paroles deja choisi, en bas, au-dessus ou dans la page`() {
        for (at in listOf(1_950, 210)) {
            val tabs = listOf("À suivre", "Paroles", "Similaires").mapIndexed { i, label -> FakePhone.Key(label, Rect(i * 360, at, i * 360 + 360, at + 100), kind = "android.view.ViewGroup", selected = i == 1) }
            val pause = FakePhone.Key("Mettre en pause", Rect(460, 2_060, 620, 2_200))
            phone.show(FakePhone.Page("com.google.android.apps.youtube.music", "paroles", spotify.verses.map { verse -> FakePhone.Line(verse, height = 170, id = null) { spotify.sung += verse } }, tabs + pause, top = 320, bottom = 1_900)); phone.run(300); phone.pressed.clear(); spotify.sung.clear()
            assertEquals("", say("mets les paroles")); assertTrue("$at : ${phone.touched}", phone.touched.isEmpty())
            say("appuie sur la parole « le café ferme à minuit »"); assertEquals("$at, il a touché ${phone.touched}", listOf("Le café ferme à minuit"), spotify.sung)
        }
    }

    // --- Une phrase précise ---

    @Test fun `il defile jusqu'a la phrase demandee, et appuie dessus`() {
        for (lines in FakeSpotify.Lines.entries) for ((asked, line) in listOf(
            "bébé fais-moi plaisir" to "Bébé, fais-moi plaisir", "si tu passes par là" to "Et si tu passes par là", "le café ferme à minuit" to "Le café ferme à minuit", "et les draps qui sèche dehors" to "Et les draps qui sèchent dehors",
        )) {
            spotify.lines = lines
            spotify.onLyrics(offset = if (asked.startsWith("le")) 3_000 else 0)
            val answer = say("appuie sur la parole « $asked »")
            assertEquals("$lines, $asked : « $answer »", listOf(line), spotify.sung); assertEquals("paroles", page)
        }
    }

    @Test fun `des paroles qui passent derriere les touches du bas`() {
        spotify.behind = true
        for (lines in FakeSpotify.Lines.entries) for (start in listOf(0, 60, 110)) for (line in listOf(9, 10, 11, 12, 24)) {
            spotify.lines = lines; spotify.onLyrics(start)
            val answer = say("appuie sur la parole « ${spotify.verses[line]} »")
            assertEquals("$lines, depuis $start : « $answer », il a touché ${phone.touched}", listOf(spotify.verses[line]), spotify.sung); assertEquals("${phone.touched}", listOf(spotify.verses[line]), phone.touched)
        }
    }

    @Test fun `une phrase mal retenue mene a celle qui lui ressemble le plus`() {
        for (lines in FakeSpotify.Lines.entries) {
            spotify.lines = lines; spotify.onLyrics()
            val answer = say("appuie sur la parole « le dernier bus est passé »")
            assertEquals("$lines : « $answer »", listOf("Le dernier train est passé"), spotify.sung)
        }
    }

    @Test fun `la rangee des touches n'est pas la barre, meme sans ligne du temps`() {
        for (row in FakeSpotify.Row.entries) {
            spotify.row = row; spotify.onPlayer(); phone.slides.clear()
            assertEquals("", say("rentre dans le son")); assertEquals("$row", "lecteur", page); assertTrue("$row, il est déjà ouvert : ${phone.touched}, ${phone.slides}", phone.touched.isEmpty() && phone.slides.isEmpty())
            say("mets les paroles"); assertEquals("$row, il a touché ${phone.touched}", "paroles", page)
        }
        for (lines in FakeSpotify.Lines.entries) {
            spotify.lines = lines; spotify.bare = true; spotify.onLyrics()
            say("appuie sur la parole « le café ferme à minuit »"); assertEquals("$lines, il a touché ${phone.touched}", listOf("Le café ferme à minuit"), spotify.sung)
        }
    }

    @Test fun `une page de paroles presque sans rien autour, ouverte a la main`() {
        spotify.bare = true
        for (lines in FakeSpotify.Lines.entries) for (offset in listOf(0, 3_000)) {
            spotify.lines = lines; spotify.onLyrics(offset)
            val answer = say("appuie sur la parole « le café ferme à minuit »")
            assertEquals("$lines, $offset : « $answer », il a touché ${phone.touched}", listOf("Le café ferme à minuit"), spotify.sung); assertEquals("paroles", page)
            spotify.onPlaylist(); say("mets les paroles et clique sur « demain je prendrai la route »")
            assertEquals("$lines, depuis la liste", listOf("Demain je prendrai la route"), spotify.sung)
        }
    }

    @Test fun `d'une seule traite, depuis la liste`() {
        spotify.onPlaylist()
        say("mets les paroles et appuie sur la phrase « on danse au milieu des chaises »")
        assertEquals(listOf("On danse au milieu des chaises"), spotify.sung)
        spotify.onPlaylist()
        say("clique sur la parole « demain je prendrai la route »")
        assertEquals(listOf("Demain je prendrai la route"), spotify.sung)
    }

    @Test fun `une phrase a cheval sur deux lignes, ou qui n'existe pas`() {
        spotify.onLyrics()
        say("appuie sur la parole « tu liras cette lettre un jour si le vent veut bien l'apporter »")
        assertEquals(listOf("Tu liras cette lettre un jour"), spotify.sung)
        spotify.onLyrics()
        assertTrue(say("appuie sur la parole « les éléphants roses du zoo »").startsWith("Je ne trouve pas « les éléphants roses du zoo » dans les paroles"))
        assertTrue("${spotify.sung}", spotify.sung.isEmpty())
    }

    @Test fun `les paroles qui reviennent toutes seules ne l'empechent pas d'y arriver`() {
        for (lines in listOf(FakeSpotify.Lines.TOLD, FakeSpotify.Lines.DEAF)) {
            spotify.lines = lines; spotify.follows = true
            spotify.onLyrics()
            val answer = say("appuie sur la parole « laisse une bougie allumée »")
            assertEquals("$lines : « $answer »", listOf("Laisse une bougie allumée"), spotify.sung)
        }
    }

    @Test fun `chercher une phrase qui n'existe pas ne ferme pas la page`() {
        for (lines in FakeSpotify.Lines.entries) for (follows in listOf(false, true)) for (offset in listOf(0, 1_000)) {
            spotify.lines = lines; spotify.follows = follows; spotify.onLyrics(offset)
            assertTrue(say("appuie sur la parole « les éléphants roses du zoo »").startsWith("Je ne trouve pas")); phone.run(1_000)
            assertEquals("$lines, $follows, $offset", "paroles", page); assertTrue("${phone.touched}", phone.touched.isEmpty())
        }
    }

    @Test fun `descends jusqu'a une phrase, sans appuyer`() {
        spotify.onLyrics()
        assertEquals("", say("descends jusqu'à voir « la radio joue notre chanson »"))
        assertTrue("${phone.written().map { it.first }}", phone.written().any { it.first == "La radio joue notre chanson" }); assertTrue("${spotify.sung}", spotify.sung.isEmpty())
    }

    // --- La routine ---

    @Test fun `bebe, fais-moi plaisir`() {
        assertTrue(say("quand je dis bébé, fais-moi plaisir, clique sur Spotify, sur bibliothèque, sur ma playlist qui s'appelle Akimbo, ensuite sur le son Bottega, ensuite tu rentres dans le son, mets les paroles et appuie sur la parole « reste encore un peu ce soir »").isNotEmpty())
        phone.goHome(); phone.run(500); phone.pressed.clear()
        val answer = say("bébé, fais-moi plaisir")
        assertEquals("« $answer », il a touché ${phone.touched}", listOf("Reste encore un peu ce soir"), spotify.sung)
        assertEquals("un seul lancement", listOf("Bottega"), spotify.played)
    }

    @Test fun `la phrase qui lance la routine est aussi une parole du son`() {
        for (end in listOf("rentre dans le son, mets les paroles et appuie sur la parole bébé fais-moi plaisir", "puis appuie sur la parole bébé fais-moi plaisir", "ensuite tu rentres dans le son, puis dans les paroles, et tu cliques sur la phrase bébé fais-moi plaisir")) {
            phone.goHome(); phone.run(500)
            say("lorsque je dis bébé fais-moi plaisir, clique sur Spotify, sur bibliothèque, sur ma playlist qui s'appelle Akimbo, sur le son Bottega, $end")
            assertEquals("$end : ${Routines(app).all.map { it.orders }}", 1, Routines(app).all.size)
            phone.goHome(); phone.run(500); phone.pressed.clear(); spotify.sung.clear(); spotify.played.clear()
            val answer = say("bébé fais-moi plaisir")
            assertEquals("$end : « $answer », il a touché ${phone.touched}", listOf("Bébé, fais-moi plaisir"), spotify.sung); assertEquals(listOf("Bottega"), spotify.played)
            Routines(app).apply { all.forEach(::remove) }; spotify.playing = null
        }
    }

    // --- Ce qu'il avait appris, ce qu'on lui montre, et l'IA ---

    @Test fun `ce qu'il avait mal appris avant ne compte plus`() {
        for ((said, orders) in listOf("rentre dans le son" to "clique sur « Tikita 3 »", "mets les paroles" to "clique sur « Paroles et musique 7 »", "clique en bas" to "touche l'écran à 50 pour 100 et 70 pour 100")) for (place in listOf("com.spotify.music", null)) {
            Learned(app).clear(); Learned(app).keep(Learned.Way(said, orders, place))
            spotify.onPlaylist()
            val answer = say(said)
            assertEquals("$said, $place : « $answer »", if ("paroles" in said) "paroles" else "lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
            // De même au milieu d'une routine.
            Routines(app).add("ma routine", "monte le son, $said")
            spotify.onPlaylist()
            say("ma routine")
            assertEquals("$said, $place, en routine", if ("paroles" in said) "paroles" else "lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        }
    }

    private fun touch(label: String, then: String? = null) { phone.touch(label); if (then == null) phone.run(1_500) else { assertTrue("$label → $then, mais on est sur $page", phone.run(20_000) { page == then }); phone.run(1_200) } }
    private fun up(until: String) { repeat(30) { if (phone.written().any { it.first == until && it.second.bottom < 1_850 }) return; phone.drag(540 to 1_500, 540 to 700); phone.run(900) }; error("$until n'arrive pas : ${phone.written().map { it.first }}") }

    @Test fun `l'IA non plus ne touche pas ce qui est cache`() {
        key(true)
        ai = {
            use("observe_screen")
            assertTrue(seen, "barre du son en cours" in seen)
            val screen = phone.control.screen()
            val hidden = screen.elements.indices.filter { screen.covered(screen.elements[it].piece) && screen.elements[it].label.substringBefore(" · ") in spotify.songs }
            assertTrue("des lignes passent derrière", hidden.isNotEmpty())
            for (id in hidden) { use("tap", "id" to id); assertTrue(seen, "caché derrière la barre du bas" in seen) }
            for (id in hidden) { steps("tap" to screen.elements[id].label); assertTrue(seen, "n'est pas à l'écran" in seen) }
            assertTrue("${phone.touched}", phone.touched.isEmpty())
            use("observe_screen"); tap("Bottega"); assertTrue(seen, "Titre suivant" in seen)
            use("scroll", "direction" to "down"); tap("Paroles")
            "C'est fait."
        }
        spotify.onPlaylist()
        val answer = say("fais apparaître le texte de la chanson en karaoké")
        assertEquals("« $answer », il a touché ${phone.touched}", "paroles", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        // Ce qu'il en retient passe par la barre et les paroles, et non par un nom ou un endroit.
        assertEquals("rentre dans le son\nmets les paroles", Learned(app).ways.single().orders)
        ai = { error("Il devait le refaire sans elle.") }
        spotify.onPlaylist("Alpha 6")
        say("fais apparaître le texte de la chanson en karaoké")
        assertEquals("il a touché ${phone.touched}", "paroles", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        // Elle peut aussi le demander à Jarvis avec ses mots.
        ai = { use("phone_command", "command" to "rentre dans le son, puis appuie sur la parole « on danse au milieu des chaises »"); "C'est fait." }
        spotify.onPlaylist()
        say("lance le karaoké au passage de la danse")
        assertEquals(listOf("On danse au milieu des chaises"), spotify.sung)
    }

    @Test fun `ce que l'IA a touche au hasard pour voir les paroles se refait sur un autre son`() {
        key(true); spotify.door = FakeSpotify.Door.LINE
        // Elle appuie sur la phrase du moment : la prochaine fois, ce ne sera plus la même.
        ai = { use("observe_screen"); tap("Bottega"); tap(spotify.verses.first { "« $it" in seen }); "C'est fait." }
        spotify.onPlaylist()
        val answer = say("fais apparaître le texte de la chanson en karaoké"); assertEquals("« $answer »", "paroles", page)
        assertEquals("rentre dans le son\nmets les paroles", Learned(app).ways.single().orders)
    }

    @Test fun `ou qu'on soit dans la liste, meme apres avoir descendu plusieurs fois`() {
        spotify.onPlaylist(offset = 0)
        for (times in 0..3) {
            repeat(times) { say("descends") }
            say("clique sur le son"); assertEquals("après $times fois", "lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
            spotify.onPlaylist(offset = times * 1_300)
        }
        say("descends, descends, descends tout en bas et rentre dans le son"); assertEquals("lecteur", page); assertTrue("${spotify.played}", spotify.played.isEmpty())
        // La musique est ouverte sur une autre page que celle du son.
        for (other in listOf(spotify::home, spotify::library)) { other(); phone.run(800); phone.pressed.clear(); say("rentre dans le son"); assertEquals("lecteur", page); assertEquals(1, phone.pressed.size) }
    }

    @Test fun `descendre jusqu'a un son cache derriere la barre le montre vraiment`() {
        for ((upside, ordered) in listOf(false to false, true to false, true to true)) for (offset in listOf(700, 2_900, 3_000, 3_100, 3_200, 3_270, 3_300, 3_395, 3_400)) {
            phone.upside = upside; phone.ordered = ordered; spotify.bar = if (upside) FakeSpotify.Bar.TITLE else FakeSpotify.Bar.PLAIN; spotify.onPlaylist("Tikita 3", offset)
            val answer = say("descends jusqu'à Bottega")
            assertTrue("$upside, $ordered, depuis $offset : « $answer », on voit ${phone.written()}", phone.written().any { it.first == "Bottega" && it.second.top >= 200 && it.second.bottom <= 1_930 })
            assertTrue("${phone.touched}", phone.touched.isEmpty())
            // Et l'appui tombe sur lui, pas sur la barre.
            say("clique sur Bottega"); assertEquals("depuis $offset", listOf("Bottega"), spotify.played)
        }
    }

    @Test fun `dans une autre application de musique`() {
        for (id in listOf("com.google.android.apps.youtube.music", "deezer.android.app", "com.sec.android.app.music", "fr.exemple.musique")) for (deaf in listOf(false, true)) {
            val other = FakeSpotify(phone, id).apply { barId = null; door = FakeSpotify.Door.TABS; doorDeaf = deaf; bar = if (deaf) FakeSpotify.Bar.DEAF else FakeSpotify.Bar.TITLE }
            other.onPlaylist()
            val answer = say("rentre dans le son")
            assertEquals("$id : « $answer », il a touché ${phone.touched}", "lecteur", page); assertTrue("${other.played}", other.played.isEmpty())
            say("clique sur paroles"); assertEquals("$id, sourd=$deaf, il a touché ${phone.touched}", "paroles", page)
            say("clique sur la parole « demain je prendrai la route »"); assertEquals("$id, sourd=$deaf", listOf("Demain je prendrai la route"), other.sung)
            assertFalse("${phone.touched}", "les touches du téléphone" in phone.touched)
        }
    }

    @Test fun `tout cela va vite`() {
        fun time(said: String, done: () -> Boolean): Long { val start = SystemClock.uptimeMillis(); controller.withIntent(Intent().setAction(JarvisService.ACTION_TEXT).putExtra(JarvisService.EXTRA_TEXT, said)).startCommand(0, 2); assertTrue(said, phone.run(60_000, done)); return SystemClock.uptimeMillis() - start }
        spotify.onPlaylist()
        val open = time("rentre dans le son") { phone.pressed.isNotEmpty() }
        phone.run(3_000)
        val lyrics = time("mets les paroles") { page == "paroles" }
        phone.run(3_000)
        val line = time("appuie sur la parole « bébé fais-moi plaisir »") { spotify.sung.isNotEmpty() }
        println("TEMPS barre $open ms, paroles $lyrics ms, phrase $line ms")
        assertTrue("barre $open ms, paroles $lyrics ms, phrase $line ms", open < 500 && lyrics < 4_000 && line < 1_500)
    }

    /** Il montre toute la routine au doigt, puis la redemande. */
    private fun demonstrate(door: FakeSpotify.Door, lines: FakeSpotify.Lines, deaf: Boolean = false) {
        spotify.door = door; spotify.doorDeaf = deaf; spotify.lines = lines
        say("regarde-moi faire quand je dis bébé fais-moi plaisir"); phone.run(500)
        touch("Spotify", "accueil Spotify"); touch("Bibliothèque", "bibliothèque"); up("Akimbo"); touch("Akimbo", "Akimbo"); up("Bottega"); touch("Bottega")
        phone.touch(400, 1_990); assertTrue("la barre s'ouvre", phone.run(5_000) { page == "lecteur" }); phone.run(1_200)
        when (door) {
            FakeSpotify.Door.CARD -> { up("Paroles"); touch("Paroles", "paroles") }
            FakeSpotify.Door.KEY -> touch("Paroles", "paroles")
            FakeSpotify.Door.TITLE -> { up(spotify.verses[1]); touch(spotify.verses[1], "paroles") }
            else -> { phone.touch(500, 1_300); assertTrue(phone.run(5_000) { page == "paroles" }); phone.run(1_200) }
        }
        up("Le café ferme à minuit"); touch("Le café ferme à minuit")
        assertEquals("son doigt a bien fait son effet", listOf("Le café ferme à minuit"), spotify.sung)
        controller.withIntent(Intent().setAction(JarvisService.ACTION_SHOWN)).startCommand(0, 2); phone.run(20_000) { JarvisState.answer.value.startsWith("C'est retenu") }; phone.run(500)
        assertEquals(
            listOf("ouvre « Spotify »", "clique sur « Bibliothèque »", "clique sur « Akimbo »", "clique sur « Bottega »", "rentre dans le son", "mets les paroles", "appuie sur la parole « Le café ferme à minuit »"),
            Routines(app).find("bébé fais-moi plaisir")?.orders?.lines(),
        )
        phone.goHome(); phone.run(500); spotify.playing = null; spotify.played.clear(); spotify.sung.clear()
        val answer = say("bébé fais-moi plaisir")
        assertEquals("« $answer », il a touché ${phone.touched}", listOf("Le café ferme à minuit"), spotify.sung); assertEquals(listOf("Bottega"), spotify.played)
    }
    @Test fun `il montre le chemin, avec une carte de paroles`() = demonstrate(FakeSpotify.Door.CARD, FakeSpotify.Lines.TOLD)
    @Test fun `il montre le chemin, quand la carte n'ecoute que les vrais doigts`() = demonstrate(FakeSpotify.Door.CARD, FakeSpotify.Lines.DEAF, deaf = true)
    @Test fun `il montre le chemin, avec un titre pose sur la carte`() = demonstrate(FakeSpotify.Door.TITLE, FakeSpotify.Lines.TOLD)
    @Test fun `il montre le chemin, avec un bouton`() = demonstrate(FakeSpotify.Door.KEY, FakeSpotify.Lines.TOLD)
    @Test fun `il montre le chemin, avec un apercu`() = demonstrate(FakeSpotify.Door.PREVIEW, FakeSpotify.Lines.DEAF)
}
