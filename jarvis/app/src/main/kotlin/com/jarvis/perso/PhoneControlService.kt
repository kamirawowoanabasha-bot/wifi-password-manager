package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.TextView
import com.jarvis.perso.core.Direction
import com.jarvis.perso.core.NameMatcher
import com.jarvis.perso.core.normalize
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Un élément visible à l'écran. */
class Element(val id: Int, val kind: String, val label: String, val viewId: String?, val states: String, val node: AccessibilityNodeInfo) {
    val interactive get() = kind != "texte"
    override fun toString() = "[$id] $kind « $label »" + (if (states.isEmpty()) "" else " ($states)")
}

class Screen(val packageName: String?, val elements: List<Element>) {
    override fun toString() = "Application : ${packageName ?: "inconnue"}\n" +
        if (elements.isEmpty()) "(aucun élément lisible, essaie view_screenshot)" else elements.joinToString("\n")
}

/** Les « mains » de Jarvis : lit l'écran, touche, écrit et fait défiler, grâce au service d'accessibilité d'Android. */
class PhoneControlService : AccessibilityService() {
    private var bubble: TextView? = null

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
        hideBubble()
        if (instance === this) instance = null
        JarvisState.controlEnabled.value = false
        super.onDestroy()
    }

    // --- Lecture de l'écran ---

    fun screen(): Screen {
        val roots = windows.orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION || (it.type == AccessibilityWindowInfo.TYPE_SYSTEM && (it.isActive || it.isFocused)) }
            .sortedByDescending { it.layer }
            .mapNotNull { it.root }
            .ifEmpty { listOfNotNull(rootInActiveWindow) }
        val elements = mutableListOf<Element>()
        roots.forEach { collect(it, false, elements) }
        val active = rootInActiveWindow?.packageName ?: roots.firstOrNull()?.packageName
        return Screen(active?.toString(), elements)
    }

    private fun collect(node: AccessibilityNodeInfo, insideControl: Boolean, out: MutableList<Element>) {
        if (out.size >= MAX_ELEMENTS || !node.isVisibleToUser) return
        val control = node.isClickable || node.isEditable || node.isCheckable
        val own = ownLabel(node)
        if (control || (own.isNotEmpty() && !insideControl)) {
            val label = own.ifEmpty { if (control) innerText(node) else "" }.ifEmpty { node.viewIdResourceName?.substringAfter("/")?.replace('_', ' ') ?: "" }
            if (label.isNotEmpty() || node.isEditable) {
                val kind = when {
                    node.isEditable -> "champ"
                    node.isCheckable -> "case"
                    node.isClickable -> "bouton"
                    else -> "texte"
                }
                val states = listOfNotNull(
                    "coché".takeIf { node.isCheckable && node.isChecked },
                    "sélectionné".takeIf { node.isSelected },
                    "actif".takeIf { node.isFocused && node.isEditable },
                    "désactivé".takeIf { !node.isEnabled },
                    "mot de passe".takeIf { node.isPassword },
                )
                out += Element(out.size, kind, label.take(300), node.viewIdResourceName, states.joinToString(", "), node)
            }
        }
        for (i in 0 until node.childCount) node.getChild(i)?.let { collect(it, insideControl || control, out) }
    }

    private fun ownLabel(node: AccessibilityNodeInfo): String {
        if (node.isPassword) return "[mot de passe masqué]"
        val text = node.text?.toString().orEmpty()
        val shown = if (node.isEditable && text.isEmpty()) node.hintText?.toString().orEmpty() else text
        return shown.ifBlank { node.contentDescription?.toString().orEmpty() }.replace(Regex("\\s+"), " ").trim()
    }

    private fun innerText(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()
        fun walk(n: AccessibilityNodeInfo) {
            for (i in 0 until n.childCount) {
                val child = n.getChild(i) ?: continue
                if (child.isVisibleToUser) { ownLabel(child).takeIf { it.isNotEmpty() }?.let(parts::add); walk(child) }
                if (parts.size > 8) return
            }
        }
        walk(node)
        return parts.joinToString(" · ")
    }

    // --- Actions ---

    fun click(element: Element): Boolean = click(element.node)

    private fun click(node: AccessibilityNodeInfo): Boolean {
        var target: AccessibilityNodeInfo? = node
        while (target != null && !target.isClickable) target = target.parent
        if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true) return true
        val area = Rect().also(node::getBoundsInScreen)
        if (area.isEmpty) return false
        val path = Path().apply { moveTo(area.exactCenterX(), area.exactCenterY()) }
        return dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, 60)).build(), null, null)
    }

    fun findByLabel(label: String): Element? =
        NameMatcher.rank(label, screen().elements) { it.label.take(80) }
            .filter { it.score >= 0.75 }
            .maxByOrNull { it.score + if (it.item.interactive) 0.05 else 0.0 }?.item

    fun focusedField(): AccessibilityNodeInfo? =
        findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }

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
        val action = if (direction == Direction.DOWN) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        var best: AccessibilityNodeInfo? = null
        var bestArea = 0
        fun walk(n: AccessibilityNodeInfo) {
            if (!n.isVisibleToUser) return
            if (n.isScrollable) {
                val r = Rect().also(n::getBoundsInScreen)
                // Les carrousels horizontaux ne comptent pas : on veut faire défiler la page.
                if (r.height() > resources.displayMetrics.heightPixels / 3 && r.width() * r.height() > bestArea) { best = n; bestArea = r.width() * r.height() }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let(::walk)
        }
        rootInActiveWindow?.let(::walk)
        if (best?.performAction(action) == true) return true
        return swipe(if (direction == Direction.DOWN) Direction.UP else Direction.DOWN)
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

    /** Attend qu'un élément apparaisse, par exemple le bouton « Envoyer » d'une conversation qui s'ouvre. */
    suspend fun waitFor(timeoutMs: Long, match: (Screen, Element) -> Boolean): Element? {
        val end = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < end) {
            val screen = screen()
            screen.elements.firstOrNull { it.interactive && it.node.isEnabled && match(screen, it) }?.let { return it }
            delay(350)
        }
        return null
    }

    suspend fun screenshot(): Bitmap? = suspendCancellableCoroutine { continuation ->
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(result: ScreenshotResult) {
                val bitmap = result.hardwareBuffer.use { Bitmap.wrapHardwareBuffer(it, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false) }
                if (continuation.isActive) continuation.resume(bitmap)
            }
            override fun onFailure(errorCode: Int) { if (continuation.isActive) continuation.resume(null) }
        })
    }

    // --- Bulle affichée au-dessus des applications ---

    @SuppressLint("ClickableViewAccessibility")
    fun showBubble(text: String, onTap: () -> Unit) {
        val density = resources.displayMetrics.density
        val view = bubble ?: TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 15f
            maxLines = 4
            maxWidth = (320 * density).toInt()
            val pad = (14 * density).toInt()
            setPadding(pad + pad / 2, pad, pad + pad / 2, pad)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F20B1D2B"))
                setStroke((1.5f * density).toInt(), Color.parseColor("#5CE1FF"))
                cornerRadius = 26 * density
            }
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT,
            ).apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = (48 * density).toInt() }
            runCatching { getSystemService(WindowManager::class.java).addView(this, params) }.onSuccess { bubble = this }
        }
        view.setOnClickListener { onTap() }
        view.text = text
    }

    fun hideBubble() {
        bubble?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        bubble = null
    }

    companion object {
        private const val MAX_ELEMENTS = 160
        @Volatile var instance: PhoneControlService? = null
            private set

        private val SEND_ID = Regex("(?:^|[_:/])send(?:_?(?:button|btn|message|container))?(?:[_:/].*)?$")

        fun isSendButton(element: Element): Boolean {
            val label = normalize(element.label)
            return element.kind == "bouton" && (label == "envoyer" || label == "send" || label.startsWith("envoyer un") || label.startsWith("envoyer le") ||
                label.startsWith("send sms") || label.startsWith("send message") || element.viewId?.substringAfter('/')?.lowercase()?.let(SEND_ID::containsMatchIn) == true)
        }
    }
}
