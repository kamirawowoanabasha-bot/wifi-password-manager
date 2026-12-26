package com.jarvis.perso

import android.content.Context
import android.content.Intent
import android.provider.Settings as AndroidSettings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.EyesMode
import com.jarvis.perso.core.NameLearner
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

@Composable
fun SettingsPage(ready: Ready, nav: Nav) = Page("Réglages", null) {
    val settings = LocalSettings.current
    val context = LocalContext.current
    val natural by Pack.VOICE.status.collectAsStateWithLifecycle()
    val ear by Pack.EAR.status.collectAsStateWithLifecycle()
    val facts by Memory.flow.collectAsStateWithLifecycle()
    val ways by Learned.wayFlow.collectAsStateWithLifecycle()
    val answers by Learned.answerFlow.collectAsStateWithLifecycle()
    val routines by Routines.flow.collectAsStateWithLifecycle()
    val reminders by Reminders.flow.collectAsStateWithLifecycle()
    val hearsWell = ear == PackStore.Status.Ready
    val speaksWell = natural == PackStore.Status.Ready && settings.naturalVoice
    remember { Pack.entries.forEach { PackStore(context, it).refresh() } }

    Heading("Parler avec lui")
    Panel {
        Door(R.drawable.ic_voice, "Sa voix", if (speaksWell) "Naturelle : " + speakerName(settings.speaker) else "Voix du téléphone", nav, Place.VOICE)
        Door(R.drawable.ic_ear, "Son écoute", if (hearsWell) "Précise" else "Normale", nav, Place.EAR)
        Door(R.drawable.ic_live, "Conversation en direct", if (!ready.key || settings.usesClaude) "Il manque la clé gratuite de Google" else if (settings.live) "Activée" else "Coupée", nav, Place.LIVE)
    }
    Heading("Ce qu'il sait")
    Panel {
        Door(R.drawable.ic_brain, "Intelligence et caractère", (if (!ready.key) "Aucune clé" else if (settings.usesClaude) "Claude" else "Google, gratuite") + " · " + settings.style.label, nav, Place.BRAIN)
        Door(R.drawable.ic_memory, "Mémoire", count(listOf(facts, ways, answers).sumOf { it.orEmpty().size }, "chose retenue", "choses retenues", "Rien de retenu"), nav, Place.MEMORY)
        Door(R.drawable.ic_bolt, "Routines et mots à lui", count(routines.orEmpty().size, "routine", "routines", "Plusieurs ordres en une phrase"), nav, Place.ROUTINES)
        Door(R.drawable.ic_bell, "Rappels", count(reminders.orEmpty().size, "rappel prévu", "rappels prévus", "Aucun rappel"), nav, Place.REMINDERS)
    }
    Heading("Ton téléphone")
    Panel {
        Door(R.drawable.ic_hand, "Gestes et caméra", if (settings.guardGesture) "✌️ les active" else "À la voix seulement", nav, Place.GESTURES)
        Door(R.drawable.ic_palette, "Apparence", settings.accent.label, nav, Place.LOOKS)
        val missing = listOf(ready.permissions, ready.control, ready.staysOn).count { !it }
        Door(R.drawable.ic_phone, "Téléphone et autorisations", count(missing, "chose à régler", "choses à régler", "Tout est en place"), nav, Place.PHONE)
        Door(R.drawable.ic_info, "À propos", "Vie privée, version, diagnostic", nav, Place.ABOUT)
    }
}

private fun count(n: Int, one: String, many: String, none: String) = when (n) { 0 -> none; 1 -> "1 $one"; else -> "$n $many" }

private fun speakerName(id: Int) = NaturalVoice.SPEAKERS.firstOrNull { it.first == id }?.second?.substringBefore(',').orEmpty()

@Composable
private fun Door(icon: Int, title: String, about: String, nav: Nav, to: Place) = Row(
    Modifier.fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(role = Role.Button) { nav.open(to) }.padding(vertical = 7.dp), Arrangement.spacedBy(15.dp), Alignment.CenterVertically,
) {
    Glyph(icon)
    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) { Strong(title); Hint(about) }
    Glyph(R.drawable.ic_next, tint = MaterialTheme.colorScheme.outline)
}

// --- Voix ---

/** Fait entendre la voix choisie, même quand Jarvis est éteint. */
private class Sampler(private val context: Context, private val settings: Settings) {
    private val scope = MainScope()
    private var voice: Voice? = null
    private var job: Job? = null

    fun play() {
        if (JarvisState.running.value) { JarvisService.send(context, JarvisService.ACTION_SAMPLE, SAMPLE); return }
        val mine = voice ?: Voice(context, settings).also { made ->
            val store = PackStore(context, Pack.VOICE)
            if (Pack.VOICE.status.value == PackStore.Status.Ready) store.open()?.let { made.attach(NaturalVoice.from(it, store)) }
            voice = made
        }
        mine.stop()
        job?.cancel()
        job = scope.launch { mine.speak(SAMPLE) }
    }

    fun release() { scope.cancel(); voice?.release() }

    private companion object { const val SAMPLE = "Bonjour, je suis Jarvis. Voilà à quoi ressemble ma voix." }
}

@Composable
fun VoicePage(nav: Nav) = Page("Sa voix", nav.back) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val status by Pack.VOICE.status.collectAsStateWithLifecycle()
    val slow by NaturalVoice.tooSlow.collectAsStateWithLifecycle()
    val natural by setting { naturalVoice }
    val speaker by setting { speaker }
    val chimes by setting { chimes }
    val sampler = remember { Sampler(context, settings) }
    DisposableEffect(Unit) { onDispose { sampler.release() } }
    val ready = status == PackStore.Status.Ready

    PackCard(Pack.VOICE, "Voix naturelle", "Une voix bien plus humaine que celle du téléphone, sans Internet. À télécharger une seule fois en Wi-Fi : 130 Mo.", "Installée. Elle marche sans Internet.")
    if (ready && slow) Text("Ton téléphone a du mal à suivre avec cette voix : pour ne pas hacher ses phrases, Jarvis a repris celle du téléphone.", color = MaterialTheme.colorScheme.error, fontSize = 14.sp)
    if (ready) Panel {
        Toggle("Utiliser la voix naturelle", "Sinon, Jarvis reprend la voix du téléphone.", natural) { settings.naturalVoice = it }
        if (natural) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Hint("Touche une voix pour la choisir et l'écouter.")
            NaturalVoice.SPEAKERS.forEach { (id, label) ->
                Row(
                    Modifier.fillMaxWidth().selectable(id == speaker, role = Role.RadioButton) { settings.speaker = id; sampler.play() }.padding(vertical = 4.dp),
                    Arrangement.spacedBy(10.dp), Alignment.CenterVertically,
                ) { RadioButton(id == speaker, null); Text(label, Modifier.weight(1f)); Glyph(R.drawable.ic_play, tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
    Panel {
        var speed by remember { mutableFloatStateOf(settings.speed) }
        Strong("Vitesse : " + when { speed < 0.9f -> "lente"; speed < 1.1f -> "normale"; speed < 1.3f -> "rapide"; else -> "très rapide" })
        Slider(speed, { speed = it }, Modifier.semantics { contentDescription = "Vitesse de la voix" }, valueRange = 0.7f..1.5f, steps = 7, onValueChangeFinished = { settings.speed = speed })
        SideButton("Écouter") { settings.speed = speed; sampler.play() }
    }
    Panel { Toggle("Petits sons", "Un signal quand il commence et quand il arrête d'écouter.", chimes) { settings.chimes = it } }
}

// --- Écoute ---

@Composable
fun EarPage(ready: Ready, nav: Nav) = Page("Son écoute", nav.back) {
    val settings = LocalSettings.current
    val far by setting { hearFar }
    val follow by setting { followUp }
    val cut by setting { interruptible }
    val duck by setting { duck }
    LessonPanel(ready, nav)
    PackCard(
        Pack.EAR, "Écoute précise", "Pour que Jarvis se trompe beaucoup moins sur les mots. À télécharger une seule fois en Wi-Fi : 490 Mo, et 1,5 Go libres pendant l'installation. Ensuite, ta voix reste sur le téléphone.",
        "Installée. Jarvis réécoute chaque demande avec un moteur bien plus précis, sans Internet.",
    )
    Panel {
        Toggle("Entendre de loin", "Amplifie ta voix quand tu parles doucement ou que le téléphone est loin.", far) { settings.hearFar = it }
        Toggle("Enchaîner les ordres", "Pendant 6 secondes après sa réponse, pas besoin de redire « Jarvis ».", follow) { settings.followUp = it }
        Toggle("Pouvoir lui couper la parole", "Dis « stop » ou « Jarvis » pendant qu'il parle.", cut) { settings.interruptible = it }
        Toggle("Baisser la musique", "Le temps que vous vous parliez.", duck) { settings.duck = it }
    }
}

/** L'utilisateur lit quelques phrases, et Jarvis retient sa façon de dire « Jarvis ». */
@Composable
private fun LessonPanel(ready: Ready, nav: Nav) = Panel {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val lesson by JarvisState.lesson.collectAsStateWithLifecycle()
    val phase by JarvisState.phase.collectAsStateWithLifecycle()
    val names by setting { heardNames }
    val count = NameLearner.LESSON.size
    fun start() = if (ready.microphone) JarvisService.send(context, JarvisService.ACTION_LESSON) else nav.askPermissions()
    fun stop() { if (JarvisState.lesson.value != null) JarvisService.send(context, JarvisService.ACTION_LESSON_OVER) }
    DisposableEffect(Unit) { onDispose { stop() } }

    Strong("Reconnaître ta voix")
    val now = lesson
    val phrase = now?.phrase
    when {
        now == null -> {
            Hint("Il ne réagit pas toujours quand tu l'appelles ? Lis-lui $count petites phrases : il retient ta façon de dire « Jarvis ».")
            MainButton("Commencer") { start() }
        }
        phase == JarvisState.Phase.LOADING -> Hint("Une seconde, il ouvre l'oreille…")
        phrase != null -> {
            LinearProgressIndicator({ now.step / count.toFloat() }, Modifier.fillMaxWidth(), trackColor = MaterialTheme.colorScheme.outlineVariant, drawStopIndicator = {})
            Hint("Dis à voix haute, d'une seule traite :")
            Text("« $phrase »", color = MaterialTheme.colorScheme.primary, fontSize = 21.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold)
            Hint(now.heard?.let { "Il a entendu « $it ». Redis-la, un peu plus près du téléphone." } ?: "Phrase ${now.step + 1} sur $count. Rien ne sera exécuté.")
            SideButton("Arrêter") { stop() }
        }
        else -> {
            Hint(
                when {
                    now.learned.isNotEmpty() -> "C'est fini. Il a retenu ta façon de dire « Jarvis »."
                    now.recognized >= count - 1 -> "C'est fini. Il te reconnaît déjà très bien."
                    now.recognized > 0 -> "C'est fini. Il t'a reconnu ${now.recognized} fois sur $count."
                    else -> "Il t'a mal entendu. Recommence plus près du téléphone, sans bruit autour."
                },
            )
            SideButton("Recommencer") { start() }
        }
    }
    if (names.isNotEmpty() && phrase == null) {
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Hint("Suivi d'un ordre clair, tout ceci veut dire « Jarvis » pour lui : " + names.sorted().joinToString(", ") { "« $it »" } + ".")
        SideButton("Oublier") { settings.heardNames = emptySet() }
    }
}

// --- Conversation en direct ---

@Composable
fun LivePage(ready: Ready, nav: Nav) = Page("Conversation en direct", nav.back) {
    val settings = LocalSettings.current
    val on by setting { live }
    val voice by setting { liveVoice }
    val silence by setting { liveSilence }
    val over by setting { liveTalkOver }
    val problem by JarvisState.liveProblem.collectAsStateWithLifecycle()
    Hint("Touche l'orbe, ou dis « Jarvis » puis pose ta question : vous parlez comme au téléphone. Il répond aussitôt, se souvient de ce que vous venez de dire et peut agir pendant que vous discutez.")
    if (!ready.key || settings.usesClaude) Panel {
        Strong("Il faut la clé gratuite de Google")
        Hint("Sans elle, Jarvis répond comme avant, une demande à la fois.")
        MainButton("Ajouter ma clé") { nav.open(Place.BRAIN) }
    }
    Panel {
        Toggle("Discuter en direct", null, on) { settings.live = it }
        problem?.let { Text("Dernier essai : $it", color = MaterialTheme.colorScheme.error) }
        Hint("Pendant la conversation, ce que capte le micro est envoyé à Google. Le reste du temps, rien n'est envoyé : c'est ton téléphone qui guette « Jarvis ».")
    }
    if (on) {
        Panel {
            Strong("Il raccroche après un silence de")
            Choices(listOf(8 to "8 s", 12 to "12 s", 20 to "20 s", 40 to "40 s"), silence) { settings.liveSilence = it }
        }
        Panel {
            Strong("Sa voix en direct")
            Hint("Ces voix viennent de Google, elles sont différentes de celles du téléphone.")
            Choices(LiveLink.VOICES.map { (name, about) -> name to "$name : $about" }, voice) { settings.liveVoice = it }
        }
        Panel { Toggle("Parler en même temps que lui", "Avec un casque filaire, c'est automatique. Sur le haut-parleur, il risque de s'entendre lui-même et de se couper.", over) { settings.liveTalkOver = it } }
    }
}

// --- Intelligence et caractère ---

@Composable
fun BrainPage(ready: Ready, nav: Nav) = Page("Intelligence et caractère", nav.back) {
    val settings = LocalSettings.current
    val style by setting { style }
    val detailed by setting { detailed }
    KeyCard(ready.key, nav.refresh)
    Panel { NameField() }
    Panel {
        Strong("Son caractère")
        Choices(Style.entries.map { it to it.label }, style) { settings.style = it }
        Toggle("Réponses détaillées", "Sinon, il répond en une ou deux phrases.", detailed) { settings.detailed = it }
        Hint("Le caractère s'entend dans les réponses de l'IA. Les ordres simples gardent leurs réponses courtes.")
    }
}

@Composable
fun NameField() {
    val settings = LocalSettings.current
    var name by rememberSaveable { mutableStateOf(settings.userName) }
    Strong("Comment t'appeler ?")
    OutlinedTextField(
        name, { name = it.take(30); settings.userName = name }, Modifier.fillMaxWidth(), label = { Text("Ton prénom ou un surnom") }, singleLine = true,
        keyboardOptions = KeyboardOptions(KeyboardCapitalization.Words, imeAction = ImeAction.Done),
    )
}

// --- Mémoire ---

@Composable
fun MemoryPage(nav: Nav) = Page("Mémoire", nav.back) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val memory = remember { Memory(context) }
    val learned = remember { Learned(context) }
    val facts by Memory.flow.collectAsStateWithLifecycle()
    val ways by Learned.wayFlow.collectAsStateWithLifecycle()
    val answers by Learned.answerFlow.collectAsStateWithLifecycle()
    var asking by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf(false) }
    Heading("Ce que tu lui as dit")
    Panel {
        AddLine("Ajouter une chose à retenir") { problem = !memory.remember(it); !problem }
        if (problem) Text("Ça ressemble à un code ou à un mot de passe : Jarvis ne garde pas ce genre de choses.", color = MaterialTheme.colorScheme.error)
        Newest(facts.orEmpty()) { fact -> Item(fact, onDelete = { memory.forget(fact) }) }
        if (facts.isNullOrEmpty()) Hint("Dis « Jarvis, retiens que ma voiture est au deuxième sous-sol », puis plus tard « où est ma voiture ? ». Pour effacer : « oublie ma voiture ».")
        else Hint("Ces notes sont jointes à tes questions quand c'est l'IA qui répond, donc envoyées à ${if (settings.usesClaude) "Anthropic" else "Google"} : n'y mets rien de secret.")
    }
    Heading("Ce qu'il a appris à faire")
    Panel {
        if (ways.isNullOrEmpty()) Hint("Quand l'IA réussit une demande dans une appli, ou quand tu lui montres comment faire (« Jarvis, regarde-moi faire »), il retient les gestes. La fois d'après, il les refait tout seul : sans IA, donc sans crédit.")
        Newest(ways.orEmpty()) { way -> Item("« ${way.request.replaceFirstChar(Char::uppercase)} »", way.orders.replace("\n", ", puis ")) { learned.forget(way) } }
    }
    Heading("Les réponses qu'il connaît")
    Panel {
        if (answers.isNullOrEmpty()) Hint("Il garde les réponses de l'IA. Celles qui ne changent pas, il les redit aussitôt ; les autres, seulement si l'IA n'est plus là. Tu peux dire « retiens ta réponse ».")
        Newest(answers.orEmpty()) { answer -> Item(answer.question.replaceFirstChar(Char::uppercase), answer.text) { learned.forget(answer) } }
    }
    val paths = remember { Paths(context) }
    if (listOf(facts, ways, answers).any { !it.isNullOrEmpty() } || !paths.empty) SideButton("Tout oublier") { asking = true }
    Hint("Tout reste sur ton téléphone, même quand ton crédit est fini ou que tu changes de clé. S'il a mal appris, dis « c'est pas ça ».")
    if (asking) Confirm("Oublier tout ce que Jarvis a retenu ? Tes routines restent.", "Tout oublier") { if (it) { memory.clear(); learned.clear(); paths.clear() }; asking = false }
}

/** Les plus récents d'abord, et le reste à la demande. */
@Composable
private fun <T> Newest(all: List<T>, item: @Composable (T) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    all.asReversed().take(if (open) all.size else FEW).forEach { item(it) }
    if (all.size > FEW && !open) SideButton("Voir les ${all.size - FEW} autres") { open = true }
}

private const val FEW = 6

/** Champ d'ajout. [add] renvoie faux si la ligne est refusée. */
@Composable
private fun AddLine(label: String, add: (String) -> Boolean) {
    var text by rememberSaveable { mutableStateOf("") }
    fun go() { if (text.isNotBlank() && add(text)) text = "" }
    OutlinedTextField(
        text, { text = it }, Modifier.fillMaxWidth(), label = { Text(label) }, keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { go() }), trailingIcon = { IconButton(::go, enabled = text.isNotBlank()) { Glyph(R.drawable.ic_add, about = "Ajouter") } },
    )
}

// --- Routines ---

/** Routines proposées toutes prêtes. */
internal val ROUTINE_IDEAS = listOf(
    Routine("bonne nuit", "éteins la lampe, volume à 0 et mets un réveil à 7 heures"),
    Routine("je conduis", "volume à 80 et ouvre Waze"),
    Routine("on se détend", "volume à 40 et mets de la musique douce sur Spotify"),
    Routine("je révise", "volume à 0 et mets un minuteur de 25 minutes"),
)

@Composable
fun RoutinesPage(nav: Nav) = Page("Routines et mots à lui", nav.back) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val routines = remember { Routines(context) }
    val all by Routines.flow.collectAsStateWithLifecycle()
    val words by setting { taughtWords() }
    val running by JarvisState.running.collectAsStateWithLifecycle()
    var name by rememberSaveable { mutableStateOf("") }
    var orders by rememberSaveable { mutableStateOf("") }
    Hint("Une phrase à toi déclenche plusieurs ordres. À la voix : « Jarvis, quand je dis bonne nuit, coupe le son et éteins la lampe ».")
    if (!all.isNullOrEmpty()) Panel {
        all.orEmpty().forEach { routine ->
            Item("« ${routine.name} »", routine.orders, R.drawable.ic_play, { JarvisService.send(context, JarvisService.ACTION_ORDER, routine.name) }) { routines.remove(routine) }
        }
    }
    Panel {
        Strong("Nouvelle routine")
        OutlinedTextField(name, { name = it.take(60) }, Modifier.fillMaxWidth(), label = { Text("Quand je dis…") }, singleLine = true)
        remember(name, all) { routines.same(name) }.forEach { old -> Hint("Remplacera « ${old.name} »" + if (normalize(old.name) == normalize(name)) "." else ", qui s'entend pareil.") }
        OutlinedTextField(orders, { orders = it.take(400) }, Modifier.fillMaxWidth(), label = { Text("Jarvis fait…") }, minLines = 2)
        val steps = remember(orders) { if (orders.isBlank()) emptyList() else CommandParser.plan(orders) }
        steps.forEach { Text("${if (it.command != null) "✓" else "?"}  ${it.text}", color = if (it.command != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant) }
        if (steps.any { it.command == null }) Hint("Les lignes avec « ? » demanderont l'aide de l'IA.")
        MainButton("Enregistrer", enabled = name.isNotBlank() && orders.isNotBlank()) { routines.add(name, orders); name = ""; orders = "" }
    }
    Panel {
        Strong("Ou montre-lui, une seule fois")
        Hint("Dis « Jarvis, regarde-moi faire », donne la phrase, puis fais les gestes dans ton appli et touche Terminer. Il les note, et les refait ensuite tout seul. Il ne regarde ni les mots de passe, ni les numéros de carte, ni les applis de banque.")
        if (running) SideButton(if (name.isBlank()) "Lui montrer les gestes" else "Lui montrer « ${name.trim().take(28)} »") {
            JarvisService.send(context, JarvisService.ACTION_SHOW, name.trim()); name = ""; nav.open(Place.HOME)
        } else Hint("Démarre Jarvis sur l'accueil, puis reviens ici.")
    }
    val ideas = ROUTINE_IDEAS.filter { idea -> all.orEmpty().none { it.name == idea.name } }
    if (ideas.isNotEmpty()) {
        Heading("Idées à ajouter")
        Panel { ideas.forEach { idea -> Item("« ${idea.name} »", idea.orders, R.drawable.ic_add, { routines.add(idea.name, idea.orders) }) } }
    }
    Heading("Tes mots pour tes applis")
    Panel {
        Hint("S'il ne reconnaît pas le nom d'une appli, dis : « quand je dis la zique, ouvre Spotify ».")
        val apps = context.packageManager
        words.forEach { (word, app) -> Item("« $word »", runCatching { apps.getApplicationLabel(apps.getApplicationInfo(app, 0)).toString() }.getOrDefault("Application supprimée")) { settings.forgetWord(word) } }
    }
}

@Composable
private fun Item(title: String, about: String, onDelete: () -> Unit) = Item(title, about, null, null, onDelete)

// --- Rappels ---

@Composable
fun RemindersPage(nav: Nav) = Page("Rappels", nav.back) {
    val context = LocalContext.current
    val reminders = remember { Reminders(context) }
    val all by Reminders.flow.collectAsStateWithLifecycle()
    Hint("Dis « Jarvis, rappelle-moi dans 20 minutes de sortir le plat » ou « rappelle-moi demain à 8 heures d'appeler le médecin ». Ça sonne même si Jarvis est éteint.")
    Hint("Il peut aussi agir tout seul à l'heure que tu veux : « Jarvis, à 6 h 30, télécharge Discord », ou « à 20 heures, ouvre Netflix ».")
    val (orders, notes) = all.orEmpty().sortedBy { it.at }.partition { it.orders != null }
    if (orders.isNotEmpty()) Panel {
        Strong("Ce que Jarvis fera tout seul")
        orders.forEach { order -> Item(order.what, reminders.describe(order).replaceFirstChar(Char::uppercase), R.drawable.ic_bolt, onDelete = { reminders.remove(order) }) }
        Hint("Si ton téléphone se verrouille avec un code, il faudra le déverrouiller à cette heure-là, ou garder Jarvis éveillé : branche ton téléphone, puis touche ce bouton.")
        SideButton("Rester éveillé jusque-là") { context.startActivity(WakeActivity.intent(context, watch = true)) }
    }
    Panel {
        notes.forEach { reminder ->
            Item(reminder.what.replaceFirstChar(Char::uppercase).ifEmpty { "Rappel" }, reminders.describe(reminder).replaceFirstChar(Char::uppercase), R.drawable.ic_bell, onDelete = { reminders.remove(reminder) })
        }
        if (notes.isEmpty()) Hint("Aucun rappel pour l'instant.")
    }
}

// --- Gestes ---

private val GESTURES = listOf(
    "☝️" to "Vidéo ou page suivante. Garde-le : ça défile tout seul", "✋" to "Pause ou lecture. Pendant qu'il parle ou travaille : stop", "✊" to "Retour", "👍" to "Tiens-le : le son monte (ou « oui »)",
    "👎" to "Tiens-le : le son baisse (ou « non »)", "✌️" to "Active les gestes. Refais-le et Jarvis t'écoute", "🤟" to "Écran d'accueil",
)

@Composable
fun GestureList() = Panel { GESTURES.forEach { (sign, does) -> Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) { Text(sign); Text(does) } } }

@Composable
fun GesturesPage(nav: Nav) = Page("Gestes et caméra", nav.back) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val guard by setting { guardGesture }
    val running by JarvisState.running.collectAsStateWithLifecycle()
    val eyes by JarvisState.eyes.collectAsStateWithLifecycle()
    val seen by JarvisState.seen.collectAsStateWithLifecycle()
    Panel {
        Toggle(
            "Activer les gestes avec ✌️",
            if (guard) "Lève deux doigts, sans rien dire. Pour voir ce signe, la caméra avant reste ouverte tant que l'écran est allumé : le point vert d'Android est normal et la batterie baisse plus vite. Aucune image n'est gardée ni envoyée."
            else "Dis « Jarvis, active la caméra » pour utiliser les gestes.",
            guard,
        ) { settings.guardGesture = it; if (running) JarvisService.send(context, JarvisService.ACTION_GUARD) }
    }
    if (running && eyes != EyesMode.OFF && seen.isNotBlank()) Panel { Strong("Ce que voit la caméra"); Text(seen, color = MaterialTheme.colorScheme.primary) }
    GestureList()
    Hint("Montre ta main entière un court instant, de près ou à deux mètres, au milieu ou sur le côté. Garde ✊ un peu plus longtemps. Pour ✋, tourne la paume vers l'écran. Pour arrêter : « Jarvis, arrête les gestes », ou « Jarvis, éteins la caméra » pour tout couper.")
}

// --- Apparence ---

@Composable
fun LooksPage(nav: Nav) = Page("Apparence", nav.back) {
    val settings = LocalSettings.current
    val accent by setting { accent }
    val calm by setting { calm }
    val glow by setting { glow }
    Reactor(JarvisState.Phase.WAITING, "Aperçu", Modifier.size(210.dp).align(Alignment.CenterHorizontally)) {}
    Panel {
        Strong("Couleur")
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Accent.entries.forEach { choice ->
                Box(
                    Modifier.size(46.dp).clip(CircleShape).background(Color(choice.argb)).border(3.dp, if (choice == accent) Color.White else Color.Transparent, CircleShape)
                        .selectable(choice == accent, role = Role.RadioButton) { settings.accent = choice }.semantics { contentDescription = choice.label },
                    Alignment.Center,
                ) { if (choice == accent) Glyph(R.drawable.ic_check, tint = Color(0xFF04202B)) }
            }
        }
        Hint(accent.label)
    }
    Panel {
        Toggle("Lueur autour de l'écran", "Dans les autres applis, le bord de l'écran s'éclaire quand Jarvis écoute ou travaille.", glow) { settings.glow = it }
        Toggle("Animations calmes", "L'orbe ne bouge plus qu'avec la voix.", calm) { settings.calm = it }
    }
}

// --- Téléphone ---

@Composable
fun PhonePage(ready: Ready, nav: Nav) = Page("Téléphone et autorisations", nav.back) {
    val context = LocalContext.current
    PermissionsCard(ready, nav)
    ControlCard(ready.control)
    BatteryCard(ready.staysOn, nav.refresh)
    Panel {
        Strong("Appeler Jarvis avec un bouton")
        Hint("Choisis Jarvis comme « application d'assistant numérique » : un appui long sur le bouton d'accueil ou de marche le fera t'écouter, dans n'importe quelle appli.")
        SideButton("Choisir l'assistant") { runCatching { context.startActivity(Intent(AndroidSettings.ACTION_VOICE_INPUT_SETTINGS)) } }
    }
}

// --- À propos ---

@Composable
fun AboutPage(nav: Nav) = Page("À propos", nav.back) {
    val context = LocalContext.current
    val settings = LocalSettings.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName }
    Panel { Strong("Version $version"); Hint(KeepAlive.phone(context)); SideButton("Refaire l'installation guidée") { settings.welcomed = false; nav.open(Place.SETUP) } }
    Panel {
        Strong("Ta vie privée")
        val ai = if (settings.usesClaude) "Anthropic" else "Google"
        Hint("Ton téléphone guette « Jarvis », reconnaît les ordres simples et lit tes gestes tout seul : rien ne sort.")
        Hint("Avec une clé d'IA, ce qu'il ne sait pas faire seul est envoyé à $ai : ta demande et son enregistrement, vos derniers échanges, ce qu'il a retenu de toi, l'écran concerné et les photos demandées. Pendant une conversation en direct, Google reçoit aussi le son du micro.")
        Hint("La discussion, la mémoire, les routines et les rappels sont gardés sur le téléphone. Ta clé est chiffrée. Jarvis ne lit jamais les applis de banque et de mots de passe.")
        Hint("Quand tu lui montres des gestes, il note le nom des boutons touchés et ce que tu écris, pour le refaire. Cela reste sur le téléphone. Il s'arrête net devant un mot de passe, un numéro de carte ou une appli de banque, et n'en garde rien.")
    }
    Panel { Strong("Derniers arrêts"); Hint(remember { KeepAlive.lastStops(context) }.ifEmpty { listOf("Aucun") }.joinToString("\n")) }
    Panel {
        Strong("Merci à")
        Hint("sherpa-onnx, Kroko, Parakeet (NVIDIA), Supertonic et Silero pour l'écoute et la voix ; MediaPipe et LiteRT (Google) pour les gestes ; OkHttp ; la police Oxanium et les icônes Material Symbols. Et aux Jarvis libres qui ont inspiré cette version : KMJ-JARVIS, OpenPhoneUse, Mark-L, ethanplusai/jarvis, isair/jarvis.")
    }
}
