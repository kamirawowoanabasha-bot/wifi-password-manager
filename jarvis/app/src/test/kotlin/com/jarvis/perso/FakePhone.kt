package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.graphics.Region
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.WindowManager
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import com.jarvis.perso.core.Direction
import org.json.JSONObject
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAccessibilityService
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import kotlin.math.abs

/** Un téléphone imité, à taille d'A16 : ses applications mettent du temps à s'ouvrir, et leurs listes ne montrent que les lignes à l'écran. */
class FakePhone(private val app: Application) {
    /** [on] : l'état de l'interrupteur, si la ligne en a un. [hold] : ce que fait un appui long. [deaf] : elle ne dit pas qu'on peut la toucher, et n'écoute que les vrais doigts. */
    class Line(
        val title: String, vararg val details: String, val height: Int = 180, val clickable: Boolean = true, val id: String? = "row_root", val menu: Boolean = false, val on: (() -> Boolean)? = null, val hold: (() -> Unit)? = null,
        val deaf: Boolean = false, val open: () -> Unit = {},
    )
    /** [deaf] : comme dans certaines applications, il n'écoute que les vrais doigts. [behind] : la liste passe devant lui. [gap] : tout en bas, il laisse passer le doigt jusqu'à la liste. */
    class Key(
        val label: String, val box: Rect, val id: String? = null, val kind: String = "android.widget.Button", val clickable: Boolean = true, val inside: List<Key> = emptyList(), val shown: () -> Boolean = { true },
        val deaf: Boolean = false, val hold: (() -> Unit)? = null, val behind: Boolean = false, val gap: Int = 0, val selected: Boolean = false, val press: () -> Unit = {},
    )
    /** Un champ où l'on écrit. [enter] : la touche Entrée du clavier, qui le ferme sauf si [stays]. */
    class Field(val hint: String, val box: Rect, val id: String? = null, val password: Boolean = false, val stays: Boolean = false, val enter: (String) -> Unit = {}) { var text = ""; var focused = false }
    /** [swiped] : ce que fait un doigt qui glisse, en plus de faire défiler la liste. [pulled] : quand il tire vers le bas une liste déjà tout en haut. [drawn] : la liste est dessinée sans que l'application en dise rien à Android. */
    class Page(
        val pkg: String, val name: String, val lines: List<Line> = emptyList(), val keys: List<Key> = emptyList(), val top: Int = 200, val bottom: Int = 1950, var offset: Int = 0, val fields: List<Field> = emptyList(),
        val drawn: Boolean = false, val pulled: () -> Unit = {}, val swiped: (Direction) -> Unit = {},
    ) {
        val most get() = maxOf(0, lines.sumOf { it.height } - (bottom - top))
        /** L'application remet aussitôt la liste où elle était, tant qu'un vrai doigt ne la fait pas glisser. */
        var held = false
    }

    val control: PhoneControlService = Robolectric.setupService(PhoneControlService::class.java)
    private val icons = linkedMapOf<String, String>()
    /** Ce que l'écran d'accueil montre en plus des icônes, et ce qu'y fait un doigt qui glisse. */
    var extras: () -> List<Key> = { emptyList() }
    var homeSwiped: (Direction) -> Unit = {}
    /** Le temps que met l'écran d'accueil à revenir. */
    var homing = 0L
    /** L'écran d'accueil, avec une icône par application. */
    fun home() = Page(HOME, "accueil", keys = icons.entries.mapIndexed { i, (label, id) -> Key(label, Rect(i % 4 * 270, 300 + i / 4 * 300, i % 4 * 270 + 270, 550 + i / 4 * 300), kind = "android.widget.TextView") { apps[id]?.invoke() } } + extras(), swiped = { homeSwiped(it) })
    var page = home()
        private set
    /** Tout ce qui a été touché, avec l'heure. */
    val pressed = mutableListOf<Pair<String, Long>>()
    /** L'heure d'arrivée de chaque page. */
    val shown = mutableListOf<Pair<String, Long>>()
    /** Ce que fait une application quand on la lance. */
    val apps = mutableMapOf<String, () -> Unit>()
    /** Ce que fait le téléphone quand on lui demande une action, sans dire à quelle application. */
    val intents = mutableMapOf<String, () -> Unit>()
    /** La dernière demande d'ouverture. */
    var asked: Intent? = null
        private set
    /** La touche Retour. */
    var back: () -> Unit = {}
    /** Une petite fenêtre par-dessus l'application : une question, un menu. */
    var popup: Page? = null
        set(value) { field = value; draw() }
    /** L'application qui démarre en ce moment repart de sa première page. */
    var fresh = false
        private set
    /** La page où chaque application a été laissée. */
    val left = mutableMapOf<String, Page>()
    val keyboard: Boolean get() = page.fields.any { it.focused }
    private var gestures = 0
    /** Depuis quand la vitre de Jarvis laisse passer les gestes. */
    private var openSince = 0L
    /** Le temps qu'Android met à l'ouvrir pour de vrai. */
    var slowness = 60L
    /** L'application est bloquée : elle ne répondra pas à temps au prochain appui. */
    var stuck = false
    /** La hauteur des touches du téléphone, tout en bas. Elles sont posées sur l'application, et prennent les appuis à sa place. */
    var bottomKeys = 0
    /** L'application range ce qui est posé sur la liste avant elle. [ordered] : mais elle dit lequel est devant. */
    var upside = false
    var ordered = false
        set(value) { field = value; draw() }
    /** Les gestes de Jarvis arrêtés par sa propre vitre. */
    var stopped = 0
        private set
    private val handler = Handler(Looper.getMainLooper())
    private var actions = 0
    private val clock get() = SystemClock.uptimeMillis()

    init {
        // Sans ça, l'orbe animé de la bulle fait bondir l'horloge de cinq secondes.
        ShadowChoreographer.setPaused(true); ShadowChoreographer.setFrameDelay(Duration.ofMillis(100))
        PhoneControlService.now = { SystemClock.uptimeMillis() }
        PhoneControlService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(control)
        val home = ComponentName(HOME, "$HOME.Home")
        shadowOf(app.packageManager).addActivityIfNotPresent(home)
        shadowOf(app.packageManager).addIntentFilterForActivity(home, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_HOME); addCategory(Intent.CATEGORY_DEFAULT) })
        show(page)
    }

    fun release() { handler.removeCallbacksAndMessages(null); control.onDestroy(); PhoneControlService.now = { System.nanoTime() / 1_000_000 } }

    fun install(label: String, id: String, start: () -> Unit) {
        val packages = shadowOf(app.packageManager)
        val component = ComponentName(id, "$id.Main")
        packages.addActivityIfNotPresent(component)
        packages.addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER); addCategory(Intent.CATEGORY_DEFAULT) })
        packages.getInternalMutablePackageInfo(id).applicationInfo!!.nonLocalizedLabel = label
        packages.getInternalMutablePackageInfo(id).activities!!.forEach { it.nonLocalizedLabel = label }
        apps[id] = start
        icons[label] = id
    }

    fun later(ms: Long, block: () -> Unit) { handler.postDelayed(block, ms) }

    fun show(next: Page) {
        page = next
        left[next.pkg] = next
        shown += next.name to clock
        draw()
    }

    fun goHome() = show(home())

    /** Fait passer le temps, en lançant les applications demandées. S'arrête dès que [done] est vrai. */
    fun run(ms: Long, done: () -> Boolean = { false }): Boolean {
        val end = clock + ms
        while (clock < end) {
            if (done()) return true
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            shadowOf(control as AccessibilityService).globalActionsPerformed.let { list -> val recent = list.drop(actions); actions = list.size; if (AccessibilityService.GLOBAL_ACTION_BACK in recent) back(); if (AccessibilityService.GLOBAL_ACTION_HOME in recent) if (homing == 0L) goHome() else later(homing, ::goHome) }
            generateSequence { shadowOf(app).nextStartedActivity }.forEach { intent ->
                fresh = intent.flags and Intent.FLAG_ACTIVITY_CLEAR_TASK != 0
                asked = intent
                (apps[intent.`package` ?: intent.component?.packageName] ?: intents[intent.action])?.invoke()
                fresh = false
            }
            if (!blocked) { if (openSince == 0L) openSince = clock } else openSince = 0
            shadowOf(control as AccessibilityService).gesturesDispatched.let { list -> val recent = list.drop(gestures); gestures = list.size; recent.forEach(::pass) }
        }
        return done()
    }

    // --- Les doigts ---

    private val pane get() = control.pane?.let { it to it.layoutParams as WindowManager.LayoutParams }
    /** La vitre de Jarvis est devant, et garde les gestes pour elle. */
    private val blocked get() = pane?.let { (_, params) -> params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE == 0 } ?: false

    /** Un geste de Jarvis : il passe sous sa propre vitre si elle est ouverte depuis assez longtemps. Sinon, c'est elle qui le reçoit. */
    private fun pass(sent: ShadowAccessibilityService.GestureDispatch) {
        val stroke = sent.description().getStroke(0)
        val points = stroke.path.approximate(1f)
        val (from, to) = (points[1].toInt() to points[2].toInt()) to (points[points.size - 2].toInt() to points[points.size - 1].toInt())
        var caught = false
        fun send(action: Int, x: Int, y: Int) = control.pane?.let { glass ->
            val spot = arrayOf(MotionEvent.PointerCoords().apply { this.x = x.toFloat(); this.y = y.toFloat() })
            MotionEvent.obtain(clock, clock, action, 1, arrayOf(MotionEvent.PointerProperties()), spot, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0x800).let { glass.dispatchTouchEvent(it); it.recycle() }
        }
        later(stroke.startTime) { if (pane != null && (blocked || clock - openSince < slowness)) { caught = true; stopped++; send(MotionEvent.ACTION_DOWN, from.first, from.second) } }
        later(stroke.startTime + stroke.duration) {
            if (caught) send(MotionEvent.ACTION_UP, to.first, to.second) else if (abs(from.first - to.first) + abs(from.second - to.second) > 3) slide(from, to) else if (points.size <= 6 && stroke.startTime + stroke.duration != 150L) press(from.first, from.second, long = stroke.duration >= 400)
            sent.callback()?.onCompleted(sent.description())
        }
    }

    /** Pose un doigt sur [label], et l'y laisse [ms]. */
    fun touch(label: String, ms: Long = 70) = spot(label).let { touch(it.centerX(), it.centerY(), ms) }
    fun touch(x: Int, y: Int, ms: Long = 70) = finger(x to y, x to y, ms, still = false)
    /** [still] : il s'arrête avant de lever le doigt. */
    fun drag(from: Pair<Int, Int>, to: Pair<Int, Int>, ms: Long = 160, still: Boolean = false) = finger(from, to, ms, still)

    /** Un vrai doigt : la vitre de Jarvis le voit d'abord, si elle est devant. */
    private fun finger(from: Pair<Int, Int>, to: Pair<Int, Int>, ms: Long, still: Boolean) {
        val start = clock
        val glass = pane?.takeIf { (_, params) -> blocked && from.first in params.x until params.x + params.width && from.second in params.y until params.y + params.height }?.first
        fun send(action: Int, part: Float) {
            val (x, y) = from.first + (to.first - from.first) * part to from.second + (to.second - from.second) * part
            MotionEvent.obtain(start, clock, action, x, y, 0).let { glass!!.dispatchTouchEvent(it); it.recycle() }
        }
        if (glass == null) { run(ms); if (from == to) press(from.first, from.second, long = ms >= 400) else slide(from, to); return }
        send(MotionEvent.ACTION_DOWN, 0f)
        while (clock - start < ms) { run(20); send(MotionEvent.ACTION_MOVE, minOf(1f, (clock - start).toFloat() / ms)) }
        if (still) { run(200); send(MotionEvent.ACTION_MOVE, 1f) }
        send(MotionEvent.ACTION_UP, 1f)
        run(20)
    }

    private fun spot(label: String): Rect {
        fun find(keys: List<Key>): Rect? = keys.asReversed().filter { it.shown() }.firstNotNullOfOrNull { key -> if (key.label == label) key.box else find(key.inside) }
        popup?.let { find(it.keys) }?.let { return it }
        find(page.keys)?.let { return it }
        page.fields.firstOrNull { it.hint == label }?.let { return it.box }
        return rows().firstOrNull { it.first.title == label }?.second ?: error("« $label » n'est pas à l'écran de « ${page.name} »")
    }

    private fun rows(): List<Pair<Line, Rect>> {
        var y = page.top - page.offset
        return page.lines.map { line -> line to Rect(0, maxOf(y, page.top), 1080, minOf(y + line.height, page.bottom)).also { y += line.height } }.filter { it.second.height() > 0 }
    }

    /** Ce qui est écrit à l'écran, tel qu'un œil le voit : les touches par-dessus la liste. */
    fun written(): List<Pair<String, Rect>> {
        fun texts(keys: List<Key>): List<Pair<String, Rect>> = keys.filter { it.shown() }.flatMap { key -> listOf(key.label to key.box).filter { it.first.isNotEmpty() } + texts(key.inside) }
        val front = texts(page.keys)
        return rows().map { (line, box) -> line.title to box }.filter { (_, box) -> front.none { Rect.intersects(it.second, box) } } + front
    }

    /** Ce que fait l'application quand un doigt la touche vraiment. */
    private fun press(x: Int, y: Int, long: Boolean) {
        if (y >= 2340 - bottomKeys) { pressed += "les touches du téléphone" to clock; return }
        fun find(keys: List<Key>): Key? = keys.asReversed().filter { it.shown() && it.box.contains(x, y) && y < it.box.bottom - it.gap }.firstNotNullOfOrNull { key -> find(key.inside) ?: key.takeIf { it.clickable } }
        fun use(key: Key) { if (long && key.hold != null) { pressed += "${key.label} (long)" to clock; key.hold.invoke() } else { pressed += key.label to clock; key.press() } }
        popup?.let { small -> find(small.keys)?.let(::use) ?: run { popup = null }; return }
        if (timeline(x, y)) return
        find(page.keys)?.let(::use) ?: page.fields.firstOrNull { it.box.contains(x, y) }?.let { focus(it, page) }
            ?: rows().firstOrNull { it.second.contains(x, y) && it.first.clickable }?.first?.let { line -> if (long && line.hold != null) { pressed += "${line.title} (long)" to clock; line.hold.invoke() } else { pressed += line.title to clock; line.open() } }
    }

    private fun timeline(x: Int, y: Int): Boolean = page.keys.any { it.shown() && "SeekBar" in it.kind && it.box.contains(x, y) }.also { if (it) pressed += "la ligne du temps" to clock }

    private fun slide(from: Pair<Int, Int>, to: Pair<Int, Int>) {
        val now = page
        val (dx, dy) = to.first - from.first to to.second - from.second
        val direction = if (abs(dx) > abs(dy)) if (dx < 0) Direction.LEFT else Direction.RIGHT else if (dy < 0) Direction.UP else Direction.DOWN
        slides += direction
        // Partir de la ligne du temps d'un son la déplace, au lieu de faire défiler la page.
        if (timeline(from.first, from.second)) return
        if (dy > abs(dx) && now.offset == 0 && from.second in now.top until now.bottom) now.pulled()
        if (abs(dy) >= abs(dx) && from.second in now.top until now.bottom) { now.offset = (now.offset - dy).coerceIn(0, now.most); draw() }
        now.swiped(direction)
    }

    /** Les doigts qui ont glissé dans l'application. */
    val slides = mutableListOf<Direction>()

    // --- Le clavier ---

    private fun focus(field: Field, on: Page) { on.fields.forEach { it.focused = it === field }; pressed += field.hint to clock; if (page === on) draw() }

    /** Écrit au clavier, lettre par lettre. */
    fun type(text: String) { val field = page.fields.single { it.focused }; for (letter in text) { field.text += letter; draw(); run(80) } }
    /** Appuie sur la touche Entrée du clavier. */
    fun enter() { val field = page.fields.single { it.focused }; enter(field, page) }
    private fun enter(field: Field, on: Page) { pressed += "⏎" to clock; if (!field.stays) field.focused = false; field.enter(field.text); if (page === on) draw() }
    fun closeKeyboard() { page.fields.forEach { it.focused = false }; draw() }

    fun time(label: String) = pressed.last { it.first == label }.second
    fun arrival(name: String) = shown.last { it.first == name }.second
    val touched get() = pressed.map { it.first }

    // --- Dessin ---

    @Suppress("DEPRECATION") // « obtain » numérote chaque morceau : on le reconnaît d'une lecture à l'autre, comme sur Android.
    private fun node(type: String, box: Rect, text: String? = null, id: String? = null, description: String? = null, press: (() -> Unit)? = null) = AccessibilityNodeInfo.obtain().apply {
        packageName = page.pkg; className = type; this.text = text; contentDescription = description; viewIdResourceName = id?.let { "${page.pkg}:id/$it" }
        isVisibleToUser = !box.isEmpty; isEnabled = true; isClickable = press != null; setBoundsInScreen(box)
        if (press != null) shadowOf(this).setOnPerformActionListener { action, _ ->
            fun click() { pressed += (text ?: description ?: "?") to clock; press() }
            if (action == AccessibilityNodeInfo.ACTION_CLICK && stuck) {
                // Android renonce à attendre l'application, qui fera l'action plus tard.
                stuck = false; ShadowSystemClock.advanceBy(Duration.ofSeconds(5)); later(100, ::click)
                return@setOnPerformActionListener false
            }
            if (action == AccessibilityNodeInfo.ACTION_CLICK) click()
            true
        }
    }

    /** Un appui long, s'il fait quelque chose. */
    private fun AccessibilityNodeInfo.holds(label: String, hold: (() -> Unit)?, click: () -> Unit) = apply {
        if (hold == null) return@apply
        isLongClickable = true
        shadowOf(this).setOnPerformActionListener { action, _ ->
            when (action) { AccessibilityNodeInfo.ACTION_CLICK -> { pressed += label to clock; click() }; AccessibilityNodeInfo.ACTION_LONG_CLICK -> { pressed += "$label (long)" to clock; hold() } }
            true
        }
    }

    private fun AccessibilityNodeInfo.add(child: AccessibilityNodeInfo) = apply { shadowOf(this).addChild(child) }

    @Suppress("DEPRECATION") // Android 16 a un état de plus pour les cases « en partie » cochées.
    private fun line(line: Line, box: Rect): AccessibilityNodeInfo {
        val row = node("android.view.ViewGroup", box, id = line.id, press = null)
        if (line.clickable && !line.deaf) {
            row.isClickable = true
            shadowOf(row).setOnPerformActionListener { action, _ -> if (action == AccessibilityNodeInfo.ACTION_CLICK) { pressed += line.title to clock; line.open() }; true }
        }
        row.holds(line.title, line.hold, line.open)
        val step = line.height / (line.details.size + 1)
        // Les textes gardent leur vraie place : ceux qui dépassent sont cachés, comme sur Android.
        val real = if (box.top > page.top) box.top else box.bottom - line.height
        (listOf(line.title) + line.details).forEachIndexed { i, text -> row.add(node("android.widget.TextView", Rect(200, maxOf(real + i * step, page.top), 800, minOf(real + (i + 1) * step, page.bottom)), text, if (i == 0) "title" else "subtitle")) }
        line.on?.let { on -> row.add(node("android.widget.Switch", Rect(900, box.top, 1040, box.bottom), id = "switch_widget").apply { isCheckable = true; isChecked = on() }) }
        if (line.menu) row.add(node("android.widget.ImageButton", Rect(950, box.top, 1080, box.bottom), id = "more", description = "Plus d'options pour ${line.title}") { pressed += "menu" to clock })
        return row
    }

    private fun key(key: Key): AccessibilityNodeInfo = node(key.kind, key.box, key.label.ifEmpty { null }, key.id, press = key.press.takeIf { key.clickable }).apply {
        isSelected = key.selected
        if (key.deaf) shadowOf(this).setOnPerformActionListener { _, _ -> true }
        holds(key.label, key.hold, key.press)
        key.inside.filter { it.shown() }.forEach { add(key(it)) }
    }

    private fun field(field: Field, on: Page): AccessibilityNodeInfo = node("android.widget.EditText", field.box, field.text.ifEmpty { field.hint }, field.id).apply {
        hintText = field.hint; isShowingHintText = field.text.isEmpty(); isPassword = field.password
        isEditable = true; isClickable = true; isFocusable = true; isFocused = field.focused
        shadowOf(this).setOnPerformActionListener { action, input ->
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK -> focus(field, on)
                AccessibilityNodeInfo.ACTION_FOCUS -> on.fields.forEach { it.focused = it === field }
                AccessibilityNodeInfo.ACTION_SET_TEXT -> field.text = input.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString()
                AccessibilityAction.ACTION_IME_ENTER.id -> enter(field, on)
            }
            if (page === on) draw()
            true
        }
    }

    fun draw() {
        val now = page
        val root = node("android.widget.FrameLayout", Rect(0, 0, 1080, 2340))
        fun keys() = now.keys.filter { it.shown() }.forEach { root.add(key(it).apply { if (ordered) drawingOrder = if (it.behind) 1 else 3 }) }
        if (upside) keys()
        if (now.lines.isNotEmpty() && !now.drawn) {
            val list = node("androidx.recyclerview.widget.RecyclerView", Rect(0, now.top, 1080, now.bottom))
            list.isScrollable = now.most > 0
            if (now.offset < now.most) list.addAction(AccessibilityAction.ACTION_SCROLL_FORWARD)
            if (now.offset > 0) list.addAction(AccessibilityAction.ACTION_SCROLL_BACKWARD)
            shadowOf(list).setOnPerformActionListener { action, _ ->
                val to = when (action) { AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> now.offset + now.bottom - now.top; AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> now.offset - now.bottom + now.top; else -> now.offset }.coerceIn(0, now.most)
                if (to == now.offset) false else { glide(now, to); true }
            }
            var y = now.top - now.offset
            for (line in now.lines) {
                val box = Rect(0, maxOf(y, now.top), 1080, minOf(y + line.height, now.bottom))
                y += line.height
                if (box.height() > 0) list.add(line(line, box).apply { if (ordered) drawingOrder = 1 })
            }
            root.add(list.apply { if (ordered) drawingOrder = 2 })
        }
        now.fields.forEach { root.add(field(it, now)) }
        if (!upside) keys()
        val small = popup?.let { over -> node("android.widget.FrameLayout", Rect(over.keys.first().box).apply { over.keys.forEach { union(it.box) } }).apply { over.keys.filter { it.shown() }.forEach { add(key(it)) } } }
        val windows = listOfNotNull(
            if (bottomKeys > 0) window(AccessibilityWindowInfo.TYPE_SYSTEM, 5, null, Rect(0, 2340 - bottomKeys, 1080, 2340)) else null,
            if (keyboard) window(AccessibilityWindowInfo.TYPE_INPUT_METHOD, 3, null, Rect(0, 1500, 1080, 2250)) else null,
            small?.let { window(AccessibilityWindowInfo.TYPE_APPLICATION, 2, it, Rect().also(it::getBoundsInScreen)) },
            window(AccessibilityWindowInfo.TYPE_APPLICATION, 1, root, Rect(0, 0, 1080, 2340)),
        )
        shadowOf(control as AccessibilityService).setWindows(windows)
        shadowOf(control as AccessibilityService).setRootInActiveWindow(small ?: root)
    }

    private fun window(type: Int, layer: Int, root: AccessibilityNodeInfo?, box: Rect) = AccessibilityWindowInfo().also { window ->
        shadowOf(window).apply { setType(type); setLayer(layer); setId(layer); setBoundsInScreen(box); setActive(root != null && (popup == null || layer == 2)); if (root != null) setRoot(root) }
        ReflectionHelpers.callInstanceMethod<Unit>(window, "setRegionInScreen", ReflectionHelpers.ClassParameter.from(Region::class.java, Region(box)))
        root?.let { ReflectionHelpers.callInstanceMethod<Unit>(it, "setSourceNodeId", ReflectionHelpers.ClassParameter.from(Long::class.javaPrimitiveType, layer * 1_000L), ReflectionHelpers.ClassParameter.from(Int::class.javaPrimitiveType, layer)) }
    }

    /** La liste glisse vite, puis ralentit, comme le fait Android. */
    private fun glide(on: Page, to: Int) {
        val from = on.offset
        for ((ms, part) in if (on.held) listOf(100L to 0.3, 250L to 0.0) else listOf(100L to 0.6, 200L to 0.87, 300L to 0.97, 450L to 0.996, 600L to 1.0)) later(ms) { on.offset = from + ((to - from) * part).toInt(); if (page === on) draw() }
    }

    companion object { const val HOME = "com.sec.android.app.launcher" }
}

/** Une IA imitée : elle lit l'écran, puis touche ou écrit, comme la vraie. */
internal class Robot(private val hands: Hands) {
    var seen = ""
    suspend fun use(tool: String, vararg input: Pair<String, Any>) { seen = hands.run(tool, JSONObject(mapOf(*input))).text }
    suspend fun open(name: String) = use("open_app", "name" to name)
    suspend fun tap(label: String) = use("tap", "id" to id(label))
    suspend fun back() = use("system_action", "action" to "back")
    suspend fun type(text: String) = use("type_text", "text" to text)
    /** Plusieurs gestes d'un coup. */
    suspend fun steps(vararg steps: Pair<String, String>) = use("do_steps", "steps" to org.json.JSONArray(steps.map { (action, value) -> JSONObject().put("action", action).put("value", value) }))
    private fun id(label: String) = Regex("\\[(\\d+)] \\S+ « ([^»]*) »").findAll(seen).firstOrNull { label in it.groupValues[2] }?.groupValues?.get(1)?.toInt() ?: error("« $label » n'est pas là :\n$seen")
}
