package com.jarvis.perso

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** La discussion, gardée sur le téléphone et effaçable d'un geste. */
object Chat {
    enum class Who { ME, JARVIS, /** Ce que Jarvis fait dans les applications. */ STEP }
    data class Line(val id: Long, val who: Who, val text: String, val at: Long)

    private const val MAX = 200
    private val list = MutableStateFlow<List<Line>>(emptyList())
    val lines: StateFlow<List<Line>> get() = list
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private var file: File? = null
    private var saving: Job? = null
    private var next = 1L

    @Synchronized fun open(context: Context) {
        if (file != null) return
        val home = File(context.applicationContext.noBackupFilesDir, "discussion.json").also { file = it }
        val old = runCatching { JSONArray(home.readText()).let { all -> List(all.length()) { i -> all.getJSONObject(i).let { Line(it.getLong("id"), Who.valueOf(it.getString("qui")), it.getString("texte"), it.getLong("a")) } } } }.getOrDefault(emptyList())
        next = (old.maxOfOrNull { it.id } ?: 0) + 1
        list.update { recent -> old + recent.map { it.copy(id = next++) } }
    }

    @Synchronized fun add(who: Who, text: String): Long {
        val clean = text.trim()
        if (clean.isEmpty()) return 0
        val line = Line(next++, who, clean.take(2_000), System.currentTimeMillis())
        list.update { (it + line).takeLast(MAX) }
        save()
        return line.id
    }

    /** Complète une ligne pendant qu'on la dit. */
    @Synchronized fun change(id: Long, text: String) {
        list.update { all -> all.map { if (it.id == id) it.copy(text = text.trim().take(2_000)) else it } }
        save()
    }

    @Synchronized fun clear() { list.value = emptyList(); file?.delete(); save() } // Une écriture déjà en route serait remplacée par une liste vide.

    private fun save() {
        val home = file ?: return
        saving?.cancel()
        saving = scope.launch {
            delay(800)
            val all = JSONArray(list.value.map { JSONObject().put("id", it.id).put("qui", it.who.name).put("texte", it.text).put("a", it.at) })
            runCatching { home.writeText(all.toString()) }
        }
    }

    /** Les derniers échanges, pour que l'IA comprenne « et demain ? ». */
    fun recent(except: Long = 0, count: Int = 10, withinMs: Long = 1_800_000): String = list.value
        .filter { it.who != Who.STEP && it.id != except && System.currentTimeMillis() - it.at < withinMs }.takeLast(count)
        .joinToString("\n") { "${if (it.who == Who.ME) "Utilisateur" else "Jarvis"} : ${it.text.take(300)}" }
}
