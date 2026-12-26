package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Point
import android.graphics.PointF
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView
import com.jarvis.perso.core.Box
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin

/** Ce que Jarvis affiche par-dessus les autres applications : une bulle avec son orbe, et une lueur au bord de l'écran. */
class Overlay(private val service: AccessibilityService) {
    private val windows get() = service.getSystemService(WindowManager::class.java)
    private val density get() = service.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private var bubble: LinearLayout? = null
    private var label: TextView? = null
    private var button: TextView? = null
    private var glow: GlowView? = null
    internal var pane: Pane? = null
        private set
    /** Où l'utilisateur a fait glisser la bulle, pour voir ce qu'elle cachait. */
    private var place = Point(0, 0)

    /** [action] : ce que fait un appui dessus. */
    fun show(text: String, action: String = "✕", onTap: () -> Unit) {
        val view = bubble ?: build().also { made ->
            val params = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true)
                .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; x = place.x; y = dp(44) + place.y }
            if (runCatching { windows.addView(made, params) }.isFailure) return
            bubble = made
        }
        view.setOnClickListener { onTap() }
        view.contentDescription = if (action == "✕") "Jarvis. Appuie pour arrêter." else "Jarvis. Appuie pour terminer."
        label?.text = text
        button?.run {
            val word = action.length > 1
            this.text = action
            setTypeface(null, if (word) Typeface.BOLD else Typeface.NORMAL)
            setTextColor(if (word) Settings(service).accent.argb.toInt() else 0xB3FFFFFF.toInt())
        }
    }

    private fun build() = LinearLayout(service).apply {
        val accent = Settings(service).accent.argb.toInt()
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Color.parseColor("#F2081521")); setStroke(dp(1), accent and 0x00ffffff or 0x90000000.toInt()); cornerRadius = 30 * density }
        addView(MiniOrb(service, accent), LinearLayout.LayoutParams(dp(30), dp(30)))
        label = TextView(service).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 4; maxWidth = dp(230); setPadding(dp(11), 0, dp(12), 0) }.also(::addView)
        button = TextView(service).apply { textSize = 15f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }.also(::addView)
        movable(this)
    }

    /** Un appui reste un appui, mais on peut pousser la bulle si elle cache quelque chose. */
    @SuppressLint("ClickableViewAccessibility") // Un simple appui passe toujours par performClick.
    private fun movable(view: View) {
        var from = PointF()
        var start = Point()
        var moving = false
        view.setOnTouchListener { _, event ->
            // Un geste de Jarvis pour l'application, juste derrière : ce n'est pas un appui sur la bulle.
            if (event.flags and Pane.FROM_SERVICE != 0) { if (event.actionMasked == MotionEvent.ACTION_DOWN) caught++; return@setOnTouchListener true }
            val (dx, dy) = event.rawX - from.x to event.rawY - from.y
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> { from = PointF(event.rawX, event.rawY); start = Point(place); moving = false }
                MotionEvent.ACTION_MOVE -> {
                    moving = moving || hypot(dx, dy) > dp(12)
                    if (moving) runCatching {
                        val screen = windows.currentWindowMetrics.bounds
                        val side = maxOf(0, (screen.width() - view.width) / 2)
                        place = Point((start.x + dx.toInt()).coerceIn(-side, side), (start.y + dy.toInt()).coerceIn(-dp(44), maxOf(0, screen.height() - view.height - dp(44))))
                        windows.updateViewLayout(view, (view.layoutParams as WindowManager.LayoutParams).apply { x = place.x; y = dp(44) + place.y })
                    }
                }
                MotionEvent.ACTION_UP -> if (!moving) view.performClick()
            }
            true
        }
    }

    // --- La vitre de « regarde-moi faire » ---

    /**
     * Pose devant l'application une vitre transparente, qui voit les doigts à sa place, ou l'enlève.
     * Elle laisse libres les barres du haut et du bas : on peut toujours revenir en arrière ou à l'accueil.
     */
    fun pane(fingers: Fingers?) {
        clock.removeCallbacks(shut); clock.removeCallbacks(forgotten); late = false
        pane?.let { runCatching { windows.removeViewImmediate(it) } }
        pane = null
        if (fingers == null) { place = Point(0, 0); return }
        val view = Pane(service, Settings(service).accent.argb.toInt(), fingers) { caught++ }
        val area = room(null)
        val params = params(area.width(), area.height(), touchable = true).apply {
            gravity = Gravity.TOP or Gravity.START; x = area.left; y = area.top
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        if (runCatching { windows.addView(view, params) }.isFailure) return
        pane = view
        clock.postDelayed(forgotten, ALONE_MS)
        // La bulle repasse devant la vitre : c'est elle qui termine la leçon.
        bubble?.let { runCatching { val same = it.layoutParams; windows.removeViewImmediate(it); windows.addView(it, same) } }
    }

    /** Recadre la vitre : le clavier, dont le haut est à [keyboard], doit rester libre. */
    fun fit(keyboard: Int?) {
        val view = pane ?: return
        clock.removeCallbacks(forgotten); clock.postDelayed(forgotten, ALONE_MS); late = false
        val area = room(keyboard)
        val params = view.layoutParams as? WindowManager.LayoutParams ?: return
        if (params.x == area.left && params.y == area.top && params.width == area.width() && params.height == area.height()) return
        params.x = area.left; params.y = area.top; params.width = area.width(); params.height = area.height()
        runCatching { windows.updateViewLayout(view, params) }
    }

    private fun room(keyboard: Int?): Rect {
        val metrics = windows.currentWindowMetrics
        val bars = metrics.windowInsets.getInsets(WindowInsets.Type.systemBars())
        val area = Rect(metrics.bounds.left + bars.left, metrics.bounds.top + bars.top, metrics.bounds.right - bars.right, metrics.bounds.bottom - bars.bottom)
        if (keyboard != null) area.bottom = minOf(area.bottom, maxOf(keyboard, area.top + 1))
        return area
    }

    /** Combien de gestes de Jarvis se sont arrêtés sur ses propres fenêtres : Android ne les avait pas encore ouvertes. */
    var caught = 0
        private set

    /** Laisse passer un geste de Jarvis sous ses propres fenêtres, pendant [ms] au plus : [close] y met fin plus tôt. Vrai s'il y en avait une à cet endroit. */
    fun letThrough(x: Float, y: Float, ms: Long = 500): Boolean {
        fun over(view: View): Boolean {
            val corner = IntArray(2).also(view::getLocationOnScreen)
            return x >= corner[0] && x <= corner[0] + view.width && y >= corner[1] && y <= corner[1] + view.height
        }
        close()
        opened = listOfNotNull(pane?.also { it.open = true; it.own = PointF(x, y) }, bubble?.takeIf(::over))
        opened.forEach { pass(it, true) }
        if (opened.isNotEmpty()) clock.postDelayed(shut, ms)
        return opened.isNotEmpty()
    }

    /** Le geste est passé : ses fenêtres reprennent les doigts. */
    fun close() {
        clock.removeCallbacks(shut)
        opened.forEach { if (it is Pane) { it.open = false; it.closedAt = SystemClock.uptimeMillis() }; pass(it, false) }
        opened = emptyList()
    }

    private var opened = emptyList<View>()
    private val clock = Handler(Looper.getMainLooper())
    private val shut = Runnable(::close)
    /**
     * Plus personne ne s'occupe de la vitre. Elle ne doit jamais rester seule : l'écran ne répondrait plus.
     * Quand le téléphone est resté bloqué, ce rappel passe avant la leçon, qui n'a pas pu reprendre : il lui laisse une dernière chance.
     */
    private val forgotten = object : Runnable {
        override fun run() { if (late) pane(null) else { late = true; clock.postDelayed(this, LAST_CHANCE_MS) } }
    }
    private var late = false

    private fun pass(view: View, on: Boolean) = runCatching {
        val params = view.layoutParams as WindowManager.LayoutParams
        params.flags = if (on) params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE else params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
        windows.updateViewLayout(view, params)
    }

    fun hide() { bubble?.let { runCatching { windows.removeView(it) } }; bubble = null; label = null; button = null }

    fun glow(on: Boolean) {
        if (!on) { glow?.let { runCatching { windows.removeView(it) } }; glow = null; return }
        if (glow != null) return
        val view = GlowView(service, Settings(service).accent.argb.toInt())
        val params = params(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT, touchable = false)
            .apply { layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS }
        if (runCatching { windows.addView(view, params) }.isSuccess) glow = view
    }

    private fun params(width: Int, height: Int, touchable: Boolean) = WindowManager.LayoutParams(
        width, height, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED or
            if (touchable) 0 else WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    )

    /** Cache tout le temps de [block], pour que l'IA ne voie que l'application. */
    suspend fun <T> aside(block: suspend () -> T): T {
        val shown = listOfNotNull(bubble, glow)
        if (shown.isEmpty()) return block()
        shown.forEach { it.visibility = View.INVISIBLE }
        try { delay(80); return block() } finally { shown.forEach { it.visibility = View.VISIBLE } }
    }

    /** Où est la bulle, si elle est affichée. */
    fun place(): Box? = bubble?.let { view -> IntArray(2).also(view::getLocationOnScreen).let { (x, y) -> Box(x, y, x + view.width, y + view.height) } }

    private var lamp: View? = null

    /** Tant qu'il est là, ce point invisible garde l'écran allumé. */
    fun awake(on: Boolean) {
        if (on == (lamp != null)) return
        lamp?.let { runCatching { windows.removeView(it) } }
        lamp = null
        if (!on) return
        val view = View(service)
        val params = params(1, 1, touchable = false).apply { gravity = Gravity.TOP or Gravity.START; flags = flags or WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON }
        if (runCatching { windows.addView(view, params) }.isSuccess) lamp = view
    }

    fun release() { pane(null); hide(); glow(false); awake(false) }

    private companion object { const val ALONE_MS = 4_000L; const val LAST_CHANCE_MS = 1_000L }
}

/** Ce que font les doigts sur la vitre. Les places sont celles de l'écran. */
interface Fingers {
    /** Un doigt se pose. */
    fun down()
    /** [long] : il est resté posé, comme pour ouvrir un menu. */
    fun tap(x: Float, y: Float, long: Boolean)
    /** Il a glissé en passant par [path], pendant [ms]. [still] : il s'est arrêté avant de se lever. */
    fun drag(path: List<PointF>, ms: Long, still: Boolean)
    /** Plusieurs doigts à la fois. */
    fun many()
}

/** Une vitre transparente devant une application. Un rond montre où Jarvis a vu le doigt, le temps que l'application réagisse. */
@SuppressLint("ViewConstructor")
internal class Pane(context: Context, private val accent: Int, private val fingers: Fingers, private val caught: () -> Unit) : View(context) {
    /** Jarvis fait passer son propre geste : ce qui arrive ici pendant ce temps ne vient pas de l'utilisateur. */
    var open = false
    /** Où commence ce geste. */
    var own: PointF? = null
    var closedAt = 0L
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val path = mutableListOf<PointF>()
    private val times = mutableListOf<Long>()
    private var started = false
    private var moved = false
    private var held = false
    private var mark: PointF? = null
    private var markedAt = 0L
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    /** Assez longtemps au même endroit : une vibration le dit, et le geste part quand le doigt se lève. Avant, Android l'annulerait. */
    private val hold = Runnable { if (started && !moved) { held = true; performHapticFeedback(HapticFeedbackConstants.LONG_PRESS) } }

    init { contentDescription = "Jarvis regarde ce que tu fais"; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

    @SuppressLint("ClickableViewAccessibility") // Rien à cliquer ici : tout est transmis à l'application derrière.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                path.clear(); times.clear()
                val own = isOwn(event)
                if (own) caught()
                started = !open && !own; moved = false; held = false
                if (!started) return true
                add(event.rawX, event.rawY, event.eventTime)
                postDelayed(hold, ViewConfiguration.getLongPressTimeout().toLong())
                fingers.down()
            }
            MotionEvent.ACTION_MOVE -> if (started) {
                val (dx, dy) = event.rawX - event.x to event.rawY - event.y
                for (i in 0 until event.historySize) add(event.getHistoricalX(i) + dx, event.getHistoricalY(i) + dy, event.getHistoricalEventTime(i))
                add(event.rawX, event.rawY, event.eventTime)
                if (!moved && !held && hypot(event.rawX - path[0].x, event.rawY - path[0].y) > slop) { moved = true; removeCallbacks(hold) }
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (started) { drop(); fingers.many() }
            MotionEvent.ACTION_UP -> if (started) {
                add(event.rawX, event.rawY, event.eventTime)
                val (first, last) = path.first() to path.last()
                val ms = times.last() - times.first()
                // Un glissement éclair, dont Android n'a montré que le début et la fin.
                if (!held && hypot(last.x - first.x, last.y - first.y) > slop) moved = true
                drop()
                if (!moved) fingers.tap(first.x, first.y, long = held)
                else fingers.drag(path.toList(), ms, still = times.indices.last { times[it] <= times.last() - STILL_MS || it == 0 }.let { hypot(last.x - path[it].x, last.y - path[it].y) < slop })
            }
            // Android a pris le geste pour lui : retour ou accueil, depuis le bord de l'écran.
            MotionEvent.ACTION_CANCEL -> drop()
        }
        return true
    }

    private fun drop() { started = false; removeCallbacks(hold) }

    /** Le geste de Jarvis lui-même. Le prendre pour celui de l'utilisateur le referait sans fin. */
    private fun isOwn(event: MotionEvent): Boolean = event.flags and FROM_SERVICE != 0 ||
        own?.let { hypot(event.rawX - it.x, event.rawY - it.y) < 1f && (open || SystemClock.uptimeMillis() - closedAt < LATE_MS) } == true

    private fun add(x: Float, y: Float, at: Long) {
        path += PointF(x, y); times += at
        mark = PointF(x, y); markedAt = SystemClock.uptimeMillis()
        invalidate()
    }

    override fun onDetachedFromWindow() { drop(); super.onDetachedFromWindow() }

    override fun onDraw(canvas: Canvas) {
        val at = mark ?: return
        val left = 1f - (SystemClock.uptimeMillis() - markedAt) / FADE_MS
        if (left <= 0f) { mark = null; return }
        val corner = IntArray(2).also(::getLocationOnScreen)
        paint.color = accent and 0x00ffffff or ((110 * left).toInt() shl 24)
        canvas.drawCircle(at.x - corner[0], at.y - corner[1], (18 + 14 * (1 - left)) * resources.displayMetrics.density, paint)
        postInvalidateOnAnimation()
    }

    companion object {
        private const val FADE_MS = 450f
        private const val STILL_MS = 70L
        private const val LATE_MS = 400L
        /** La marque qu'Android met sur les gestes des services d'accessibilité. */
        const val FROM_SERVICE = 0x800
    }
}

/**
 * Une vue qui bouge tant qu'elle est à l'écran, au rythme de la voix, une image toutes les [everyMs]. Le mouvement est lent : redessiner aussi souvent
 * que l'écran le permet ne se verrait pas, mais ralentirait l'application derrière et ferait chauffer le téléphone.
 */
private abstract class LivelyView(context: Context, private val everyMs: Long) : View(context) {
    private val still = Settings(context).calm

    /** De 0 à 1, en boucle. */
    protected var beat = 0f
        private set
    protected var level = 0f
        private set

    private val step = object : Runnable {
        override fun run() {
            val gap = JarvisState.level.value - level
            level += gap * (1 - exp(-everyMs / EASE_MS))
            if (!still) beat = SystemClock.uptimeMillis() % LOOP_MS / LOOP_MS.toFloat()
            if (!still || abs(gap) > 0.01f) invalidate()
            postDelayed(this, everyMs)
        }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); step.run() }
    override fun onDetachedFromWindow() { removeCallbacks(step); super.onDetachedFromWindow() }

    private companion object { const val LOOP_MS = 2_600L; const val EASE_MS = 40f }
}

private class MiniOrb(context: Context, private val accent: Int) : LivelyView(context, everyMs = 33) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = accent; strokeCap = Paint.Cap.ROUND }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        fill.shader = RadialGradient(w / 2f, h / 2f, w / 2f, intArrayOf(Color.WHITE, accent, accent and 0x00ffffff), floatArrayOf(0f, 0.35f, 1f), Shader.TileMode.CLAMP)
        line.strokeWidth = w / 16f
    }

    override fun onDraw(canvas: Canvas) {
        val c = width / 2f
        val breath = 0.55f + 0.06f * sin(beat * 2 * PI).toFloat() + 0.35f * level
        canvas.drawCircle(c, c, c * breath.coerceAtMost(1f), fill)
        val r = c * 0.86f
        canvas.drawArc(c - r, c - r, c + r, c + r, beat * 360, 110f, false, line)
        canvas.drawArc(c - r, c - r, c + r, c + r, beat * 360 + 180, 110f, false, line)
    }
}

/** Lueur discrète tout autour de l'écran, plus forte quand on parle. */
private class GlowView(context: Context, private val accent: Int) : LivelyView(context, everyMs = 50) {
    private class Side(val left: Float, val top: Float, val right: Float, val bottom: Float, val paint: Paint)
    private var sides = emptyList<Side>()

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        val depth = 26 * resources.displayMetrics.density
        val far = accent and 0x00ffffff
        fun side(l: Float, t: Float, r: Float, b: Float, x0: Float, y0: Float, x1: Float, y1: Float) =
            Side(l, t, r, b, Paint().apply { shader = LinearGradient(x0, y0, x1, y1, accent, far, Shader.TileMode.CLAMP) })
        val fw = w.toFloat(); val fh = h.toFloat()
        sides = listOf(
            side(0f, 0f, fw, depth, 0f, 0f, 0f, depth), side(0f, fh - depth, fw, fh, 0f, fh, 0f, fh - depth),
            side(0f, 0f, depth, fh, 0f, 0f, depth, 0f), side(fw - depth, 0f, fw, fh, fw, 0f, fw - depth, 0f),
        )
    }

    override fun onDraw(canvas: Canvas) {
        sides.forEachIndexed { i, side ->
            val wave = 0.5f + 0.5f * sin(beat * 2 * PI + i * PI / 2).toFloat()
            side.paint.alpha = (255 * (0.22f + 0.18f * wave + 0.45f * level).coerceAtMost(0.85f)).toInt()
            canvas.drawRect(side.left, side.top, side.right, side.bottom, side.paint)
        }
    }
}
