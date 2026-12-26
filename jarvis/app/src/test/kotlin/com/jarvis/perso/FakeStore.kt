package com.jarvis.perso

import android.graphics.Rect
import com.jarvis.perso.FakePhone.Key
import com.jarvis.perso.FakePhone.Line
import com.jarvis.perso.FakePhone.Page

/** Un Play Store imité : la page d'une application, avec plus bas les boutons « Installer » de celles qu'il suggère, ses questions et ses refus. */
class FakeStore(private val phone: FakePhone) {
    /** Une application du magasin. [button] : ce que dit son grand bouton. [refusal] : ce qui s'affiche à sa place. */
    class App(val title: String, val id: String, val maker: String = "Un éditeur", var button: String = "Installer", val refusal: String? = null)

    val apps = mutableListOf(
        App("Solo Leveling:Arise", "com.netmarble.sololv", "Netmarble"), App("Discord - Discute et joue", "com.discord", "Discord Inc."),
        App("Le Potager de Mamie", "fr.exemple.potager"), App("Potager 3D : fermier", "fr.exemple.potager3d"), App("Minuit Pile", "fr.exemple.minuit", button = "4,99 €"),
        App("Le Grand Voyage", "fr.exemple.voyage", button = "S'inscrire à l'avance"), App("Vieux Jeu", "fr.exemple.vieux", refusal = "Votre appareil n'est pas compatible avec cette version."),
    )
    /** Ce qui se télécharge vraiment, et tout autre bouton touché. */
    val downloads = mutableListOf<String>()
    val wrong = mutableListOf<String>()

    // --- Ce qui change d'un téléphone à l'autre ---

    /** Le temps que met une page à arriver, et l'appui sur « Installer » à faire quelque chose. */
    var slowness = 900L
    var starting = 700L
    var online = true
    /** Aucun compte Google n'est connecté. */
    var signedOut = false
    /** La première fois, il demande un moyen de paiement. */
    var setup = false
    /** Il est sur les données mobiles. [chosen] : ce qu'on a répondu. */
    var askWifi = false
    var chosen: String? = null
    /** Le téléphone est plein : il ne le dit qu'après avoir fait semblant de commencer. */
    var full = false
    /** Le premier appui tombe dans le vide. */
    var lost = 0
    /** Le bouton n'écoute que les vrais doigts. */
    var deaf = false
    /** Le bouton est dessiné sans que l'application en dise rien à Android. */
    var hidden = false
    /** Une publicité s'affiche d'abord par-dessus. */
    var advert = false
    /** L'autorisation d'un parent est nécessaire. */
    var parent = false
    /** Ce qui annonce les autres applications, plus bas sur la page. */
    var heading = "Sponsorisé · Suggestions pour vous"
    /** Les noms que la page des résultats montre. */
    var results: (String) -> List<App> = { query -> apps.filter { app -> query.lowercase().split(" ").any { it.length > 3 && it in app.title.lowercase() } } }

    init { phone.install("Play Store", Store.PLAY) { open(phone.asked?.data?.toString()) } }

    private fun open(address: String?) {
        // Sans demande précise, il se rouvre là où on l'avait laissé.
        val left = phone.left[Store.PLAY]?.takeIf { !phone.fresh }
        phone.show(left ?: Page(Store.PLAY, "chargement", keys = top()))
        phone.later(slowness) {
            when {
                !online -> phone.show(Page(Store.PLAY, "hors ligne", keys = top() + text("Vous êtes hors connexion", 900) + Key("Réessayer", Rect(300, 1050, 780, 1170))))
                signedOut -> phone.show(Page(Store.PLAY, "compte", keys = listOf(text("Google Play", 300), Key("Se connecter", Rect(300, 1050, 780, 1170)))))
                address == null -> if (left == null) phone.show(Page(Store.PLAY, "accueil du magasin", keys = top() + text("Pour vous", 400)))
                "details?id=" in address -> details(address.substringAfter("id="))
                else -> list(android.net.Uri.decode(address.substringAfter("q=").substringBefore("&")))
            }
        }
    }

    private fun text(label: String, y: Int, x: Int = 60) = Key(label, Rect(x, y, x + 700, y + 60), kind = "android.widget.TextView", clickable = false)
    private fun top() = listOf(Key("Revenir en arrière", Rect(0, 90, 140, 230), kind = "android.view.View"), Key("Rechercher", Rect(800, 90, 940, 230), kind = "android.view.View"))
    /** Comme sur le vrai : le bouton est un cadre sans nom, avec son texte dedans. */
    private fun button(label: String, box: Rect, deaf: Boolean = false, press: () -> Unit) = Key("", box, kind = "android.view.View", deaf = deaf, inside = listOf(Key(label, Rect(box.left + 100, box.top + 20, box.right - 100, box.bottom - 20), kind = "android.widget.TextView", clickable = false)), press = press)

    // --- Les résultats ---

    fun list(query: String) = phone.show(Page(
        Store.PLAY, "résultats de $query",
        // Sa réclame passe avant, avec son propre bouton.
        lines = listOf(Line("Sponsorisé", height = 90, clickable = false), Line("Potager Royal", "Une réclame", "4,1", height = 260) { wrong += "Potager Royal" }) +
            results(query).map { app -> Line(app.title, app.maker, "4,3", height = 240) { phone.later(slowness) { details(app.id) } } },
        keys = listOf(Key("Revenir en arrière", Rect(0, 90, 140, 230), kind = "android.view.View"), Key(query, Rect(150, 100, 900, 220), kind = "android.widget.TextView"), Key("Installer", Rect(780, 330, 1040, 430)) { wrong += "la réclame" }),
        top = 300,
    ))

    // --- La page d'une application ---

    fun details(id: String) {
        val app = apps.firstOrNull { it.id == id } ?: return phone.show(Page(Store.PLAY, "introuvable", keys = top() + text("Élément introuvable.", 900)))
        var state = "" // rien, attente, cours, fini
        lateinit var page: Page
        fun main() = Rect(60, 700, 1020, 810)
        fun half(right: Boolean) = if (right) Rect(550, 700, 1020, 810) else Rect(60, 700, 530, 810)
        fun start() {
            if (lost > 0) { lost--; return }
            phone.later(starting) {
                when {
                    parent -> phone.popup = Page(Store.PLAY, "parent", keys = listOf(text("Demander l'autorisation à un parent", 1500), Key("Demander", Rect(600, 1700, 900, 1800)) { wrong += "Demander" }))
                    setup -> phone.popup = Page(Store.PLAY, "configuration", keys = listOf(text("Terminer la configuration de votre compte", 1400), Key("Continuer", Rect(600, 1700, 900, 1800)) {
                        phone.popup = null
                        phone.later(600) {
                            phone.popup = Page(Store.PLAY, "paiement", keys = listOf(
                                text("Ajouter un mode de paiement", 1300), Key("Ajouter une carte de crédit ou de débit", Rect(60, 1400, 1000, 1500)) { wrong += "la carte" },
                                Key("Continuer", Rect(600, 1700, 900, 1800)) { wrong += "Continuer" }, Key("Ignorer", Rect(200, 1700, 500, 1800)) { setup = false; phone.popup = null; state = "attente"; phone.draw(); start2(app) { state = it; phone.draw() } },
                            ))
                        }
                    }))
                    askWifi -> phone.popup = Page(Store.PLAY, "wifi", keys = listOf(
                        text("Télécharger l'appli via les données mobiles ?", 1400), Key("Télécharger maintenant", Rect(60, 1500, 1000, 1600)) { chosen = "données mobiles" },
                        Key("Attendre le Wi-Fi", Rect(60, 1620, 1000, 1720)) { chosen = "Wi-Fi"; phone.popup = null; downloads += app.id; state = "attente"; phone.draw() },
                    ))
                    full -> { state = "attente"; phone.draw(); phone.later(1_200) { state = ""; phone.popup = Page(Store.PLAY, "plein", keys = listOf(text("Espace de stockage insuffisant", 1400), Key("Libérer de l'espace", Rect(500, 1700, 1000, 1800)) { wrong += "Libérer" }, Key("Annuler", Rect(100, 1700, 400, 1800)) { wrong += "Annuler" })) } }
                    else -> { state = "attente"; phone.draw(); start2(app) { state = it; phone.draw() } }
                }
            }
        }
        page = Page(
            Store.PLAY, "page de ${app.title}",
            keys = top() + text(app.title, 260, 260) + text(app.maker, 330, 260) + text("Contient des annonces · Achats via l'appli", 400, 260) + text("4,3 étoiles · 1 M+ de téléchargements", 540) + listOf(
                button(app.button, main(), deaf) { if (app.button == "Installer") start() else wrong += app.button }.let { it.only { state == "" && app.refusal == null && !hidden } },
                // Dessiné sans rien dire : seul un doigt au bon endroit le trouve.
                Key("", main(), kind = "android.view.View", clickable = true, press = ::start).only { state == "" && hidden },
                text(app.refusal.orEmpty(), 720).only { app.refusal != null },
                button("Annuler", half(false)) { wrong += "Annuler" }.only { state == "attente" || state == "cours" },
                Key("Jouer", half(true), kind = "android.widget.TextView", clickable = false).only { state == "attente" || state == "cours" },
                text("En attente…", 610).only { state == "attente" }, text("12 % de 1,24 Go", 610).only { state == "cours" },
                button("Désinstaller", half(false)) { wrong += "Désinstaller" }.only { state == "fini" }, button("Jouer", half(true)) { wrong += "Jouer" }.only { state == "fini" },
                text(heading, 1200), text("Royaume des Bonbons", 1300, 260), button("Installer", Rect(760, 1290, 1040, 1390)) { wrong += "Royaume des Bonbons" },
                text("Guerre des Clans 9", 1500, 260), button("Installer", Rect(760, 1490, 1040, 1590)) { wrong += "Guerre des Clans 9" },
                text("Connexion Wi-Fi ou données mobiles recommandée", 1750), text("Achats intégrés : 0,99 € à 99,99 € par élément", 1830),
            ),
        )
        phone.show(page)
        if (advert) { advert = false; phone.popup = Page(Store.PLAY, "réclame", keys = listOf(text("Essayez Play Pass", 1400), Key("Commencer l'essai", Rect(500, 1700, 1000, 1800)) { wrong += "Play Pass" }, Key("Non merci", Rect(100, 1700, 400, 1800)) { phone.popup = null })) }
    }

    private fun start2(app: App, state: (String) -> Unit) { downloads += app.id; phone.later(1_500) { state("cours") } }

    private fun Key.only(test: () -> Boolean) = Key(label, box, id, kind, clickable, inside, test, deaf, hold, behind, gap, selected, press)
}
