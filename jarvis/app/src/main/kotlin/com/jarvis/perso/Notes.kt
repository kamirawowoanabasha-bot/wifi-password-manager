package com.jarvis.perso

import android.content.Context
import androidx.core.content.edit
import com.jarvis.perso.core.levenshtein
import com.jarvis.perso.core.normalize
import com.jarvis.perso.core.similarity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Une petite liste gardée sur le téléphone. */
private class Shelf(context: Context, private val key: String) {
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

    /** Renvoie faux si ça ressemble à un secret : la mémoire part avec les demandes faites à l'IA. */
    fun remember(fact: String): Boolean {
        val text = fact.trim().trimEnd('.').take(300)
        if (text.isEmpty() || SECRET.containsMatchIn(normalize(text))) return false
        save((facts.filterNot { normalize(it) == normalize(text) } + text.replaceFirstChar(Char::uppercase)).takeLast(MAX))
        return true
    }

    /** Les souvenirs qui parlent de [about]. */
    fun about(about: String): List<String> {
        val wanted = words(about)
        if (wanted.isEmpty()) return emptyList()
        return facts.filter { fact ->
            val said = words(fact)
            similarity(fact, about) > 0.8 || wanted.count { w -> said.any { it == w || w.length > 4 && levenshtein(it, w) <= 1 } } >= maxOf(1, wanted.size * 2 / 3)
        }
    }

    fun forget(fact: String) = save(facts - fact)
    fun clear() = save(emptyList())

    private fun words(text: String) = normalize(text).split(' ').filter { it.length > 2 && it !in SMALL }

    companion object {
        private const val MAX = 100
        private val current = MutableStateFlow<List<String>?>(null)
        val flow: StateFlow<List<String>?> get() = current
        private val SECRET = Regex("\\b(?:mot de passe|mots de passe|code (?:pin|secret|de (?:ma |la )?carte|de securite|bancaire)|carte (?:bancaire|bleue|de credit)|numero de carte|iban|cryptogramme)\\b")
        private val SMALL = setOf("que", "qui", "mon", "mes", "ton", "tes", "son", "ses", "les", "des", "une", "est", "sont", "suis", "pour", "dans", "avec", "sur", "appelle", "elle", "lui")
        internal fun reload() { current.value = null }
    }
}

/** « Quand je dis bonne nuit, coupe le son et éteins la lampe ». */
data class Routine(val name: String, val orders: String)

class Routines(context: Context) {
    private val shelf = Shelf(context, "routines")

    init { if (current.value == null) current.value = shelf.read().map { Routine(it.getString("nom"), it.getString("ordres")) } }

    val all: List<Routine> get() = current.value.orEmpty()

    private fun save(routines: List<Routine>) { current.value = routines; shelf.write(routines.map { JSONObject().put("nom", it.name).put("ordres", it.orders) }) }

    fun add(name: String, orders: String) = save(all.filterNot { normalize(it.name) == normalize(name) } + Routine(name.trim(), orders.trim()))
    fun remove(routine: Routine) = save(all - routine)

    /** La routine dont [text] est le nom, à une faute de transcription près. */
    fun find(text: String): Routine? {
        val said = normalize(text)
        if (said.isEmpty()) return null
        return all.firstOrNull { normalize(it.name) == said } ?: all.filter { it.name.length > 5 }.maxByOrNull { similarity(it.name, text) }?.takeIf { similarity(it.name, text) >= 0.85 }
    }

    companion object {
        private val current = MutableStateFlow<List<Routine>?>(null)
        val flow: StateFlow<List<Routine>?> get() = current
        internal fun reload() { current.value = null }
    }
}
