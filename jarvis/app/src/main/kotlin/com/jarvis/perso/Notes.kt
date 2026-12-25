package com.jarvis.perso

import android.content.Context
import androidx.core.content.edit
import com.jarvis.perso.core.CommandParser
import com.jarvis.perso.core.Facts
import com.jarvis.perso.core.Phrasebook
import com.jarvis.perso.core.Questions
import com.jarvis.perso.core.Recipes
import com.jarvis.perso.core.WakeWord
import com.jarvis.perso.core.levenshtein
import com.jarvis.perso.core.normalize
import com.jarvis.perso.core.similarity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Une petite liste gardée sur le téléphone. */
internal class Shelf(context: Context, private val key: String) {
    private val prefs = context.applicationContext.getSharedPreferences("notes", Context.MODE_PRIVATE)
    fun read(): List<JSONObject> = runCatching { JSONArray(prefs.getString(key, "[]")).let { list -> List(list.length()) { list.getJSONObject(it) } } }.getOrDefault(emptyList())
    fun write(items: List<JSONObject>) = prefs.edit { putString(key, JSONArray(items).toString()) }
}

/** Ce que l'utilisateur a demandé de retenir. L'IA le reçoit avec chaque demande, pour mieux répondre. */
class Memory(context: Context) {
    private val shelf = Shelf(context, "memoire")

    init { if (current.value == null) current.value = shelf.read().map { it.getString("texte") } }

    val facts: List<String> get() = current.value.orEmpty()

    private fun save(facts: List<String>) { current.value = facts; shelf.write(facts.map { JSONObject().put("texte", it) }) }

    /** Renvoie faux si ça ressemble à un secret : la mémoire part avec les demandes faites à l'IA. Une information plus récente remplace l'ancienne. */
    fun remember(fact: String): Boolean {
        val text = fact.trim().trimEnd('.').take(300)
        if (text.isEmpty() || SECRET.containsMatchIn(normalize(text))) return false
        save((facts.filterNot { normalize(it) == normalize(text) || Facts.replaces(text, it) } + text.replaceFirstChar(Char::uppercase)).takeLast(MAX))
        return true
    }

    /** Les souvenirs qui parlent de [about]. */
    fun about(about: String): List<String> = facts.filter { speaks(it, about) }

    fun forget(fact: String) = save(facts - fact)
    fun clear() = save(emptyList())

    companion object {
        private const val MAX = 100

        /** [note] parle de [about] : on y retrouve l'essentiel de ses mots. */
        internal fun speaks(note: String, about: String): Boolean {
            fun words(text: String) = normalize(text).split(' ').filter { it.length > 2 && it !in SMALL }
            val wanted = words(about)
            val said = words(note)
            return wanted.isNotEmpty() && (similarity(note, about) > 0.8 || wanted.count { w -> said.any { it == w || w.length > 4 && levenshtein(it, w) <= 1 } } >= maxOf(1, wanted.size * 2 / 3))
        }

        private val current = MutableStateFlow<List<String>?>(null)
        val flow: StateFlow<List<String>?> get() = current
        private val SECRET = Regex("\\b(?:mot de passe|mots de passe|code (?:pin|secret|de (?:ma |la )?carte|de securite|bancaire)|carte (?:bancaire|bleue|de credit)|numero de carte|iban|cryptogramme)\\b")
        private val SMALL = setOf("que", "qui", "mon", "mes", "ton", "tes", "son", "ses", "les", "des", "une", "est", "sont", "suis", "pour", "dans", "avec", "sur", "appelle", "elle", "lui")
        internal fun reload() { current.value = null }
    }
}

/**
 * Ce que l'IA lui a appris, et qu'il sait ensuite refaire ou redire sans elle : ni clé, ni crédit, ni Internet.
 * Rien ne s'efface quand la clé change ou que le crédit finit.
 */
class Learned(context: Context) {
    /** Les ordres simples qui font [request], dite aussi comme dans [others]. [place] : l'application où il faut déjà être, si rien ne l'ouvre. */
    data class Way(val request: String, val orders: String, val place: String? = null, val others: List<String> = emptyList()) {
        private val senses by lazy { (others + request).map(Recipes::sense) }
        internal fun means(text: String) = means(Recipes.sense(text))
        internal fun means(sense: List<String>) = senses.any { Recipes.same(it, sense) }
    }

    /** [lasting] : la réponse vaut pour toujours. Sinon elle ne sert que si l'IA n'est pas là, avec sa date : [day], en jours depuis 1970. */
    data class Answer(val question: String, val text: String, val day: Long, val lasting: Boolean, val others: List<String> = emptyList()) {
        internal val keys by lazy { (others + question).mapTo(HashSet(), ::keyOf) }
    }

    private val wayShelf = Shelf(context, "gestes")
    private val answerShelf = Shelf(context, "reponses")

    init {
        if (allWays.value == null) allWays.value = wayShelf.read().map { Way(it.getString("demande"), it.getString("ordres"), it.optString("lieu").ifEmpty { null }, it.others()) }
        if (allAnswers.value == null) allAnswers.value = answerShelf.read().map { Answer(it.getString("question"), it.getString("reponse"), it.getLong("jour"), it.getBoolean("durable"), it.others()) }
    }

    val ways: List<Way> get() = allWays.value.orEmpty()
    val answers: List<Answer> get() = allAnswers.value.orEmpty()

    private fun saveWays(list: List<Way>) {
        allWays.value = list
        wayShelf.write(list.map { JSONObject().put("demande", it.request).put("ordres", it.orders).put("lieu", it.place.orEmpty()).put("autres", JSONArray(it.others)) })
    }

    private fun saveAnswers(list: List<Answer>) {
        allAnswers.value = list
        answerShelf.write(list.map { JSONObject().put("question", it.question).put("reponse", it.text).put("jour", it.day).put("durable", it.lasting).put("autres", JSONArray(it.others)) })
    }

    private fun JSONObject.others(): List<String> = optJSONArray("autres")?.let { list -> List(list.length(), list::getString) }.orEmpty()

    // --- Refaire ---

    /** La même demande, si l'on est au bon endroit : « like la vidéo » n'a pas les mêmes gestes partout. */
    fun way(request: String, front: String?): Way? = ways.takeIf { it.isNotEmpty() }?.let { all -> Recipes.sense(request).let { sense -> all.lastOrNull { (it.place == null || it.place == front) && it.means(sense) } } }

    /** Les ordres d'une demande presque pareille, à un nom ou un message près. */
    fun adapted(request: String, front: String?): String? =
        ways.asReversed().firstNotNullOfOrNull { way -> if (way.place == null || way.place == front) Recipes.adapt(way.request, way.orders, request) else null }

    /** Remplace la façon de faire d'avant, en gardant les autres mots avec lesquels on l'a demandée. */
    fun keep(way: Way) {
        val old = ways.filter { it.place == way.place && (way.others + way.request).any(it::means) }
        val others = (old.flatMap { it.others + it.request } + way.others).filterNot { Recipes.same(it, way.request) }.distinctBy(::normalize).takeLast(MAX_OTHERS)
        saveWays((ways - old.toSet() + way.copy(others = others)).takeLast(MAX_WAYS))
    }
    fun forget(way: Way) = saveWays(ways - way)

    // --- Redire ---

    fun answer(question: String): Answer? = answers.takeIf { it.isNotEmpty() }?.let { all -> keyOf(question).let { key -> all.lastOrNull { key in it.keys } } }

    /** Une réponse durable n'est pas remplacée par une réponse du jour. */
    fun keep(answer: Answer) {
        val old = answers.filter { known -> known.keys.any { it in answer.keys } }
        if (!answer.lasting && old.any { it.lasting }) return
        val others = (old.flatMap { it.others + it.question } + answer.others).filterNot { keyOf(it) == keyOf(answer.question) }.distinctBy(::keyOf).takeLast(MAX_OTHERS)
        saveAnswers((answers - old.toSet() + answer.copy(others = others)).takeLast(MAX_ANSWERS))
    }
    fun forget(answer: Answer) = saveAnswers(answers - answer)

    /** Oublie ce qu'il avait appris pour cette demande-là. Renvoie faux s'il n'y avait rien. */
    fun drop(request: String): Boolean {
        val gone = ways.filter { it.means(request) } to answer(request)
        if (gone.first.isNotEmpty()) saveWays(ways - gone.first.toSet())
        gone.second?.let(::forget)
        return gone.first.isNotEmpty() || gone.second != null
    }

    /** Oublie ce qui parle de [about], ou tout. Renvoie combien de choses. */
    fun clear(about: String? = null): Int {
        val (goneWays, goneAnswers) = ways.filter { about == null || Memory.speaks(it.request, about) } to answers.filter { about == null || Memory.speaks(it.question, about) }
        if (goneWays.isNotEmpty()) saveWays(ways - goneWays.toSet())
        if (goneAnswers.isNotEmpty()) saveAnswers(answers - goneAnswers.toSet())
        return goneWays.size + goneAnswers.size
    }

    companion object {
        private const val MAX_WAYS = 200
        private const val MAX_ANSWERS = 200
        private const val MAX_OTHERS = 6
        private val allWays = MutableStateFlow<List<Way>?>(null)
        private val allAnswers = MutableStateFlow<List<Answer>?>(null)
        val wayFlow: StateFlow<List<Way>?> get() = allWays
        val answerFlow: StateFlow<List<Answer>?> get() = allAnswers
        internal fun reload() { allWays.value = null; allAnswers.value = null }
        private fun keyOf(question: String) = Questions.key(question) ?: normalize(question)
    }
}

/** Ce que la petite oreille a écrit d'une demande. [call] : c'est la phrase entière, car elle n'y a pas reconnu « Jarvis ». */
class Draft(val text: String, val call: Boolean = false)

/**
 * « Quand je dis bonne nuit, coupe le son et éteins la lampe ». [shown] : ses gestes ont été montrés une fois, et non dictés.
 * [heard], [calls] : ce que la petite oreille a déjà écrit à la place de [name], voir [Phrasebook.Entry].
 */
data class Routine(val name: String, val orders: String, val shown: Boolean = false, val heard: Set<String> = emptySet(), val calls: Set<String> = emptySet())

class Routines(context: Context) {
    private val shelf = Shelf(context, "routines")

    init { if (current.value == null) show(shelf.read().map { Routine(it.getString("nom"), it.getString("ordres"), it.optBoolean("montree"), it.texts("entendu"), it.texts("appels")) }) }

    val all: List<Routine> get() = current.value.orEmpty()

    private fun JSONObject.texts(key: String): Set<String> = optJSONArray(key)?.let { list -> List(list.length()) { list.getString(it) }.toSet() }.orEmpty()

    private fun save(routines: List<Routine>) {
        show(routines)
        shelf.write(routines.map { JSONObject().put("nom", it.name).put("ordres", it.orders).put("montree", it.shown).put("entendu", JSONArray(it.heard)).put("appels", JSONArray(it.calls)) })
    }

    private fun change(routine: Routine) = save(all.map { if (it.name == routine.name) routine else it })

    /** Celles que cette phrase lancerait déjà : le même nom d'abord, puis ceux qui s'entendent pareil. */
    fun same(name: String): List<Routine> = all.filter { normalize(it.name) == normalize(name) } + all.filter { normalize(it.name) != normalize(name) && Phrasebook.same(it.name, name) }

    /**
     * Remplace celles que cette phrase lançait, sans oublier comment la petite oreille l'écrit.
     * [spoken] : ce nom a été dit. L'ancien est alors sans doute le mieux écrit des deux. Renvoie la routine telle qu'elle est gardée.
     */
    fun add(name: String, orders: String, shown: Boolean = false, spoken: Boolean = false): Routine {
        val olds = same(name)
        val kept = olds.firstOrNull()?.name?.takeIf { spoken } ?: name.trim()
        val heard = olds.flatMap { it.heard + normalize(it.name) }.toSet() + normalize(name) - normalize(kept)
        val routine = Routine(kept, orders.trim(), shown, heard.toList().takeLast(MAX).toSet(), olds.flatMap { it.calls }.takeLast(MAX).toSet())
        save(all - olds.toSet() + routine)
        return routine
    }

    fun remove(routine: Routine) = save(all.filterNot { it.name == routine.name })

    /** La routine dont [text] est le nom, même mal écrit par la petite oreille. */
    fun find(text: String): Routine? = named(Phrasebook.find(text))

    /** Celle dont le nom y ressemble, sans certitude. */
    fun near(text: String): Routine? = named(Phrasebook.near(text))

    private fun named(entry: Phrasebook.Entry?) = entry?.let { found -> all.firstOrNull { it.name == found.name } }

    /** Il a bien dit cette routine, et la petite oreille avait écrit [draft] : la prochaine fois, elle partira aussitôt. */
    fun heard(routine: Routine, draft: Draft) {
        val text = normalize(draft.text)
        if (text.length < 2 || Phrasebook.find(text) != null || CommandParser.isOrder(text) || !CommandParser.canTrigger(text)) return
        // Une phrase entière sans « Jarvis » doit être assez longue pour ne jamais être dite par hasard.
        if (draft.call && text.count { it == ' ' } < 2 && !WakeWord.maybe(text)) return
        if (!Phrasebook.plausible(if (draft.call) "jarvis ${routine.name}" else routine.name, text)) return
        val now = all.firstOrNull { it.name == routine.name } ?: return
        change(if (draft.call) now.copy(calls = (now.calls + text).toList().takeLast(MAX).toSet()) else now.copy(heard = (now.heard + text).toList().takeLast(MAX).toSet()))
    }

    /** [draft] voulait dire autre chose. */
    fun unheard(draft: Draft) {
        val text = normalize(draft.text)
        all.filter { text in it.heard || text in it.calls }.forEach { change(it.copy(heard = it.heard - text, calls = it.calls - text)) }
    }

    companion object {
        /** Autant de façons d'écrire chaque nom. */
        private const val MAX = 12
        private val current = MutableStateFlow<List<Routine>?>(null)
        val flow: StateFlow<List<Routine>?> get() = current

        private fun show(routines: List<Routine>) {
            current.value = routines
            Phrasebook.entries = routines.map { Phrasebook.Entry(it.name, it.heard, it.calls) }
        }

        internal fun reload() { current.value = null; Phrasebook.entries = emptyList() }
    }
}
