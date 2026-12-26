package com.jarvis.perso.core

import kotlin.math.abs

data class Box(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val empty get() = width <= 0 || height <= 0
    val area: Long get() = if (empty) 0 else width.toLong() * height
    fun holds(other: Box) = left <= other.left && top <= other.top && right >= other.right && bottom >= other.bottom
}

/** Un morceau d'écran, tel qu'Android le décrit : un bloc, un texte, une image. */
interface Piece {
    val type: String
    val id: String?
    /** Son texte ou sa description, sans ceux de ce qu'il contient. */
    val label: String
    val box: Box
    val visible: Boolean
    val clickable: Boolean
    /** Défile de haut en bas. */
    val scrollable: Boolean
    val heading: Boolean
    /** Numéro donné par l'application, si elle en donne un. */
    val position: Int?
    val inside: List<Piece>
}

/** Une ligne d'une liste, ou une case d'une grille. [cutTop], [cutBottom] : dépasse de l'écran. */
class Row(val piece: Piece, val texts: List<String>, val cutTop: Boolean = false, val cutBottom: Boolean = false) {
    val key = normalize(texts.joinToString(" "))
    val title get() = texts.firstOrNull { !BADGE.matches(normalize(it)) } ?: texts.firstOrNull().orEmpty()

    /** Cette ligne parle de [name] : son titre, son artiste, son expéditeur… */
    fun mentions(name: String): Boolean = NameMatcher.rank(name, texts, min = 0.86) { it.take(120) }.isNotEmpty()
    fun isNamed(name: String): Boolean = NameMatcher.rank(name, listOf(title), min = NameMatcher.SURE) { it.take(80) }.isNotEmpty()

    private companion object {
        /** Petits signes affichés à côté du titre. */
        val BADGE = Regex("(?:explicite?|e|telecharge|epingle|epinglee|nouveau|nouvelle|non lu|en cours de lecture|image|photo de profil|pochette|\\d+)")
    }
}

/** Les lignes qu'on peut compter. [closed] : la suite n'est plus la même liste (« Titres recommandés »). [scroller] : ce qui la fait défiler. */
class Listing(val rows: List<Row>, val scroller: Piece?, val closed: Boolean) {
    /** La ligne du haut, presque toute cachée, n'est pas « la première ». */
    val countable: List<Row> get() {
        val usual = rows.map { it.piece.box.height }.sorted().let { it[it.size / 2] }
        return if (rows.size > 1 && rows.first().cutTop && rows.first().piece.box.height < usual * 0.45) rows.drop(1) else rows
    }

    companion object {
        /** Ce qui annonce autre chose que la liste demandée. */
        private val STOP = Regex("recommand|suggest|suggere|similaire|vous aimer|tu aimeras|(?:te|vous) plaire|bases? sur|decouvr")
        private val AD = Regex("^(?:sponsorise|annonce|publicite|sponsored|ad|promoted)\\b")
        /** Les lignes qui ajoutent au lieu de contenir : « Ajouter à cette playlist ». */
        private val ADD = Regex("^(?:ajouter|ajoute|creer|cree|nouveau|nouvelle|inviter|invite|rechercher|recherche|importer|add|create|new|invite|search)\\b")

        /** La liste principale d'un écran, celle où « le troisième son » a un sens. */
        fun find(roots: List<Piece>, thing: Thing? = null): Listing? {
            if (thing == Thing.RESULT) links(roots)?.let { return it }
            val page = roots.maxOfOrNull { it.box.area } ?: return null
            var best: Group? = null
            fun walk(node: Piece, scroller: Piece?) {
                if (!node.visible || node.box.empty) return
                val now = if (node.scrollable) node else scroller
                for (group in groups(node, now)) if ((thing == Thing.TAB || !group.doubtful(page)) && group.score(thing) > (best?.score(thing) ?: 0.0)) best = group
                node.inside.forEach { walk(it, now) }
            }
            roots.forEach { walk(it, null) }
            return best?.listing(thing)
        }

        /** Dans une page web, les résultats sont les liens qui portent un titre. */
        private fun links(roots: List<Piece>): Listing? {
            val rows = mutableListOf<Piece>()
            var scroller: Piece? = null
            fun titled(node: Piece): Boolean = node.heading || node.inside.any(::titled)
            fun walk(node: Piece, around: Piece?) {
                if (!node.visible || node.box.empty) return
                val now = if (node.scrollable) node else around
                if (node.clickable && titled(node)) { rows += node; scroller = scroller ?: now } else node.inside.forEach { walk(it, now) }
            }
            roots.forEach { walk(it, null) }
            val view = scroller?.box
            return rows.filter { row -> !texts(row).any { AD.containsMatchIn(normalize(it)) } }.takeIf { it.size >= 2 }?.let { found -> Listing(found.map { row(it, view) }, scroller, false) }
        }

        fun texts(piece: Piece): List<String> = buildList {
            fun walk(node: Piece) {
                if (size > 12) return
                if (node.label.isNotBlank()) addAll(node.label.split(" · ").map(String::trim).filter(String::isNotEmpty))
                node.inside.forEach(::walk)
            }
            walk(piece)
        }

        private fun row(piece: Piece, view: Box?) =
            Row(piece, texts(piece), cutTop = view != null && piece.box.top <= view.top, cutBottom = view != null && piece.box.bottom >= view.bottom)

        private class Group(val parent: Piece, val rows: List<Piece>, val scroller: Piece?) {
            private val lines = rows.map { it.box.top }.distinct().size
            private val described = rows.map { texts(it) }
            private val touchable = rows.count { row -> row.clickable || target(row) != null }.toDouble() / rows.size
            private val base: Double = run {
                val named = described.count { it.isNotEmpty() }.toDouble() / rows.size
                rows.sumOf { it.box.area }.toDouble() * (if (lines >= 2 || rows.size == 1) 1.0 else 0.25) * (if (touchable >= 0.6) 1.0 else 0.2) *
                    (if (scroller != null) 1.4 else 1.0) * (if (named >= 0.6) 1.0 else 0.4)
            }

            /** Rien ne défile, et ce sont des boutons côte à côte (les onglets du bas), ou des blocs qui ne se ressemblent guère : pas une liste. */
            fun doubtful(page: Long): Boolean {
                if (scroller != null) return false
                val even = rows.maxOf { it.box.height } * 100 <= rows.minOf { it.box.height } * 115 || rows.first().id != null && rows.all { it.id == rows.first().id }
                return !even || touchable < 0.6 || lines == 1 && rows.size > 1 && rows.sumOf { it.box.area } * 8 < page
            }

            fun score(thing: Thing?): Double {
                if (thing == Thing.TAB) return if (lines == 1 && rows.size > 1) 1e12 / rows.size - base else base / 1e3
                val marked = thing?.mark?.let { mark -> described.count { texts -> texts.any { mark.containsMatchIn(normalize(it)) } }.toDouble() / rows.size } ?: 0.0
                return base * (0.7 + 0.6 * marked)
            }

            fun listing(thing: Thing?): Listing? {
                val view = (scroller ?: parent).box
                // Un titre « Recommandés » au milieu : la liste demandée s'arrête là.
                val stop = parent.inside.filter { piece -> piece.visible && (piece !in rows || !piece.clickable) && piece.box.top >= rows.first().box.bottom && texts(piece).any { STOP.containsMatchIn(normalize(it)) } }.minOfOrNull { it.box.top }
                var kept = rows.filter { stop == null || it.box.top < stop }.map { row(it, view) }.filter { row -> row.texts.none { AD.containsMatchIn(normalize(it)) } }
                // L'en-tête d'une playlist a aussi un titre et un détail, mais il ne se touche pas, et n'a pas la taille d'une ligne.
                val size = kept.map { it.piece.box.height }.sorted().getOrElse(kept.size / 2) { 0 }
                if (touchable >= 0.6) kept = kept.filterNot { row -> target(row.piece) == null && (row.cutTop || row.piece.box.height > size * 1.7) }
                // « Ajouter à cette playlist » ressemble à un son, mais n'en est pas un.
                val usual = kept.count { it.texts.size >= 2 } > kept.size / 2
                if (thing != Thing.TAB) kept = kept.filterNot { row -> ADD.containsMatchIn(normalize(row.title)) && (row.texts.size < 2 && usual || row.texts.size < 2 && thing != null && thing != Thing.ITEM) }
                // La liste dit elle-même ce que sont ses lignes : « Playlist · 40 titres », « Artiste ».
                val mark = thing?.mark
                if (mark != null) kept.filter { row -> row.texts.drop(1).any { mark.containsMatchIn(normalize(it)) } }.let { typed ->
                    if (typed.isNotEmpty() && kept.any { row -> row !in typed && row.texts.drop(1).any { text -> Thing.entries.any { it != thing && it.mark?.containsMatchIn(normalize(text)) == true } } }) kept = typed
                }
                return if (kept.isEmpty()) null else Listing(kept, scroller, closed = stop != null)
            }
        }

        /** Ce qu'il faut toucher dans une ligne qui n'est pas elle-même un bouton : son plus grand bouton, s'il en couvre une bonne part. */
        fun target(row: Piece): Piece? {
            if (row.clickable) return row
            var best: Piece? = null
            fun walk(node: Piece) { for (child in node.inside) { if (child.visible && child.clickable && child.box.area > (best?.box?.area ?: 0)) best = child; walk(child) } }
            walk(row)
            return best?.takeIf { it.box.area * 10 >= row.box.area * 4 }
        }

        /** Les enfants de [node] qui se ressemblent : même genre, même largeur, hauteur voisine. */
        private fun groups(node: Piece, scroller: Piece?): List<Group> {
            val kids = node.inside.filter { it.visible && !it.box.empty && !carousel(it) }.sortedWith(compareBy({ it.box.top }, { it.box.left }))
            if (kids.isEmpty()) return emptyList()
            val view = (scroller ?: node).box
            fun cut(piece: Piece) = piece.box.top <= view.top || piece.box.bottom >= view.bottom
            val alike = mutableListOf<MutableList<Piece>>()
            // Les lignes coupées en dernier : leur vraie hauteur est inconnue, elles rejoignent celles qui leur ressemblent le plus.
            for (kid in kids.sortedBy(::cut)) {
                val home = alike.map { it to likeness(it.first(), kid, cut(kid)) }.filter { it.second > 0 }.maxByOrNull { it.second }?.first
                (home ?: mutableListOf<Piece>().also(alike::add)).add(kid)
            }
            return alike.filter { it.size >= 2 || scroller != null && it.single().clickable }.map { rows ->
                rows.sortWith(compareBy({ it.box.top }, { it.box.left }))
                Group(node, tiles(rows) ?: rows, scroller)
            }
        }

        /** Zéro si ces deux lignes ne sont pas du même genre. */
        private fun likeness(model: Piece, kid: Piece, cut: Boolean): Int {
            if (model.type != kid.type || model.id != null && kid.id != null && model.id != kid.id) return 0
            if (abs(model.box.width - kid.box.width) > maxOf(6, model.box.width / 12)) return 0
            val (a, b) = names(model) to names(kid)
            // Deux messages de tailles différentes contiennent les mêmes sortes de choses.
            val shared = if (a.size < 2 || b.isEmpty()) 0.0 else a.intersect(b).size.toDouble() / minOf(a.size, b.size)
            val tall = maxOf(model.box.height, kid.box.height)
            // Une ligne coupée ne peut qu'être plus petite que les autres, et se touche comme elles.
            val part = cut && model.id == kid.id && model.clickable == kid.clickable && kid.box.height <= model.box.height * 1.1
            return (if (model.id != null && model.id == kid.id) 4 else 0) + (if (shared >= 0.6) 3 else 0) + (if (tall <= minOf(model.box.height, kid.box.height) * 1.7) 2 else 0) + if (part) 1 else 0
        }

        /** Les identifiants de ce que contient une ligne. */
        private fun names(piece: Piece): Set<String> = buildSet { fun walk(node: Piece) { node.inside.forEach { child -> child.id?.let(::add); walk(child) } }; walk(piece) }

        /** Une rangée qui glisse sur le côté n'est pas une ligne de la liste. */
        private fun carousel(piece: Piece): Boolean {
            val kids = piece.inside.filter { it.visible && !it.box.empty }
            return kids.size >= 2 && regex("(?i)recycler|horizontal|pager").containsMatchIn(piece.type) && kids.map { it.box.top }.distinct().size == 1 || piece.inside.any { it.visible && carousel(it) }
        }

        /** Une grille rangée ligne par ligne : ce sont ses cases qui comptent. */
        private fun tiles(rows: List<Piece>): List<Piece>? {
            if (rows.any { it.clickable }) return null
            val cells = rows.map { row -> row.inside.filter { it.visible && it.clickable && !it.box.empty } }
            val width = cells.first().firstOrNull()?.box?.width ?: return null
            val even = cells.all { line -> line.isNotEmpty() && line.all { abs(it.box.width - width) <= maxOf(6, width / 12) } && line.map { it.box.left }.distinct().size == line.size }
            return if (even && cells.first().size >= 2) cells.flatten().sortedWith(compareBy({ it.box.top }, { it.box.left })) else null
        }
    }
}

/** Compte les lignes d'une liste que l'on fait défiler, sans en compter une deux fois. */
class Tally {
    /** Les lignes vues, dans l'ordre : leur texte, leur titre et leur numéro s'il est connu. */
    class Seen(var key: String, var title: String, val position: Int?, var mentions: Boolean)

    val seen = mutableListOf<Seen>()
    private var page: List<Row> = emptyList()
    private var start = 0

    /** Ajoute une page. Renvoie le rang, dans [seen], de sa première ligne. */
    fun add(rows: List<Row>, mentions: (Row) -> Boolean = { true }): Int {
        if (rows.isEmpty()) return start
        start = if (seen.isEmpty()) 0 else numbered(rows) ?: (start + page.size - overlap(rows))
        rows.forEachIndexed { i, row ->
            val known = seen.getOrNull(start + i)
            if (known == null) seen += Seen(row.key, row.title, row.piece.position, mentions(row))
            // Une ligne d'abord coupée se lit mieux une fois entière.
            else if (row.key.length > known.key.length) { known.key = row.key; known.title = row.title; known.mentions = mentions(row) }
        }
        page = rows
        return start
    }

    /** L'application numérote ses lignes : c'est le plus sûr. Null si elle ne le fait pas, ou mal. */
    private fun numbered(rows: List<Row>): Int? {
        val now = rows.map { it.piece.position ?: return null }
        val before = page.map { it.piece.position ?: return null }
        if (now.zipWithNext().any { (a, b) -> b <= a } || before.zipWithNext().any { (a, b) -> b <= a }) return null
        val first = now.first()
        seen.indexOfFirst { it.position == first }.let { if (it >= 0) return it }
        return if (first > before.last()) seen.size else null
    }

    /** Combien de lignes, en haut de la nouvelle page, étaient déjà en bas de la précédente. */
    private fun overlap(rows: List<Row>): Int {
        fun same(a: Row, b: Row): Boolean = a.key == b.key || (a.cutBottom || b.cutTop) && (a.key.isEmpty() || b.key.isEmpty() || a.key in b.key || b.key in a.key)
        val possible = (minOf(page.size, rows.size) downTo 1).filter { count -> (0 until count).all { same(page[page.size - count + it], rows[it]) } }
        val varied = (page + rows).map { it.key }.distinct().size * 2 > rows.size
        if (varied) possible.firstOrNull()?.let { return it }
        // Des lignes sans texte, ou toutes pareilles : une ligne coupée en bas, puis en haut, est la même.
        val (last, first) = page.last() to rows.first()
        val usual = (page + rows).map { it.piece.box.height }.sorted().let { it[it.size / 2] }
        val halves = last.cutBottom && first.cutTop && abs(last.piece.box.height + first.piece.box.height - usual) <= usual / 4
        return if (halves) 1 else 0
    }
}
