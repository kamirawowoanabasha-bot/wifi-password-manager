package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Un téléphone imité, à taille d'A16 : ses applications mettent du temps à s'ouvrir, et leurs listes ne montrent que les lignes à l'écran. */
class FakePhone(private val app: Application) {
    /** [on] : l'état de l'interrupteur, si la ligne en a un. */
    class Line(val title: String, vararg val details: String, val height: Int = 180, val clickable: Boolean = true, val id: String? = "row_root", val menu: Boolean = false, val on: (() -> Boolean)? = null, val open: () -> Unit = {})
    class Key(val label: String, val box: Rect, val id: String? = null, val kind: String = "android.widget.Button", val clickable: Boolean = true, val inside: List<Key> = emptyList(), val shown: () -> Boolean = { true }, val press: () -> Unit = {})
    /** Un champ où l'on écrit. [enter] : la touche Entrée du clavier. */
    class Field(val hint: String, val box: Rect, val id: String? = null, val password: Boolean = false, val enter: (String) -> Unit = {}) { var text = ""; var focused = false }
    class Page(val pkg: String, val name: String, val lines: List<Line> = emptyList(), val keys: List<Key> = emptyList(), val top: Int = 200, val bottom: Int = 1950, var offset: Int = 0, val fields: List<Field> = emptyList()) {
        val most get() = maxOf(0, lines.sumOf { it.height } - (bottom - top))
    }

    val control: PhoneControlService = Robolectric.setupService(PhoneControlService::class.java)
    private val icons = linkedMapOf<String, String>()
    /** L'écran d'accueil, avec une icône par application. */
    fun home() = Page(HOME, "accueil", keys = icons.entries.mapIndexed { i, (label, id) -> Key(label, Rect(i % 4 * 270, 300 + i / 4 * 300, i % 4 * 270 + 270, 550 + i / 4 * 300), kind = "android.widget.TextView") { apps[id]?.invoke() } })
    var page = home()
        private set
    /** Tout ce qui a été touché, avec l'heure. */
    val pressed = mutableListOf<Pair<String, Long>>()
    /** L'heure d'arrivée de chaque page. */
    val shown = mutableListOf<Pair<String, Long>>()
    /** Ce que fait une application quand on la lance. */
    val apps = mutableMapOf<String, () -> Unit>()
    /** La touche Retour. */
    var back: () -> Unit = {}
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
        shown += next.name to clock
        draw()
    }

    /** Fait passer le temps, en lançant les applications demandées. S'arrête dès que [done] est vrai. */
    fun run(ms: Long, done: () -> Boolean = { false }): Boolean {
        val end = clock + ms
        while (clock < end) {
            if (done()) return true
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20))
            shadowOf(control as AccessibilityService).globalActionsPerformed.let { list -> val fresh = list.drop(actions); actions = list.size; if (AccessibilityService.GLOBAL_ACTION_BACK in fresh) back(); if (AccessibilityService.GLOBAL_ACTION_HOME in fresh) show(home()) }
            generateSequence { shadowOf(app).nextStartedActivity }.forEach { intent -> apps[intent.`package` ?: intent.component?.packageName]?.invoke() }
        }
        return done()
    }

    fun time(label: String) = pressed.last { it.first == label }.second
    fun arrival(name: String) = shown.last { it.first == name }.second
    val touched get() = pressed.map { it.first }

    // --- Dessin ---

    @Suppress("DEPRECATION") // « obtain » numérote chaque morceau : on le reconnaît d'une lecture à l'autre, comme sur Android.
    private fun node(type: String, box: Rect, text: String? = null, id: String? = null, description: String? = null, press: (() -> Unit)? = null) = AccessibilityNodeInfo.obtain().apply {
        packageName = page.pkg; className = type; this.text = text; contentDescription = description; viewIdResourceName = id?.let { "${page.pkg}:id/$it" }
        isVisibleToUser = !box.isEmpty; isEnabled = true; isClickable = press != null; setBoundsInScreen(box)
        if (press != null) shadowOf(this).setOnPerformActionListener { action, _ -> if (action == AccessibilityNodeInfo.ACTION_CLICK) { pressed += (text ?: description ?: "?") to clock; press() }; true }
    }

    private fun AccessibilityNodeInfo.add(child: AccessibilityNodeInfo) = apply { shadowOf(this).addChild(child) }

    private fun line(line: Line, box: Rect): AccessibilityNodeInfo {
        val row = node("android.view.ViewGroup", box, id = line.id, press = null)
        if (line.clickable) {
            row.isClickable = true
            shadowOf(row).setOnPerformActionListener { action, _ -> if (action == AccessibilityNodeInfo.ACTION_CLICK) { pressed += line.title to clock; line.open() }; true }
        }
        val step = line.height / (line.details.size + 1)
        // Les textes gardent leur vraie place : ceux qui dépassent sont cachés, comme sur Android.
        val real = if (box.top > page.top) box.top else box.bottom - line.height
        (listOf(line.title) + line.details).forEachIndexed { i, text -> row.add(node("android.widget.TextView", Rect(200, maxOf(real + i * step, page.top), 800, minOf(real + (i + 1) * step, page.bottom)), text, if (i == 0) "title" else "subtitle")) }
        line.on?.let { on -> row.add(node("android.widget.Switch", Rect(900, box.top, 1040, box.bottom), id = "switch_widget").apply { isCheckable = true; isChecked = on() }) }
        if (line.menu) row.add(node("android.widget.ImageButton", Rect(950, box.top, 1080, box.bottom), id = "more", description = "Plus d'options pour ${line.title}") { pressed += "menu" to clock })
        return row
    }

    private fun key(key: Key): AccessibilityNodeInfo = node(key.kind, key.box, key.label.ifEmpty { null }, key.id, press = key.press.takeIf { key.clickable }).apply { key.inside.forEach { add(key(it)) } }

    private fun field(field: Field, on: Page): AccessibilityNodeInfo = node("android.widget.EditText", field.box, field.text.ifEmpty { field.hint }, field.id).apply {
        hintText = field.hint; isShowingHintText = field.text.isEmpty(); isPassword = field.password
        isEditable = true; isClickable = true; isFocusable = true; isFocused = field.focused
        shadowOf(this).setOnPerformActionListener { action, input ->
            when (action) {
                AccessibilityNodeInfo.ACTION_CLICK, AccessibilityNodeInfo.ACTION_FOCUS -> { on.fields.forEach { it.focused = it === field }; if (action == AccessibilityNodeInfo.ACTION_CLICK) pressed += field.hint to clock }
                AccessibilityNodeInfo.ACTION_SET_TEXT -> field.text = input.getCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE).toString()
                AccessibilityAction.ACTION_IME_ENTER.id -> { pressed += "⏎" to clock; field.enter(field.text) }
            }
            if (page === on) draw()
            true
        }
    }

    fun draw() {
        val now = page
        val root = node("android.widget.FrameLayout", Rect(0, 0, 1080, 2340))
        if (now.lines.isNotEmpty()) {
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
                if (box.height() > 0) list.add(line(line, box))
            }
            root.add(list)
        }
        now.fields.forEach { root.add(field(it, now)) }
        now.keys.filter { it.shown() }.forEach { root.add(key(it)) }
        val window = AccessibilityWindowInfo()
        shadowOf(window).apply { setRoot(root); setType(AccessibilityWindowInfo.TYPE_APPLICATION); setActive(true) }
        shadowOf(control as AccessibilityService).setWindows(listOf(window))
        shadowOf(control as AccessibilityService).setRootInActiveWindow(root)
    }

    /** La liste glisse vite, puis ralentit, comme le fait Android. */
    private fun glide(on: Page, to: Int) {
        val from = on.offset
        for ((ms, part) in listOf(100L to 0.6, 200L to 0.87, 300L to 0.97, 450L to 0.996, 600L to 1.0)) later(ms) { on.offset = from + ((to - from) * part).toInt(); if (page === on) draw() }
    }

    companion object { const val HOME = "com.sec.android.app.launcher" }
}
