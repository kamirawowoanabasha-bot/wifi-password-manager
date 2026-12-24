package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import com.jarvis.perso.core.Box
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.Listing
import com.jarvis.perso.core.Piece
import com.jarvis.perso.core.Row
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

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

/** Un élément visible à l'écran. */
class Element(val id: Int, val kind: String, val label: String, val states: String, val piece: Node) {
    val node get() = piece.info
    val box get() = piece.box
    val viewId get() = piece.id
    val interactive get() = kind != "texte"
    /** Son titre, sans les détails qui suivent. */
    val short get() = label.substringBefore(" · ").take(60)
    override fun toString() = "[$id] $kind « $label »" + (if (states.isEmpty()) "" else " ($states)")
}

/** Ce que montre le téléphone à un instant. [roots] : les fenêtres, celle du dessus en premier. */
class Screen(val packageName: String?, val elements: List<Element>, val roots: List<Node>, private val height: Int) {
    override fun toString() = "Application : ${packageName ?: "inconnue"}\n" +
        if (elements.isEmpty()) "(aucun élément lisible, essaie view_screenshot)" else elements.joinToString("\n")

    /** Les fenêtres de l'application au premier plan. */
    val page: List<Node> get() = roots.filter { it.info.packageName?.toString() == packageName }.ifEmpty { roots }

    val texts: Set<String> by lazy { elements.mapTo(HashSet()) { it.label.take(60) } }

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

    /** La barre « en cours de lecture », en bas des applis de musique : elle montre un titre, mais appuyer dessus ne le lance pas. */
    val player: Box? by lazy {
        fun plays(node: Node): Boolean = node.visible && (node.clickable && PLAY.matches(normalize(node.label)) || node.inside.any(::plays))
        fun walk(node: Node): Box? {
            if (!node.visible || node.scrollable) return null
            val low = node.box.top > height * 55 / 100 && node.box.height in 1..height * 16 / 100
            if (low && (node.id?.let(PLAYER::containsMatchIn) == true || plays(node))) return node.box
            return node.inside.firstNotNullOfOrNull(::walk)
        }
        page.firstNotNullOfOrNull(::walk)
    }

    /** Un rond qui tourne : la page n'est pas finie. */
    val loading: Boolean by lazy {
        fun turns(node: Node): Boolean = node.visible && ("ProgressBar" in node.type && node.info.rangeInfo == null && node.box.height * 4 > node.box.width || node.inside.any(::turns))
        page.any(::turns)
    }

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
    fun isTab(piece: Node): Boolean = piece.box.top > height * 84 / 100 && piece.box.top >= (scroller?.box?.bottom ?: 0)
    fun isHigh(piece: Node): Boolean = piece.box.bottom < height * 16 / 100
    /** Une conversation ouverte : on y écrit en bas, et le dernier message est en bas aussi. */
    val isChat get() = elements.any { it.kind == "champ" && it.box.top > height * 4 / 10 }

    fun inPlayer(element: Element): Boolean = player?.let { element.box.top >= it.top && element.box.bottom <= it.bottom } == true

    private companion object {
        val COUNTER = Regex("[\\d\\s:.,/%+-]+")
        val PLAYER = Regex("(?i)now_?playing|mini_?player|player_?bar|playback_?bar")
        val PLAY = Regex("(?:lecture|lire|pause|play|mettre en pause|reprendre|mettre la lecture en pause|arreter la lecture)(?: .{0,40})?")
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
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onDestroy() {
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
        val roots = windows.orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || (it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused)) }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
            .mapNotNull { Node.read(it, tall = height / 3) }
        val elements = mutableListOf<Element>()
        roots.forEach { collect(it, false, elements) }
        val active = rootInActiveWindow?.packageName ?: roots.firstOrNull()?.info?.packageName
        return Screen(active?.toString(), elements, roots, height)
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

    fun click(element: Element): Boolean = click(element.piece)

    /** Appuie sur [piece], sur le bouton qui l'entoure de près, ou sinon avec le doigt, en plein milieu. */
    fun click(piece: Node): Boolean {
        val limit = maxOf(piece.box.height * 3, resources.displayMetrics.heightPixels / 4)
        var target: AccessibilityNodeInfo? = piece.info
        while (target != null && !target.isClickable) target = target.parent?.takeIf { Rect().also(it::getBoundsInScreen).height() <= limit }
        return target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true || touch(piece.box)
    }

    private fun touch(box: Box): Boolean {
        if (box.empty) return false
        val (x, y) = (box.left + box.right) / 2f to (box.top + box.bottom) / 2f
        val wait = if (overlay.letThrough(x, y)) 120L else 0L
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(Path().apply { moveTo(x, y) }, wait, 60)).build(), null, null)
    }

    fun focusedField(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable } ?: screen().elements.firstOrNull { it.kind == "champ" && it.node.isFocused }?.node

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

    fun scroll(direction: Direction): Boolean {
        val list = screen().scroller
        if (list != null && turn(list, down = direction == Direction.DOWN)) return true
        return swipe(if (direction == Direction.DOWN) Direction.UP else Direction.DOWN)
    }

    /** Avance ou recule [list] d'une page. Faux si elle est au bout, ou ne sait pas le faire. */
    fun turn(list: Node, down: Boolean): Boolean =
        list.info.performAction(if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD)

    /** Tire [list] du doigt, sans élan, pour les listes qui ne défilent pas autrement. */
    suspend fun drag(list: Node, down: Boolean): Boolean {
        val box = list.box
        val x = (box.left + box.right) / 2f
        val (from, to) = (box.top + box.height * 0.8f to box.top + box.height * 0.3f).let { (low, high) -> if (down) low to high else high to low }
        val pull = GestureDescription.StrokeDescription(Path().apply { moveTo(x, from); lineTo(x, to) }, 0, 350, true)
        if (!perform(pull)) return false
        return perform(pull.continueStroke(Path().apply { moveTo(x, to); lineTo(x, to + 1) }, 0, 150, false))
    }

    private suspend fun perform(stroke: GestureDescription.StrokeDescription): Boolean = suspendCancellableCoroutine { continuation ->
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { if (continuation.isActive) continuation.resume(true) }
            override fun onCancelled(gesture: GestureDescription?) { if (continuation.isActive) continuation.resume(false) }
        }, null)
        if (!sent && continuation.isActive) continuation.resume(false)
    }

    /** Glisse le doigt dans la direction donnée. */
    fun swipe(direction: Direction): Boolean {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        val path = Path().apply {
            when (direction) {
                Direction.UP -> { moveTo(w / 2, h * 0.75f); lineTo(w / 2, h * 0.25f) }
                Direction.DOWN -> { moveTo(w / 2, h * 0.3f); lineTo(w / 2, h * 0.8f) }
                Direction.LEFT -> { moveTo(w * 0.85f, h / 2); lineTo(w * 0.15f, h / 2) }
                Direction.RIGHT -> { moveTo(w * 0.15f, h / 2); lineTo(w * 0.85f, h / 2) }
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
    fun showBubble(text: String, onTap: () -> Unit) = overlay.show(text, onTap)
    fun hideBubble() = overlay.hide()
    fun glow(on: Boolean) = overlay.glow(on)

    companion object {
        private const val MAX_ELEMENTS = 160
        private const val STEP_MS = 140L
        private const val CALM_MS = 400L
        private const val SLOW_MS = 700L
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
