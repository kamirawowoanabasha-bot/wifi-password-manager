package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.Region
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import androidx.core.content.ContextCompat
import com.jarvis.perso.core.Box
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.Piece
import com.jarvis.perso.core.Row
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.math.abs

/** Un morceau d'écran, lu une seule fois : chaque question posée à Android prend du temps. */
class Node(val info: AccessibilityNodeInfo, override val box: Box, override val visible: Boolean, override val inside: List<Node>) : Piece {
    override val type = info.className?.toString().orEmpty()
    override val id: String? = info.viewIdResourceName
    override val label = labelOf(info)
    override val clickable = info.isClickable
    override val heading = info.isHeading
    override val position = info.collectionItemInfo?.rowIndex
    override val scrollable = info.isScrollable && !sideways()
    val checkable = info.isCheckable
    @Suppress("DEPRECATION") // Android 16 a un état de plus, « en partie coché », que l'on compte comme non coché.
    val checked = info.isChecked

    /** Ce morceau, et tout ce qu'il contient de visible. */
    fun flat(into: MutableList<Node> = mutableListOf()): List<Node> { if (visible) { into += this; inside.forEach { it.flat(into) } }; return into }

    /** Un carrousel, ou des onglets que l'on glisse : ils ne font pas défiler la page. */
    private fun sideways(): Boolean {
        val actions = info.actionList.map { it.id }
        if (DOWN.any { it in actions }) return false
        if (ACROSS.any { it in actions } || "Pager" in type || "Horizontal" in type) return true
        val shown = inside.filter { it.visible && !it.box.empty }
        return shown.size > 1 && shown.map { it.box.top }.distinct().size == 1
    }

    /** Ce que disent les morceaux visibles qu'il contient. */
    fun innerText(): String {
        val parts = mutableListOf<String>()
        fun walk(node: Node) { for (child in node.inside) if (child.visible && parts.size <= 8) { if (child.label.isNotEmpty()) parts += child.label; walk(child) } }
        walk(this)
        return parts.joinToString(" · ")
    }

    companion object {
        private val DOWN = listOf(AccessibilityAction.ACTION_SCROLL_DOWN, AccessibilityAction.ACTION_SCROLL_UP, AccessibilityAction.ACTION_PAGE_DOWN, AccessibilityAction.ACTION_PAGE_UP).map { it.id }
        private val ACROSS = listOf(AccessibilityAction.ACTION_SCROLL_LEFT, AccessibilityAction.ACTION_SCROLL_RIGHT, AccessibilityAction.ACTION_PAGE_LEFT, AccessibilityAction.ACTION_PAGE_RIGHT).map { it.id }
        private const val MAX_NODES = 900
        private val SPACES = Regex("\\s+")

        private fun labelOf(info: AccessibilityNodeInfo): String {
            if (info.isPassword) return "[mot de passe masqué]"
            val text = info.text?.toString().orEmpty()
            val shown = if (info.isEditable && text.isEmpty()) info.hintText?.toString().orEmpty() else text
            return shown.ifBlank { info.contentDescription?.toString().orEmpty() }.replace(SPACES, " ").trim()
        }

        /** [tall] : hauteur au-delà de laquelle un bloc n'est plus une ligne de liste. */
        fun read(root: AccessibilityNodeInfo, tall: Int): Node? {
            var left = MAX_NODES
            fun read(info: AccessibilityNodeInfo, hidden: Int): Node? {
                val visible = info.isVisibleToUser
                if (left-- <= 0 || !visible && hidden == 0) return null
                val area = Rect().also(info::getBoundsInScreen)
                // D'une ligne coupée par le bord de l'écran, on lit aussi ce qui dépasse.
                val deeper = if (!visible) hidden - 1 else if (area.height() < tall) 3 else 0
                val inside = (0 until info.childCount).mapNotNull { i -> info.getChild(i)?.let { read(it, deeper) } }
                return Node(info, Box(area.left, area.top, area.right, area.bottom), visible, inside)
            }
            return read(root, 0)
        }
    }
}

/** Un champ garde son identifiant et son indication, même quand le clavier le fait monter. */
fun keyOf(field: AccessibilityNodeInfo) = "${field.packageName}|${field.viewIdResourceName}|${field.hintText}|${field.className}"

/** Un élément visible à l'écran. */
class Element(val id: Int, val kind: String, val label: String, val states: String, val piece: Node) {
    val node get() = piece.info
    val box get() = piece.box
    val viewId get() = piece.id
    val interactive get() = kind != "texte"
    /** Une zone où l'on écrit. */
    val field get() = kind == "champ"
    /** Ce qui la distingue des autres. */
    val key get() = keyOf(node)
    /** Son titre, sans les détails qui suivent. */
    val short get() = label.substringBefore(" · ").take(60)
    override fun toString() = "[$id] $kind « $label »" + (if (states.isEmpty()) "" else " ($states)")
}

/** Ce que montre le téléphone à un instant. [roots] : les fenêtres, celle du dessus en premier. */
/** [floor] : où commencent les touches du téléphone, posées sur le bas de l'application. Null si on ne le sait pas. */
class Screen(val packageName: String?, val elements: List<Element>, val roots: List<Node>, val height: Int, val floor: Int? = null) {
    /** Ce que lit l'IA. Une ligne cachée derrière une barre n'y est pas : elle la prendrait pour ce qui se trouve en bas de l'écran. */
    override fun toString() = "Application : ${packageName ?: "inconnue"}\n" + elements.filterNot { covered(it.piece) }.joinToString("\n") { if (inPlayer(it)) "$it (barre du son en cours)" else "$it" }
        .ifEmpty { "(aucun élément lisible, essaie view_screenshot)" }

    /** Les fenêtres de l'application au premier plan. */
    val page: List<Node> get() = roots.filter { it.info.packageName?.toString() == packageName }.ifEmpty { roots }

    val texts: Set<String> by lazy { elements.mapTo(HashSet()) { it.label.take(60) } }

    /** La zone de texte où l'on est en train d'écrire. */
    val focused: Element? by lazy { elements.firstOrNull { it.field && it.node.isFocused } }

    /** Résume l'écran en un nombre : il change dès que quelque chose bouge, sauf un compteur (« 1:23 »). */
    val signature: Int by lazy {
        elements.fold(packageName.hashCode()) { sum, e -> sum * 31 + (if (COUNTER.matches(e.label)) 0 else e.label.hashCode() * 7) + e.states.hashCode() * 3 + e.box.hashCode() }
    }

    /** Assez de choses ont changé pour que ce soit une autre page. */
    fun differs(before: Set<String>): Boolean = texts.count { it !in before } + before.count { it !in texts } >= maxOf(3, before.size * 3 / 10)

    /** La liste ou la page qui défile de haut en bas. Un cadre qui en contient une autre presque aussi grande lui laisse la place. */
    val scroller: Node? by lazy {
        var best: Node? = null
        fun walk(node: Node) {
            if (!node.visible) return
            if (node.scrollable && node.box.height > height / 3 && node.box.area * 10 >= (best?.box?.area ?: 0) * 6) best = node
            node.inside.forEach(::walk)
        }
        page.forEach(::walk)
        best
    }

    /** Tout ce que la liste fait défiler. */
    private val rolling: Set<Node> by lazy { scroller?.flat()?.drop(1)?.toHashSet() ?: emptySet() }
    fun rolls(piece: Node) = piece in rolling

    private val width: Int by lazy { page.maxOfOrNull { it.box.width } ?: 0 }
    private val pieces: List<Node> by lazy { page.flatMap { it.flat() } }
    private fun Node.says(words: Regex) = clickable && label.isNotEmpty() && words.matches(normalize(label))

    /**
     * La barre « en cours de lecture », en bas des applis de musique, parfois posée par-dessus la liste. Appuyer sur le titre qu'elle montre ne le lance pas : il s'ouvre en grand.
     * Null quand il l'est déjà : la rangée de ses touches n'est pas une barre.
     */
    val playerBar: Node? by lazy {
        fun low(node: Node) = node.box.top > height * 55 / 100 && node.box.height in 1..height * 16 / 100 && node.box.width * 10 >= width * 6
        var named: Node? = null
        var small: Node? = null
        fun walk(node: Node) {
            if (!node.visible || node.scrollable) return
            if (low(node)) {
                if (named == null && node.box.height * 100 >= height * 3 && node.id?.let(PLAYER::containsMatchIn) == true) named = node
                // La plus petite : les onglets sont parfois dans la même boîte.
                if (node.flat().any { it.says(PLAY) }) small = node
            }
            node.inside.forEach(::walk)
        }
        page.forEach(::walk)
        // Un bloc un peu plus grand que la rangée du bouton fait encore partie de la barre.
        fun whole(row: Node) = around(row).takeWhile { low(it) && it.box.height * 100 <= row.box.height * 135 }.lastOrNull() ?: row
        val bar = named?.takeIf { small == null || small !in it.flat() }?.takeIf { small == null || it !in around(small) } ?: small?.let(::whole) ?: return@lazy null
        val inside = bar.flat()
        val titled = inside.any { it.label.isNotEmpty() && (!it.clickable || it.box.width * 2 >= bar.box.width) && !COUNTER.matches(it.label) && !it.says(PLAY) }
        // Sans titre, ce ne sont que les touches du son, sous sa pochette ou sous ses paroles.
        bar.takeUnless { timeline?.let { it !in inside } == true || !titled && bar !== named }
    }

    /** La ligne du temps d'un son affiché en grand, que l'on fait glisser. */
    private val timeline: Node? by lazy { pieces.firstOrNull { "SeekBar" in it.type && it.box.width * 2 >= width } }

    /** Le son en cours est affiché en grand, avec ses touches. */
    val playing: Boolean by lazy { playerBar == null && pieces.any { it.says(PLAY) } && (timeline != null || pieces.any { it.says(NEXT) } && pieces.any { it.says(PREVIOUS) }) }

    /** Une touche met en pause ou relance ce qu'on entend. */
    val audible: Boolean by lazy { pieces.any { it.says(PLAY) } }

    private val barred: Set<Node> by lazy { playerBar?.flat()?.toHashSet() ?: emptySet() }
    fun inPlayer(element: Element): Boolean = element.piece in barred

    /** Ce qui ouvre le son dans [bar] : la barre elle-même ou son titre, et non le cœur ni la pause. Null si l'application ne le dit pas. */
    fun opener(bar: Node): Node? {
        return bar.takeIf { it.clickable } ?: bar.flat().filter { it.clickable && it.box.width * 10 >= bar.box.width * 4 }.maxByOrNull { it.box.area } ?: around(bar).firstOrNull()?.takeIf { it.clickable && it.box.height <= bar.box.height * 2 }
    }

    /** Encore rien à lire entre le haut et le bas de l'écran. */
    val blank: Boolean by lazy { elements.none { (it.box.top + it.box.bottom) / 2 in height * 18 / 100..height * 80 / 100 && !inPlayer(it) && !WAIT.matches(normalize(it.label)) } }

    /** La page n'est pas finie : elle est vide, ou un rond y tourne. */
    val loading: Boolean by lazy {
        fun turns(node: Node): Boolean = node.visible && ("ProgressBar" in node.type && node.info.rangeInfo == null && node.box.height * 4 > node.box.width || node.inside.any(::turns))
        blank || page.any(::turns)
    }

    /**
     * Ce qui reçoit un appui en [x], [y] dans [window] : le plus précis de ce qui se touche là, en commençant par ce qui est dessiné au-dessus.
     * Si rien ne s'y touche, le texte ou l'image qui s'y trouve.
     */
    fun under(x: Int, y: Int, window: Node): Node? {
        fun hit(node: Node, match: (Node) -> Boolean): Node? {
            if (!node.visible || !node.box.has(x, y)) return null
            // Les enfants sont rangés de haut en bas, et non dans l'ordre où ils sont dessinés.
            val above = node.inside.asReversed().let { kids -> if (kids.size < 2) kids else kids.sortedByDescending { it.info.drawingOrder } }
            return above.firstNotNullOfOrNull { hit(it, match) } ?: node.takeIf(match)
        }
        return hit(window) { (it.clickable || it.checkable || it.info.isEditable || it.info.isLongClickable) && it.info.isEnabled } ?: hit(window) { it.label.isNotEmpty() }
    }

    fun element(piece: Node): Element? = elements.firstOrNull { it.piece === piece }

    private fun Box.has(x: Int, y: Int) = x in left until right && y in top until bottom

    /** Cette ligne de la liste est cachée derrière une barre ou des onglets : Android la dit visible, mais un doigt ne toucherait que ce qui est devant. */
    fun covered(piece: Node): Boolean {
        if (piece !in rolling || piece.box.empty) return false
        val (x, y) = (piece.box.left + piece.box.right) / 2 to (piece.box.top + piece.box.bottom) / 2
        if (y in height * 22 / 100..height * 55 / 100) return false
        if (floor != null && y >= floor) return true
        if (playerBar?.box?.has(x, y) == true || slider(x, y)) return true
        val top = page.firstNotNullOfOrNull { under(x, y, it) } ?: return false
        if (top !in rolling && top !== scroller) return top.box.height * 4 <= height
        // Certaines applications ne disent pas ce qu'elles dessinent en dernier : une barre ou un bouton posé là est toujours devant.
        return top.info.drawingOrder == 0 && laid.any { it.has(x, y) }
    }

    /** Une réglette posée là, comme la ligne du temps d'un son : un doigt la ferait bouger. */
    fun slider(x: Int, y: Int): Boolean = pieces.any { "SeekBar" in it.type && it !in rolling && it.box.has(x, y) }

    /** Ce qui est posé au même endroit que la liste, sans en faire partie : des onglets, une barre, un titre. */
    private val laid: List<Box> by lazy { pieces.filter { it !in rolling && it !== scroller && it.box.height * 4 <= height && (it.clickable || it.label.isNotEmpty()) }.map { it.box } }

    /** Ce qui répond à un appui sur [piece] : lui-même, le bouton ou la carte qui l'entoure, mais jamais toute la page. */
    fun button(piece: Node): Node? = (listOf(piece) + around(piece)).takeWhile { !it.scrollable && it.box.area * 4 <= width.toLong() * height * 3 }.firstOrNull { it.clickable }

    /** L'application sait appuyer elle-même sur [piece], sans qu'un doigt le touche. */
    fun answers(piece: Node): Boolean = piece.clickable || around(piece).any { it.clickable && it.box.height <= maxOf(piece.box.height * 3, height / 4) }

    /** Rien d'autre ne recouvre le milieu de [element] : on peut le toucher du doigt. */
    fun clear(element: Element): Boolean {
        val (box, piece) = element.box to element.piece
        if (covered(piece)) return false
        val top = roots.firstNotNullOfOrNull { under((box.left + box.right) / 2, (box.top + box.bottom) / 2, it) } ?: return false
        return top === piece || top in around(piece) || piece in around(top) && !top.clickable
    }

    /** La liste ou la page qui défile de haut en bas sous ce point. */
    fun scrollerAt(x: Int, y: Int): Node? {
        fun find(node: Node): Node? = if (!node.visible || x < node.box.left || x >= node.box.right || y < node.box.top || y >= node.box.bottom) null
            else node.inside.asReversed().firstNotNullOfOrNull(::find) ?: node.takeIf { it.scrollable }
        return page.firstNotNullOfOrNull(::find)
    }

    /** Tout ce qui est écrit, compteurs et états compris : si rien n'a changé, l'appui n'a servi à rien. */
    val detail: List<String> by lazy { elements.map { it.label + "|" + it.states } }

    /** Ce qui entoure [piece], du plus proche au plus lointain. */
    private fun around(piece: Node): List<Node> {
        fun path(node: Node): List<Node>? = if (node === piece) emptyList() else node.inside.firstNotNullOfOrNull { path(it) }?.plus(node)
        return roots.firstNotNullOfOrNull(::path).orEmpty()
    }

    /** L'interrupteur de cette ligne, s'il n'y en a qu'un. */
    fun toggle(piece: Node): Node? {
        fun switches(node: Node): List<Node> = if (!node.visible) emptyList() else if (node.checkable) listOf(node) else node.inside.flatMap(::switches)
        for (area in listOf(piece) + around(piece).filter { it.box.height < height / 5 }) switches(area).let { found -> if (found.isNotEmpty()) return found.singleOrNull() }
        return null
    }

    /** La ligne de liste où se trouve [element]. Une vidéo en plein écran n'en est pas une, ni de simples boutons l'un sous l'autre. */
    fun line(element: Element): Row? = Listing.find(page)?.let { list ->
        list.rows.firstOrNull { it.piece.box.height < height / 2 && it.piece.box.holds(element.box) && (list.scroller != null || it.texts.size > 1) }
    }

    /** Un onglet du bas de l'écran. */
    fun isTab(piece: Node): Boolean {
        if (piece.box.top <= height * 84 / 100) return false
        if (piece.box.top >= (scroller?.box?.bottom ?: 0)) return true
        // La liste passe parfois derrière eux : ils sont côte à côte, et de la même taille.
        return piece !in rolling && elements.count { it.interactive && it.piece !in rolling && abs(it.box.top - piece.box.top) * 60 <= height && abs(it.box.width - piece.box.width) * 4 <= piece.box.width } >= 3
    }
    fun isHigh(piece: Node): Boolean = piece.box.bottom < height * 16 / 100
    /** Une conversation ouverte : on y écrit en bas, et le dernier message est en bas aussi. */
    val isChat get() = elements.any { it.field && it.box.top > height * 4 / 10 }

    private companion object {
        val COUNTER = Regex("[\\d\\s:.,/%+-]+")
        val WAIT = Regex("(?:chargement|loading|patiente|patientez|veuillez patienter|un instant|please wait)(?: .{0,30})?")
        val PLAYER = Regex("(?i)now_?playing|mini_?player|player_?bar|playback_?bar")
        /** « Lecture en cours : Bottega » est le titre de la barre, et non une touche. */
        val PLAY = Regex("(?!.*\\b(?:vocal|message|memo)\\b)(?!lecture en cours)(?:lecture|lire|pause|play|mettre en pause|reprendre|mettre la lecture en pause|arreter la lecture)(?: .{0,40})?")
        val NEXT = Regex("(?:(?:titre|piste|chanson|morceau|passer au(?: titre)?) )?suivante?|next(?: .{0,20})?|skip(?: (?:to )?(?:next|forward))?.{0,12}")
        val PREVIOUS = Regex("(?:(?:titre|piste|chanson|morceau|revenir au(?: titre)?) )?precedente?|previous(?: .{0,20})?")
    }
}

/** Les « mains » de Jarvis : lit l'écran, touche, écrit et fait défiler, grâce au service d'accessibilité d'Android. */
class PhoneControlService : AccessibilityService() {
    private val overlay = Overlay(this)

    override fun onServiceConnected() {
        instance = this
        JarvisState.controlEnabled.value = true
        val settings = Settings(this)
        settings.hadControl = true
        if (settings.wasRunning && !JarvisState.running.value) Notifications.offerRestart(this)
        if (!watching) { watching = true; ContextCompat.registerReceiver(this, unlock, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_NOT_EXPORTED) }
    }

    /** Le téléphone vient d'être déverrouillé : ce qui était prévu et n'attendait que ça peut se faire. */
    private val unlock = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { if (Reminders(context).due().isNotEmpty()) Errands.wake(this@PhoneControlService) }
    }
    private var watching = false

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (watching) { watching = false; unregisterReceiver(unlock) }
        overlay.release()
        if (instance === this) instance = null
        JarvisState.controlEnabled.value = false
        super.onDestroy()
    }

    // --- Lecture de l'écran ---

    /** L'application au premier plan, sans lire tout son écran. */
    fun front(): String? = rootInActiveWindow?.packageName?.toString()

    fun screen(): Screen {
        val height = resources.displayMetrics.heightPixels
        val all = windows.orEmpty()
        val floor = all.filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }.map { Rect().also(it::getBoundsInScreen) }.filter { it.bottom >= height && it.top * 100 > height * 85 && it.width() > it.height() * 4 }.minOfOrNull { it.top }
        val roots = all
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || (it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused)) }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
            .mapNotNull { Node.read(it, tall = height / 3) }
        val elements = mutableListOf<Element>()
        roots.forEach { collect(it, false, elements) }
        val active = rootInActiveWindow?.packageName ?: roots.firstOrNull()?.info?.packageName
        return Screen(active?.toString(), elements, roots, height, floor)
    }

    private fun collect(piece: Node, insideControl: Boolean, out: MutableList<Element>) {
        if (out.size >= MAX_ELEMENTS || !piece.visible) return
        val node = piece.info
        val control = node.isClickable || node.isEditable || piece.checkable
        if (control || (piece.label.isNotEmpty() && !insideControl)) {
            val label = piece.label.ifEmpty { if (control) piece.innerText() else "" }.ifEmpty { piece.id?.substringAfter("/")?.replace('_', ' ') ?: "" }
            if (label.isNotEmpty() || node.isEditable) {
                val kind = when {
                    node.isEditable -> "champ"
                    piece.checkable -> "case"
                    node.isClickable -> "bouton"
                    else -> "texte"
                }
                val states = listOfNotNull(
                    "coché".takeIf { piece.checkable && piece.checked },
                    "sélectionné".takeIf { node.isSelected },
                    "actif".takeIf { node.isFocused && node.isEditable },
                    "désactivé".takeIf { !node.isEnabled },
                    "mot de passe".takeIf { node.isPassword },
                )
                out += Element(out.size, kind, label.take(300), states.joinToString(", "), piece)
            }
        }
        piece.inside.forEach { collect(it, insideControl || control, out) }
    }

    // --- Actions ---

    /**
     * Demande une action à l'application. Quand elle est bloquée, Android abandonne au bout de cinq secondes et dit non, mais elle la fera quand même plus tard :
     * la redemander autrement appuierait deux fois.
     */
    private fun AccessibilityNodeInfo.act(action: Int): Boolean {
        val start = now()
        return performAction(action) || now() - start > GIVEN_UP_MS
    }

    fun click(element: Element): Boolean = click(element.piece)

    /** Appuie sur [piece], sur le bouton qui l'entoure de près, ou sinon avec le doigt, en plein milieu. */
    fun click(piece: Node): Boolean {
        val limit = maxOf(piece.box.height * 3, resources.displayMetrics.heightPixels / 4)
        var target: AccessibilityNodeInfo? = piece.info
        while (target != null && !target.isClickable) target = target.parent?.takeIf { Rect().also(it::getBoundsInScreen).height() <= limit }
        return target?.act(AccessibilityNodeInfo.ACTION_CLICK) == true || touch(piece.box)
    }

    /** Demande à l'application d'appuyer elle-même sur [piece], quelle que soit sa taille. */
    fun push(piece: Node): Boolean = piece.info.act(AccessibilityNodeInfo.ACTION_CLICK)

    /** Laisse le doigt posé sur [piece], comme pour ouvrir un menu. */
    fun hold(piece: Node): Boolean {
        val limit = maxOf(piece.box.height * 3, resources.displayMetrics.heightPixels / 4)
        var target: AccessibilityNodeInfo? = piece.info
        while (target != null && !target.isLongClickable) target = target.parent?.takeIf { Rect().also(it::getBoundsInScreen).height() <= limit }
        return target?.act(AccessibilityNodeInfo.ACTION_LONG_CLICK) == true || touch(piece.box, HOLD_MS)
    }

    /** Touche [box] du doigt, en plein milieu. */
    fun touch(box: Box, ms: Long = TAP_MS): Boolean = !box.empty && finger((box.left + box.right) / 2f, (box.top + box.bottom) / 2f, ms)

    /** Le temps qu'Android met à laisser passer un geste sous une fenêtre de Jarvis. Il s'allonge si un geste s'y est arrêté : le téléphone est occupé. */
    private var through = THROUGH_MS
    private var gestures = 0
    private val clock = Handler(Looper.getMainLooper())

    /** Le geste parti quand la vitre avait vu passer [before] s'y est arrêté lui aussi : il faut le refaire, en attendant davantage. */
    private fun stopped(before: Int): Boolean {
        if (overlay.caught == before) return false
        through = minOf(through * 2, SLOWEST_MS)
        return true
    }

    /** Un vrai appui du doigt à cet endroit, sous les fenêtres de Jarvis s'il y en a. */
    fun finger(x: Float, y: Float, ms: Long = TAP_MS): Boolean = finger(x, y, ms, TRIES)

    private fun finger(x: Float, y: Float, ms: Long, tries: Int): Boolean {
        val under = overlay.letThrough(x, y, through + ms + LATE_MS)
        val (before, turn) = overlay.caught to ++gestures
        val stroke = GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, if (under) through else 0, ms)
        return dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) {
                if (turn == gestures) overlay.close()
                // La vitre n'apprend qu'un peu plus tard que le geste s'est arrêté sur elle.
                if (under && tries > 1) clock.postDelayed({ if (turn == gestures && stopped(before)) finger(x, y, ms, tries - 1) }, through)
            }
            override fun onCancelled(gesture: GestureDescription?) { if (turn == gestures) overlay.close() }
        }, null)
    }

    /** Refait un geste de l'utilisateur, à la même vitesse. [still] : il s'est arrêté avant de lever le doigt, donc sans élan. */
    suspend fun replay(path: List<PointF>, ms: Long, still: Boolean): Boolean {
        val first = path.firstOrNull() ?: return false
        val time = ms.coerceIn(40, if (still) 600 else 400)
        val line = Path().apply { moveTo(first.x, first.y); path.drop(1).forEach { lineTo(it.x.coerceAtLeast(0f), it.y.coerceAtLeast(0f)) } }
        val turn = ++gestures
        repeat(TRIES) {
            val before = overlay.caught
            val under = overlay.letThrough(first.x, first.y, through + time + LATE_MS)
            if (under) delay(through)
            val stroke = GestureDescription.StrokeDescription(line, 0, time, still)
            val done = try {
                perform(stroke) && (!still || path.last().let { end -> perform(stroke.continueStroke(Path().apply { moveTo(end.x, end.y); lineTo(end.x, end.y + 1) }, 0, 150, false)) })
            } finally { if (turn == gestures) overlay.close() }
            if (!done || !under) return done
            delay(through)
            if (turn != gestures || !stopped(before)) return true
        }
        return false
    }

    /** La fenêtre qui reçoit un appui en [x], [y], sans compter celles de Jarvis. */
    fun touched(x: Int, y: Int): AccessibilityWindowInfo? = windows.orEmpty().filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }.sortedByDescending { it.layer }
        .firstOrNull { Region().also(it::getRegionInScreen).run { isEmpty || contains(x, y) } }

    /** Le haut du clavier, s'il est ouvert. */
    fun keyboard(): Int? = windows.orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }?.let { Rect().also(it::getBoundsInScreen) }?.takeIf { it.height() > resources.displayMetrics.heightPixels / 12 }?.top

    fun focusedField(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: screen().elements.firstOrNull { it.field && it.node.isFocused }?.node

    fun fieldText(node: AccessibilityNodeInfo): String = if (node.isShowingHintText || node.isPassword) "" else node.text?.toString().orEmpty()

    /** Écrit dans [field], ou dans le champ actif, ou dans le premier champ visible. Refuse les mots de passe. */
    fun type(text: String, field: Element? = null, append: Boolean = false): Boolean {
        val node = field?.node ?: focusedField() ?: screen().elements.firstOrNull { it.node.isEditable }?.node ?: return false
        if (node.isPassword) return false
        if (!node.isFocused) { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS); node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
        val before = if (append) fieldText(node).trimEnd() else ""
        val full = if (before.isEmpty()) text else "$before $text"
        return node.performAction(
            AccessibilityNodeInfo.ACTION_SET_TEXT,
            Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, full) },
        )
    }

    fun pressEnter(): Boolean = focusedField()?.performAction(AccessibilityAction.ACTION_IME_ENTER.id) == true

    fun scroll(direction: Direction, screen: Screen = screen()): Boolean {
        val list = screen.scroller
        if (list != null && turn(list, down = direction == Direction.DOWN)) return true
        return swipe(if (direction == Direction.DOWN) Direction.UP else Direction.DOWN)
    }

    /** Avance ou recule [list] d'une page. Faux si elle est au bout, ou ne sait pas le faire. */
    fun turn(list: Node, down: Boolean): Boolean =
        list.info.act(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    /** Tire [list] du doigt, sans élan, pour les listes qui ne défilent pas autrement. */
    suspend fun drag(list: Node, down: Boolean): Boolean {
        val box = list.box
        val x = (box.left + box.right) / 2f
        val (from, to) = (box.top + box.height * 0.8f to box.top + box.height * 0.3f).let { (low, high) -> if (down) low to high else high to low }
        return pull(x, from, to)
    }

    /** Glisse un doigt de haut en bas ou de bas en haut, et s'arrête avant de le lever : la page suit, sans élan. */
    suspend fun pull(x: Float, from: Float, to: Float): Boolean = replay(listOf(PointF(x, from), PointF(x, to)), 350, still = true)

    private suspend fun perform(stroke: GestureDescription.StrokeDescription): Boolean = suspendCancellableCoroutine { continuation ->
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { if (continuation.isActive) continuation.resume(true) }
            override fun onCancelled(gesture: GestureDescription?) { if (continuation.isActive) continuation.resume(false) }
        }, null)
        if (!sent && continuation.isActive) continuation.resume(false)
    }

    /** Glisse le doigt dans la direction donnée. [at] : à cette hauteur, en pour cent, pour aller à gauche ou à droite. */
    fun swipe(direction: Direction, at: Int? = null): Boolean {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val y = h * (at ?: 50) / 100
        val path = Path().apply {
            when (direction) {
                Direction.UP -> { moveTo(w / 2, h * 0.75f); lineTo(w / 2, h * 0.25f) }
                Direction.DOWN -> { moveTo(w / 2, h * 0.3f); lineTo(w / 2, h * 0.8f) }
                Direction.LEFT -> { moveTo(w * 0.85f, y); lineTo(w * 0.15f, y) }
                Direction.RIGHT -> { moveTo(w * 0.15f, y); lineTo(w * 0.85f, y) }
            }
        }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 220)).build(), null, null)
    }

    fun signature(): Int = screen().signature

    /**
     * Attend que l'écran ait fini de bouger, au lieu de patienter à l'aveugle : deux lectures identiques de suite.
     * [before] : l'écran d'avant l'action, pour lui laisser le temps de réagir. [app] : l'application qui doit s'ouvrir. Renvoie le nouvel écran.
     */
    suspend fun settled(before: Int? = null, app: String? = null, capMs: Long = 2_200): Screen {
        val start = now()
        var last = screen()
        while (now() - start < capMs) {
            delay(STEP_MS)
            val screen = screen()
            val time = now() - start
            val reacted = if (before == null) time >= CALM_MS else screen.signature != before || time >= SLOW_MS
            if (screen.signature == last.signature && reacted && (app == null || time >= SLOW_MS && screen.packageName == app)) return screen
            last = screen
        }
        return last
    }

    /** Attend qu'un élément apparaisse, par exemple le bouton « Envoyer » d'une conversation qui s'ouvre. */
    suspend fun waitFor(timeoutMs: Long, match: (Screen, Element) -> Boolean): Element? {
        val end = now() + timeoutMs
        while (true) {
            val screen = screen()
            screen.elements.firstOrNull { it.interactive && it.node.isEnabled && match(screen, it) }?.let { return it }
            if (now() >= end) return null
            delay(STEP_MS)
        }
    }

    /** Image de l'écran, sans la bulle ni la lueur de Jarvis. */
    suspend fun screenshot(): Bitmap? = overlay.aside { capture() }
    /** Une image prise en passant. Android en refuse deux trop rapprochées : il réessaie une fois. */
    suspend fun picture(): Bitmap? = capture() ?: run { delay(400); capture() }
    /** La place de la bulle de Jarvis, qui cache ce qui est derrière. */
    val bubble: Box? get() = overlay.place()

    private suspend fun capture(): Bitmap? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val bitmap = result.hardwareBuffer.use { Bitmap.wrapHardwareBuffer(it, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }
                if (continuation.isActive) continuation.resume(bitmap)
            }
            override fun onFailure(errorCode: Int) { if (continuation.isActive) continuation.resume(null) }
        })
    }

    // --- Affichage au-dessus des applications ---

    /** Ce que Jarvis entend ou fait. Un appui dessus arrête tout. */
    fun showBubble(text: String, action: String = "✕", onTap: () -> Unit) = overlay.show(text, action, onTap)
    fun hideBubble() = overlay.hide()
    fun glow(on: Boolean) = overlay.glow(on)
    /** Empêche l'écran de s'éteindre pendant qu'il travaille : ses appuis ne comptent pas comme ceux d'un doigt. */
    fun awake(on: Boolean) = overlay.awake(on)

    /** La vitre qui voit les doigts à la place de l'application, ou null pour l'enlever. */
    fun pane(fingers: Fingers?) { through = THROUGH_MS; overlay.pane(fingers) }
    internal val pane: Pane? get() = overlay.pane
    /** Garde la vitre au-dessus du clavier, et entre les barres du téléphone. */
    fun fitPane() = overlay.fit(keyboard())

    companion object {
        private const val MAX_ELEMENTS = 160
        private const val STEP_MS = 140L
        private const val CALM_MS = 400L
        private const val SLOW_MS = 700L
        private const val TAP_MS = 60L
        internal const val HOLD_MS = 750L
        private const val GIVEN_UP_MS = 4_000L
        private const val THROUGH_MS = 120L
        private const val SLOWEST_MS = 960L
        private const val LATE_MS = 1_000L
        private const val TRIES = 4
        @Volatile var instance: PhoneControlService? = null
            private set

        /** L'heure, en millisecondes. Les tests la remplacent pour ne pas attendre vraiment. */
        internal var now: () -> Long = { System.nanoTime() / 1_000_000 }

        private val SEND_ID = Regex("(?:^|[_:/])send(?:_?(?:button|btn|message|container))?(?:[_:/].*)?$")

        fun isSendButton(element: Element): Boolean {
            val label = normalize(element.label)
            return element.kind == "bouton" && (label == "envoyer" || label == "send" || label.startsWith("envoyer un") || label.startsWith("envoyer le") ||
                label.startsWith("send sms") || label.startsWith("send message") || element.viewId?.substringAfter('/')?.lowercase()?.let(SEND_ID::containsMatchIn) == true)
        }
    }
}
