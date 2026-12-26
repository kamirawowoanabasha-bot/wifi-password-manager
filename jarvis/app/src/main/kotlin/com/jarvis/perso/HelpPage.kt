package com.jarvis.perso

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** [safe] : peut être essayé d'un appui, sans déranger personne. */
internal class Example(val text: String, val safe: Boolean = true)

/** Tout ce qui est écrit ici est vérifié par un test : Jarvis comprend chaque phrase sans IA. */
internal val EXAMPLES = listOf(
    "Applications" to listOf(Example("ouvre YouTube"), Example("ouvre TikTok et scrolle trois fois"), Example("ouvre Discord, scrolle et ouvre mes mails"), Example("vidéo suivante"), Example("va sur le Play Store et télécharge Discord", false), Example("clique sur Rechercher", false), Example("clique sur le troisième son", false), Example("va dans la bibliothèque", false), Example("écris bonjour", false)),
    "Appels et messages" to listOf(Example("appelle Maman", false), Example("envoie un message WhatsApp à Karim pour dire que j'arrive", false), Example("lis mes notifications")),
    "Temps" to listOf(Example("mets un réveil à 7 heures 30", false), Example("mets un minuteur de 10 minutes"), Example("rappelle-moi demain à 8 heures de sortir les poubelles", false), Example("quels sont mes rappels ?"), Example("à 6 heures 30, télécharge Discord", false), Example("dans 20 minutes, coupe le son", false), Example("qu'est-ce que tu dois faire ?"), Example("quelle heure est-il ?")),
    "Musique et téléphone" to listOf(Example("mets Stromae sur Spotify"), Example("rentre dans le son", false), Example("mets les paroles", false), Example("appuie sur la parole on se voit demain", false), Example("monte le volume"), Example("allume la lampe"), Example("fais une capture d'écran"), Example("emmène-moi à la gare", false)),
    "Ce qu'il apprend" to listOf(Example("retiens que ma voiture est au deuxième sous-sol", false), Example("que sais-tu de moi ?"), Example("quand je dis la zique, ouvre Spotify", false), Example("quand je dis bonne nuit, coupe le son et éteins la lampe", false), Example("regarde-moi faire", false), Example("encore")),
)
internal val AI_EXAMPLES = listOf(Example("où est ma voiture ?"), Example("qu'est-ce que tu vois ?"), Example("quel temps fera-t-il demain à Lyon ?"), Example("ouvre WhatsApp et résume mes derniers messages"), Example("explique-moi un trou noir en deux phrases"))

@Composable
fun HelpPage(ready: Ready, nav: Nav) = Page("Ce que tu peux dire", nav.back) {
    val context = LocalContext.current
    val running by JarvisState.running.collectAsStateWithLifecycle()
    Hint(if (running) "Commence par « Jarvis ». Touche une phrase avec ▶ pour l'essayer." else "Démarre Jarvis, puis commence tes phrases par son nom.")
    @Composable fun Group(title: String, examples: List<Example>) {
        Heading(title)
        Panel {
            examples.forEach { example ->
                val tap = running && example.safe
                Item(example.text.replaceFirstChar(Char::uppercase), icon = if (tap) R.drawable.ic_play else R.drawable.ic_mic, onClick = if (tap) ({ JarvisService.send(context, JarvisService.ACTION_ORDER, example.text); nav.open(Place.HOME) }) else null)
            }
        }
    }
    EXAMPLES.forEach { (title, examples) -> Group(title, examples) }
    if (ready.key) Group("Avec l'intelligence", AI_EXAMPLES)
    Heading("Lui montrer")
    Panel {
        Hint("Dis « Jarvis, regarde-moi faire », puis la phrase qui le refera. Fais les gestes dans ton appli, puis touche Terminer ou dis « c'est bon ». Pour recommencer : « recommence ». Pour renoncer : « annule ».")
        Hint("Pour « la première vidéo » plutôt que cette vidéo-là, dis pendant que tu montres : « Jarvis, clique sur la première vidéo ».")
    }
    Heading("Discuter")
    Panel {
        Hint("Touche l'orbe et parle normalement : il répond tout de suite et tu enchaînes sans redire son nom. Pour finir, dis « merci, c'est tout », ou ne dis plus rien.")
        Hint("Pour lui couper la parole : « stop », « Jarvis », ✋ devant la caméra, ou un appui sur l'orbe.")
    }
    Heading("Les gestes")
    GestureList()
}
