package com.jarvis.perso

import android.content.Context
import com.jarvis.perso.core.Labels
import com.jarvis.perso.core.Thing
import com.jarvis.perso.core.normalize
import org.json.JSONObject

/** Où Jarvis a trouvé chaque bouton la dernière fois : il y retourne tout droit, sans hésiter ni redemander. */
class Paths(context: Context) {
    /** Par où il a fallu passer pour voir le bouton : rien de spécial, la bibliothèque de l'application, ou sa recherche. */
    enum class By { PAGE, LIBRARY, SEARCH }

    /**
     * [name] : ce qui est écrit sur le bouton. [turns] : combien de fois il a fallu faire défiler. [stays] : la page ne change pas quand on appuie, ou null si on ne le sait pas.
     * [kind] : un album, un son… si l'application le dit.
     */
    data class Path(val name: String, val turns: Int = 0, val stays: Boolean? = null, val by: By = By.PAGE, val kind: Thing? = null)

    private val shelf = Shelf(context, "chemins")
    /** Ceux de la dernière demande. */
    private val recent = LinkedHashSet<String>()

    init {
        val app = context.applicationContext
        if (owner !== app) {
            owner = app
            all.clear()
            for (it in shelf.read()) all[it.getString("bouton")] =
                Path(it.getString("nom"), it.optInt("pages"), if (it.has("reste")) it.getBoolean("reste") else null, By.entries.getOrElse(it.optInt("par")) { By.PAGE }, Thing.entries.firstOrNull { thing -> thing.name == it.optString("genre") })
        }
    }

    val empty: Boolean get() = all.isEmpty()

    private fun keyOf(app: String?, label: String) = "$app|${normalize(label)}"

    fun of(app: String?, label: String): Path? = all[keyOf(app, label)]

    /** Une leçon a montré [label] : c'était [name], après [turns] défilements. */
    fun shown(app: String?, label: String, name: String, turns: Int, stays: Boolean) { found(app, label, name, turns); learn(app, label, stays) }

    /** [label] vient d'être trouvé : c'était [name]. */
    fun found(app: String?, label: String, name: String, turns: Int = 0, by: By = By.PAGE) {
        val known = of(app, label)
        note(app, label, Path(name.take(120), turns, known?.stays, by, Labels.kindOf(name.substringBefore(" · "), name) ?: Labels.kindOf(label) ?: known?.kind))
    }

    /** L'appui sur [label] a changé la page, ou non. Une page qui a changé une fois, même tard, peut recommencer. */
    fun learn(app: String?, label: String, stays: Boolean) { of(app, label)?.let { if (it.stays != false) note(app, label, it.copy(stays = stays)) } }

    private fun note(app: String?, label: String, path: Path) {
        val key = keyOf(app, label)
        recent += key
        if (all[key] == path) return
        all.remove(key)
        all[key] = path
        while (all.size > MAX) all.remove(all.keys.first())
        save()
    }

    /** Une nouvelle demande commence. */
    fun start() = recent.clear()

    /** Ce qui vient d'être fait n'était pas le bon chemin. */
    fun forgetRecent() { if (all.keys.removeAll(recent)) save(); recent.clear() }

    fun clear() { all.clear(); recent.clear(); save() }

    private fun save() = shelf.write(all.map { (key, path) ->
        JSONObject().put("bouton", key).put("nom", path.name).put("pages", path.turns).put("par", path.by.ordinal).apply { path.stays?.let { put("reste", it) }; path.kind?.let { put("genre", it.name) } }
    })

    private companion object {
        const val MAX = 300
        /** Du plus ancien au plus récent. Une seule liste pour toute l'application, qu'on peut effacer depuis ses réglages. */
        val all = LinkedHashMap<String, Path>()
        var owner: Context? = null
    }
}
