package com.jarvis.perso

import android.accessibilityservice.AccessibilityService
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/** Ce que Jarvis affiche par-dessus les autres applications : une bulle avec son orbe, et une lueur au bord de l'écran. */
class Overlay(private val service: AccessibilityService) {
    private val windows get() = service.getSystemService(WindowManager::class.java)
    private val density get() = service.resources.displayMetrics.density
    private fun dp(value: Int) = (value * density).toInt()

    private var bubble: LinearLayout? = null
    private var label: TextView? = null
    private var glow: GlowView? = null

    @SuppressLint("SetTextI18n")
    fun show(text: String, onTap: () -> Unit) {
        val view = bubble ?: build().also { made ->
            val params = params(WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT, touchable = true)
                .apply { gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; y = dp(44) }
            if (runCatching { windows.addView(made, params) }.isFailure) return
            bubble = made
        }
        view.setOnClickListener { onTap() }
        label?.text = text
    }

    private fun build() = LinearLayout(service).apply {
        val accent = Settings(service).accent.argb.toInt()
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(9), dp(14), dp(9))
        background = GradientDrawable().apply { setColor(Color.parseColor("#F2081521")); setStroke(dp(1), accent and 0x00ffffff or 0x90000000.toInt()); cornerRadius = 30 * density }
        contentDescription = "Jarvis. Appuie pour arrêter."
        addView(MiniOrb(service, accent), LinearLayout.LayoutParams(dp(30), dp(30)))
        label = TextView(service).apply { setTextColor(Color.WHITE); textSize = 15f; maxLines = 4; maxWidth = dp(250); setPadding(dp(11), 0, dp(12), 0) }.also(::addView)
        addView(TextView(service).apply { text = "✕"; setTextColor(0xB3FFFFFF.toInt()); textSize = 15f; importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
    }

    /** Laisse passer un appui de Jarvis sous sa propre bulle. Vrai si elle était au-dessus. */
    fun letThrough(x: Float, y: Float): Boolean {
        val view = bubble ?: return false
        val corner = IntArray(2).also(view::getLocationOnScreen)
        if (x < corner[0] || x > corner[0] + view.width || y < corner[1] || y > corner[1] + view.height) return false
        fun touchable(on: Boolean) = runCatching {
            val params = view.layoutParams as WindowManager.LayoutParams
            params.flags = if (on) params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv() else params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            windows.updateViewLayout(view, params)
        }
        touchable(false)
        view.postDelayed({ touchable(true) }, 500)
        return true
    }

    fun hide() { bubble?.let { runCatching { windows.removeView(it) } }; bubble = null; label = null }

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

    fun release() { hide(); glow(false) }
}

/** Une vue qui bouge tant qu'elle est à l'écran, au rythme de la voix. */
private abstract class LivelyView(context: Context) : View(context) {
    private var loop: ValueAnimator? = null
    private val still = Settings(context).calm

    /** De 0 à 1, en boucle. */
    protected var beat = 0f
        private set
    protected var level = 0f
        private set

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        loop = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 2_600; repeatCount = ValueAnimator.INFINITE; interpolator = LinearInterpolator()
            addUpdateListener { if (!still) beat = it.animatedFraction; level += (JarvisState.level.value - level) * 0.25f; invalidate() }
            start()
        }
    }

    override fun onDetachedFromWindow() { loop?.cancel(); loop = null; super.onDetachedFromWindow() }
}

private class MiniOrb(context: Context, private val accent: Int) : LivelyView(context) {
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
private class GlowView(context: Context, private val accent: Int) : LivelyView(context) {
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
