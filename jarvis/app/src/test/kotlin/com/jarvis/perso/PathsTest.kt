package com.jarvis.perso

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.jarvis.perso.Paths.By
import com.jarvis.perso.core.Thing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Où étaient les boutons la dernière fois. */
@RunWith(RobolectricTestRunner::class)
class PathsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val paths = Paths(app)

    @Before fun empty() = paths.clear()

    @Test fun `il se souvient d'un bouton, application par application`() {
        paths.found("a", "l'album Destin", "Destin · Album · Ninho", turns = 2, by = By.LIBRARY)
        assertEquals(Paths.Path("Destin · Album · Ninho", 2, null, By.LIBRARY, Thing.ALBUM), paths.of("a", "L'album destin"))
        assertNull(paths.of("b", "l'album Destin"))
        // Une autre page de l'application, comme celle de la mémoire, voit la même chose.
        assertEquals(paths.of("a", "l'album Destin"), Paths(app).of("a", "l'album Destin"))
        // Il est maintenant ailleurs, mais c'est toujours un album.
        paths.found("a", "l'album Destin", "Destin")
        assertEquals(Paths.Path("Destin", 0, null, By.PAGE, Thing.ALBUM), paths.of("a", "l'album Destin"))
    }

    @Test fun `tout revient apres un redemarrage`() {
        paths.found("a", "akimbo", "Akimbo · Playlist · Moi", turns = 1, by = By.SEARCH); paths.learn("a", "akimbo", stays = false)
        paths.found("a", "j'aime", "J'aime"); paths.learn("a", "j'aime", stays = true)
        val saved = Shelf(app, "chemins").read()
        assertEquals(2, saved.size)
        // Une autre application ouverte sur le même téléphone : elle relit tout.
        val again = Paths(object : android.content.ContextWrapper(app) { override fun getApplicationContext() = this })
        assertEquals(Paths.Path("Akimbo · Playlist · Moi", 1, false, By.SEARCH, Thing.PLAYLIST), again.of("a", "akimbo"))
        assertEquals(Paths.Path("J'aime", stays = true), again.of("a", "j'aime"))
    }

    @Test fun `une page qui a change une fois peut recommencer`() {
        paths.learn("a", "inconnu", stays = true); assertNull(paths.of("a", "inconnu"))
        paths.found("a", "suivant", "Suivant")
        paths.learn("a", "suivant", stays = true); assertEquals(true, paths.of("a", "suivant")?.stays)
        paths.learn("a", "suivant", stays = false); paths.learn("a", "suivant", stays = true)
        assertEquals(false, paths.of("a", "suivant")?.stays)
        paths.found("a", "suivant", "Suivant"); assertEquals(false, paths.of("a", "suivant")?.stays)
    }

    @Test fun `ce n'etait pas ca, il n'oublie que la derniere demande`() {
        paths.start(); paths.found("a", "un", "Un")
        paths.start(); paths.found("a", "deux", "Deux"); paths.found("a", "trois", "Trois")
        paths.forgetRecent()
        assertEquals(listOf("Un", null, null), listOf("un", "deux", "trois").map { paths.of("a", it)?.name })
        paths.clear(); assertTrue(paths.empty); assertNull(Paths(app).of("a", "un"))
    }

    @Test fun `il n'en garde pas trop`() {
        paths.found("a", "utile", "Utile")
        for (i in 0 until 350) { paths.found("a", "bouton $i", "Bouton $i"); if (i % 50 == 0) paths.found("a", "utile", "Utile", turns = i) }
        assertEquals(300, Shelf(app, "chemins").read().size); assertNull(paths.of("a", "bouton 10")); assertEquals("Utile", paths.of("a", "utile")?.name)
    }
}
